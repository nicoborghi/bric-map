package it.bric.core

import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.GZIPInputStream
import java.util.zip.Inflater
import kotlin.math.floor

private fun mapFile(f: File): ByteBuffer = RandomAccessFile(f, "r").use {
    it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()).order(ByteOrder.LITTLE_ENDIAN)
}

interface Elevation { fun at(lat: Double, lon: Double): Double }

/** Quote TINITALY compresse a blocchi, con interpolazione bilineare. NaN fuori copertura. */
class Dem(private val buf: ByteBuffer) : Elevation {
    constructor(f: File) : this(mapFile(f))

    private val w: Int; private val h: Int; private val block: Int; private val lon0: Double; private val lat0: Double
    private val res: Double; private val scale: Double; private val bx: Int; private val data: Int
    private val cache = object : LinkedHashMap<Int, ShortArray>(32, 0.75f, true) {
        override fun removeEldestEntry(e: Map.Entry<Int, ShortArray>) = size > 24
    }

    init {
        require(buf.getInt(0) == 0x445A5243) { "File quote non valido" }
        w = buf.getInt(8); h = buf.getInt(12); block = buf.getInt(16)
        val n = buf.getInt(20)
        lon0 = buf.getDouble(24); lat0 = buf.getDouble(32); res = buf.getDouble(40); scale = buf.getDouble(48)
        bx = (w + block - 1) / block
        data = 56 + 4 * (n + 1)
    }

    private fun load(i: Int): ShortArray = cache.getOrPut(i) {
        val a = buf.getInt(56 + 4 * i); val b = buf.getInt(60 + 4 * i)
        if (a == b) return@getOrPut EMPTY
        val z = ByteArray(b - a)
        val d = buf.duplicate(); d.position(data + a); d.get(z)
        val raw = ByteArray(block * block * 2)
        val inf = Inflater(); inf.setInput(z)
        var got = 0
        while (got < raw.size) { val k = inf.inflate(raw, got, raw.size - got); if (k <= 0) break; got += k }
        inf.end()
        val s = ShortArray(block * block)
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(s)
        for (r in 0 until block) {
            if (r > 0) s[r * block] = (s[r * block] + s[(r - 1) * block]).toShort()
            for (c in 1 until block) s[r * block + c] = (s[r * block + c] + s[r * block + c - 1]).toShort()
        }
        s
    }

    private fun cell(x: Int, y: Int): Double {
        if (x < 0 || y < 0 || x >= w || y >= h) return Double.NaN
        val b = load(y / block * bx + x / block)
        if (b.isEmpty()) return Double.NaN
        val v = b[(y % block) * block + x % block]
        return if (v == Short.MIN_VALUE) Double.NaN else v * scale
    }

    @Synchronized
    override fun at(lat: Double, lon: Double): Double {
        val fx = (lon - lon0) / res - 0.5; val fy = (lat0 - lat) / res - 0.5
        val x = floor(fx).toInt(); val y = floor(fy).toInt()
        val dx = fx - x; val dy = fy - y
        var sum = 0.0; var sw = 0.0
        for (j in 0..1) for (i in 0..1) {
            val v = cell(x + i, y + j)
            if (v.isNaN()) continue
            val k = (if (i == 0) 1 - dx else dx) * (if (j == 0) 1 - dy else dy) + 1e-9
            sum += v * k; sw += k
        }
        return if (sw == 0.0) Double.NaN else sum / sw
    }

    private companion object { val EMPTY = ShortArray(0) }
}

/** Grafo dei sentieri mappato in memoria: nessun caricamento nell'heap. */
class TrailGraph(private val b: ByteBuffer) {
    constructor(f: File) : this(mapFile(f))

    val nodes: Int; val edges: Int; private val pts: Int
    private val gw: Int; private val gh: Int; private val lat0: Int; private val lon0: Int; private val cell: Int
    private val oNLat: Int; private val oNLon: Int; private val oAdjS: Int; private val oAdj: Int
    private val oA: Int; private val oB: Int; private val oPs: Int; private val oLen: Int; private val oCls: Int; private val oSac: Int
    private val oSym: Int; private val oName: Int; private val oLat: Int; private val oLon: Int; private val oCs: Int; private val oCe: Int
    private val oSo: Int; private val oStr: Int

    init {
        require(b.getInt(0) == 0x475A5243) { "File sentieri non valido" }
        nodes = b.getInt(8); edges = b.getInt(12); pts = b.getInt(16); gw = b.getInt(20); gh = b.getInt(24)
        val nce = b.getInt(28); val ns = b.getInt(32)
        lat0 = b.getInt(40); lon0 = b.getInt(44); cell = b.getInt(48)
        var o = 52
        fun take(n: Int): Int { val r = o; o += n; return r }
        fun pad(n: Int) = (n + 3) / 4 * 4
        oNLat = take(4 * nodes); oNLon = take(4 * nodes); oAdjS = take(4 * (nodes + 1)); oAdj = take(8 * edges)
        oA = take(4 * edges); oB = take(4 * edges); oPs = take(4 * (edges + 1)); oLen = take(4 * edges)
        oCls = take(pad(edges)); oSac = take(pad(edges)); oSym = take(4 * edges); oName = take(4 * edges)
        oLat = take(4 * pts); oLon = take(4 * pts); oCs = take(4 * (gw * gh + 1)); oCe = take(4 * nce); oSo = take(4 * (ns + 1)); oStr = o
    }

    fun nodeLat(n: Int) = b.getInt(oNLat + 4 * n) / 1e7
    fun nodeLon(n: Int) = b.getInt(oNLon + 4 * n) / 1e7
    fun degree(n: Int) = b.getInt(oAdjS + 4 * n + 4) - b.getInt(oAdjS + 4 * n)
    fun adjStart(n: Int) = b.getInt(oAdjS + 4 * n)
    /** arco*2 + 1 se il nodo è l'estremo finale dell'arco. */
    fun adj(i: Int) = b.getInt(oAdj + 4 * i)
    fun from(e: Int) = b.getInt(oA + 4 * e)
    fun to(e: Int) = b.getInt(oB + 4 * e)
    fun len(e: Int) = b.getFloat(oLen + 4 * e).toDouble()
    fun cls(e: Int) = b.get(oCls + e).toInt()
    fun sac(e: Int) = b.get(oSac + e).toInt()
    fun marks(e: Int) = str(b.getInt(oSym + 4 * e))
    fun hasMarks(e: Int) = b.getInt(oSym + 4 * e) >= 0
    fun name(e: Int) = str(b.getInt(oName + 4 * e))
    fun ptStart(e: Int) = b.getInt(oPs + 4 * e)
    fun ptLat(i: Int) = b.getInt(oLat + 4 * i) / 1e7
    fun ptLon(i: Int) = b.getInt(oLon + 4 * i) / 1e7

    private fun str(i: Int): String {
        if (i < 0) return ""
        val a = b.getInt(oSo + 4 * i); val z = b.getInt(oSo + 4 * i + 4)
        val d = b.duplicate(); d.position(oStr + a)
        return ByteArray(z - a).also { d.get(it) }.toString(Charsets.UTF_8)
    }

    /** Archi le cui celle toccano il quadrato di raggio [r] metri. */
    fun near(lat: Double, lon: Double, r: Double): Set<Int> {
        val dy = r / M_PER_DEG; val dx = dy / kotlin.math.cos(Math.toRadians(lat))
        fun cy(v: Double) = floor((v * 1e7 - lat0) / cell).toInt()
        fun cx(v: Double) = floor((v * 1e7 - lon0) / cell).toInt()
        val out = LinkedHashSet<Int>()
        for (y in maxOf(0, cy(lat - dy))..minOf(gh - 1, cy(lat + dy))) for (x in maxOf(0, cx(lon - dx))..minOf(gw - 1, cx(lon + dx))) {
            val c = y * gw + x
            for (k in b.getInt(oCs + 4 * c) until b.getInt(oCs + 4 * c + 4)) out += b.getInt(oCe + 4 * k)
        }
        return out
    }

    /** Punti dell'arco tra due distanze progressive, anche in senso inverso. */
    fun slice(e: Int, from: Double, to: Double): List<Pt> {
        if (from > to) return slice(e, to, from).asReversed()
        val out = ArrayList<Pt>()
        var s = 0.0
        val i0 = ptStart(e); val i1 = ptStart(e + 1)
        for (i in i0 until i1 - 1) {
            val a = Pt(ptLat(i), ptLon(i)); val c = Pt(ptLat(i + 1), ptLon(i + 1))
            val d = a.distTo(c)
            if (out.isEmpty() && s + d >= from - 1e-6) out += lerp(a, c, if (d == 0.0) 0.0 else ((from - s) / d).coerceIn(0.0, 1.0))
            if (out.isNotEmpty()) {
                if (s + d >= to - 1e-6) { out += lerp(a, c, if (d == 0.0) 0.0 else ((to - s) / d).coerceIn(0.0, 1.0)); return out }
                out += c
            }
            s += d
        }
        if (out.isEmpty()) out += Pt(ptLat(i1 - 1), ptLon(i1 - 1))
        return out
    }
}

enum class PoiType(val code: String, val label: String) {
    WATER("water", "Acqua potabile"), WATER_UNKNOWN("water_unknown", "Acqua, potabilità non indicata"),
    HUT("hut", "Rifugio"), BIVOUAC("bivouac", "Bivacco o riparo"), VIEW("view", "Punto panoramico"),
    PEAK("peak", "Cima"), SADDLE("saddle", "Passo"), PLACE("place", "Località");
    companion object { fun of(c: String) = entries.firstOrNull { it.code == c } }
}

data class Poi(val type: PoiType, val lat: Double, val lon: Double, val name: String, val ele: String)

class PoiIndex(val all: List<Poi>) {
    private val grid = HashMap<Long, MutableList<Poi>>()
    init { for (p in all) grid.getOrPut(key(p.lat, p.lon)) { ArrayList() } += p }

    private fun key(lat: Double, lon: Double) = floor(lat * 100).toLong() * 100_000 + floor(lon * 100).toLong()

    fun near(lat: Double, lon: Double, r: Double): List<Poi> {
        val out = ArrayList<Poi>()
        for (dy in -1..1) for (dx in -1..1) grid[key(lat + dy * 0.01, lon + dx * 0.01)]?.forEach {
            if (distM(lat, lon, it.lat, it.lon) <= r) out += it
        }
        return out
    }

    fun search(q: String, limit: Int = 20): List<Poi> {
        val n = norm(q)
        if (n.length < 2) return emptyList()
        return all.asSequence().filter { it.name.isNotEmpty() }.map { it to norm(it.name) }.filter { it.second.contains(n) }
            .sortedBy { (p, s) -> (if (s == n) 0 else if (s.startsWith(n)) 1 else 2) * 10 + (if (p.type == PoiType.PLACE) 0 else 1) }
            .take(limit).map { it.first }.toList()
    }

    companion object {
        fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").trim()

        fun read(gz: InputStream) = PoiIndex(GZIPInputStream(gz).bufferedReader().useLines { l ->
            l.mapNotNull {
                val c = it.split('\t')
                val ty = PoiType.of(c[0]) ?: return@mapNotNull null
                Poi(ty, c[1].toDouble(), c[2].toDouble(), c.getOrElse(3) { "" }, c.getOrElse(4) { "" })
            }.toList()
        })
        val EMPTY = PoiIndex(emptyList())
    }
}
