package it.bric.core

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import java.io.InputStream
import kotlin.math.*

/** Risposta di Overpass, solo i campi che servono. */
@Serializable class OsmLL(val lat: Double, val lon: Double)
@Serializable class OsmMember(val type: String, val ref: Long, val role: String = "", val geometry: List<OsmLL?>? = null)
@Serializable class OsmEl(val type: String, val id: Long, val lat: Double = Double.NaN, val lon: Double = Double.NaN, val center: OsmLL? = null, val nodes: LongArray? = null,
                          val geometry: List<OsmLL?>? = null, val tags: Map<String, String> = emptyMap(), val members: List<OsmMember> = emptyList())
@Serializable class OsmDoc(val elements: List<OsmEl>, val remark: String? = null)

class Box(val w: Double, val s: Double, val e: Double, val n: Double) {
    fun grow(d: Double) = Box(w - d, s - d, e + d, n + d)
    companion object {
        /** Quadrato di [km] chilometri attorno a un punto. */
        fun around(lat: Double, lon: Double, km: Double): Box { val dy = km * 500 / M_PER_DEG; val dx = dy / cos(Math.toRadians(lat)); return Box(lon - dx, lat - dy, lon + dx, lat + dy) }
    }
}

/** Un'area piccola presa direttamente da OpenStreetMap: domande a Overpass e traduzione nei formati di Bric. */
object Osm {
    private val json = Json { ignoreUnknownKeys = true }
    class Incomplete(msg: String) : java.io.IOException(msg)

    /** Overpass segnala tempo o memoria esauriti dentro una risposta "riuscita": in quel caso i dati sono tronchi. */
    @OptIn(ExperimentalSerializationApi::class)
    fun read(i: InputStream): OsmDoc = json.decodeFromStream(OsmDoc.serializer(), i).also { if (it.remark?.contains("error", true) == true) throw Incomplete(it.remark) }

    /** Strade con segnavia, punti, sfondo, sfondo a più anelli. */
    fun queries(b: Box): List<String> {
        val h = "[out:json][timeout:50][bbox:${"%.5f,%.5f,%.5f,%.5f".format(java.util.Locale.ROOT, b.s, b.w, b.n, b.e)}];"
        val nat = "water|wood|scrub|heath|bare_rock|scree|grassland|beach|shingle"; val use = "forest|meadow|farmland|residential|industrial|commercial|orchard|vineyard|quarry"
        return listOf("way[highway][highway!~\"^(construction|proposed|raceway)$\"]->.w;.w out geom qt;rel(bw.w)[route~\"^(hiking|foot)$\"];out body qt;",
            "(nw[natural~\"^(spring|peak|saddle)$\"];nw[amenity~\"^(drinking_water|fountain|shelter)$\"];nw[man_made~\"^(water_tap|water_well)$\"];nw[tourism~\"^(alpine_hut|wilderness_hut|viewpoint)$\"];node[mountain_pass=yes];node[place];);out body center qt;",
            "(way[waterway~\"^(river|stream|canal|riverbank)$\"];way[natural~\"^($nat|coastline)$\"];way[landuse~\"^($use)$\"];way[railway~\"^(rail|narrow_gauge|funicular)$\"];);out geom qt;",
            "(rel[type=multipolygon][natural~\"^($nat)$\"];rel[type=multipolygon][landuse~\"^($use)$\"];);out geom qt;").map { h + it }
    }

    // ── Regole condivise con tools/build_map.py ──
    private val CLASS = buildMap { for (k in listOf("path", "footway", "bridleway", "steps", "via_ferrata")) put(k, 0); put("track", 1)
        for (k in listOf("unclassified", "residential", "service", "living_street", "pedestrian", "cycleway", "road")) put(k, 2); for (k in listOf("tertiary", "secondary", "primary", "tertiary_link", "secondary_link", "primary_link")) put(k, 3) }
    private val SAC = listOf("hiking", "mountain_hiking", "demanding_mountain_hiking", "alpine_hiking", "demanding_alpine_hiking", "difficult_alpine_hiking")
    private val FOOT = setOf("yes", "designated", "permissive"); private val NO = setOf("no", "private")
    fun walkable(t: Map<String, String>) = t["highway"] in CLASS && t["area"] != "yes" && t["foot"] !in NO && !(t["access"] in NO && t["foot"] !in FOOT)

    fun poiType(t: Map<String, String>): PoiType? {
        val dw = t["drinking_water"]; if (dw == "no") return null
        val am = t["amenity"]; val na = t["natural"]; val mm = t["man_made"]; val to = t["tourism"]; val named = !t["name"].isNullOrEmpty()
        return when {
            am == "drinking_water" || (dw == "yes" && (na == "spring" || am == "fountain" || mm == "water_tap" || mm == "water_well")) -> PoiType.WATER
            na == "spring" || am == "fountain" || mm == "water_tap" -> PoiType.WATER_UNKNOWN
            to == "alpine_hut" -> PoiType.HUT
            to == "wilderness_hut" || (am == "shelter" && t["shelter_type"] in setOf("basic_hut", "weather_shelter", "lean_to")) -> PoiType.BIVOUAC
            to == "viewpoint" -> PoiType.VIEW
            na == "peak" && named -> PoiType.PEAK
            (na == "saddle" || t["mountain_pass"] == "yes") && named -> PoiType.SADDLE
            t["place"] in setOf("city", "town", "village", "hamlet", "suburb") && named -> PoiType.PLACE
            else -> null
        }
    }

    class Marked(val el: OsmEl, val marks: List<String>)
    private fun clean(s: String?) = (s ?: "").replace('\t', ' ').replace('\n', ' ')
    /** Vie con i segnavia delle relazioni che le percorrono, i più utili per primi. */
    fun marks(d: OsmDoc): List<Marked> {
        val by = HashMap<Long, MutableSet<String>>()
        for (r in d.elements) if (r.type == "relation") { val k = listOf("osmc:symbol", "ref", "name", "symbol").joinToString("\t") { clean(r.tags[it]) }; for (m in r.members) if (m.type == "way") by.getOrPut(m.ref) { HashSet() } += k }
        return d.elements.filter { it.type == "way" && it.geometry != null }.map { w -> Marked(w, by[w.id].orEmpty().sortedWith(compareBy({ it.startsWith("\t") }, { it })).take(6)) }
    }

    private class Ints(n: Int = 1024) { var a = IntArray(n); var size = 0; fun add(v: Int) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }; operator fun get(i: Int) = a[i] }
    private class Le(val o: java.io.OutputStream) { fun i(v: Int) { o.write(v); o.write(v shr 8); o.write(v shr 16); o.write(v shr 24) }; fun l(v: Long) { i(v.toInt()); i((v shr 32).toInt()) }; fun d(v: Double) = l(v.toRawBits()) }
    private fun e7(v: Double) = Math.round(v * 1e7).toInt()

    /** Grafo dei sentieri nel formato letto da [TrailGraph]. Restituisce il numero di archi. */
    fun graph(ways: List<Marked>, box: Box, out: java.io.OutputStream): Int {
        class W(val m: Marked, val ids: LongArray, val la: IntArray, val lo: IntArray)
        val l = ArrayList<W>(); val use = HashMap<Long, Int>()
        for (m in ways) { if (!walkable(m.el.tags)) continue; val g = m.el.geometry!!; val nd = m.el.nodes ?: continue; if (nd.size != g.size) continue
            val ok = g.indices.filter { g[it] != null }; if (ok.size < 2) continue
            val w = W(m, LongArray(ok.size) { nd[ok[it]] }, IntArray(ok.size) { e7(g[ok[it]]!!.lat) }, IntArray(ok.size) { e7(g[ok[it]]!!.lon) }); l += w
            for (i in w.ids) use.merge(i, 1, Int::plus); use.merge(w.ids.first(), 1, Int::plus); use.merge(w.ids.last(), 1, Int::plus) }
        val strings = ArrayList<ByteArray>(); val sidx = HashMap<String, Int>(); fun intern(s: String) = if (s.isEmpty()) -1 else sidx.getOrPut(s) { strings += s.toByteArray(); strings.size - 1 }
        val nid = HashMap<Long, Int>(); val nla = Ints(); val nlo = Ints(); fun node(id: Long, la: Int, lo: Int) = nid.getOrPut(id) { nla.add(la); nlo.add(lo); nla.size - 1 }
        val ea = Ints(); val eb = Ints(); val ln = Ints(); val cl = Ints(); val sc = Ints(); val sy = Ints(); val nm = Ints(); val ps = Ints(); ps.add(0); val pla = Ints(); val plo = Ints()
        for (w in l) { val t = w.m.el.tags; val sym = intern(w.m.marks.joinToString("\n")); val name = intern(clean(t["name"] ?: t["ref"])); val c = CLASS.getValue(t.getValue("highway")); val sac = SAC.indexOf(t["sac_scale"]) + 1; var st = 0
            for (i in 1 until w.ids.size) if (use.getValue(w.ids[i]) > 1 || i == w.ids.size - 1) {
                var len = 0.0; for (k in st until i) len += hypot((w.la[k + 1] - w.la[k]) / 1e7 * M_PER_DEG, (w.lo[k + 1] - w.lo[k]) / 1e7 * M_PER_DEG * cos(Math.toRadians(w.la[k] / 1e7)))
                if (len > 0) { ea.add(node(w.ids[st], w.la[st], w.lo[st])); eb.add(node(w.ids[i], w.la[i], w.lo[i])); ln.add(len.toFloat().toRawBits()); cl.add(c); sc.add(sac); sy.add(sym); nm.add(name)
                    for (k in st..i) { pla.add(w.la[k]); plo.add(w.lo[k]) }; ps.add(pla.size) }
                st = i } }
        val nN = nla.size; val nE = ea.size
        val deg = IntArray(nN + 1); for (k in 0 until nE) { deg[ea[k] + 1]++; deg[eb[k] + 1]++ }; for (i in 0 until nN) deg[i + 1] += deg[i]
        val pos = deg.copyOf(); val adj = IntArray(nE * 2); for (k in 0 until nE) adj[pos[ea[k]]++] = k * 2; for (k in 0 until nE) adj[pos[eb[k]]++] = k * 2 + 1
        val cell = 50_000; val g = box.grow(0.05); val s0 = e7(g.s); val w0 = e7(g.w); val gw = ceil((e7(g.e) - w0) / cell.toDouble()).toInt(); val gh = ceil((e7(g.n) - s0) / cell.toDouble()).toInt()
        fun cy(v: Int) = Math.floorDiv(v - s0, cell).coerceIn(0, gh - 1)
        fun cx(v: Int) = Math.floorDiv(v - w0, cell).coerceIn(0, gw - 1)
        val cells = arrayOfNulls<Ints>(gw * gh)
        for (k in 0 until nE) for (i in ps[k] until ps[k + 1] - 1) for (y in min(cy(pla[i]), cy(pla[i + 1]))..max(cy(pla[i]), cy(pla[i + 1]))) for (x in min(cx(plo[i]), cx(plo[i + 1]))..max(cx(plo[i]), cx(plo[i + 1]))) {
            val c = cells[y * gw + x] ?: Ints(8).also { cells[y * gw + x] = it }; if (c.size == 0 || c[c.size - 1] != k) c.add(k) }
        val o = out.buffered(1 shl 16); val le = Le(o); fun all(a: Ints) { for (i in 0 until a.size) le.i(a[i]) }; fun bytes(a: Ints) { for (i in 0 until a.size) o.write(a[i]); repeat((4 - a.size % 4) % 4) { o.write(0) } }
        o.write("CRZG".toByteArray()); for (v in intArrayOf(1, nN, nE, pla.size, gw, gh, cells.sumOf { it?.size ?: 0 }, strings.size, strings.sumOf { it.size }, s0, w0, cell)) le.i(v)
        all(nla); all(nlo); deg.forEach(le::i); adj.forEach(le::i); all(ea); all(eb); all(ps); all(ln); bytes(cl); bytes(sc); all(sy); all(nm); all(pla); all(plo)
        var n = 0; le.i(0); for (c in cells) { n += c?.size ?: 0; le.i(n) }; for (c in cells) if (c != null) all(c)
        n = 0; le.i(0); for (s in strings) { n += s.size; le.i(n) }; strings.forEach(o::write); o.flush()
        return nE
    }

    class Place(val poi: Poi, val place: String)
    fun points(d: OsmDoc): List<Place> = d.elements.mapNotNull { x -> val ty = poiType(x.tags) ?: return@mapNotNull null; val la = x.center?.lat ?: x.lat; val lo = x.center?.lon ?: x.lon; if (la.isNaN()) return@mapNotNull null
        Place(Poi(ty, la, lo, clean(x.tags["name"]), (x.tags["ele"] ?: "").replace(',', '.').substringBefore(' ')), x.tags["place"] ?: "") }
    fun writePoints(p: List<Place>, out: java.io.OutputStream) = java.util.zip.GZIPOutputStream(out).bufferedWriter().use { w ->
        w.write(p.joinToString("\n") { x -> listOf(x.poi.type.code, "%.6f".format(java.util.Locale.ROOT, x.poi.lat), "%.6f".format(java.util.Locale.ROOT, x.poi.lon), x.poi.name, clean(x.poi.ele), clean(x.place)).joinToString("\t") }) }

    /** Nome dell'area: il centro abitato più importante vicino al centro, altrimenti la cima o ciò che c'è. */
    fun nameFor(p: List<Place>, lat: Double, lon: Double): String? { val rank = listOf("city", "town", "village", "hamlet")
        return p.filter { it.poi.name.isNotEmpty() && (it.place in rank || it.poi.type == PoiType.PEAK) }.minByOrNull { distM(lat, lon, it.poi.lat, it.poi.lon) * when (it.place) { "city" -> .3; "town" -> .5; "village" -> 1.0; "hamlet" -> 4.0; else -> 8.0 } }?.poi?.name }
}

/** Griglia di quote a un secondo d'arco costruita dalle tile Terrarium. */
class Grid(val box: Box, heights: (Int, Int) -> IntArray?, sea: Boolean) {
    val res = 1 / 3600.0; val w = ceil((box.e - box.w) / res).toInt(); val h = ceil((box.n - box.s) / res).toInt(); val z = FloatArray(w * h) { Float.NaN }
    init {
        val cache = HashMap<Long, IntArray?>(); val n = 256.0 * (1 shl ZOOM)
        fun px(x: Int, y: Int): Double { val a = cache.getOrPut((y shr 8).toLong() shl 32 or (x shr 8).toLong()) { heights(x shr 8, y shr 8) } ?: return Double.NaN; val c = a[(y and 255) * 256 + (x and 255)]
            return (c shr 16 and 255) * 256.0 + (c shr 8 and 255) + (c and 255) / 256.0 - 32768 }
        for (j in 0 until h) { val y = mercY(box.n - (j + .5) * res) * n - .5; val y0 = floor(y).toInt(); val fy = y - y0
            for (i in 0 until w) { val x = mercX(box.w + (i + .5) * res) * n - .5; val x0 = floor(x).toInt(); val fx = x - x0
                val v = (px(x0, y0) * (1 - fx) + px(x0 + 1, y0) * fx) * (1 - fy) + (px(x0, y0 + 1) * (1 - fx) + px(x0 + 1, y0 + 1) * fx) * fy
                z[j * w + i] = if (sea && v < 0) 0f else v.toFloat() } } }

    /** Formato letto da [Dem]. */
    fun write(out: java.io.OutputStream) {
        val b = 128; val bx = (w + b - 1) / b; val by = (h + b - 1) / b; val blobs = ArrayList<ByteArray>()
        fun q(x: Int, y: Int): Int { if (x >= w || y >= h) return Short.MIN_VALUE.toInt(); val v = z[y * w + x]; return if (v.isNaN()) Short.MIN_VALUE.toInt() else (v * 2).roundToInt() }
        for (j in 0 until by) for (i in 0 until bx) { val raw = ByteArray(b * b * 2); var any = false
            for (y in 0 until b) for (x in 0 until b) { val c = q(i * b + x, j * b + y); if (c != Short.MIN_VALUE.toInt()) any = true
                val d = c - (if (x > 0) q(i * b + x - 1, j * b + y) else if (y > 0) q(i * b, j * b + y - 1) else 0); raw[(y * b + x) * 2] = d.toByte(); raw[(y * b + x) * 2 + 1] = (d shr 8).toByte() }
            blobs += if (any) deflate(raw) else ByteArray(0) }
        val hd = java.nio.ByteBuffer.allocate(56 + 4 * (blobs.size + 1)).order(java.nio.ByteOrder.LITTLE_ENDIAN); hd.put("CRZD".toByteArray()); for (v in intArrayOf(1, w, h, b, blobs.size)) hd.putInt(v); for (v in doubleArrayOf(box.w, box.n, res, .5)) hd.putDouble(v)
        var o = 0; hd.putInt(0); for (x in blobs) { o += x.size; hd.putInt(o) }; out.write(hd.array()); blobs.forEach(out::write)
    }

    companion object {
        const val ZOOM = 12
        /** Tile Terrarium che servono per la zona. */
        fun tiles(b: Box): List<Pair<Int, Int>> { val n = 1 shl ZOOM; val p = 1.0 / 256; val x0 = floor(mercX(b.w) * n - p).toInt(); val x1 = floor(mercX(b.e) * n + p).toInt(); val y0 = floor(mercY(b.n) * n - p).toInt(); val y1 = floor(mercY(b.s) * n + p).toInt()
            return (y0..y1).flatMap { y -> (x0..x1).map { it to y } } }
    }
}

internal fun deflate(raw: ByteArray): ByteArray { val d = java.util.zip.Deflater(9); d.setInput(raw); d.finish(); val o = java.io.ByteArrayOutputStream(); val t = ByteArray(8192); while (!d.finished()) o.write(t, 0, d.deflate(t)); d.end(); return o.toByteArray() }
fun mercX(lon: Double) = (lon + 180) / 360
fun mercY(lat: Double): Double { val r = Math.toRadians(lat); return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 }
