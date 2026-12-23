package it.creuza.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.*

/** Coordinate locali in metri attorno a Genova. */
fun xy(x: Double, y: Double, z: Double = Double.NaN) = Pt(44.45 + y / M_PER_DEG, 8.95 + x / (M_PER_DEG * cos(Math.toRadians(44.45))), z)

object Shapes {
    fun hill(p: Pt): Double { val y = (p.lat - 44.45) * M_PER_DEG; return 300 + 0.14 * y }
    val dem = object : Elevation { override fun at(lat: Double, lon: Double) = hill(Pt(lat, lon)) }

    fun route(name: String, pts: List<Pt>) = RouteBuilder(null, dem, PoiIndex.EMPTY).build(name, listOf(pts), snap = false).route

    fun figure8(r: Double = 500.0) = route("otto", (0..200).map { val a = it / 200.0 * 2 * PI; xy(r * 2 * sin(a), r * sin(2 * a)) })
    fun loop(r: Double = 800.0) = route("anello", (0..200).map { val a = it / 200.0 * 2 * PI; xy(r * sin(a), r - r * cos(a)) })
    fun line(len: Double = 3000.0) = (0..100).map { xy(60 * sin(it / 8.0), it / 100.0 * len) }
    fun outAndBack(len: Double = 3000.0) = route("andata e ritorno", line(len) + line(len).asReversed())
    fun laps(n: Int, len: Double = 900.0): Route = route("salita", line(len)).repeated(n)
}

class SimFix(val fix: Fix, val trueS: Double)

/** Camminatore simulato: tempo accelerato, rumore GPS correlato, buchi, salti, pause. Chiede al motore quando misurare. */
class Sim(
    val route: Route, val engine: HikeEngine, val truth: Route = route, val factor: Double = 0.85, seed: Long = 1,
    val pauses: List<Pair<Double, Double>> = emptyList(), // (progressiva, secondi)
    val gpsOff: ClosedFloatingPointRange<Double>? = null,  // progressive reali
    val jumps: Set<Int> = emptySet(), val noise: Double = 7.0, val useSteps: Boolean = true, startS: Double = 0.0,
) {
    private val rnd = Random(seed)
    var t = T0; var s = startS; var fixes = 0; var alarms = 0; var maxErr = 0.0; var maxErrMeasured = 0.0
    val raw = ArrayList<Fix>(); val events = ArrayList<HikeEvent>()
    private var nx = 0.0; private var ny = 0.0; private var next = T0; private var steps = 0.0; private var lastNoise = T0
    private val left = pauses.toMutableList(); private var pausing = 0.0; private var off = false
    val log = ArrayList<SimFix>()
    var alarmAt = -1L

    fun run(untilS: Double = truth.length, onTick: (Sim) -> Unit = {}): Sim {
        while (s < untilS - 0.01) {
            step(); onTick(this)
        }
        return this
    }

    fun idle(sec: Double) { pausing += sec; val end = t + (sec * 1000).toLong(); while (t < end) step() }

    private fun step() {
        t += 1000
        if (pausing > 0) pausing -= 1 else {
            left.firstOrNull()?.let { if (s >= it.first) { pausing = it.second; left.removeAt(0) } }
            val i = truth.indexAt(s)
            s = min(truth.length, s + tobler(truth.slope(i)) * factor * (0.9 + 0.2 * rnd.nextDouble()))
            steps += 1.7
        }
        if (useSteps && (t - T0) % 60_000 == 0L) HikeEvent.Steps(t, steps.toInt()).let { engine.event(it); events += it }
        val isOff = gpsOff != null && s in gpsOff
        if (isOff != off) { off = isOff; HikeEvent.Gps(t, !off).let { engine.event(it); events += it }; if (!off) next = t }
        if (!off && t >= next) {
            val dt = (t - lastNoise) / 1000.0; val k = exp(-dt / 60); lastNoise = t
            nx = nx * k + rnd.nextGaussian() * noise * sqrt(1 - k * k); ny = ny * k + rnd.nextGaussian() * noise * sqrt(1 - k * k)
            val p = truth.at(s); var dx = nx; var dy = ny
            if (fixes in jumps) { dx += 180.0; dy += 140.0 }
            val f = Fix(t, p.lat + dy / M_PER_DEG, p.lon + dx / (M_PER_DEG * cos(Math.toRadians(p.lat))), Double.NaN, noise + 3)
            fixes++; raw += f
            if (engine.fix(f)) { alarms++; if (alarmAt < 0) alarmAt = t }
            log += SimFix(f, s)
            next = t + engine.nextIntervalSec(false) * 1000L
        }
        maxErr = max(maxErr, abs(engine.positionAt(t) - s))
    }

    fun finish() { HikeEvent.End(t).let { engine.event(it); events += it } }
    val hours get() = (t - T0) / 3.6e6

    companion object { const val T0 = 1_798_009_200_000L } // 23 dicembre 2026, 07:00 UTC
}

/** Grafo sintetico nello stesso formato binario prodotto da tools/build_map.py. */
fun testGraph(ways: List<List<Pt>>, marks: Map<Int, String> = emptyMap()): TrailGraph {
    val key = { p: Pt -> Math.round(p.lat * 1e6) to Math.round(p.lon * 1e6) }
    val use = HashMap<Pair<Long, Long>, Int>()
    for (w in ways) { w.forEach { use.merge(key(it), 1, Int::plus) }; use.merge(key(w.first()), 1, Int::plus); use.merge(key(w.last()), 1, Int::plus) }
    val ids = LinkedHashMap<Pair<Long, Long>, Int>(); val np = ArrayList<Pt>()
    fun node(p: Pt) = ids.getOrPut(key(p)) { np += p; np.size - 1 }
    class E(val a: Int, val b: Int, val p: List<Pt>, val sym: Int)
    val es = ArrayList<E>(); val strs = ArrayList<String>()
    ways.forEachIndexed { wi, w ->
        val sym = marks[wi]?.let { strs += it; strs.size - 1 } ?: -1
        var st = 0
        for (i in 1 until w.size) if (use[key(w[i])]!! > 1 || i == w.size - 1) { val q = w.subList(st, i + 1); es += E(node(q.first()), node(q.last()), q, sym); st = i }
    }
    val lat0 = np.minOf { it.lat } - 0.05; val lon0 = np.minOf { it.lon } - 0.05; val cell = 0.005
    val gw = 60; val gh = 60
    val cells = Array(gw * gh) { sortedSetOf<Int>() }
    es.forEachIndexed { k, e -> for (p in resample(e.p, 50.0)) cells[((p.lat - lat0) / cell).toInt() * gw + ((p.lon - lon0) / cell).toInt()] += k }
    val inc = Array(np.size) { ArrayList<Int>() }
    es.forEachIndexed { k, e -> inc[e.a] += k * 2; inc[e.b] += k * 2 + 1 }
    val raw = strs.map { it.toByteArray() }
    val b = ByteBuffer.allocate(4_000_000).order(ByteOrder.LITTLE_ENDIAN)
    fun e7(v: Double) = Math.round(v * 1e7).toInt()
    b.put("CRZG".toByteArray()); listOf(1, np.size, es.size, es.sumOf { it.p.size }, gw, gh, cells.sumOf { it.size }, raw.size, raw.sumOf { it.size }, e7(lat0), e7(lon0), e7(cell)).forEach { b.putInt(it) }
    np.forEach { b.putInt(e7(it.lat)) }; np.forEach { b.putInt(e7(it.lon)) }
    var c = 0; b.putInt(0); inc.forEach { c += it.size; b.putInt(c) }; inc.forEach { l -> l.forEach { b.putInt(it) } }
    es.forEach { b.putInt(it.a) }; es.forEach { b.putInt(it.b) }
    c = 0; b.putInt(0); es.forEach { c += it.p.size; b.putInt(c) }
    es.forEach { b.putFloat(polylineLength(it.p).toFloat()) }
    repeat(2) { es.forEach { b.put(0) }; while (b.position() % 4 != 0) b.put(0) }
    es.forEach { b.putInt(it.sym) }; es.forEach { b.putInt(-1) }
    es.forEach { e -> e.p.forEach { b.putInt(e7(it.lat)) } }; es.forEach { e -> e.p.forEach { b.putInt(e7(it.lon)) } }
    c = 0; b.putInt(0); cells.forEach { c += it.size; b.putInt(c) }; cells.forEach { s -> s.forEach { b.putInt(it) } }
    c = 0; b.putInt(0); raw.forEach { c += it.size; b.putInt(c) }; raw.forEach { b.put(it) }
    b.flip()
    return TrailGraph(b)
}
