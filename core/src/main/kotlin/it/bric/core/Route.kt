package it.bric.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp

@Serializable data class Mark(val from: Double, val to: Double, val osmc: String, val ref: String, val name: String)
@Serializable data class RoutePoi(val type: PoiType, val name: String, val lat: Double, val lon: Double, val s: Double, val off: Double)

/** Percorso precalcolato: in cammino si usa solo questo. */
@Serializable
class Route(
    val name: String,
    val lat: DoubleArray, val lon: DoubleArray, val ele: DoubleArray, val dist: DoubleArray,
    val unmatched: List<Span> = emptyList(),
    val junctions: DoubleArray = DoubleArray(0),
    val marks: List<Mark> = emptyList(),
    val pois: List<RoutePoi> = emptyList(),
    val hasElevation: Boolean = true,
) {
    val size get() = lat.size
    val length get() = dist.last()
    val closed get() = length > 300 && distM(lat[0], lon[0], lat.last(), lon.last()) < 60
    val ascent by lazy { climb(ele).first }
    val descent by lazy { climb(ele).second }

    fun pt(i: Int) = Pt(lat[i], lon[i], ele[i])
    fun points() = List(size) { pt(it) }

    fun indexAt(s: Double): Int {
        var a = 0; var b = size - 1
        while (b - a > 1) { val m = (a + b) / 2; if (dist[m] <= s) a = m else b = m }
        return a
    }

    fun at(s: Double): Pt {
        val x = s.coerceIn(0.0, length)
        val i = indexAt(x)
        val d = dist[i + 1] - dist[i]
        return lerp(pt(i), pt(i + 1), if (d == 0.0) 0.0 else (x - dist[i]) / d)
    }

    /** Punti fra due progressive; ordine inverso se from > to. */
    fun slice(from: Double, to: Double): List<Pt> {
        if (from > to) return slice(to, from).asReversed()
        val out = ArrayList<Pt>()
        out += at(from)
        for (i in indexAt(from) until size) if (dist[i] > from + 0.1 && dist[i] < to - 0.1) out += pt(i)
        out += at(to)
        return out
    }

    fun climbBetween(from: Double, to: Double): Pair<Double, Double> {
        val p = slice(minOf(from, to), maxOf(from, to))
        val c = climb(DoubleArray(p.size) { p[it].ele })
        return if (from <= to) c else c.second to c.first
    }

    /** Pendenza (dz/dx) media attorno al segmento i. */
    fun slope(i: Int): Double {
        val a = indexAt((dist[i] - 30).coerceAtLeast(0.0)); val b = minOf(size - 1, indexAt((dist[i] + 50).coerceAtMost(length)) + 1)
        val d = dist[b] - dist[a]
        return if (d < 1) 0.0 else (ele[b] - ele[a]) / d
    }

    fun nearest(lat0: Double, lon0: Double): Pair<Double, Double> {
        var best = Double.MAX_VALUE; var s = 0.0
        for (i in 0 until size - 1) projectOnSegment(lat0, lon0, lat[i], lon[i], lat[i + 1], lon[i + 1]) { f, d ->
            if (d < best) { best = d; s = lerp(dist[i], dist[i + 1], f) }
        }
        return s to best
    }

    /** Tutti i passaggi del percorso entro [radius] metri dal punto: servono per scegliere quale giro. */
    fun passes(lat0: Double, lon0: Double, radius: Double = 40.0): List<Double> {
        val out = ArrayList<Double>()
        var best = Double.MAX_VALUE; var bs = -1.0
        fun close() { if (bs >= 0) out += bs; best = Double.MAX_VALUE; bs = -1.0 }
        for (i in 0 until size - 1) projectOnSegment(lat0, lon0, lat[i], lon[i], lat[i + 1], lon[i + 1]) { f, d ->
            if (d > radius) { close() } else {
                val s = lerp(dist[i], dist[i + 1], f)
                if (d < best) { best = d; bs = s } else if (d > best + 15 || s - bs > radius * 3) {
                    // allontanamento e possibile ritorno sullo stesso tratto
                    if (s - bs > radius) { close(); best = d; bs = s }
                }
            }
        }
        close()
        val m = ArrayList<Double>()
        for (s in out) if (m.isEmpty() || s - m.last() > 60) m += s
        return m
    }

    fun mark(s: Double) = marks.lastOrNull { s >= it.from && s <= it.to }

    fun reversed(): Route {
        val L = length
        return Route(name, lat.reversedArray(), lon.reversedArray(), ele.reversedArray(), DoubleArray(size) { L - dist[size - 1 - it] },
            unmatched.map { Span(L - it.to, L - it.from) }.asReversed(), DoubleArray(junctions.size) { L - junctions[junctions.size - 1 - it] },
            marks.map { it.copy(from = L - it.to, to = L - it.from) }.asReversed(), pois.map { it.copy(s = L - it.s) }.sortedBy { it.s }, hasElevation)
    }

    private fun shifted(ds: Double) = Triple(unmatched.map { Span(it.from + ds, it.to + ds) }, marks.map { it.copy(from = it.from + ds, to = it.to + ds) }, pois.map { it.copy(s = it.s + ds) })

    fun cut(from: Double, to: Double): Route {
        val p = slice(from, to)
        val d = DoubleArray(p.size)
        for (i in 1 until p.size) d[i] = d[i - 1] + p[i - 1].distTo(p[i])
        fun ok(a: Double, b: Double) = b > from + 1 && a < to - 1
        val L = d.last()
        return Route(name, DoubleArray(p.size) { p[it].lat }, DoubleArray(p.size) { p[it].lon }, DoubleArray(p.size) { p[it].ele }, d,
            unmatched.filter { ok(it.from, it.to) }.map { Span((it.from - from).coerceAtLeast(0.0), (it.to - from).coerceAtMost(L)) },
            junctions.filter { it in from..to }.map { it - from }.toDoubleArray(),
            marks.filter { ok(it.from, it.to) }.map { it.copy(from = (it.from - from).coerceAtLeast(0.0), to = (it.to - from).coerceAtMost(L)) },
            pois.filter { it.s in from..to }.map { it.copy(s = it.s - from) }, hasElevation)
    }

    operator fun plus(o: Route): Route {
        val gap = distM(lat.last(), lon.last(), o.lat[0], o.lon[0])
        val ds = length + gap
        val skip = if (gap < 0.5) 1 else 0
        val (u, m, p) = o.shifted(ds)
        return Route(name, lat + o.lat.drop(skip), lon + o.lon.drop(skip), ele + o.ele.drop(skip), dist + o.dist.drop(skip).map { it + ds },
            unmatched + u, junctions + o.junctions.map { it + ds }, marks + m, pois + p, hasElevation && o.hasElevation)
    }

    /** Per un anello: stesso giro con partenza alla progressiva [s]. */
    fun startingAt(s: Double): Route = if (!closed || s < 30 || s > length - 30) this else cut(s, length) + cut(0.0, s)

    /** Andata e ritorno ripetuti: 8 salite e discese diventano un'unica progressiva. */
    fun repeated(n: Int): Route {
        val one = if (closed) this else this + reversed()
        var r = one
        repeat(n - 1) { r = r + one }
        return r
    }

    fun renamed(n: String) = Route(n, lat, lon, ele, dist, unmatched, junctions, marks, pois, hasElevation)
    fun accepted() = Route(name, lat, lon, ele, dist, emptyList(), junctions, marks, pois, hasElevation)
}

class RouteBuilder(private val graph: TrailGraph?, private val dem: Elevation?, private val pois: PoiIndex) {
    private val matcher = graph?.let { MapMatcher(it) }

    class Built(val route: Route, val matchedShare: Double)

    /** Unisce i segmenti e aggancia tutto alla mappa. Con [params] nullo sceglie da solo i parametri per i GPX. */
    fun build(name: String, segments: List<List<Pt>>, params: MatchParams? = null, snap: Boolean = true): Built {
        val raw = clean(segments.flatten())
        if (raw.size < 2) throw GpxException(GpxException.Kind.TOO_SHORT)
        val m = if (snap && matcher != null) matcher.match(raw, params) else
            MatchResult(raw.map { MatchedPt(it, -1) }, if (snap) listOf(Span(0.0, polylineLength(raw))) else emptyList())
        if (m.pts.size < 2 || m.length < 10) throw GpxException(GpxException.Kind.TOO_SHORT)
        return Built(assemble(name, m, raw), m.matchedShare)
    }

    private val router = graph?.let { StopRouter(it) }

    /**
     * Unisce tappe e tratti di matita nell'ordine dato, passando per i sentieri. Dove un collegamento
     * non esiste mette una linea retta e la segnala come tratto senza sentiero.
     */
    fun compose(name: String, pieces: List<Piece>): Composed {
        if (pieces.isEmpty()) return Composed(null, emptyList(), 1.0)
        val out = ArrayList<MatchedPt>(); val spans = ArrayList<Span>(); val ends = ArrayList<Double>(); var len = 0.0
        fun add(x: MatchedPt) { val l = out.lastOrNull(); if (l != null) { val d = l.p.distTo(x.p); if (d < 0.05) { if (x.node >= 0 && l.node < 0) out[out.size - 1] = MatchedPt(l.p, l.edge, x.node); return }; len += d }; out += x }
        fun straight(p: Pt) { val from = len; add(MatchedPt(p, -1)); if (len > from) { if (spans.isNotEmpty() && spans.last().to == from) spans[spans.size - 1] = Span(spans.last().from, len) else spans += Span(from, len) } }
        fun goTo(p: Pt, radius: Double) {
            val b = router?.snap(p, radius); val last = out.lastOrNull()?.p
            if (last == null) { out += MatchedPt(b?.p ?: p, b?.e ?: -1); return }
            val a = router?.snap(last, 5.0); val way = if (a != null && b != null) router!!.path(a, b) else null
            if (way != null) way.forEach(::add) else straight(b?.p ?: p)
        }
        var i = 0
        while (i < pieces.size) {
            val x = pieces[i]
            if (x is Piece.Stop) { goTo(x.p, StopRouter.SNAP); ends += len; i++; continue }
            // tratti di matita consecutivi si agganciano insieme
            val group = pieces.drop(i).takeWhile { it is Piece.Stroke }.map { it as Piece.Stroke }
            val raw = clean(group.flatMap { it.pts }); i += group.size
            if (raw.size > 1) {
                val par = MatchParams.pencil(group.maxOf { it.tol }.coerceIn(20.0, 150.0))
                val m = matcher?.match(raw, par) ?: MatchResult(raw.map { MatchedPt(it, -1) }, listOf(Span(0.0, polylineLength(raw))))
                if (m.pts.isNotEmpty()) { goTo(m.pts[0].p, 5.0); val from = len; m.pts.forEach(::add); m.unmatched.forEach { spans += Span(from + it.from, from + it.to) } }
            }
            repeat(group.size) { ends += len }
        }
        if (out.size < 2 || len < 10) return Composed(null, ends, 1.0)
        val m = MatchResult(out, spans.filter { it.length >= 70 })
        return Composed(assemble(name, m, out.map { it.p }), ends, m.matchedShare)
    }

    private fun clean(p: List<Pt>): List<Pt> {
        val out = ArrayList<Pt>()
        for (x in p) if (out.isEmpty() || out.last().distTo(x) > 0.5) out += x
        return out
    }

    private fun assemble(name: String, m: MatchResult, raw: List<Pt>): Route {
        val la = ArrayList<Double>(); val lo = ArrayList<Double>(); val ds = ArrayList<Double>()
        val junc = ArrayList<Double>(); val marks = ArrayList<Mark>()
        var s = 0.0
        fun push(p: Pt, at: Double) { la += p.lat; lo += p.lon; ds += at }
        push(m.pts[0].p, 0.0)
        for (i in 1 until m.pts.size) {
            val a = m.pts[i - 1]; val b = m.pts[i]
            val d = a.p.distTo(b.p)
            val k = (d / 20).toInt()
            for (j in 1..k) { val f = j / (k + 1.0); push(lerp(a.p, b.p, f), s + d * f) }
            if (graph != null && b.edge >= 0) {
                val txt = graph.marks(b.edge)
                if (txt.isNotEmpty()) {
                    val opts = txt.split('\n').map { it.split('\t') }
                    // continuità: se possibile resta sullo stesso segnavia
                    val last = marks.lastOrNull()?.takeIf { s - it.to < 40 }
                    val f = opts.firstOrNull { last != null && it[1] == last.ref && it[2] == last.name } ?: opts[0]
                    val sym = f[0].ifEmpty { Osmc.fromText(f.getOrElse(3) { "" }) ?: "" }
                    if (last != null && last.osmc == sym && last.ref == f[1]) marks[marks.size - 1] = last.copy(to = s + d)
                    else marks += Mark(s, s + d, sym, f[1], f[2])
                }
            }
            s += d
            push(b.p, s)
            if (b.node >= 0 && graph != null && graph.degree(b.node) >= 3) junc += s
        }
        val n = la.size
        val dist = ds.toDoubleArray()
        val z = DoubleArray(n) { dem?.at(la[it], lo[it]) ?: Double.NaN }
        val missing = z.count { it.isNaN() }
        if (missing > 0 && raw.count { !it.ele.isNaN() } > raw.size / 2) fillFromGpx(z, dist, raw, s)
        val known = z.any { !it.isNaN() }
        fillGaps(z)
        val ele = smooth(z, dist)
        val r = Route(name, la.toDoubleArray(), lo.toDoubleArray(), ele, dist, m.unmatched, junc.toDoubleArray(), marks.filter { it.to - it.from > 40 }, emptyList(), known)
        return Route(name, r.lat, r.lon, ele, dist, r.unmatched, r.junctions, r.marks, findPois(r), known)
    }

    private fun fillFromGpx(z: DoubleArray, dist: DoubleArray, raw: List<Pt>, total: Double) {
        val rd = DoubleArray(raw.size)
        for (i in 1 until raw.size) rd[i] = rd[i - 1] + raw[i - 1].distTo(raw[i])
        val k = rd.last() / total
        var j = 0
        for (i in z.indices) {
            val x = dist[i] * k
            while (j < raw.size - 2 && rd[j + 1] < x) j++
            if (z[i].isNaN()) z[i] = raw[j].ele
        }
    }

    private fun fillGaps(z: DoubleArray) {
        var last = -1
        for (i in z.indices) if (!z[i].isNaN()) {
            if (last < 0) for (k in 0 until i) z[k] = z[i] else for (k in last + 1 until i) z[k] = lerp(z[last], z[i], (k - last).toDouble() / (i - last))
            last = i
        }
        if (last < 0) z.fill(0.0) else for (k in last + 1 until z.size) z[k] = z[last]
    }

    private fun smooth(z: DoubleArray, dist: DoubleArray, sigma: Double = 25.0): DoubleArray = DoubleArray(z.size) { i ->
        var w = 0.0; var v = 0.0
        var j = i
        while (j >= 0 && dist[i] - dist[j] < 3 * sigma) { val k = exp(-0.5 * ((dist[i] - dist[j]) / sigma).let { it * it }); w += k; v += k * z[j]; j-- }
        j = i + 1
        while (j < z.size && dist[j] - dist[i] < 3 * sigma) { val k = exp(-0.5 * ((dist[j] - dist[i]) / sigma).let { it * it }); w += k; v += k * z[j]; j++ }
        v / w
    }

    private fun findPois(r: Route): List<RoutePoi> {
        val seen = LinkedHashSet<Poi>()
        var next = 0.0
        for (i in 0 until r.size) if (r.dist[i] >= next) { seen += pois.near(r.lat[i], r.lon[i], 220.0); next = r.dist[i] + 80 }
        val out = ArrayList<RoutePoi>()
        for (p in seen) {
            val max = when (p.type) { PoiType.WATER, PoiType.WATER_UNKNOWN -> 80.0; PoiType.VIEW, PoiType.PEAK, PoiType.SADDLE -> 80.0; PoiType.HUT, PoiType.BIVOUAC -> 150.0; PoiType.PLACE -> 200.0 }
            for (s in r.passes(p.lat, p.lon, max)) { val q = r.at(s); out += RoutePoi(p.type, p.name, p.lat, p.lon, s, distM(q.lat, q.lon, p.lat, p.lon)) }
        }
        return out.sortedBy { it.s }
    }

    /**
     * Variante: dal punto [from] del percorso segue [stroke]; se il tratto finisce vicino al percorso
     * rientra nel primo passaggio successivo, altrimenti la variante diventa il nuovo arrivo.
     */
    fun variant(r: Route, from: Double, stroke: List<Pt>, params: MatchParams): Built {
        val start = r.at(from)
        val b = build(r.name, listOf(listOf(start) + stroke), params)
        val end = b.route.at(b.route.length)
        val back = r.passes(end.lat, end.lon, 45.0).firstOrNull { it > from + 30 }
        var v = if (from > 1) r.cut(0.0, from) + b.route else b.route
        if (back != null && r.length - back > 5) v = v + r.cut(back, r.length)
        return Built(v.renamed(r.name), b.matchedShare)
    }
}

/** Differenze mostrate nell'anteprima di una variante. */
class RouteDiff(val distance: Double, val ascent: Double, val descent: Double, val seconds: Double, val slopeOld: Double, val slopeNew: Double)

fun compareRoutes(old: Route, new: Route, s: Double, pace: PaceModel): RouteDiff {
    fun meanSlope(r: Route): Double { val (u, d) = r.climbBetween(s, r.length); return if (r.length - s < 1) 0.0 else (u + d) / (r.length - s) }
    val (u0, d0) = old.climbBetween(s, old.length); val (u1, d1) = new.climbBetween(s, new.length)
    val t0 = TimeProfile(old, pace); val t1 = TimeProfile(new, pace)
    return RouteDiff((new.length - s) - (old.length - s), u1 - u0, d1 - d0,
        (t1.remaining(s) - t0.remaining(s)) * pace.pauseFactor, meanSlope(old), meanSlope(new))
}
