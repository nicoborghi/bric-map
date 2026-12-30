package it.bric.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Traccia dell'uscita, ricavata solo dalle posizioni misurate. Il percorso serve a disegnare bene le curve fra una
 * misura e l'altra, mai a decidere quanta strada si è fatta: né il suo verso né l'avanzamento creduto contano qui.
 *
 * Tre passi: via i punti impossibili e il rumore ([smooth]), aggancio al percorso dove lo si segue davvero ([match]),
 * scrittura dei punti ([emit]).
 */
class Recorder(private val dem: Elevation?) {
    private class Obs(val t: Long, val lat: Double, val lon: Double, val ele: Double, val acc: Double, val believed: Double, val forced: Double = NONE)
    private class Anchor(val t: Long, var s: Double, val edit: Boolean)
    private class Leg(val from: Long, var route: Route?) { val anchors = ArrayList<Anchor>(); val near = HashMap<Pair<Long, Long>, List<Double>>() }

    private val fixes = ArrayList<Fix>()
    /** Avanzamento creduto dal motore a ogni misura: aiuta solo a scegliere il giro dopo un lungo buco. */
    private val believed = ArrayList<Double>()
    private val legs = ArrayList<Leg>()

    fun add(f: Fix, s: Double?) { fixes += f; believed += s ?: NONE }
    fun route(t: Long, r: Route?) { legs += Leg(t, r) }
    fun reversed(r: Route) {
        val l = legs.last(); val len = r.length; l.route = r; l.near.clear()
        l.anchors.forEach { it.s = len - it.s }
        for (i in fixes.indices) if (fixes[i].t >= l.from && believed[i] != NONE) believed[i] = len - believed[i]
    }
    /** Punto indicato a mano. Una correzione a posteriori ([edit]) prevale sul GPS, "sono qui" solo dove il GPS manca o non sa scegliere. */
    fun here(t: Long, s: Double, edit: Boolean) { legs.last().anchors += Anchor(t, s, edit) }

    fun build(still: List<Pause>): List<TrackPt> {
        val pts = smooth(still); val out = ArrayList<TrackPt>()
        for ((i, l) in legs.withIndex()) {
            val end = legs.getOrNull(i + 1)?.from ?: Long.MAX_VALUE
            val p = pts.filter { it.t >= l.from && it.t < end || i == 0 && it.t < l.from }
            val r = l.route
            if (r == null) emit(p, null, DoubleArray(p.size) { NONE }, still, out, true)
            else { val q = anchored(p, l, r); emit(q, r, match(q, l, r, still), still, out, i == legs.size - 1) }
        }
        return heights(out)
    }

    // ── Rumore e punti impossibili ────────────────────────────

    /** Una misura ogni 10 s, la più precisa; quelle scadenti solo se intorno non c'è di meglio; una sosta è un punto solo. */
    private fun thin(still: List<Pause>): List<Obs> {
        val good = fixes.indices.filter { fixes[it].acc <= 50 }; val out = ArrayList<Obs>(); var g = 0
        for (i in fixes.indices) {
            val f = fixes[i]
            if (f.acc > 50) {
                while (g < good.size && fixes[good[g]].t < f.t) g++
                if (listOfNotNull(good.getOrNull(g), good.getOrNull(g - 1)).any { abs(fixes[it].t - f.t) < 240_000 }) continue
            }
            val o = Obs(f.t, f.lat, f.lon, f.ele, f.acc, believed[i]); val l = out.lastOrNull()
            if (l != null && f.t / 10_000 == l.t / 10_000) { if (f.acc < l.acc) out[out.size - 1] = o } else out += o
        }
        for (p in still) {
            val a = out.indexOfFirst { it.t >= p.from }; val b = out.indexOfLast { it.t <= p.to }
            if (a < 0 || b <= a) continue
            val q = out.subList(a, b + 1); val la = q.map { it.lat }.sorted()[q.size / 2]; val lo = q.map { it.lon }.sorted()[q.size / 2]; val z = q.map { it.ele }.sorted()[q.size / 2]
            val two = listOf(q.first(), q.last()).map { Obs(it.t, la, lo, z, 8.0, it.believed) }
            q.clear(); out.addAll(a, two)
        }
        return out
    }

    /**
     * Filtro di Kalman avanti e indietro con la velocità di chi cammina (0,9 m/s tipici, che si dimentica in un minuto).
     * Ogni punto si confronta con ciò che gli altri prevedono per lui: se è incompatibile si toglie e si ricalcola.
     */
    private fun smooth(still: List<Pause>): List<Obs> {
        val o = thin(still); val n = o.size
        if (n < 3) return o
        val k = M_PER_DEG * cos(Math.toRadians(o[0].lat)); val la0 = o[0].lat; val lo0 = o[0].lon
        val zx = DoubleArray(n) { (o[it].lon - lo0) * k }; val zy = DoubleArray(n) { (o[it].lat - la0) * M_PER_DEG }
        // errori ravvicinati si somigliano: valgono meno
        val rr = DoubleArray(n) { val dt = if (it == 0) 60.0 else (o[it].t - o[it - 1].t) / 1000.0; val a = max(6.0, o[it].acc); a * a * (45 / max(dt, 1.0)).coerceIn(1.0, 4.0) }
        val use = BooleanArray(n) { true }
        val sx = DoubleArray(n); val sy = DoubleArray(n); val sp = DoubleArray(n)
        val x = Array(n) { DoubleArray(4) }; val p = Array(n) { DoubleArray(3) }; val xp = Array(n) { DoubleArray(4) }; val pp = Array(n) { DoubleArray(3) }
        fun run() {
            for (i in 0 until n) {
                if (i == 0) { xp[0] = doubleArrayOf(zx[0], zy[0], 0.0, 0.0); pp[0] = doubleArrayOf(1e6, 0.0, V2) } else {
                    val dt = max(0.001, (o[i].t - o[i - 1].t) / 1000.0); val e = exp(-dt / TAU); val a = TAU * (1 - e); val b = x[i - 1]; val c = p[i - 1]
                    xp[i] = doubleArrayOf(b[0] + a * b[2], b[1] + a * b[3], e * b[2], e * b[3])
                    pp[i] = doubleArrayOf(c[0] + 2 * a * c[1] + a * a * c[2] + V2 * TAU * TAU * max(0.0, 2 * dt / TAU - 3 + 4 * e - e * e) + 0.01, e * c[1] + a * e * c[2] + V2 * TAU * (1 - e) * (1 - e), e * e * c[2] + V2 * (1 - e * e))
                }
                val a = xp[i]; val c = pp[i]
                if (use[i]) { val s = c[0] + rr[i]; val g = c[0] / s; val h = c[1] / s; val dx = zx[i] - a[0]; val dy = zy[i] - a[1]
                    x[i] = doubleArrayOf(a[0] + g * dx, a[1] + g * dy, a[2] + h * dx, a[3] + h * dy); p[i] = doubleArrayOf(c[0] * (1 - g), c[1] * (1 - g), c[2] - h * c[1]) } else { x[i] = a; p[i] = c }
            }
            var xs = x[n - 1]; var ps = p[n - 1]; sx[n - 1] = xs[0]; sy[n - 1] = xs[1]; sp[n - 1] = ps[0]
            for (i in n - 2 downTo 0) {
                val dt = max(0.001, (o[i + 1].t - o[i].t) / 1000.0); val e = exp(-dt / TAU); val a = TAU * (1 - e); val c = p[i]; val q = pp[i + 1]; val det = q[0] * q[2] - q[1] * q[1]
                // G = P Fᵀ P'⁻¹
                val m00 = c[0] + a * c[1]; val m01 = e * c[1]; val m10 = c[1] + a * c[2]; val m11 = e * c[2]
                val g00 = (m00 * q[2] - m01 * q[1]) / det; val g01 = (m01 * q[0] - m00 * q[1]) / det; val g10 = (m10 * q[2] - m11 * q[1]) / det; val g11 = (m11 * q[0] - m10 * q[1]) / det
                val d = DoubleArray(4) { xs[it] - xp[i + 1][it] }; val b = x[i]
                xs = doubleArrayOf(b[0] + g00 * d[0] + g01 * d[2], b[1] + g00 * d[1] + g01 * d[3], b[2] + g10 * d[0] + g11 * d[2], b[3] + g10 * d[1] + g11 * d[3])
                val u = ps[0] - q[0]; val v = ps[1] - q[1]; val w = ps[2] - q[2]
                ps = doubleArrayOf(c[0] + g00 * (g00 * u + g01 * v) + g01 * (g00 * v + g01 * w), c[1] + g10 * (g00 * u + g01 * v) + g11 * (g00 * v + g01 * w), c[2] + g10 * (g10 * u + g11 * v) + g11 * (g10 * v + g11 * w))
                sx[i] = xs[0]; sy[i] = xs[1]; sp[i] = ps[0]
            }
        }
        run()
        for (round in 0 until 12) {
            // scarto dalla previsione fatta senza il punto stesso, in unità della sua incertezza
            val bad = (0 until n).filter { use[it] }.map { i -> val f = max(rr[i] - sp[i], rr[i] * 1e-3); i to ((zx[i] - sx[i]).let { it * it } + (zy[i] - sy[i]).let { it * it }) / f }.filter { it.second > 14 }.sortedByDescending { it.second }
            if (bad.isEmpty() || use.count { it } < n * 2 / 3) break
            val now = HashSet<Int>()
            for ((i, _) in bad) if ((i - 2..i + 2).none { it in now }) { now += i; use[i] = false }
            run()
        }
        return (0 until n).filter { use[it] }.map { Obs(o[it].t, la0 + sy[it] / M_PER_DEG, lo0 + sx[it] / k, o[it].ele, o[it].acc, o[it].believed) }
    }

    // ── Aggancio al percorso ──────────────────────────────────

    private fun anchored(p: List<Obs>, l: Leg, r: Route): List<Obs> {
        val out = ArrayList(p)
        for (a in l.anchors.sortedBy { it.t }) {
            val q = r.at(a.s); val i = out.indices.minByOrNull { abs(out[it].t - a.t) }; val o = i?.let { out[it] }
            if (a.edit) out.removeAll { abs(it.t - a.t) < 60_000 }
            else if (o != null && abs(o.t - a.t) < 120_000) {
                if (distM(o.lat, o.lon, q.lat, q.lon) < 80 + o.acc) out[i] = Obs(o.t, o.lat, o.lon, o.ele, o.acc, o.believed, a.s)
                continue
            }
            out.add(out.indexOfFirst { it.t > a.t }.let { if (it < 0) out.size else it }, Obs(a.t, q.lat, q.lon, q.ele, 25.0, a.s, a.s))
        }
        return out
    }

    private fun along(r: Route, a: Double, b: Double) = abs(b - a).let { if (r.closed) min(it, r.length - it) else it }

    /** Per ogni punto la progressiva sul percorso, o [NONE] se si è altrove. Viterbi: conta che la strada lungo il percorso somigli a quella misurata. */
    private fun match(p: List<Obs>, l: Leg, r: Route, still: List<Pause>): DoubleArray {
        val n = p.size
        if (n == 0) return DoubleArray(0)
        val cand = p.map { o -> val c = l.near.getOrPut(Math.round(o.lat * 1e6) to Math.round(o.lon * 1e6)) { r.passes(o.lat, o.lon, 60.0) }
            (if (o.forced == NONE) c else (c + o.forced).filter { along(r, it, o.forced) < 80 }).toDoubleArray() + NONE }
        fun cost(o: Obs, s: Double): Double {
            if (s == NONE) return if (o.forced == NONE) 4.0 else 40.0
            val q = r.at(s); val d = distM(o.lat, o.lon, q.lat, q.lon); val g = o.acc.coerceIn(12.0, 25.0)
            return 0.5 * d * d / (g * g)
        }
        var c = DoubleArray(cand[0].size) { cost(p[0], cand[0][it]) }; val back = ArrayList<IntArray>()
        for (i in 1 until n) {
            val a = p[i - 1]; val b = p[i]; val d = distM(a.lat, a.lon, b.lat, b.lon); val dt = (b.t - a.t) / 1000.0; val room = dt * 2.2 + 80
            val hole = missing(a, b, still); val exp = if (hole && a.believed != NONE && b.believed != NONE) b.believed - a.believed else Double.NaN
            val nb = IntArray(cand[i].size); val nc = DoubleArray(cand[i].size)
            for (j in cand[i].indices) {
                val s = cand[i][j]; var best = Double.MAX_VALUE
                for (h in cand[i - 1].indices) {
                    val o = cand[i - 1][h]
                    val t = if (o == NONE && s == NONE) 0.0 else if (o == NONE || s == NONE) 3.0 else {
                        val len = along(r, o, s)
                        if (len > room) 25.0 + len / 1000 else if (!exp.isNaN() && abs(exp) <= room) min(6.0, abs(s - o - exp) / 150) else max(0.0, abs(len - d) - 10) / (25 + 0.4 * d) }
                    if (c[h] + t < best) { best = c[h] + t; nb[j] = h }
                }
                nc[j] = best + cost(b, s)
            }
            c = nc; back += nb
        }
        val out = DoubleArray(n); var j = c.indices.minBy { c[it] }
        for (i in n - 1 downTo 0) { out[i] = cand[i][j]; if (i > 0) j = back[i - 1][j] }
        return out
    }

    /** Buco vero: a lungo senza misure e senza essere fermi. */
    private fun missing(a: Obs, b: Obs, still: List<Pause>) = b.t - a.t - still.sumOf { max(0L, min(b.t, it.to) - max(a.t, it.from)) } > 6 * 60_000

    // ── Scrittura ─────────────────────────────────────────────

    /** [keep]: le progressive valgono solo per il percorso attuale, non per quelli di prima. */
    private fun emit(p: List<Obs>, r: Route?, on: DoubleArray, still: List<Pause>, out: ArrayList<TrackPt>, keep: Boolean) {
        var last: Obs? = null; var ls = NONE; var dir = 0
        fun put(t: Long, q: Pt, s: Double, est: Boolean) { out += TrackPt(t, q.lat, q.lon, q.ele, if (keep) s else NONE, est) }
        for ((i, o) in p.withIndex()) {
            val s = on[i]; val a = last; val must = i == p.size - 1 || o.forced != NONE
            val here = if (s != NONE) r!!.at(s) else Pt(o.lat, o.lon, dem?.at(o.lat, o.lon)?.takeIf { !it.isNaN() } ?: if (r?.hasElevation == true) Double.NaN else o.ele)
            val hand = o.forced != NONE && o.believed == o.forced
            if (a == null) { put(o.t, here, s, hand); last = o; ls = s; continue }
            val est = hand || missing(a, o, still)
            if (s != NONE && ls != NONE && r != null) {
                val len = along(r, ls, s); val wrap = abs(s - ls) > len + 1; val sg = (if (s > ls) 1 else -1) * (if (wrap) -1 else 1)
                // da quasi fermi il rumore va avanti e indietro: un'inversione conta solo se è netta
                if (!must && len < (if (sg == dir || dir == 0) 8.0 else 30.0)) continue
                if (len <= (o.t - a.t) / 1000.0 * 2.2 + 80) {
                    val parts = if (!wrap) listOf(ls to s) else if (sg > 0) listOf(ls to r.length, 0.0 to s) else listOf(ls to 0.0, r.length to s)
                    var run = 0.0
                    for ((x, y) in parts) {
                        val k = max(1, (abs(y - x) / 15).toInt())
                        for (q in 1..k) { val u = lerp(x, y, q.toDouble() / k); val w = run + abs(u - x); if (w < len - 0.5) put(a.t + ((o.t - a.t) * w / len).toLong(), r.at(u), u, est) }
                        run += abs(y - x)
                    }
                }
                if (len > 5) dir = sg
            } else { if (!must && distM(out.last().lat, out.last().lon, here.lat, here.lon) < max(12.0, o.acc * 0.8)) continue; dir = 0 }
            put(o.t, here, s, est); last = o; ls = s
        }
    }

    /** Fuori dal percorso e dalle mappe la quota del GPS ha un altro zero: si raccorda fra i punti noti. */
    private fun heights(t: ArrayList<TrackPt>): List<TrackPt> {
        val k = t.indices.filter { !t[it].ele.isNaN() }
        if (k.isEmpty() || k.size == t.size) return t
        var j = 0
        return t.mapIndexed { i, p -> while (j < k.size && k[j] < i) j++
            if (!p.ele.isNaN()) p else { val a = k.getOrNull(j - 1); val b = k.getOrNull(j); val z = if (a == null) t[b!!].ele else if (b == null) t[a].ele else lerp(t[a].ele, t[b].ele, (i - a).toDouble() / (b - a)); TrackPt(p.t, p.lat, p.lon, z, p.s, p.estimated) } }
    }

    companion object { const val NONE = -1.0; private const val TAU = 60.0; private const val V2 = 0.81 }
}
