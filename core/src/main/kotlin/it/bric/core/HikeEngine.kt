package it.bric.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.max

/** Eventi dell'uscita: insieme alle posizioni grezze bastano a ricostruire tutto lo stato. */
@Serializable
sealed class HikeEvent {
    abstract val t: Long
    @Serializable @SerialName("steps") data class Steps(override val t: Long, val count: Int) : HikeEvent()
    @Serializable @SerialName("here") data class Here(override val t: Long, val s: Double, val forward: Boolean = true) : HikeEvent()
    @Serializable @SerialName("route") class NewRoute(override val t: Long, val route: Route, val s: Double) : HikeEvent()
    /** Cambio di verso, con [s] sul percorso di prima: se [reverse] il percorso si capovolge, altrimenti si conferma il suo verso. */
    @Serializable @SerialName("turn") data class Turn(override val t: Long, val s: Double, val reverse: Boolean) : HikeEvent()
    @Serializable @SerialName("gps") data class Gps(override val t: Long, val on: Boolean) : HikeEvent()
    @Serializable @SerialName("end") data class End(override val t: Long) : HikeEvent()
}

/** Correzioni a posteriori, in uno strato separato dai dati grezzi. */
@Serializable
sealed class Edit {
    @Serializable @SerialName("trim") data class Trim(val from: Long, val to: Long) : Edit()
    @Serializable @SerialName("drop") data class Drop(val from: Long, val to: Long) : Edit()
    @Serializable @SerialName("was") data class WasHere(val t: Long, val s: Double) : Edit()
    @Serializable @SerialName("pause") data class SetPause(val from: Long, val to: Long, val paused: Boolean) : Edit()
}

val BricJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; allowSpecialFloatingPointValues = true }

@Serializable
class TrackPt(val t: Long, val lat: Double, val lon: Double, val ele: Double, val s: Double, val estimated: Boolean)

@Serializable
data class HikeStats(val distance: Double, val ascent: Double, val descent: Double, val totalSec: Double, val pauseSec: Double, val estimatedDistance: Double) {
    val movingSec get() = max(0.0, totalSec - pauseSec)
}

class HikeState(
    val t: Long, val s: Double?, val forward: Boolean, val estimated: Boolean, val alternatives: List<Double>,
    val remainingDist: Double, val remainingUp: Double, val remainingDown: Double, val remainingSec: Double, val eta: Long?,
    val walked: Double, val paused: Boolean, val offRoute: Boolean, val suspect: Boolean, val arrived: Boolean,
    val sunset: Long?, val lastFix: Fix?, val gpsOn: Boolean, val nextPois: List<Pair<RoutePoi, Double>>,
) { val afterSunset get() = eta != null && sunset != null && eta > sunset }

/**
 * Motore dell'escursione, senza dipendenze da Android. Lo stesso codice gira in cammino, al recupero dopo
 * una chiusura (rileggendo i dati salvati), nel simulatore e quando si corregge un'uscita passata.
 */
class HikeEngine(route: Route?, val pace: PaceModel, val startT: Long, val mode: GpsMode = GpsMode.BALANCED, private val dem: Elevation? = null, private var learn: Boolean = true) {
    var route: Route? = route; private set
    private var time = route?.let { TimeProfile(it, pace) }
    private var filter = route?.let { ProgressFilter(it, time!!) }
    val offRoute = OffRouteDetector()
    val pauses = PauseDetector()
    val track = ArrayList<TrackPt>()
    private var lastFix: Fix? = null; private var clean: Fix? = null; private var lastUpdate = startT
    private var baseS = 0.0; private var baseT = startT
    private var manualT = 0L; private var covered = 0.0; private var maxS = 0.0; private var arrivedT = 0L
    private var gpsOn = true; private var ended = false; private var learned = 0
    private var learnFrom: Triple<Fix, Double, Boolean>? = null
    private var measuredSinceManual = true
    var alarms = 0; private set
    var wander = 0.0; private set

    private fun est() = filter?.estimate

    fun event(e: HikeEvent) {
        when (e) {
            is HikeEvent.Steps -> pauses.steps(e.t, e.count)
            is HikeEvent.Gps -> { gpsOn = e.on; learnFrom = null }
            is HikeEvent.Here -> here(e)
            is HikeEvent.Turn -> turn(e)
            is HikeEvent.NewRoute -> {
                route = e.route; time = TimeProfile(e.route, pace)
                filter = ProgressFilter(e.route, time!!).also { it.correct(e.s, true) }
                baseS = e.s; baseT = e.t; lastUpdate = e.t; maxS = e.s; offRoute.reset(); learnFrom = null; arrivedT = 0
            }
            is HikeEvent.End -> { pauses.finish(); ended = true; lastUpdate = e.t }
        }
    }

    private fun here(e: HikeEvent.Here) {
        val r = route ?: return
        val old = positionAt(e.t)
        val f = filter!!
        // Strada mancante o in più rispetto a quanto l'app credeva
        val from = track.lastOrNull { it.s >= 0 }?.s ?: old
        val dir = if (e.forward) 1 else -1; val ahead = (e.s - from) * dir
        if (ahead > 60) fill(r, from, e.s, track.lastOrNull()?.t ?: startT, e.t)
        else if (ahead < -60) while (track.isNotEmpty() && track.last().estimated && (track.last().s - e.s) * dir > 0) track.removeAt(track.size - 1)
        f.correct(e.s, e.forward)
        baseS = e.s; baseT = e.t; lastUpdate = e.t; manualT = e.t; measuredSinceManual = false
        maxS = e.s; learnFrom = null; arrivedT = 0; offRoute.reset()
        val p = r.at(e.s)
        track += TrackPt(e.t, p.lat, p.lon, p.ele, e.s, true)
        clean = Fix(e.t, p.lat, p.lon, p.ele, 25.0)
    }

    val forward get() = est()?.forward ?: true

    /** Inverte il verso mostrato adesso, ritrovando la posizione dall'ultima misura. */
    fun turnAround(t: Long): HikeEvent.Turn {
        val r = route!!; val cur = positionAt(t)
        val near = lastFix?.takeIf { t - it.t < 10 * 60_000 }?.let { r.passes(it.lat, it.lon, 60 + it.acc) }.orEmpty()
        // anello appena iniziato: chi inverte è all'inizio dell'altro verso, non all'arrivo
        val s = if (r.closed && forward && covered < 500) (if (near.isEmpty()) r.length - cur else near.max().let { if (it < 60) r.length else it })
            else near.minByOrNull { abs(it - cur) } ?: cur
        return HikeEvent.Turn(t, s, forward)
    }

    /** La progressiva può saltare da un capo all'altro senza che si sia camminato: conta solo la distanza vera. */
    private fun unlink(s: Double) { track.lastOrNull()?.let { if (it.s >= 0 && abs(it.s - s) > 60) track[track.size - 1] = TrackPt(it.t, it.lat, it.lon, it.ele, -1.0, it.estimated) } }

    private fun turn(e: HikeEvent.Turn) {
        var r = route ?: return; var s = e.s
        if (e.reverse) {
            val len = r.length; s = len - s
            r = r.reversed(); route = r; time = TimeProfile(r, pace); filter = ProgressFilter(r, time!!)
            for (i in track.indices) { val p = track[i]; if (p.s >= 0) track[i] = TrackPt(p.t, p.lat, p.lon, p.ele, (len - p.s).coerceAtLeast(0.0), p.estimated) }
        }
        unlink(s)
        filter!!.correct(s, true)
        baseS = s; baseT = e.t; lastUpdate = e.t; maxS = s; learnFrom = null; arrivedT = 0; offRoute.reset()
    }

    /** Progressiva all'istante t: misurata se recente, altrimenti stimata da tempo, pendenza e velocità personale. */
    fun positionAt(t: Long): Double {
        val tp = time ?: return 0.0; val e = est() ?: return 0.0
        val dt = (t - baseT) / 1000.0
        if (dt < 1 || pauses.paused || offRoute.off || ended) return baseS
        // con il GPS acceso non si corre avanti oltre l'intervallo atteso
        val pausedSec = pauses.within(baseT, t) / 1000.0
        val f = if (dt > 600) pace.pauseFactor else 1.0
        return tp.advance(baseS, (dt - pausedSec).coerceAtLeast(0.0) / f, e.forward)
    }

    fun fix(f: Fix): Boolean {
        if (ended || f.t < lastUpdate - 1000 || f.acc > 150) return false
        val prev = clean
        // Salto impossibile a piedi: si tiene il punto grezzo ma non lo si usa subito
        val jump = prev != null && f.t > prev.t && prev.let { distM(it.lat, it.lon, f.lat, f.lon) - it.acc - f.acc } / ((f.t - prev.t) / 1000.0) > 4.0
        lastFix = f
        pauses.fix(f)
        val r = route; val flt = filter; val tp = time
        if (r == null || flt == null || tp == null) {
            if (!jump) free(f)
            return false
        }
        val dt = (f.t - lastUpdate) / 1000.0
        val pausedSec = pauses.within(lastUpdate, f.t) / 1000.0
        flt.predict(max(0.0, dt - pausedSec))
        val prevS = baseS; val prevForward = flt.estimate.forward; val prevMeasured = track.lastOrNull()?.takeIf { !it.estimated }
        val (_, d) = r.nearest(f.lat, f.lon)
        val s0 = positionAt(f.t)
        val alarm = if (jump) false else offRoute.update(f.t, d, f.acc, r.unmatched.any { s0 in it.from..it.to })
        if (alarm) alarms++
        lastUpdate = f.t
        if (jump) return false
        if (d < 60 + 2 * f.acc) flt.update(f.lat, f.lon, f.acc, (dt / 30).coerceIn(0.25, 1.0))
        val e = flt.estimate
        val onRoute = d < 45 + f.acc
        val gap = prev != null && f.t - prev.t > 6 * 60_000 && gapBig(prev, f)
        if (onRoute) {
            val far = abs(e.s - prevS)
            if ((gap || far > 400) && prev != null && far > 80) {
                // si ricostruisce solo ciò che c'è stato il tempo di camminare; scoprire il verso opposto non è strada fatta
                val room = if (gap) (f.t - prev.t) / 1000.0 * 2.5 + 200 else if (e.forward == prevForward) (f.t - startT) / 1000.0 * 2 - stats(f.t).distance else 0.0
                if (far <= room) fill(r, prevS, e.s, prev.t, f.t) else unlink(e.s)
            }
            baseS = e.s; baseT = f.t; maxS = max(maxS, e.s)
            covered += minOf(abs(e.s - prevS), max(60.0, dt * 2.5))
            // se l'avanzamento creduto è lontano da dove si è davvero, si registra il punto vero
            val there = r.at(e.s).let { distM(it.lat, it.lon, f.lat, f.lon) } < 120 + 2 * f.acc
            addPoint(f, if (there) e.s else -1.0)
            if (learn && f.acc <= 30 && e.confidence > 0.85 && e.alternatives.isEmpty()) learnStep(r, f, e, prevMeasured != null) else learnFrom = null
            val end = if (e.forward) r.length - e.s else e.s
            if (end < 35 + f.acc.coerceAtMost(25.0) && covered > minOf(300.0, r.length * 0.4) && arrivedT == 0L && e.confidence > 0.5) arrivedT = f.t
            else if (end > 150) arrivedT = 0
        } else { baseT = f.t; addPoint(f, -1.0); learnFrom = null }
        return alarm
    }

    private fun gapBig(a: Fix, b: Fix) = (b.t - a.t) > pauses.within(a.t, b.t) + 4 * 60_000

    private fun free(f: Fix) {
        val p = clean
        if (p != null && learn && f.acc <= 25 && p.acc <= 25) {
            val d = distM(p.lat, p.lon, f.lat, f.lon); val sec = (f.t - p.t) / 1000.0 - pauses.within(p.t, f.t) / 1000.0
            if (d > 40 && sec in 30.0..600.0 && !pauses.paused) {
                val z0 = dem?.at(p.lat, p.lon) ?: Double.NaN; val z1 = dem?.at(f.lat, f.lon) ?: Double.NaN
                if (!z0.isNaN() && !z1.isNaN()) pace.learn(listOf((z1 - z0) / d to d * 1.05), sec)
            }
        }
        addPoint(f, -1.0)
    }

    private fun addPoint(f: Fix, s: Double) {
        val c = clean
        // Da fermi il rumore non deve aggiungere distanza
        if (c != null && s < 0 && distM(c.lat, c.lon, f.lat, f.lon) < max(12.0, f.acc * 0.8)) return
        if (c != null && s >= 0 && abs((track.lastOrNull()?.s ?: -1e9) - s) < 8) { clean = Fix(f.t, c.lat, c.lon, c.ele, c.acc); return }
        val r = route
        // sul percorso si registra la posizione agganciata, il punto grezzo resta nel database
        val p = if (s >= 0 && r != null) r.at(s) else null
        // fra due posizioni vicine sul percorso la traccia segue il sentiero, senza tagliare le curve
        val l = track.lastOrNull()
        if (l != null && r != null && s >= 0 && l.s >= 0 && abs(s - l.s) in 30.0..400.0) {
            val k = (abs(s - l.s) / 20).toInt()
            for (i in 1 until k) { val x = lerp(l.s, s, i.toDouble() / k); val q = r.at(x); track += TrackPt(l.t + (f.t - l.t) * i / k, q.lat, q.lon, q.ele, x, false) }
        }
        val z = p?.ele ?: dem?.at(f.lat, f.lon)?.takeIf { !it.isNaN() } ?: f.ele
        track += TrackPt(f.t, p?.lat ?: f.lat, p?.lon ?: f.lon, z, s, false)
        clean = f
    }

    /** Ricostruisce lungo il percorso il tratto non registrato, marcandolo come stimato. */
    private fun fill(r: Route, from: Double, to: Double, t0: Long, t1: Long) {
        val tp = time!!
        val fw = to > from
        val tot = abs(if (fw) tp.tau(to) - tp.tau(from) else tp.tauRev(from) - tp.tauRev(to)).coerceAtLeast(1.0)
        val step = 25.0
        val k = (abs(to - from) / step).toInt()
        for (i in 1 until k) {
            val s = lerp(from, to, i.toDouble() / k)
            val el = abs(if (fw) tp.tau(s) - tp.tau(from) else tp.tauRev(from) - tp.tauRev(s))
            val p = r.at(s)
            track += TrackPt(t0 + ((t1 - t0) * (el / tot)).toLong(), p.lat, p.lon, p.ele, s, true)
        }
    }

    /** Impara solo fra due posizioni misurate, affidabili e senza pause, ambiguità o correzioni in mezzo. */
    private fun learnStep(r: Route, f: Fix, e: Estimate, measured: Boolean) {
        val lf = learnFrom
        if (lf == null || lf.third != e.forward || !measured) { learnFrom = Triple(f, e.s, e.forward); return }
        val sec = (f.t - lf.first.t) / 1000.0
        if (pauses.paused || pauses.within(lf.first.t, f.t) > 0 || sec > 900) { learnFrom = Triple(f, e.s, e.forward); return }
        if (sec < 150) return
        val d = abs(e.s - lf.second)
        learnFrom = Triple(f, e.s, e.forward)
        if (d < 25) return
        val a = minOf(lf.second, e.s); val b = max(lf.second, e.s)
        val parts = ArrayList<Pair<Double, Double>>()
        var x = a
        while (x < b) { val y = minOf(b, x + 50); val sl = (r.at(y).ele - r.at(x).ele) / (y - x).coerceAtLeast(1.0); parts += (if (e.forward) sl else -sl) to (y - x); x = y }
        pace.learn(parts, sec)
        if (++learned % 4 == 0) { time = TimeProfile(r, pace); filter!!.updateTimes(time!!) }
    }

    /** Lontano dall'ultima misura la posizione è una stima. */
    fun isEstimated(t: Long) = route != null && (!gpsOn || t - baseT > 4 * 60_000 || manualT > 0 && !measuredSinceManual && t - (lastFix?.t ?: 0) > 4 * 60_000)

    fun state(t: Long): HikeState {
        val r = route; val e = est()
        val s = if (r != null) positionAt(t) else null
        var dist = 0.0; var up = 0.0; var down = 0.0; var sec = 0.0
        val next = ArrayList<Pair<RoutePoi, Double>>()
        val fw = e?.forward ?: true
        if (r != null && s != null) {
            val end = if (fw) r.length else 0.0
            dist = abs(end - s); r.climbBetween(s, end).let { up = it.first; down = it.second }
            sec = if (fw) time!!.remaining(s) else time!!.tauRev(s)
            val ahead = if (fw) r.pois.filter { it.s > s + 20 } else r.pois.filter { it.s < s - 20 }.asReversed()
            for (p in ahead) if (next.none { it.first.type == p.type }) next += p to abs(p.s - s)
        }
        val f = pace.pauseFactor
        val arrived = arrivedT > 0
        val total = if (arrived) 0.0 else sec * f
        val ref = r?.at(r.length) ?: lastFix?.let { Pt(it.lat, it.lon) }
        return HikeState(t, s, fw, isEstimated(t), if (r != null && !arrived) e!!.alternatives else emptyList(), if (arrived) 0.0 else dist, up, down, total,
            if (r == null) null else if (arrived) arrivedT else t + (total * 1000).toLong(), stats(t).distance, pauses.paused, offRoute.off, offRoute.suspect, arrived,
            ref?.let { Sun.sunset(t, it.lat, it.lon) }, lastFix, gpsOn, next)
    }

    fun nextIntervalSec(screenOn: Boolean): Int {
        val e = est()?.copy(s = positionAt(lastUpdate))
        return GpsPolicy.next(mode, route, time, e, e != null && e.alternatives.isNotEmpty(), offRoute.suspect, offRoute.off, pauses.paused, screenOn)
    }

    fun stats(t: Long): HikeStats {
        var d = 0.0; var est = 0.0
        for (i in 1 until track.size) {
            val a = track[i - 1]; val b = track[i]
            val l = if (a.s >= 0 && b.s >= 0) abs(b.s - a.s).let { x -> if (x > 400 && !b.estimated && !a.estimated) distM(a.lat, a.lon, b.lat, b.lon) else x } else distM(a.lat, a.lon, b.lat, b.lon)
            d += l; if (b.estimated) est += l
        }
        val (u, w) = climb(DoubleArray(track.size) { track[it].ele })
        val end = if (ended) lastUpdate else t
        return HikeStats(d, u, w, (end - startT) / 1000.0, pauses.within(startT, end) / 1000.0, est)
    }

    companion object {
        /** Ricostruisce lo stato da dati grezzi, eventi e correzioni. */
        fun replay(route: Route?, pace: PaceModel, start: Long, mode: GpsMode, dem: Elevation?, fixes: List<Fix>, events: List<HikeEvent>, edits: List<Edit> = emptyList(), learn: Boolean = false, thenLearn: Boolean = learn): HikeEngine {
            var a = start; var b = Long.MAX_VALUE
            val drops = ArrayList<Edit.Drop>(); val here = ArrayList<Edit.WasHere>(); val pz = ArrayList<Edit.SetPause>()
            for (e in edits) when (e) { is Edit.Trim -> { a = max(a, e.from); b = minOf(b, e.to) }; is Edit.Drop -> drops += e; is Edit.WasHere -> here += e; is Edit.SetPause -> pz += e }
            val en = HikeEngine(route, pace, a, mode, dem, learn)
            val all = ArrayList<Pair<Long, Any>>()
            for (f in fixes) if (f.t in a..b && drops.none { f.t in it.from..it.to }) all += f.t to f
            for (e in here) if (e.t in a..b) all += e.t to e
            for (e in events) {
                // cambi di percorso avvenuti prima del taglio restano validi
                if (e is HikeEvent.End) all += minOf(e.t, b) to HikeEvent.End(minOf(e.t, b)) else if (e.t in a..b || (e is HikeEvent.NewRoute || e is HikeEvent.Turn) && e.t < a) all += e.t to e
            }
            var turns = all.count { (it.second as? HikeEvent.Turn)?.reverse == true }
            for ((_, x) in all.sortedBy { it.first }) when (x) {
                is Fix -> en.fix(x)
                // la correzione è indicata sul percorso finale: prima di un'inversione va riportata nel verso di allora
                is Edit.WasHere -> { val len = en.route?.length ?: 0.0; en.event(HikeEvent.Here(x.t, if (turns % 2 == 1) len - x.s else x.s, en.forward)) }
                is HikeEvent -> { if (x is HikeEvent.Turn && x.reverse) turns--; en.event(x) }
            }
            for (p in pz) {
                val out = ArrayList<Pause>()
                for (q in en.pauses.pauses) { if (q.to <= p.from || q.from >= p.to) out += q else { if (q.from < p.from) out += Pause(q.from, p.from); if (q.to > p.to) out += Pause(p.to, q.to) } }
                if (p.paused) out += Pause(max(p.from, a), p.to)
                en.pauses.pauses.clear(); en.pauses.pauses += out.sortedBy { it.from }
            }
            en.learn = thenLearn; en.learnFrom = null
            return en
        }
    }
}
