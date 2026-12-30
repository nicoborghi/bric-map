package it.bric.app

import android.Manifest
import android.hardware.*
import android.location.LocationManager
import android.os.SystemClock
import android.view.Surface
import androidx.compose.runtime.*
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import it.bric.core.*
import kotlin.math.*

/** Posizione per lo schermo; [course] è la direzione di marcia misurata dal GPS, se ci si muove. */
class LiveFix(val fix: Fix, val course: Float?)

/** Posizione ogni due secondi, solo a schermata visibile e solo da mostrare: la registrazione resta al servizio. */
@Suppress("MissingPermission")
@Composable
fun rememberLive(a: MainActivity, on: Boolean): LiveFix? {
    var f by remember { mutableStateOf<LiveFix?>(null) }
    val ok = on && a.has(Manifest.permission.ACCESS_FINE_LOCATION)
    LifecycleStartEffect(ok) {
        val lm = a.getSystemService(LocationManager::class.java)
        val l = LocationListenerCompat { val t = System.currentTimeMillis() - (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 1_000_000
            f = LiveFix(Fix(t, it.latitude, it.longitude, if (it.hasAltitude()) it.altitude else Double.NaN, if (it.hasAccuracy()) it.accuracy.toDouble() else 50.0), if (it.hasBearing() && it.speed > .6f) it.bearing else null) }
        if (ok) runCatching { LocationManagerCompat.requestLocationUpdates(lm, LocationManager.GPS_PROVIDER, LocationRequestCompat.Builder(2000).setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY).build(), l, a.mainLooper) }
        onStopOrDispose { runCatching { LocationManagerCompat.removeUpdates(lm, l) } }
    }
    return f
}

/** Direzione, in gradi dal nord vero, verso cui punta il telefono tenuto in mano, da orizzontale a verticale. */
fun azimuth(r: FloatArray, rotation: Int): Float {
    val x = when (rotation) { Surface.ROTATION_90 -> 1f; Surface.ROTATION_270 -> -1f; else -> 0f }; val y = when (rotation) { Surface.ROTATION_0 -> 1f; Surface.ROTATION_180 -> -1f; else -> 0f }
    // alto dello schermo più il verso in cui si guarda: uno dei due ha sempre una parte orizzontale
    val e = r[0] * x + r[1] * y - r[2]; val n = r[3] * x + r[4] * y - r[5]
    return (Math.toDegrees(atan2(e, n).toDouble()).toFloat() + 360) % 360
}

fun turnBetween(a: Float, b: Float) = ((b - a + 540) % 360) - 180

/** Bussola a schermata visibile; nulla se il telefono non ce l'ha. */
@Composable
fun rememberHeading(a: MainActivity, on: Boolean, at: Fix?): Float? {
    var h by remember { mutableStateOf<Float?>(null) }; val place by rememberUpdatedState(at)
    LifecycleStartEffect(on) {
        val sm = a.getSystemService(SensorManager::class.java); val m = FloatArray(9); var e = 0.0; var n = 0.0; var last = 0L
        val l = object : SensorEventListener {
            override fun onAccuracyChanged(s: Sensor?, x: Int) {}
            override fun onSensorChanged(ev: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(m, ev.values)
                @Suppress("DEPRECATION") val z = Math.toRadians(azimuth(m, a.windowManager.defaultDisplay.rotation).toDouble())
                e = e * .85 + sin(z) * .15; n = n * .85 + cos(z) * .15
                val now = SystemClock.elapsedRealtime(); if (now - last < 250) return
                val dec = place?.let { GeomagneticField(it.lat.toFloat(), it.lon.toFloat(), 0f, System.currentTimeMillis()).declination } ?: 0f
                val v = (Math.toDegrees(atan2(e, n)).toFloat() + dec + 360) % 360
                if (h.let { it == null || abs(turnBetween(it, v)) > 3 }) { h = v; last = now }
            }
        }
        if (on) sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sm.registerListener(l, it, SensorManager.SENSOR_DELAY_UI) }
        onStopOrDispose { sm.unregisterListener(l) }
    }
    return h
}
