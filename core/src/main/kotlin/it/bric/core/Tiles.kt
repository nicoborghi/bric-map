package it.bric.core

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.GZIPOutputStream
import kotlin.math.*

/** Disegno di un'area in tile vettoriali: stessi strati di tools/map_schema.yml, così lo stile dell'app non cambia. */
class TileMaker(private val box: Box) {
    private enum class G(val code: Int) { POINT(1), LINE(2), POLY(3) }
    private class Attr(val k: String, val v: Any, val min: Int = 0)
    /** [parts]: coordinate Mercatore x, y alternate. Nei poligoni gli anelli interni seguono il loro esterno. */
    private class F(val layer: String, val min: Int, val type: G, val parts: List<DoubleArray>, val attrs: List<Attr>)
    private val fs = ArrayList<F>()

    private fun line(g: List<OsmLL?>): List<DoubleArray> { val out = ArrayList<DoubleArray>(); var cur = ArrayList<OsmLL>(); fun end() { if (cur.size > 1) out += arr(cur); cur = ArrayList() }; for (p in g) if (p == null) end() else cur += p; end(); return out }
    private fun arr(l: List<OsmLL>) = DoubleArray(l.size * 2) { if (it % 2 == 0) mercX(l[it / 2].lon) else mercY(l[it / 2].lat) }
    private fun named(t: Map<String, String>, min: Int) = t["name"]?.let { listOf(Attr("name", it, min)) }.orEmpty()

    fun ways(l: List<Osm.Marked>) { for (m in l) { val t = m.el.tags; val h = t["highway"] ?: continue; val g = line(m.el.geometry!!); if (g.isEmpty()) continue
        fun add(kind: String, min: Int, a: List<Attr>) { fs += F("road", min, G.LINE, g, a + Attr("kind", kind)) }
        when (h) { "motorway", "trunk", "primary" -> add("major", 7, named(t, 13)); "secondary", "tertiary" -> add("medium", 10, named(t, 13)); "track" -> add("track", 12, emptyList())
            "unclassified", "residential", "service", "living_street", "pedestrian", "cycleway", "motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link", "road" -> add("minor", 12, named(t, 14))
            "path", "footway", "bridleway", "steps", "via_ferrata" -> add("path", 12, named(t, 14) + t["sac_scale"]?.let { listOf(Attr("sac", it)) }.orEmpty()) }
        if (m.marks.isNotEmpty()) m.marks[0].split('\t').let { fs += F("trail", 10, G.LINE, g, listOf(Attr("sym", it[0]), Attr("ref", it[1]))) } } }

    fun points(l: List<Osm.Place>) { for (x in l) { val p = x.poi; val g = listOf(doubleArrayOf(mercX(p.lon), mercY(p.lat))); val n = if (p.name.isEmpty()) emptyList() else listOf(Attr("name", p.name))
        when { p.type == PoiType.PLACE -> fs += F("poi", when (x.place) { "city", "town" -> 7; "village" -> 11; else -> 13 }, G.POINT, g, n + Attr("kind", x.place))
            p.type in setOf(PoiType.PEAK, PoiType.SADDLE, PoiType.HUT, PoiType.BIVOUAC) -> fs += F("poi", 12, G.POINT, g, n + Attr("kind", p.type.code) + (if (p.ele.isEmpty()) emptyList() else listOf(Attr("ele", p.ele))))
            else -> fs += F("poi", 13, G.POINT, g, n + Attr("kind", p.type.code)) } } }

    private fun kind(t: Map<String, String>) = t["natural"] ?: t["landuse"]
    private fun area(t: Map<String, String>, rings: List<DoubleArray>) { val k = kind(t); if (k == "water" || t["waterway"] == "riverbank") fs += F("water", 9, G.POLY, rings, listOf(Attr("kind", "lake"))) else if (k != null && k != "coastline") fs += F("land", 9, G.POLY, rings, listOf(Attr("kind", k))) }

    fun background(ways: OsmDoc, rels: OsmDoc) {
        val coast = ArrayList<List<OsmLL>>()
        for (e in ways.elements) { val g = e.geometry ?: continue; val t = e.tags
            if (t["natural"] == "coastline") coast += g.filterNotNull()
            if (t["waterway"] in setOf("river", "stream", "canal")) fs += F("waterway", 11, G.LINE, line(g), named(t, 13) + Attr("kind", t.getValue("waterway")))
            else if (t["railway"] != null) fs += F("rail", 11, G.LINE, line(g), emptyList())
            else { val p = g.filterNotNull(); if (p.size > 3 && p.size == g.size && same(p.first(), p.last())) area(t, listOf(orient(arr(p), true))) } }
        for (e in rels.elements) { fun rings(role: Boolean) = join(e.members.filter { it.type == "way" && (it.role == "inner") == role && it.geometry != null }.map { it.geometry!!.filterNotNull() }).filter { it.size > 3 && same(it.first(), it.last()) }.map(::arr)
            val out = rings(false).map { orient(it, true) }; val holes = rings(true).map { orient(it, false) }.toMutableList(); if (out.isEmpty()) continue
            // in una tile ogni foro deve seguire il proprio esterno
            area(e.tags, out.flatMap { o -> val mine = holes.filter { inside(o, it[0], it[1]) }; holes.removeAll(mine.toSet()); listOf(o) + mine }) }
        sea(join(coast)).forEach { fs += F("water", 0, G.POLY, it, listOf(Attr("kind", "sea"))) }
        hasSea = coast.isNotEmpty()
    }
    var hasSea = false; private set

    fun contours(g: Grid, step: Int = 50) { for ((ele, l) in isolines(g, step)) fs += F("contour", 12, G.LINE, listOf(l), listOf(Attr("ele", ele.toLong()))) }

    // ── Mare: la linea di costa ha la terra a sinistra e l'acqua a destra ──
    /** Poligoni del mare nel riquadro; vuoto se la costa è incompleta. */
    internal fun sea(chains: List<List<OsmLL>>): List<List<DoubleArray>> {
        if (chains.isEmpty()) return emptyList()
        val x0 = mercX(box.w); val x1 = mercX(box.e); val y0 = mercY(box.n); val y1 = mercY(box.s)
        class Cut(val p: DoubleArray, val a: Double, val z: Double)
        // posizione sul bordo in senso orario da nord-ovest, 0..4
        fun edge(x: Double, y: Double): Double { val e = 1e-9; return when { abs(y - y0) < e -> (x - x0) / (x1 - x0); abs(x - x1) < e -> 1 + (y - y0) / (y1 - y0); abs(y - y1) < e -> 2 + (x1 - x) / (x1 - x0); abs(x - x0) < e -> 3 + (y1 - y) / (y1 - y0); else -> -1.0 } }
        val cuts = ArrayList<Cut>(); val islands = ArrayList<DoubleArray>(); val basins = ArrayList<DoubleArray>()
        for (c in chains) { var a = arr(c); val closed = same(c.first(), c.last())
            fun isIn(i: Int) = a[2 * i] in x0..x1 && a[2 * i + 1] in y0..y1
            val n = a.size / 2
            if (closed && (0 until n).all(::isIn)) { if (area2(a) > 0) basins += a else islands += a; continue }
            // una catena chiusa che esce dal riquadro si apre in un punto esterno
            if (closed) { val o = (0 until n - 1).first { !isIn(it) }; a = DoubleArray(a.size) { k -> val i = (k / 2 + o) % (n - 1); a[2 * i + k % 2] } }
            for (p in clipLine(a, x0, y0, x1, y1)) { val s = edge(p[0], p[1]); val e = edge(p[p.size - 2], p[p.size - 1]); if (s < 0 || e < 0) return emptyList(); cuts += Cut(p, s, e) } }
        val rings = ArrayList<DoubleArray>(); val left = cuts.toMutableList(); val corner = listOf(x1 to y0, x1 to y1, x0 to y1, x0 to y0)
        while (left.isNotEmpty()) { val first = left.removeAt(0); val r = ArrayList<Double>(); var cur = first
            while (true) { cur.p.forEach(r::add)
                fun ahead(t: Double) = (t - cur.z).let { if (it <= 0) it + 4 else it }
                val next = (left + first).minBy { ahead(it.a) }; val d = ahead(next.a); val t = cur.z
                for (k in 1..8) if (k > t && k < t + d) { val q = corner[(k - 1) % 4]; r += q.first; r += q.second }
                if (next === first) break; left.remove(next); cur = next }
            rings += close(r.toDoubleArray()) }
        if (cuts.isEmpty() && islands.isNotEmpty()) rings += doubleArrayOf(x0, y0, x1, y0, x1, y1, x0, y1, x0, y0)
        return (rings + basins).map { o -> listOf(orient(o, true)) + islands.filter { inside(o, it[0], it[1]) }.map { orient(it, false) } }
    }

    // ── Uscita ──
    /** Scrive un archivio PMTiles con gli zoom da 7 a 14. */
    fun write(out: OutputStream) {
        val tiles = java.util.TreeMap<Long, ByteArray>()
        val bx0 = mercX(box.w); val bx1 = mercX(box.e); val by0 = mercY(box.n); val by1 = mercY(box.s)
        for (z in MIN..MAX) { val n = 1 shl z; val scale = n * EXT.toDouble(); val tol = if (z == MAX) 3.0 else 8.0; val at = HashMap<Long, LinkedHashMap<String, Layer>>()
            val tx = floor(bx0 * n).toInt()..floor(bx1 * n).toInt(); val ty = floor(by0 * n).toInt()..floor(by1 * n).toInt()
            for (f in fs) { if (z < f.min) continue; val attrs = f.attrs.filter { z >= it.min }
                val parts = f.parts.mapNotNull { p -> val q = DoubleArray(p.size) { p[it] * scale }; if (f.type == G.POINT) q else simplify(q, tol).takeIf { if (f.type == G.POLY) it.size >= 8 && (z == MAX || abs(area2(it)) > 1024) else it.size >= 4 } }
                if (parts.isEmpty() || (f.type == G.POLY && parts[0].let { area2(it) } <= 0)) continue
                var ax = Double.MAX_VALUE; var ay = ax; var zx = -ax; var zy = -ax; for (p in parts) for (i in p.indices step 2) { ax = min(ax, p[i]); zx = max(zx, p[i]); ay = min(ay, p[i + 1]); zy = max(zy, p[i + 1]) }
                for (y in max(ty.first, floor((ay - BUF) / EXT).toInt())..min(ty.last, floor((zy + BUF) / EXT).toInt())) for (x in max(tx.first, floor((ax - BUF) / EXT).toInt())..min(tx.last, floor((zx + BUF) / EXT).toInt())) {
                    val ox = x * EXT.toDouble(); val oy = y * EXT.toDouble(); val l = ox - BUF; val t = oy - BUF; val r = ox + EXT + BUF; val b = oy + EXT + BUF
                    val cut = when (f.type) { G.POINT -> parts.filter { it[0] >= ox && it[0] < ox + EXT && it[1] >= oy && it[1] < oy + EXT }; G.LINE -> parts.flatMap { clipLine(it, l, t, r, b) }; G.POLY -> parts.map { clipRing(it, l, t, r, b) } }
                    val g = geometry(f.type, cut.map { p -> IntArray(p.size) { (p[it] - if (it % 2 == 0) ox else oy).roundToInt() } }) ?: continue
                    at.getOrPut(y.toLong() shl 32 or x.toLong()) { LinkedHashMap() }.getOrPut(f.layer) { Layer(f.layer) }.add(f.type.code, attrs.map { it.k to it.v }, g) } }
            for ((k, v) in at) { val pb = Pb(); v.values.forEach { pb.bytes(3, it.build()) }; tiles[tileId(z, k.toInt(), (k shr 32).toInt())] = gzip(pb.done()) } }
        val layers = fs.map { it.layer }.distinct().joinToString(",") { "{\"id\":\"$it\",\"fields\":{}}" }
        pmtiles(out, tiles, 1, 2, MIN, MAX, box, "{\"name\":\"Bric\",\"attribution\":\"© OpenStreetMap contributors\",\"vector_layers\":[$layers]}")
    }

    private fun geometry(t: G, parts: List<IntArray>): ByteArray? {
        val o = Pb(); var cx = 0; var cy = 0; var some = false; fun xy(x: Int, y: Int) { o.varint(zig(x - cx)); o.varint(zig(y - cy)); cx = x; cy = y }
        for ((n, raw) in parts.withIndex()) {
            if (t == G.POINT) { o.varint(9); xy(raw[0], raw[1]); some = true; continue }
            var p = dedupe(raw); if (t == G.POLY) { if (p.size >= 4 && p[0] == p[p.size - 2] && p[1] == p[p.size - 1]) p = p.copyOf(p.size - 2); val a = areaI(p); if (p.size < 6 || a == 0L) { if (n == 0) return null; continue } } else if (p.size < 4) continue
            o.varint(9); xy(p[0], p[1]); o.varint(((p.size / 2 - 1L) shl 3) or 2); for (i in 2 until p.size step 2) xy(p[i], p[i + 1]); if (t == G.POLY) o.varint(15); some = true }
        return if (some) o.done() else null
    }
    private fun dedupe(p: IntArray): IntArray { val o = IntArray(p.size); var n = 0; for (i in p.indices step 2) if (n == 0 || p[i] != o[n - 2] || p[i + 1] != o[n - 1]) { o[n++] = p[i]; o[n++] = p[i + 1] }; return o.copyOf(n) }
    private fun areaI(p: IntArray): Long { var s = 0L; var j = p.size - 2; for (i in p.indices step 2) { s += p[j].toLong() * p[i + 1] - p[i].toLong() * p[j + 1]; j = i }; return s }

    private class Layer(val name: String) { val f = ArrayList<ByteArray>(); val keys = LinkedHashMap<String, Int>(); val vals = LinkedHashMap<Any, Int>()
        fun add(type: Int, a: List<Pair<String, Any>>, g: ByteArray) { val t = Pb(); for ((k, v) in a) { t.varint(keys.getOrPut(k) { keys.size }.toLong()); t.varint(vals.getOrPut(v) { vals.size }.toLong()) }; val p = Pb(); p.bytes(2, t.done()); p.int(3, type.toLong()); p.bytes(4, g); f += p.done() }
        fun build(): ByteArray { val p = Pb(); p.int(15, 2); p.bytes(1, name.toByteArray()); f.forEach { p.bytes(2, it) }; keys.keys.forEach { p.bytes(3, it.toByteArray()) }
            vals.keys.forEach { v -> val q = Pb(); if (v is Long) q.int(4, v) else q.bytes(1, v.toString().toByteArray()); p.bytes(4, q.done()) }; p.int(5, EXT.toLong()); return p.done() } }

    companion object {
        const val EXT = 4096; const val BUF = 128.0; const val MIN = 7; const val MAX = 14
        internal fun same(a: OsmLL, b: OsmLL) = a.lat == b.lat && a.lon == b.lon
        /** Doppia area con y verso il basso: positiva se l'anello gira in senso orario, come vogliono gli esterni. */
        internal fun area2(p: DoubleArray): Double { var s = 0.0; var j = p.size - 2; val ox = p[0]; val oy = p[1]; for (i in p.indices step 2) { s += (p[j] - ox) * (p[i + 1] - oy) - (p[i] - ox) * (p[j + 1] - oy); j = i }; return s }
        private fun orient(p: DoubleArray, outer: Boolean) = if ((area2(p) > 0) == outer) p else DoubleArray(p.size) { p[p.size - 2 - it / 2 * 2 + it % 2] }
        private fun close(p: DoubleArray) = if (p[0] == p[p.size - 2] && p[1] == p[p.size - 1]) p else p + doubleArrayOf(p[0], p[1])
        internal fun inside(r: DoubleArray, x: Double, y: Double): Boolean { var c = false; var j = r.size - 2; for (i in r.indices step 2) { if ((r[i + 1] > y) != (r[j + 1] > y) && x < (r[j] - r[i]) * (y - r[i + 1]) / (r[j + 1] - r[i + 1]) + r[i]) c = !c; j = i }; return c }

        /** Unisce tratti consecutivi in catene; inverte un tratto solo quando nessuno continua nel suo verso. */
        internal fun join(l: List<List<OsmLL>>): List<List<OsmLL>> {
            val left = l.filter { it.size > 1 }.toMutableList(); val out = ArrayList<List<OsmLL>>()
            while (left.isNotEmpty()) { val c = ArrayDeque(left.removeAt(left.size - 1)); var go = true
                while (go && !same(c.first(), c.last())) { go = false
                    var i = left.indexOfFirst { same(it.first(), c.last()) }; if (i >= 0) { c.addAll(left.removeAt(i).drop(1)); go = true; continue }
                    i = left.indexOfFirst { same(it.last(), c.first()) }; if (i >= 0) { c.addAll(0, left.removeAt(i).dropLast(1)); go = true; continue }
                    i = left.indexOfFirst { same(it.last(), c.last()) }; if (i >= 0) { c.addAll(left.removeAt(i).asReversed().drop(1)); go = true; continue }
                    i = left.indexOfFirst { same(it.first(), c.first()) }; if (i >= 0) { c.addAll(0, left.removeAt(i).asReversed().dropLast(1)); go = true } }
                out += c.toList() }
            return out
        }

        internal fun clipLine(p: DoubleArray, l: Double, t: Double, r: Double, b: Double): List<DoubleArray> {
            val out = ArrayList<DoubleArray>(); var cur = DoubleArray(16); var n = 0
            fun add(x: Double, y: Double) { if (n > 0 && cur[n - 2] == x && cur[n - 1] == y) return; if (n == cur.size) cur = cur.copyOf(n * 2); cur[n++] = x; cur[n++] = y }; fun end() { if (n >= 4) out += cur.copyOf(n); n = 0 }
            for (i in 0 until p.size - 2 step 2) { val x = p[i]; val y = p[i + 1]; val dx = p[i + 2] - x; val dy = p[i + 3] - y; var a = 0.0; var z = 1.0; var ok = true
                fun test(d: Double, q: Double) { if (d == 0.0) { if (q < 0) ok = false } else { val k = q / d; if (d < 0) a = max(a, k) else z = min(z, k) } }
                test(-dx, x - l); test(dx, r - x); test(-dy, y - t); test(dy, b - y)
                if (!ok || a > z) { end(); continue }
                if (a > 0) end(); add(if (a > 0) x + dx * a else x, if (a > 0) y + dy * a else y); add(if (z < 1) x + dx * z else p[i + 2], if (z < 1) y + dy * z else p[i + 3]); if (z < 1) end() }
            end(); return out
        }
        /** Sutherland-Hodgman su un rettangolo. */
        internal fun clipRing(p0: DoubleArray, l: Double, t: Double, r: Double, b: Double): DoubleArray {
            var p = p0; if (p.size >= 4 && p[0] == p[p.size - 2] && p[1] == p[p.size - 1]) p = p.copyOf(p.size - 2)
            for (s in 0..3) { if (p.isEmpty()) return p; val o = DoubleArray(p.size * 2 + 4); var n = 0; fun d(i: Int) = when (s) { 0 -> p[i] - l; 1 -> r - p[i]; 2 -> p[i + 1] - t; else -> b - p[i + 1] }
                var j = p.size - 2; for (i in p.indices step 2) { val a = d(j); val c = d(i); if ((a >= 0) != (c >= 0)) { val k = a / (a - c); o[n++] = p[j] + (p[i] - p[j]) * k; o[n++] = p[j + 1] + (p[i + 1] - p[j + 1]) * k }; if (c >= 0) { o[n++] = p[i]; o[n++] = p[i + 1] }; j = i }
                p = o.copyOf(n) }
            return p
        }
        /** Douglas-Peucker senza ricorsione; un anello si divide nel punto più lontano dall'inizio. */
        internal fun simplify(p: DoubleArray, tol: Double): DoubleArray {
            val n = p.size / 2; if (n < 3) return p; val keep = BooleanArray(n); keep[0] = true; keep[n - 1] = true; val st = ArrayDeque<Int>()
            if (p[0] == p[2 * n - 2] && p[1] == p[2 * n - 1]) { val f = (1 until n - 1).maxBy { hypot(p[2 * it] - p[0], p[2 * it + 1] - p[1]) }; keep[f] = true; st += 0; st += f; st += f; st += n - 1 } else { st += 0; st += n - 1 }
            while (st.isNotEmpty()) { val b = st.removeLast(); val a = st.removeLast(); if (b - a < 2) continue; val dx = p[2 * b] - p[2 * a]; val dy = p[2 * b + 1] - p[2 * a + 1]; val l2 = dx * dx + dy * dy; var m = tol * tol; var at = -1
                for (i in a + 1 until b) { val x = p[2 * i] - p[2 * a]; val y = p[2 * i + 1] - p[2 * a + 1]; val k = if (l2 == 0.0) 0.0 else ((x * dx + y * dy) / l2).coerceIn(0.0, 1.0); val d = (x - k * dx).pow(2) + (y - k * dy).pow(2); if (d > m) { m = d; at = i } }
                if (at > 0) { keep[at] = true; st += a; st += at; st += at; st += b } }
            val o = DoubleArray(keep.count { it } * 2); var k = 0; for (i in 0 until n) if (keep[i]) { o[k++] = p[2 * i]; o[k++] = p[2 * i + 1] }; return o
        }

        /** Curve di livello (marching squares) su quote appena lisciate, in coordinate Mercatore. */
        internal fun isolines(g: Grid, step: Int): List<Pair<Int, DoubleArray>> {
            val w = g.w; val h = g.h; val z = FloatArray(w * h)
            for (y in 0 until h) for (x in 0 until w) { var s = 0f; var n = 0; for (j in max(0, y - 1)..min(h - 1, y + 1)) for (i in max(0, x - 1)..min(w - 1, x + 1)) { val v = g.z[j * w + i]; if (!v.isNaN()) { s += v; n++ } }; z[y * w + x] = if (n == 0) Float.NaN else s / n }
            // lato = 2 * cella (orizzontale) o 2 * cella + 1 (verticale); per livello, ogni lato ha al più due vicini
            val lev = HashMap<Int, HashMap<Int, IntArray>>()
            fun seg(e: Int, a: Int, b: Int) { val m = lev.getOrPut(e) { HashMap() }; fun put(k: Int, v: Int) { val q = m.getOrPut(k) { intArrayOf(-1, -1) }; if (q[0] < 0) q[0] = v else q[1] = v }; put(a, b); put(b, a) }
            for (y in 0 until h - 1) for (x in 0 until w - 1) { val i = y * w + x; val a = z[i]; val b = z[i + 1]; val c = z[i + w + 1]; val d = z[i + w]; if (a.isNaN() || b.isNaN() || c.isNaN() || d.isNaN()) continue
                val lo = min(min(a, b), min(c, d)); val hi = max(max(a, b), max(c, d)); var e = (floor(lo / step).toInt() + 1) * step
                while (e <= hi) { if (e != 0) { val top = 2 * i; val left = 2 * i + 1; val right = 2 * (i + 1) + 1; val bot = 2 * (i + w)
                    val k = (if (a >= e) 8 else 0) or (if (b >= e) 4 else 0) or (if (c >= e) 2 else 0) or (if (d >= e) 1 else 0)
                    when (k) { 1, 14 -> seg(e, left, bot); 2, 13 -> seg(e, bot, right); 3, 12 -> seg(e, left, right); 4, 11 -> seg(e, top, right); 6, 9 -> seg(e, top, bot); 7, 8 -> seg(e, left, top)
                        5 -> if ((a + b + c + d) / 4 >= e) { seg(e, left, top); seg(e, bot, right) } else { seg(e, left, bot); seg(e, top, right) }
                        10 -> if ((a + b + c + d) / 4 >= e) { seg(e, left, bot); seg(e, top, right) } else { seg(e, left, top); seg(e, bot, right) } } }; e += step } }
            val out = ArrayList<Pair<Int, DoubleArray>>()
            for ((e, m) in lev) { fun pt(k: Int, o: ArrayList<Double>) { val i = k / 2; val j = if (k % 2 == 0) i + 1 else i + w; val f = ((e - z[i]) / (z[j] - z[i])).toDouble().coerceIn(0.0, 1.0); val x = i % w + if (k % 2 == 0) f else 0.0; val y = i / w + if (k % 2 == 1) f else 0.0; o += mercX(g.box.w + (x + .5) * g.res); o += mercY(g.box.n - (y + .5) * g.res) }
                val seen = HashSet<Int>()
                // prima le curve aperte, dai loro estremi; poi gli anelli
                for (s in m.keys.sortedBy { if (m.getValue(it)[1] < 0) 0 else 1 }) { if (!seen.add(s)) continue; val o = ArrayList<Double>(); pt(s, o); var p = s; var c = m.getValue(s)[0]; var ring = false
                    while (c >= 0) { if (c == s) { ring = true; break }; if (!seen.add(c)) break; pt(c, o); val q = m.getValue(c); val nx = if (q[0] == p) q[1] else q[0]; p = c; c = nx }
                    if (ring) pt(s, o); if (o.size >= 12) out += e to o.toDoubleArray() } }
            return out
        }

        fun tileId(z: Int, x0: Int, y0: Int): Long { var x = x0; var y = y0; var d = 0L; var s = 1 shl (z - 1); while (s > 0) { val rx = if (x and s > 0) 1 else 0; val ry = if (y and s > 0) 1 else 0; d += s.toLong() * s * ((3 * rx) xor ry); if (ry == 0) { if (rx == 1) { x = s - 1 - (x and (s - 1)); y = s - 1 - (y and (s - 1)) } else { x = x and (s - 1); y = y and (s - 1) }; val t = x; x = y; y = t } else { x = x and (s - 1); y = y and (s - 1) }; s = s shr 1 }; return ((1L shl (2 * z)) - 1) / 3 + d }

        /** Archivio PMTiles v3 con un solo indice: basta per qualche migliaio di tile. */
        fun pmtiles(out: OutputStream, tiles: java.util.TreeMap<Long, ByteArray>, type: Int, comp: Int, minZ: Int, maxZ: Int, b: Box, meta: String) {
            val d = Pb(); d.varint(tiles.size.toLong()); var last = 0L; for (k in tiles.keys) { d.varint(k - last); last = k }; repeat(tiles.size) { d.varint(1) }; for (v in tiles.values) d.varint(v.size.toLong()); repeat(tiles.size) { d.varint(if (it == 0) 1 else 0) }
            val dir = gzip(d.done()); check(127 + dir.size <= 16384) { "indice troppo grande" }; val mt = gzip(meta.toByteArray()); val data = tiles.values.sumOf { it.size.toLong() }; val n = tiles.size.toLong()
            val h = java.nio.ByteBuffer.allocate(127).order(java.nio.ByteOrder.LITTLE_ENDIAN); h.put("PMTiles".toByteArray()); h.put(3); val m0 = 127L + dir.size; val l0 = m0 + mt.size
            for (v in longArrayOf(127, dir.size.toLong(), m0, mt.size.toLong(), l0, 0, l0, data, n, n, n)) h.putLong(v); h.put(1); h.put(2); h.put(comp.toByte()); h.put(type.toByte()); h.put(minZ.toByte()); h.put(maxZ.toByte())
            for (v in doubleArrayOf(b.w, b.s, b.e, b.n)) h.putInt((v * 1e7).toInt()); h.put(((minZ + maxZ) / 2).toByte()); h.putInt(((b.w + b.e) * 5e6).toInt()); h.putInt(((b.s + b.n) * 5e6).toInt())
            out.write(h.array()); out.write(dir); out.write(mt); tiles.values.forEach(out::write)
        }
        private fun gzip(b: ByteArray): ByteArray { val o = ByteArrayOutputStream(); GZIPOutputStream(o).use { it.write(b) }; return o.toByteArray() }
        private fun zig(v: Int) = ((v shl 1) xor (v shr 31)).toLong() and 0xffffffffL

        /** Ombreggiatura da più direzioni, come gdaldem, in PNG trasparenti da 512 punti. */
        fun relief(g: Grid, out: OutputStream) {
            val w = g.w; val h = g.h; val al = FloatArray(w * h); val my = g.res * M_PER_DEG
            for (y in 0 until h) { val mx = my * cos(Math.toRadians(g.box.n - (y + .5) * g.res)); fun v(x: Int, j: Int) = g.z[j.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)]
                for (x in 0 until w) { val zx = 1.4 * ((v(x + 1, y - 1) + 2 * v(x + 1, y) + v(x + 1, y + 1)) - (v(x - 1, y - 1) + 2 * v(x - 1, y) + v(x - 1, y + 1))) / (8 * mx); val zy = 1.4 * ((v(x - 1, y - 1) + 2 * v(x, y - 1) + v(x + 1, y - 1)) - (v(x - 1, y + 1) + 2 * v(x, y + 1) + v(x + 1, y + 1))) / (8 * my); if (zx.isNaN() || zy.isNaN()) continue
                    // normale (-zx, -zy, 1); luce a 45 gradi da ovest, nord-ovest, nord e sud-ovest, pesata dove il pendio è di taglio
                    val len = sqrt(1 + zx * zx + zy * zy); val sl = hypot(zx, zy); var s = 0.0; var tot = 0.0
                    for (a in AZ) { val sx = sin(a); val sy = cos(a); val dot = if (sl == 0.0) 0.0 else (-zx * sx - zy * sy) / sl; val k = if (sl == 0.0) .5 else 1 - dot * dot; s += k * max(0.0, (1 - zx * sx - zy * sy) * SQRT1_2 / len); tot += k }
                    al[y * w + x] = ((190 - (1 + 254 * s / tot)) * .9).coerceIn(0.0, 130.0).toFloat() } }
            val tiles = java.util.TreeMap<Long, ByteArray>(); val sz = 512
            for (z in 9..12) { val n = 1 shl z; for (ty in floor(mercY(g.box.n) * n).toInt()..floor(mercY(g.box.s) * n).toInt()) for (tx in floor(mercX(g.box.w) * n).toInt()..floor(mercX(g.box.e) * n).toInt()) {
                val px = ByteArray((sz + 1) * sz); var any = false; val r = max(1, (1 shl (12 - z)) / 2)
                for (j in 0 until sz) { val lat = Math.toDegrees(atan(sinh(PI * (1 - 2 * (ty + (j + .5) / sz) / n)))); val fy = (g.box.n - lat) / g.res - .5; val y = floor(fy).toInt(); if (y < 0 || y >= h - 1) continue; val dy = (fy - y).toFloat()
                    for (i in 0 until sz) { val fx = ((tx + (i + .5) / sz) / n * 360 - 180 - g.box.w) / g.res - .5; val x = floor(fx).toInt(); if (x < 0 || x >= w - 1) continue; val dx = (fx - x).toFloat()
                        val a = if (r > 1) { var s = 0f; var c = 0; for (q in max(0, y - r)..min(h - 1, y + r) step 2) for (p in max(0, x - r)..min(w - 1, x + r) step 2) { s += al[q * w + p]; c++ }; s / c }
                            else (al[y * w + x] * (1 - dx) + al[y * w + x + 1] * dx) * (1 - dy) + (al[(y + 1) * w + x] * (1 - dx) + al[(y + 1) * w + x + 1] * dx) * dy
                        val k = (a / 6).toInt(); if (k > 0) { any = true; px[j * (sz + 1) + 1 + i] = k.toByte() } } }
                if (any) tiles[tileId(z, tx, ty)] = png(px, sz) } }
            if (tiles.isEmpty()) tiles[tileId(9, floor(mercX(g.box.w) * 512).toInt(), floor(mercY(g.box.n) * 512).toInt())] = png(ByteArray((sz + 1) * sz), sz)
            pmtiles(out, tiles, 2, 1, 9, 12, g.box, "{\"attribution\":\"Terrain Tiles\"}")
        }
        private val AZ = doubleArrayOf(225.0, 270.0, 315.0, 360.0).map(Math::toRadians); private const val SQRT1_2 = 0.7071067811865476
        /** PNG a 22 livelli di trasparenza dello stesso colore; [px] ha già il byte di filtro a inizio riga. */
        private fun png(px: ByteArray, sz: Int): ByteArray { val o = ByteArrayOutputStream(); o.write(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))
            fun i(v: Int) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
            fun ch(t: String, d: ByteArray) { o.write(i(d.size)); val b = t.toByteArray() + d; o.write(b); o.write(i(CRC32().apply { update(b) }.value.toInt())) }
            ch("IHDR", i(sz) + i(sz) + byteArrayOf(8, 3, 0, 0, 0)); ch("PLTE", ByteArray(66) { byteArrayOf(38, 52, 54)[it % 3] }); ch("tRNS", ByteArray(22) { (it * 6).toByte() }); ch("IDAT", deflate(px)); ch("IEND", ByteArray(0)); return o.toByteArray() }
    }
}

/** Il minimo di Protocol Buffers che serve alle tile. */
class Pb { private val o = ByteArrayOutputStream()
    fun varint(x: Long) { var v = x; while (v and 0x7fL.inv() != 0L) { o.write((v and 0x7f or 0x80).toInt()); v = v ushr 7 }; o.write(v.toInt()) }
    fun int(f: Int, v: Long) { varint((f shl 3).toLong()); varint(v) }
    fun bytes(f: Int, b: ByteArray) { varint((f shl 3 or 2).toLong()); varint(b.size.toLong()); o.write(b) }
    fun done(): ByteArray = o.toByteArray() }
