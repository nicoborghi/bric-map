package it.creuza.app

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import it.creuza.core.*
import kotlinx.coroutines.flow.MutableStateFlow

/** Uscita in corso. Tutto passa da qui: il servizio fornisce le posizioni, l'interfaccia osserva [state]. */
object HikeControl {
    class Active(val hike: Hike, val engine: HikeEngine, val profile: Profile)
    val active = MutableStateFlow<Active?>(null)
    val state = MutableStateFlow<HikeState?>(null)
    @Volatile var uiVisible = false
        set(v) { field = v; HikeService.instance?.reschedule() }
    var onAlarm: (() -> Unit)? = null
    private val lock = Any()

    private fun dem(): Elevation? = MapStore.current.value?.dem

    fun start(route: Route?, name: String, now: Long = System.currentTimeMillis()): Active = synchronized(lock) {
        active.value?.let { return it }
        val p = G.profile; val m = G.mode
        val id = G.db.startHike(name, now, p.id, m, route)
        return Active(G.db.hike(id)!!, HikeEngine(route, p.pace, now, m, dem()), p).also { active.value = it; refresh(now) }
    }

    /** Dopo una chiusura del sistema: lo stato si ricostruisce dai dati salvati. */
    fun recover(): Active? = synchronized(lock) {
        active.value?.let { return it }
        val h = G.db.activeHike() ?: return null
        val p = G.db.profiles().let { l -> l.firstOrNull { it.id == h.profile } ?: l.first() }
        // il profilo salvato può già contenere parte di quanto imparato: non si impara due volte
        val e = HikeEngine.replay(G.db.hikeRoute(h.id), p.pace, h.start, GpsMode.valueOf(h.mode), dem(), G.db.fixes(h.id), G.db.events(h.id), learn = false, thenLearn = true)
        return Active(h, e, p).also { active.value = it; refresh() }
    }

    fun refresh(now: Long = System.currentTimeMillis()) { synchronized(lock) { state.value = active.value?.engine?.state(now) } }

    fun fix(f: Fix): Boolean = synchronized(lock) {
        val a = active.value ?: return false
        G.db.addFix(a.hike.id, f)
        val alarm = a.engine.fix(f)
        if (++saved % 10 == 0) G.db.saveProfile(a.profile)
        refresh(f.t); alarm
    }
    private var saved = 0

    fun event(e: HikeEvent) = synchronized(lock) { active.value?.let { G.db.addEvent(it.hike.id, e); it.engine.event(e); if (e !is HikeEvent.Steps) refresh() }; Unit }
    fun interval(): Int = synchronized(lock) { active.value?.engine?.nextIntervalSec(uiVisible) ?: 60 }
    fun <T> read(f: (HikeEngine) -> T): T? = synchronized(lock) { active.value?.engine?.let(f) }

    /** Chiude l'uscita e restituisce il suo id. */
    fun finish(now: Long = System.currentTimeMillis()): Long? = synchronized(lock) {
        val a = active.value ?: return null
        event(HikeEvent.End(now))
        val s = a.engine.stats(now)
        a.profile.pace.learnPause(minOf(s.pauseSec, s.movingSec))
        G.db.saveProfile(a.profile); G.db.endHike(a.hike.id, now, s)
        active.value = null; state.value = null
        G.ctx.stopService(Intent(G.ctx, HikeService::class.java))
        a.hike.id
    }
}

class HikeService : Service(), LocationListenerCompat, SensorEventListener {
    private lateinit var thread: HandlerThread; private lateinit var handler: Handler
    private lateinit var lm: LocationManager; private lateinit var sm: SensorManager
    private var interval = -1; private var lastSteps = 0L; private var lastNote = ""

    override fun onBind(i: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("escursione").apply { start() }; handler = Handler(thread.looper)
        lm = getSystemService(LocationManager::class.java); sm = getSystemService(SensorManager::class.java)
        channels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        try {
            ServiceCompat.startForeground(this, 1, note(), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        } catch (e: Exception) {
            // Riavvio dal sistema in secondo piano: Android può vietare la posizione finché l'app non viene riaperta
            resumeNote(this); stopSelf(); return START_NOT_STICKY
        }
        instance = this
        handler.post {
            if (HikeControl.recover() == null) { stopSelf(); return@post }
            startSteps(); reschedule(true); updateNote()
        }
        return START_STICKY
    }

    private fun startSteps() {
        if (Build.VERSION.SDK_INT >= 29 && checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) return
        // conteggio in hardware, consegnato a gruppi per non svegliare il processore
        sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.let { sm.unregisterListener(this); sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL, 180_000_000, handler) }
    }

    /** Chiede al motore ogni quanto serve una posizione e aggiorna la richiesta solo se cambia davvero. */
    fun reschedule(force: Boolean = false) {
        handler.post {
            val on = HikeControl.read { it.state(System.currentTimeMillis()).gpsOn } ?: return@post
            val want = if (!on) 0 else HikeControl.interval()
            if (!force && (want == interval || want > 0 && interval > 0 && kotlin.math.abs(want - interval) < interval * 0.25)) return@post
            interval = want
            stopGps()
            if (want == 0 || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return@post
            val ms = if (want < GpsPolicy.CONTINUOUS_BELOW) want * 1000L / 2 else want * 1000L
            runCatching {
                LocationManagerCompat.requestLocationUpdates(lm, LocationManager.GPS_PROVIDER, LocationRequestCompat.Builder(ms).setMinUpdateIntervalMillis(ms * 7 / 10)
                    .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY).build(), this, thread.looper)
            }
        }
    }

    // il permesso può essere revocato a metà strada: non deve far cadere il servizio
    @android.annotation.SuppressLint("MissingPermission")
    private fun stopGps() { runCatching { LocationManagerCompat.removeUpdates(lm, this) } }

    override fun onLocationChanged(l: Location) {
        val t = System.currentTimeMillis() - (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000
        val alarm = HikeControl.fix(Fix(t, l.latitude, l.longitude, if (l.hasAltitude()) l.altitude else Double.NaN, if (l.hasAccuracy()) l.accuracy.toDouble() else 50.0))
        if (alarm) alert(this)
        reschedule(); updateNote()
    }
    override fun onProviderDisabled(p: String) { updateNote() }
    override fun onProviderEnabled(p: String) { reschedule(true) }

    override fun onSensorChanged(e: SensorEvent) {
        val t = System.currentTimeMillis() - (SystemClock.elapsedRealtimeNanos() - e.timestamp) / 1_000_000
        if (t - lastSteps < 55_000) return
        lastSteps = t; HikeControl.event(HikeEvent.Steps(t, e.values[0].toInt()))
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun note(): Notification {
        val s = HikeControl.state.value
        val text = when {
            s == null || s.eta == null -> getString(R.string.note_free)
            s.arrived -> getString(R.string.arrived)
            else -> getString(R.string.note_eta, Fmt.time(s.eta!!), Fmt.km(s.remainingDist))
        }
        return NotificationCompat.Builder(this, "hike").setSmallIcon(R.drawable.ic_note).setColor(0xFF0F6466.toInt()).setContentTitle(HikeControl.active.value?.hike?.name ?: getString(R.string.app_name))
            .setContentText(text).setOngoing(true).setSilent(true).setCategory(NotificationCompat.CATEGORY_NAVIGATION).setVisibility(NotificationCompat.VISIBILITY_PUBLIC).setContentIntent(open(this)).build()
    }

    private fun updateNote() {
        val n = note(); val txt = n.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        if (txt == lastNote) return
        lastNote = txt; getSystemService(NotificationManager::class.java).notify(1, n)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        stopGps(); sm.unregisterListener(this); thread.quitSafely(); super.onDestroy()
    }

    companion object {
        @Volatile var instance: HikeService? = null
        fun start(c: Context) = ContextCompat.startForegroundService(c, Intent(c, HikeService::class.java))
        fun hasSteps(c: Context) = c.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null
        private fun open(c: Context) = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)

        fun channels(c: Context) = c.getSystemService(NotificationManager::class.java).run {
            createNotificationChannel(NotificationChannel("hike", c.getString(R.string.ch_hike), NotificationManager.IMPORTANCE_LOW))
            createNotificationChannel(NotificationChannel("alert", c.getString(R.string.ch_alert), NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false) })
        }

        fun resumeNote(c: Context) {
            channels(c)
            c.getSystemService(NotificationManager::class.java).notify(2, NotificationCompat.Builder(c, "alert").setSmallIcon(R.drawable.ic_note).setContentTitle(c.getString(R.string.resume_title))
                .setContentText(c.getString(R.string.resume_text)).setAutoCancel(true).setContentIntent(open(c)).build())
        }

        fun alert(c: Context) {
            val a = G.alert
            if (a == "vibrate" || a == "both") {
                val v = if (Build.VERSION.SDK_INT >= 31) c.getSystemService(VibratorManager::class.java).defaultVibrator else @Suppress("DEPRECATION") (c.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
                v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 350, 200, 350, 200, 350), -1), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            }
            if (a == "sound" || a == "both") runCatching {
                RingtoneManager.getRingtone(c, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)).apply { audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(); play() }
            }
            if (a != "none") c.getSystemService(NotificationManager::class.java).notify(3, NotificationCompat.Builder(c, "alert").setSmallIcon(R.drawable.ic_note).setContentTitle(c.getString(R.string.off_title))
                .setContentText(c.getString(R.string.off_text)).setAutoCancel(true).setTimeoutAfter(600_000).setContentIntent(open(c)).build())
        }
    }
}

/** Dopo un riavvio o un aggiornamento avvisa se c'è un'uscita da riprendere. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { if (G.db.activeHike() != null) HikeService.resumeNote(c) }
}
