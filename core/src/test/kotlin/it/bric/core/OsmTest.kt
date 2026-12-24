package it.bric.core

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Dati OSM tradotti nei formati letti dall'app. */
class OsmTest {
    private val box = Box(9.0, 44.0, 9.1, 44.1)
    private fun le(f: (java.io.OutputStream) -> Unit) = ByteBuffer.wrap(ByteArrayOutputStream().also(f).toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
    private fun ll(vararg p: Pair<Double, Double>) = p.map { OsmLL(it.first, it.second) }

    @Test fun `grafo con incrocio e segnavia`() {
        val d = Osm.read("""{"version":0.6,"elements":[
          {"type":"way","id":1,"nodes":[1,2,3],"geometry":[{"lat":44.05,"lon":9.02},{"lat":44.05,"lon":9.03},{"lat":44.05,"lon":9.04}],"tags":{"highway":"path","name":"A","sac_scale":"mountain_hiking"}},
          {"type":"way","id":2,"nodes":[4,2],"geometry":[{"lat":44.04,"lon":9.03},{"lat":44.05,"lon":9.03}],"tags":{"highway":"track"}},
          {"type":"way","id":3,"nodes":[5,6],"geometry":[{"lat":44.04,"lon":9.05},{"lat":44.05,"lon":9.05}],"tags":{"highway":"path","access":"private"}},
          {"type":"relation","id":9,"members":[{"type":"way","ref":1,"role":""}],"tags":{"route":"hiking","osmc:symbol":"red:white:red_bar","ref":"5"}}]}""".byteInputStream())
        val g = TrailGraph(le { Osm.graph(Osm.marks(d), box, it) }); assertEquals(3, g.edges); assertEquals(4, g.nodes)
        val x = (0 until g.nodes).first { g.degree(it) == 3 }; assertEquals(9.03, g.nodeLon(x), 1e-6); assertEquals("red:white:red_bar\t5\t\t", g.marks(0)); assertEquals("", g.marks(2)); assertEquals(2, g.sac(0)); assertEquals("A", g.name(1)); assertEquals(1, g.cls(2))
        assertTrue(g.near(44.05, 9.035, 20.0).contains(1)); assertEquals(Pt(44.05, 9.03).distTo(Pt(44.05, 9.04)), g.len(1), .5)
    }
    @Test fun `risposta tronca rifiutata`() { assertThrows(Osm.Incomplete::class.java) { Osm.read("""{"elements":[],"remark":"runtime error: Query timed out"}""".byteInputStream()) } }

    @Test fun `quote lette come scritte`() { val g = Grid(box, { _, _ -> IntArray(65536) { val v = 32768 + 700; (v shr 8 shl 16) or (v and 255 shl 8) or 128 } }, false); val d = Dem(le(g::write)); for (la in listOf(44.001, 44.05, 44.099)) assertEquals(700.5, d.at(la, 9.05), .01); assertTrue(d.at(44.2, 9.05).isNaN()) }

    private fun wet(t: List<List<DoubleArray>>, la: Double, lo: Double) = t.any { p -> TileMaker.inside(p[0], mercX(lo), mercY(la)) && p.drop(1).none { TileMaker.inside(it, mercX(lo), mercY(la)) } }
    @Test fun `il mare sta a destra della costa`() { val m = TileMaker(box); val north = ll(43.9 to 9.05, 44.05 to 9.06, 44.2 to 9.05); val isl = ll(44.02 to 9.08, 44.02 to 9.09, 44.03 to 9.09, 44.03 to 9.08, 44.02 to 9.08)
        val a = m.sea(listOf(north, isl)); assertTrue(wet(a, 44.05, 9.09)); assertFalse(wet(a, 44.05, 9.01)); assertFalse("isola", wet(a, 44.025, 9.085))
        val b = m.sea(listOf(north.reversed())); assertFalse(wet(b, 44.05, 9.09)); assertTrue(wet(b, 44.05, 9.01))
        val c = m.sea(listOf(isl)); assertTrue(wet(c, 44.05, 9.01)); assertFalse(wet(c, 44.025, 9.085)); assertTrue("costa incompleta", m.sea(listOf(ll(43.9 to 9.05, 44.05 to 9.06))).isEmpty())
        // promontorio: la costa entra ed esce dallo stesso lato
        val p = m.sea(listOf(ll(44.2 to 9.07, 44.05 to 9.05, 44.2 to 9.03).reversed())); assertTrue(wet(p, 44.02, 9.05)); assertTrue(wet(p, 44.09, 9.01)); assertFalse(wet(p, 44.09, 9.05)) }

    @Test fun `curve di livello chiuse attorno a una cima`() { val g = Grid(box, { _, _ -> null }, false); for (y in 0 until g.h) for (x in 0 until g.w) g.z[y * g.w + x] = (520 - Math.hypot(x - 180.0, y - 180.0) * 4).toFloat()
        val l = TileMaker.isolines(g, 50); val c = l.filter { it.first == 400 }; assertEquals(1, c.size); val p = c[0].second; assertEquals(p[0], p[p.size - 2], 1e-12); assertTrue(l.all { it.first % 50 == 0 }) }

    @Test fun `identificativi delle tile`() { assertEquals(listOf(0L, 1L, 2L, 3L, 4L, 5L), listOf(TileMaker.tileId(0, 0, 0), TileMaker.tileId(1, 0, 0), TileMaker.tileId(1, 0, 1), TileMaker.tileId(1, 1, 1), TileMaker.tileId(1, 1, 0), TileMaker.tileId(2, 0, 0))); assertEquals(19078479L, TileMaker.tileId(12, 3423, 1763)) }

    /** Area vera: BRIC_AREA contiene 0..3.json e z12/x-y.png; scrive il pacchetto in out/. */
    @Test fun `area vera`() {
        val d = System.getenv("BRIC_AREA")?.let(::File); assumeTrue(d != null && File(d, "box.txt").exists()); val (w, s, e, n) = File(d!!, "box.txt").readText().trim().split(",").map { it.toDouble() }; val b = Box(w, s, e, n); val o = File(d, "out").apply { mkdirs() }
        val t0 = System.nanoTime(); fun ms() = (System.nanoTime() - t0) / 1_000_000
        fun doc(i: Int) = File(d, "$i.json").inputStream().use(Osm::read)
        val t = TileMaker(b); val ways = Osm.marks(doc(0)); val ne = File(o, "a.graph").outputStream().use { Osm.graph(ways, b, it) }; t.ways(ways); val pts = Osm.points(doc(1)); t.points(pts); File(o, "a.poi").outputStream().use { Osm.writePoints(pts, it) }; t.background(doc(2), doc(3)); println("    archi $ne, punti ${pts.size}, ${ms()} ms")
        val g = Grid(b, { x, y -> javax.imageio.ImageIO.read(File(d, "z12/$x-$y.png")).let { it.getRGB(0, 0, 256, 256, null, 0, 256) } }, t.hasSea); File(o, "a.dem").outputStream().use(g::write); t.contours(g); println("    quote e curve ${ms()} ms"); File(o, "a.pmtiles").outputStream().use(t::write); println("    tile ${ms()} ms"); File(o, "a-rilievo.pmtiles").outputStream().use { TileMaker.relief(g, it) }
        println("    ${Osm.nameFor(pts, (s + n) / 2, (w + e) / 2)}: ${o.listFiles()!!.sortedBy { it.name }.joinToString { "${it.name} ${it.length() / 1000} kB" }}, ${ms()} ms, mare ${t.hasSea}")
        val gr = TrailGraph(File(o, "a.graph")); val dem = Dem(File(o, "a.dem")); val pi = PoiIndex.read(File(o, "a.poi").inputStream()); assertTrue(gr.edges > 100)
        val pk = pi.all.filter { it.type == PoiType.PEAK }.mapNotNull { p -> p.ele.toDoubleOrNull()?.let { dem.at(p.lat, p.lon) - it } }.filter { !it.isNaN() }.sorted(); println("    cime ${pk.size}, scarto mediano ${pk.getOrNull(pk.size / 2)}")
        File(d, "rif").takeIf { it.exists() }?.let { r -> val f = r.listFiles()!!; val rg = TrailGraph(f.first { it.name.endsWith(".graph") }); val rd = Dem(f.first { it.name.endsWith(".dem") })
            fun km(g: TrailGraph) = (0 until g.edges).filter { g.nodeLat(g.from(it)) in s + .01..n - .01 && g.nodeLon(g.from(it)) in w + .01..e - .01 }.let { l -> listOf(l.sumOf { g.len(it) }, l.filter { g.marks(it).isNotEmpty() }.sumOf { g.len(it) }).map { (it / 1000).toInt() } }
            val df = (0 until 20000).mapNotNull { i -> val la = s + .01 + (n - s - .02) * (i % 141) / 141; val lo = w + .01 + (e - w - .02) * (i / 141) / 141; (dem.at(la, lo) - rd.at(la, lo)).takeIf { !it.isNaN() } }.sorted()
            println("    km totali e segnati: area ${km(gr)}, pacchetto ${km(rg)}; quote rispetto al pacchetto: mediana ${df[df.size / 2]}, 5-95% ${df[df.size / 20]}..${df[df.size * 19 / 20]}") }
    }
}
