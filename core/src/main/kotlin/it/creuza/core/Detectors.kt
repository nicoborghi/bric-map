package it.creuza.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
data class Fix(val t: Long, val lat: Double, val lon: Double, val ele: Double = Double.NaN, val acc: Double = 10.0)

/** Fuori percorso solo se la deviazione persiste e supera soglia + precisione del GPS. */
class OffRouteDetector(private val threshold: Double = 45.0, private val holdMs: Long = 75_000, private val minFixes: Int = 4) {
    private var since = 0L; private var count = 0; private var inside = 0
    var off = false; private set
    val suspect get() = since > 0 && !off

    /** Vero solo nel momento in cui scatta l'avviso. */
    fun update(t: Long, distance: Double, acc: Double, unmatched: Boolean): Boolean {
        if (acc > 80) return false
        val limit = threshold * (if (unmatched) 1.6 else 1.0) + acc
        if (distance > limit) {
            inside = 0
            if (since == 0L) { since = t; count = 0 }
            count++
            if (!off && t - since >= holdMs && count >= minFixes) { off = true; return true }
        } else if (since > 0 && (distance < limit * 0.75 || !off)) {
            inside++
            if (inside >= (if (off) 2 else 1)) { off = false; since = 0; count = 0 }
        }
        return false
    }

    fun reset() { off = false; since = 0; count = 0; inside = 0 }
}

@Serializable data class Pause(val from: Long, val to: Long) { val ms get() = to - from }

/**
 * Pause come blocchi prolungati senza movimento: tutte le posizioni recenti restano in un raggio piccolo.
 * Due posizioni consecutive fuori raggio chiudono la pausa, una sola è trattata come errore.
 */
class PauseDetector(private val radius: Double = 32.0, private val minMs: Long = 5 * 60_000L) {
    private val win = ArrayDeque<Fix>()
    private val steps = ArrayDeque<Pair<Long, Int>>()
    private var cur: Pause? = null; private var cLat = 0.0; private var cLon = 0.0; private var out: Fix? = null
    val pauses = ArrayList<Pause>()
    val paused get() = cur != null
    val current get() = cur

    fun steps(t: Long, count: Int) { steps += t to count; while (steps.size > 2000) steps.removeFirst() }

    /** Passi fra due istanti, null se non misurati. */
    fun stepsBetween(a: Long, b: Long): Int? {
        val x = steps.lastOrNull { it.first <= a + 30_000 } ?: return null
        val y = steps.lastOrNull { it.first <= b + 30_000 } ?: return null
        return if (y.first <= x.first || y.first < b - 120_000 || y.second < x.second) null else y.second - x.second
    }

    fun fix(f: Fix) {
        if (f.acc > 60) return
        val r = radius + min(f.acc, 30.0) * 0.7
        cur?.let { c ->
            if (distM(f.lat, f.lon, cLat, cLon) <= r + 10) { cur = Pause(c.from, f.t); out = null; return }
            val o = out
            if (o == null) { out = f; return }
            close(); win.clear(); win += o; win += f; return
        }
        while (win.isNotEmpty() && distM(win.first().lat, win.first().lon, f.lat, f.lon) > r) win.removeFirst()
        win += f
        val a = win.first()
        val dur = f.t - a.t
        // con il GPS spento a lungo due posizioni vicine non bastano: serve il contapassi
        val gap = win.zipWithNext().maxOfOrNull { (x, y) -> y.t - x.t } ?: 0
        val st = stepsBetween(a.t, f.t)
        val still = st == null && gap < 12 * 60_000 || st != null && st < dur / 60_000 * 12
        if (dur >= minMs && still) {
            cLat = win.map { it.lat }.sorted()[win.size / 2]; cLon = win.map { it.lon }.sorted()[win.size / 2]
            cur = Pause(a.t, f.t); out = null; win.clear()
        }
    }

    private fun close() { cur?.let { c -> val l = pauses.lastOrNull(); if (l != null && c.from - l.to < 90_000) pauses[pauses.size - 1] = Pause(l.from, c.to) else pauses += c }; cur = null; out = null }
    fun finish() = close()

    /** Millisecondi di pausa in [a, b], inclusa quella in corso. */
    fun within(a: Long, b: Long): Long = (pauses + listOfNotNull(cur)).sumOf { max(0L, min(b, it.to) - max(a, it.from)) }
}

@Serializable
enum class GpsMode(val label: String, val min: Int, val base: Int, val max: Int) {
    PRECISE("Precisa", 5, 15, 30), BALANCED("Equilibrata", 15, 45, 120), SAVER("Risparmio", 30, 120, 300);
}

/** Decide fra quanti secondi serve la prossima posizione. */
object GpsPolicy {
    /** Sotto questa soglia il GPS resta comunque acceso: spegnerlo costerebbe più del riaggancio. */
    const val CONTINUOUS_BELOW = 15

    fun next(mode: GpsMode, route: Route?, time: TimeProfile?, est: Estimate?, ambiguous: Boolean, suspect: Boolean, off: Boolean, paused: Boolean, screenOn: Boolean): Int {
        if (suspect) return 10
        if (screenOn) return min(mode.base, 10)
        if (paused) return max(mode.max, 180)
        if (off) return max(mode.min, 20)
        if (route == null || time == null || est == null) return mode.base
        if (ambiguous) return mode.min
        val s = est.s; val fwd = est.forward
        // tempo previsto al prossimo punto critico: bivio, svolta decisa, tratto fuori mappa, arrivo
        var target = if (fwd) route.length else 0.0
        val j = route.junctions
        if (fwd) j.firstOrNull { it > s + 15 }?.let { target = min(target, it) } else j.lastOrNull { it < s - 15 }?.let { target = max(target, it) }
        val sec = if (fwd) time.tau(target) - time.tau(s) else time.tauRev(s) - time.tauRev(target)
        val span = route.unmatched.any { s in it.from - 50..it.to + 50 }
        // si arriva poco dopo il bivio: è lì che si vede se la direzione è giusta
        val want = (sec + 25).toInt()
        return want.coerceIn(mode.min, if (span) mode.base else mode.max).let { if (it < mode.base) max(it, mode.base * 3 / 4) else it }
    }
}
