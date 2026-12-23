package it.creuza.core

import java.util.PriorityQueue
import kotlin.math.abs

/** Tratto del percorso [from, to] in metri senza sentiero corrispondente. */
@kotlinx.serialization.Serializable
data class Span(val from: Double, val to: Double) { val length get() = to - from }

/** Vertice del tracciato agganciato. [node] >= 0 se è un nodo del grafo, [edge] >= 0 se il tratto che arriva qui sta su un arco. */
class MatchedPt(val p: Pt, val edge: Int, val node: Int = -1)

class MatchResult(val pts: List<MatchedPt>, val unmatched: List<Span>) {
    val length = polylineLength(pts.map { it.p })
    val matchedShare get() = if (length == 0.0) 0.0 else 1 - unmatched.sumOf { it.length } / length
}

class MatchParams(
    val step: Double = 30.0, val sigma: Double = 14.0, val radius: Double = 55.0, val beta: Double = 18.0,
    val offCost: Double = 3.2, val switchCost: Double = 5.0, val maxCandidates: Int = 7,
    /** Deviazione ammessa in proporzione alla distanza in linea d'aria, per punti radi. */
    val rel: Double = 0.0,
) {
    companion object {
        val GPX = MatchParams()
        val SPARSE = MatchParams(step = 1e9, sigma = 28.0, radius = 90.0, beta = 90.0, offCost = 5.0, switchCost = 5.0, rel = 0.5)
        /** Matita: [tol] è l'incertezza del dito in metri, che dipende dallo zoom. */
        fun pencil(tol: Double) = MatchParams(step = (tol * 1.5).coerceIn(25.0, 150.0), sigma = tol, radius = (tol * 3).coerceIn(50.0, 350.0),
            beta = tol * 1.2, offCost = 7.0, switchCost = 7.0, maxCandidates = 9, rel = 0.2)
    }
}

/** Aggancio della sequenza completa al grafo con un HMM (Viterbi), comprendendo lo stato "fuori mappa". */
class MapMatcher(private val g: TrailGraph) {
    private class Cand(val e: Int, val off: Double, val lat: Double, val lon: Double, val d: Double)

    /** Classe della via: a parità di distanza si preferiscono i sentieri alle strade. */
    private fun classCost(e: Int) = when (g.cls(e)) { 0 -> 0.0; 1 -> 0.05; 2 -> 0.25; else -> 0.5 }

    private fun candidates(p: Pt, m: MatchParams): List<Cand> {
        val out = ArrayList<Cand>()
        for (e in g.near(p.lat, p.lon, m.radius)) {
            var best = Double.MAX_VALUE; var bo = 0.0; var la = 0.0; var lo = 0.0; var s = 0.0
            for (i in g.ptStart(e) until g.ptStart(e + 1) - 1) {
                val a = g.ptLat(i); val b = g.ptLon(i); val c = g.ptLat(i + 1); val d = g.ptLon(i + 1)
                val l = distM(a, b, c, d)
                projectOnSegment(p.lat, p.lon, a, b, c, d) { f, dd ->
                    if (dd < best) { best = dd; bo = s + f * l; la = lerp(a, c, f); lo = lerp(b, d, f) }
                }
                s += l
            }
            if (best <= m.radius) out += Cand(e, bo, la, lo, best)
        }
        out.sortBy { it.d }
        return if (out.size > m.maxCandidates) out.subList(0, m.maxCandidates) else out
    }

    /** Dijkstra limitato a partire da un punto su un arco. */
    private inner class Reach(val c: Cand, max: Double) {
        val dist = HashMap<Int, Double>(); val via = HashMap<Int, Int>()
        init {
            val q = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
            fun push(n: Int, d: Double, code: Int) { if (d <= max && d < (dist[n] ?: Double.MAX_VALUE)) { dist[n] = d; via[n] = code; q += d to n } }
            push(g.from(c.e), c.off, -1); push(g.to(c.e), g.len(c.e) - c.off, -1)
            while (q.isNotEmpty()) {
                val (d, n) = q.poll()
                if (d > dist[n]!!) continue
                for (i in g.adjStart(n) until g.adjStart(n + 1)) {
                    val code = g.adj(i); val e = code shr 1
                    push(if (code and 1 == 0) g.to(e) else g.from(e), d + g.len(e), code)
                }
            }
        }

        fun to(t: Cand): Double {
            var b = Double.MAX_VALUE
            if (t.e == c.e) b = abs(t.off - c.off)
            dist[g.from(t.e)]?.let { b = minOf(b, it + t.off) }
            dist[g.to(t.e)]?.let { b = minOf(b, it + g.len(t.e) - t.off) }
            return b
        }

        fun path(t: Cand): List<MatchedPt> {
            val out = ArrayList<MatchedPt>()
            val dA = dist[g.from(t.e)]?.plus(t.off) ?: Double.MAX_VALUE
            val dB = dist[g.to(t.e)]?.plus(g.len(t.e) - t.off) ?: Double.MAX_VALUE
            if (t.e == c.e && abs(t.off - c.off) <= minOf(dA, dB) + 1e-6)
                return g.slice(c.e, c.off, t.off).drop(1).map { MatchedPt(it, c.e) }
            val end = if (dA <= dB) g.from(t.e) else g.to(t.e)
            val chain = ArrayList<Int>()
            var n = end
            while (via[n]!! >= 0) { val code = via[n]!!; chain += code; n = if (code and 1 == 0) g.from(code shr 1) else g.to(code shr 1) }
            fun add(e: Int, a: Double, b: Double, node: Int) {
                val s = g.slice(e, a, b)
                for (i in 1 until s.size) out += MatchedPt(s[i], e, if (i == s.size - 1) node else -1)
            }
            // se il candidato coincide col nodo la fetta è vuota, il nodo va comunque segnato
            add(c.e, c.off, if (n == g.from(c.e) && (n != g.to(c.e) || c.off <= g.len(c.e) / 2)) 0.0 else g.len(c.e), n)
            for (code in chain.asReversed()) {
                val e = code shr 1
                if (code and 1 == 0) add(e, 0.0, g.len(e), g.to(e)) else add(e, g.len(e), 0.0, g.from(e))
            }
            if (dA <= dB) add(t.e, 0.0, t.off, -1) else add(t.e, g.len(t.e), t.off, -1)
            return out
        }
    }

    fun match(track: List<Pt>, params: MatchParams? = null): MatchResult {
        require(track.size >= 2)
        val mean = polylineLength(track) / (track.size - 1)
        val m = params ?: if (mean > 150) MatchParams.SPARSE else MatchParams.GPX
        val obs = if (m.step > 1e8) track else resample(track, m.step)
        val n = obs.size
        val cands = obs.map { candidates(it, m) }
        // stato k = candidato, ultimo stato = fuori mappa
        var cost = DoubleArray(cands[0].size + 1) { k -> if (k < cands[0].size) emission(cands[0][k], m) else m.offCost }
        val back = ArrayList<IntArray>()
        for (i in 1 until n) {
            val prev = cands[i - 1]; val cur = cands[i]
            val straight = obs[i - 1].distTo(obs[i])
            val nc = DoubleArray(cur.size + 1) { Double.MAX_VALUE }
            val bk = IntArray(cur.size + 1) { prev.size }
            for (a in 0..prev.size) {
                val base = cost[a]
                if (base == Double.MAX_VALUE) continue
                if (a < prev.size) {
                    val reach = Reach(prev[a], straight * 3 + 2 * m.radius + 60)
                    for (b in cur.indices) {
                        val d = reach.to(cur[b])
                        if (d == Double.MAX_VALUE) continue
                        val c = base + abs(d - straight) / (m.beta + m.rel * straight) + emission(cur[b], m)
                        if (c < nc[b]) { nc[b] = c; bk[b] = a }
                    }
                    val c = base + m.switchCost + m.offCost
                    if (c < nc[cur.size]) { nc[cur.size] = c; bk[cur.size] = a }
                } else {
                    for (b in cur.indices) {
                        val c = base + m.switchCost + emission(cur[b], m) + cur[b].d / m.sigma
                        if (c < nc[b]) { nc[b] = c; bk[b] = a }
                    }
                    val c = base + m.offCost
                    if (c < nc[cur.size]) { nc[cur.size] = c; bk[cur.size] = a }
                }
            }
            cost = nc; back += bk
        }
        val st = IntArray(n)
        st[n - 1] = cost.indices.minBy { cost[it] }
        for (i in n - 1 downTo 1) st[i - 1] = back[i - 1][st[i]]
        return build(obs, track, cands, st, m)
    }

    private fun emission(c: Cand, m: MatchParams) = 0.5 * (c.d / m.sigma) * (c.d / m.sigma) + classCost(c.e)

    private fun build(obs: List<Pt>, track: List<Pt>, cands: List<List<Cand>>, st: IntArray, m: MatchParams): MatchResult {
        fun cand(i: Int) = cands[i].getOrNull(st[i])
        // Il rumore crea piccoli avanti-indietro lungo lo stesso sentiero: si scartano le osservazioni che li causano
        val keep = ArrayList<Int>()
        for (i in obs.indices) {
            val c = cand(i)
            if (keep.size >= 2 && c != null) {
                val b = cand(keep.last()); val a = cand(keep[keep.size - 2])
                if (a != null && b != null && keep.last() == i - 1) {
                    val max = 6 * m.step.coerceAtMost(500.0) + 4 * m.radius
                    val ra = Reach(a, max)
                    val ab = ra.to(b); val ac = ra.to(c); val bc = Reach(b, max).to(c)
                    if (ab < 1e8 && ac < 1e8 && bc < 1e8 && ab + bc - ac in 1.0..(m.step.coerceAtMost(60.0) * 1.4)) keep.removeAt(keep.size - 1)
                }
            }
            keep += i
        }
        val out = ArrayList<MatchedPt>()
        val spans = ArrayList<Span>()
        var len = 0.0; var offFrom = -1.0
        fun add(x: MatchedPt) {
            val l = out.lastOrNull()
            if (l != null) {
                val d = l.p.distTo(x.p)
                if (d < 0.05) { if (x.node >= 0 && l.node < 0) out[out.size - 1] = MatchedPt(l.p, l.edge, x.node); return }
                len += d
            }
            out += x
        }
        for (j in keep.indices) {
            val i = keep[j]; val c = cand(i)
            if (c == null) {
                if (offFrom < 0) offFrom = len
                add(MatchedPt(obs[i], -1))
            } else {
                val prev = if (j > 0) cand(keep[j - 1]) else null
                if (prev != null) {
                    val straight = obs[keep[j - 1]].distTo(obs[i])
                    val r = Reach(prev, straight * 4 + 6 * m.radius + 200)
                    if (r.to(c) < 1e8) r.path(c).forEach { add(it) } else add(MatchedPt(Pt(c.lat, c.lon), -1))
                } else add(MatchedPt(Pt(c.lat, c.lon), if (j == 0) c.e else -1))
                if (offFrom >= 0) { spans += Span(offFrom, len); offFrom = -1.0 }
            }
        }
        if (offFrom >= 0) spans += Span(offFrom, len)
        val merged = ArrayList<Span>()
        for (s in spans) if (merged.isNotEmpty() && s.from - merged.last().to < 30) merged[merged.size - 1] = Span(merged.last().from, s.to) else merged += s
        return MatchResult(out, merged.filter { it.length >= 70 })
    }
}
