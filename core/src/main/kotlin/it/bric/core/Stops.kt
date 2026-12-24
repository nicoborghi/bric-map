package it.bric.core

import java.util.PriorityQueue
import kotlin.math.abs

/** Pezzo di un percorso costruito a mano: una tappa toccata sulla mappa o un tratto di matita. */
sealed class Piece {
    class Stop(val p: Pt, val name: String = "") : Piece()
    class Stroke(val pts: List<Pt>, val tol: Double) : Piece()
}

/** Cammino migliore fra due punti sul grafo (A*): a parità di strada preferisce sentieri e tratti segnati all'asfalto. */
class StopRouter(private val g: TrailGraph) {
    class Snap(val e: Int, val off: Double, val p: Pt, val d: Double)

    private fun weight(e: Int) = when (g.cls(e)) { 0, 1 -> 1.0; 2 -> 1.25; else -> 2.0 } * (if (g.hasMarks(e)) MIN else 1.0)

    /** Aggancio del dito: vince il più vicino, con un piccolo vantaggio per i sentieri. */
    fun snap(p: Pt, radius: Double = SNAP): Snap? {
        var best: Snap? = null; var bc = Double.MAX_VALUE
        for (e in g.near(p.lat, p.lon, radius)) {
            var s = 0.0; val extra = when (g.cls(e)) { 0, 1 -> 0.0; 2 -> 6.0; else -> 15.0 }
            for (i in g.ptStart(e) until g.ptStart(e + 1) - 1) {
                val a = g.ptLat(i); val b = g.ptLon(i); val c = g.ptLat(i + 1); val d = g.ptLon(i + 1); val l = distM(a, b, c, d)
                projectOnSegment(p.lat, p.lon, a, b, c, d) { f, dd -> if (dd <= radius && dd + extra < bc) { bc = dd + extra; best = Snap(e, s + f * l, Pt(lerp(a, c, f), lerp(b, d, f)), dd) } }
                s += l
            }
        }
        return best
    }

    /** Punti da [a] a [b], esclusa la partenza; null se i due sentieri non sono collegati. */
    fun path(a: Snap, b: Snap): List<MatchedPt>? {
        val wa = weight(a.e); val wb = weight(b.e)
        val direct = if (a.e == b.e) abs(a.off - b.off) * wa else Double.MAX_VALUE
        val cost = HashMap<Int, Double>(); val via = HashMap<Int, Int>(); val done = HashSet<Int>()
        class Q(val f: Double, val n: Int)
        val q = PriorityQueue<Q>(compareBy { it.f })
        fun push(n: Int, c: Double, code: Int) { if (c < (cost[n] ?: Double.MAX_VALUE)) { cost[n] = c; via[n] = code; q += Q(c + MIN * distM(g.nodeLat(n), g.nodeLon(n), b.p.lat, b.p.lon) * .999, n) } }
        push(g.from(a.e), a.off * wa, -1); push(g.to(a.e), (g.len(a.e) - a.off) * wa, -1)
        var best = direct; var end = -1
        while (q.isNotEmpty()) {
            val x = q.poll()!!
            if (x.f >= best || done.size > MAX_NODES) break
            if (!done.add(x.n)) continue
            val c = cost[x.n]!!
            if (x.n == g.from(b.e) && c + b.off * wb < best) { best = c + b.off * wb; end = x.n }
            if (x.n == g.to(b.e) && c + (g.len(b.e) - b.off) * wb < best) { best = c + (g.len(b.e) - b.off) * wb; end = x.n }
            for (i in g.adjStart(x.n) until g.adjStart(x.n + 1)) { val code = g.adj(i); val e = code shr 1; push(if (code and 1 == 0) g.to(e) else g.from(e), c + g.len(e) * weight(e), code) }
        }
        if (best == Double.MAX_VALUE) return null
        if (end < 0) return g.slice(a.e, a.off, b.off).drop(1).map { MatchedPt(it, a.e) }
        val chain = ArrayList<Int>(); var n = end
        while (via[n]!! >= 0) { val code = via[n]!!; chain += code; n = if (code and 1 == 0) g.from(code shr 1) else g.to(code shr 1) }
        val out = ArrayList<MatchedPt>()
        fun add(e: Int, from: Double, to: Double, node: Int) { val s = g.slice(e, from, to); for (i in 1 until s.size) out += MatchedPt(s[i], e, if (i == s.size - 1) node else -1) }
        val toStart = n == g.from(a.e) && (n != g.to(a.e) || a.off <= g.len(a.e) / 2)
        add(a.e, a.off, if (toStart) 0.0 else g.len(a.e), n)
        for (code in chain.asReversed()) { val e = code shr 1; if (code and 1 == 0) add(e, 0.0, g.len(e), g.to(e)) else add(e, g.len(e), 0.0, g.from(e)) }
        val fromStart = end == g.from(b.e) && (end != g.to(b.e) || b.off <= g.len(b.e) / 2)
        add(b.e, if (fromStart) 0.0 else g.len(b.e), b.off, -1)
        return out
    }

    companion object { const val SNAP = 150.0; private const val MIN = 0.85; private const val MAX_NODES = 400_000 }
}

/** Percorso composto; [ends] è la progressiva a cui finisce ogni pezzo, per inserire una tappa nel punto giusto. */
class Composed(val route: Route?, val ends: List<Double>, val matchedShare: Double)
