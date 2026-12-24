package it.bric.core

import java.time.LocalDate
import kotlin.math.abs
import kotlin.test.*

class UnitTest {
    @Test fun `gpx di vario tipo`() {
        val head = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><gpx version=\"1.1\" xmlns=\"http://www.topografix.com/GPX/1/1\">"
        val g = Gpx.parse((head + "<metadata><name>Parco</name></metadata><trk><name>Anello &amp; mare</name><trkseg><trkpt lat=\"44.1\" lon=\"8.9\"><ele>12,5</ele></trkpt><trkpt lat=\"44.2\" lon=\"8.9\"/></trkseg><trkseg><trkpt lat=\"44.3\" lon=\"8.9\"/><trkpt lat=\"44.4\" lon=\"8.9\"/></trkseg></trk></gpx>").toByteArray())
        assertEquals("Anello & mare", g.name); assertEquals(2, g.segments.size); assertEquals(12.5, g.segments[0][0].ele); assertFalse(g.hasElevation)
        val r = Gpx.parse((head + "<rte><rtept lat=\"44.1\" lon=\"8.9\"/><rtept lat=\"44.2\" lon=\"8.9\"/></rte></gpx>").toByteArray()); assertTrue(r.isRoute)
        assertFailsWith<GpxException> { Gpx.parse("<html><body>404</body></html>".toByteArray()) }
        assertFailsWith<GpxException> { Gpx.parse((head + "</gpx>").toByteArray()) }
        assertFailsWith<GpxException> { Gpx.parse(ByteArray(0)) }
        // file troncato e codifica dichiarata male
        assertEquals(2, Gpx.parse((head + "<trk><trkseg><trkpt lat=\"44.1\" lon=\"8.9\"/><trkpt lat=\"44.2\" lon=\"8.9\"/><trkpt la").toByteArray()).segments[0].size)
        val latin = (head + "<trk><name>Città</name><trkseg><trkpt lat=\"44.1\" lon=\"8.9\"/><trkpt lat=\"44.2\" lon=\"8.9\"/></trkseg></trk></gpx>").toByteArray(Charsets.ISO_8859_1)
        assertEquals("Città", Gpx.parse(latin).name)
        assertEquals(1, Gpx.parse("\uFEFF$head<trk><trkseg><trkpt lat=\"44.1\" lon=\"8.9\"/><trkpt lat=\"44.2\" lon=\"8.9\"/></trkseg></trk></gpx>".toByteArray()).segments.size)
    }

    @Test fun `gpx scritto e riletto con dati Bric`() {
        val r = Shapes.loop(); val js = BricJson.encodeToString(Route.serializer(), r)
        val g = Gpx.parse(Gpx.write("A <b> & \"c\"", listOf(r.points()), bricJson = js).toByteArray())
        assertEquals("A <b> & \"c\"", g.name); val r2 = BricJson.decodeFromString(Route.serializer(), g.bricJson!!)
        assertEquals(r.length, r2.length); assertEquals(r.ascent, r2.ascent)
        val d = Gpx.parse("<gpx xmlns:bric=\"x\"><extensions><bric:dedica><bric:titolo>Per te</bric:titolo><bric:testo>Ciao\nmare</bric:testo><bric:firma>N</bric:firma></bric:dedica></extensions></gpx>".toByteArray())
        assertEquals("Ciao\nmare", d.dedication!!.text)
    }

    @Test fun tramonto() {
        // Genova, 21 dicembre 2026: tramonto attorno alle 16:48; 21 giugno attorno alle 21:13
        fun hm(d: LocalDate) = Sun.event(d, 44.41, 8.93, true)!!.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.of("Europe/Rome")).toLocalTime().let { t -> t.hour * 60 + t.minute } }
        println("tramonti: ${hm(LocalDate.of(2026, 12, 21))} ${hm(LocalDate.of(2026, 6, 21))}")
        assertTrue(abs(hm(LocalDate.of(2026, 12, 21)) - (16 * 60 + 48)) <= 4); assertTrue(abs(hm(LocalDate.of(2026, 6, 21)) - (21 * 60 + 13)) <= 4)
    }

    @Test fun segnavia() {
        assertEquals("triangle", Osmc.parse("red:white:red_triangle")!!.fore[0].second)
        Osmc.parse("red:white::⸫:red")!!.let { assertEquals("⸫", it.text); assertEquals("red", it.textColor); assertTrue(it.fore.isEmpty()) }
        Osmc.parse("red:red:white_stripe:AV:black")!!.let { assertEquals("AV", it.text); assertEquals("stripe", it.fore[0].second); assertEquals("red", it.background) }
        assertNull(Osmc.parse("")); assertEquals("red:white:red_dot_x2", Osmc.fromText("due pallini rossi")); assertEquals("red:white:red_triangle_line", Osmc.fromText("Triangolo rosso vuoto"))
        assertNull(Osmc.fromText("unmarked"))
    }

    @Test fun dislivello() {
        assertEquals(100.0 to 100.0, climb(doubleArrayOf(0.0, 50.0, 48.0, 100.0, 60.0, 62.0, 0.0)))
        assertEquals(0.0 to 0.0, climb(doubleArrayOf(0.0, 2.0, 0.0, 2.0, 0.0)))
    }

    private val main = (0..60).map { xy(it * 50.0, 0.0) }
    private val cross = (0..40).map { xy(1500.0, -1000 + it * 50.0) }
    private val par = listOf(xy(500.0, 0.0)) + (0..20).map { xy(550.0 + it * 45, 45.0) } + xy(1500.0, 0.0)

    @Test fun `tappe, sentieri e matita insieme`() {
        // due collegamenti fra gli estremi: il sentiero dritto e uno più lungo a nord
        val nord = listOf(xy(0.0, 0.0), xy(0.0, 600.0), xy(3000.0, 600.0), xy(3000.0, 0.0)); val isola = (0..10).map { xy(it * 50.0, 3000.0) }
        val rb = RouteBuilder(testGraph(listOf(main, nord, isola)), Shapes.dem, PoiIndex.EMPTY)
        fun s(x: Double, y: Double) = Piece.Stop(xy(x, y))
        val a = rb.compose("x", listOf(s(100.0, 40.0), s(2990.0, -30.0))); assertEquals(2890.0, a.route!!.length, 15.0); assertEquals(1.0, a.matchedShare); assertTrue(a.route.unmatched.isEmpty())
        // la tappa intermedia sposta il percorso sull'altro sentiero
        val b = rb.compose("x", listOf(s(100.0, 40.0), s(1500.0, 610.0), s(2990.0, -30.0))); assertEquals(4290.0, b.route!!.length, 30.0); assertEquals(3, b.ends.size); assertEquals(0.0, b.ends[0]); assertEquals(b.route.length, b.ends[2], 1.0); assertTrue(b.ends[1] in 2100.0..2300.0)
        // ritorno alla partenza: anello chiuso
        assertTrue(rb.compose("x", listOf(s(10.0, 0.0), s(2990.0, 0.0), s(1500.0, 600.0), s(10.0, 0.0))).route!!.closed)
        // sentiero non collegato e punto lontano da tutto: linea retta segnalata
        val c = rb.compose("x", listOf(s(100.0, 0.0), s(200.0, 3000.0))); assertEquals(1, c.route!!.unmatched.size); assertTrue(c.matchedShare < .1)
        assertEquals(1, rb.compose("x", listOf(s(100.0, 0.0), s(1000.0, 1500.0), s(2000.0, 0.0))).route!!.unmatched.size)
        // tappa, tratto di matita, tappa
        val d = rb.compose("x", listOf(s(0.0, 0.0), Piece.Stroke((0..20).map { xy(1000.0 + it * 25, 15.0) }, 25.0), s(2500.0, 0.0))); assertEquals(2500.0, d.route!!.length, 60.0); assertEquals(1.0, d.matchedShare)
        assertNull(rb.compose("x", listOf(s(0.0, 0.0))).route); assertNull(rb.compose("x", emptyList()).route)
        // senza mappa: linee rette, nessun errore
        assertEquals(0.0, RouteBuilder(null, null, PoiIndex.EMPTY).compose("x", listOf(s(0.0, 0.0), s(1000.0, 0.0))).matchedShare)
    }

    @Test fun `aggancio, sentiero parallelo e incrocio`() {
        val g = testGraph(listOf(main, cross, par), mapOf(0 to "red:white:red_dot\t1\tSentiero"))
        val rnd = java.util.Random(3)
        val gpx = (0..100).map { xy(it * 30.0 + rnd.nextGaussian() * 6, rnd.nextGaussian() * 7) }
        val b = RouteBuilder(g, Shapes.dem, PoiIndex.EMPTY).build("x", listOf(gpx))
        assertTrue(b.route.unmatched.isEmpty()); assertEquals(3000.0, b.route.length, 60.0); assertTrue(b.route.junctions.isNotEmpty())
        assertEquals("red:white:red_dot", b.route.marks[0].osmc); assertTrue(b.route.points().all { abs((it.lat - 44.45) * M_PER_DEG) < 2 })
    }

    @Test fun `gpx con tratto assente dalla mappa`() {
        val g = testGraph(listOf(main.take(21), main.drop(35), cross))
        val b = RouteBuilder(g, Shapes.dem, PoiIndex.EMPTY).build("x", listOf((0..100).map { xy(it * 30.0, 4.0) }))
        assertEquals(1, b.route.unmatched.size); assertEquals(700.0, b.route.unmatched[0].length, 160.0)
        assertTrue(b.route.accepted().unmatched.isEmpty()); assertEquals(3000.0, b.route.length, 80.0)
    }

    @Test fun `andata e ritorno agganciato non si accorcia`() {
        val g = testGraph(listOf(main)); val o = (0..50).map { xy(it * 30.0, 3.0) }
        assertEquals(3000.0, RouteBuilder(g, Shapes.dem, PoiIndex.EMPTY).build("x", listOf(o + o.asReversed())).route.length, 80.0)
    }

    @Test fun `variante con la matita e annullamento`() {
        val g = testGraph(listOf(main, cross, par)); val rb = RouteBuilder(g, Shapes.dem, PoiIndex.EMPTY)
        val r = rb.build("x", listOf((0..100).map { xy(it * 30.0, 0.0) })).route; val before = r.length
        val v = rb.variant(r, 300.0, listOf(xy(520.0, 30.0), xy(1000.0, 60.0), xy(1450.0, 40.0), xy(1510.0, 5.0)), MatchParams.pencil(35.0)).route
        assertTrue(v.points().any { (it.lat - 44.45) * M_PER_DEG > 40 }); assertEquals(300.0, v.nearest(r.at(300.0).lat, r.at(300.0).lon).first, 5.0)
        assertEquals(r.lat.last(), v.lat.last(), 1e-6); assertEquals(before, r.length); assertTrue(compareRoutes(r, v, 300.0, PaceModel()).distance in 0.0..250.0)
    }

    @Test fun `passaggi multipli per la correzione manuale`() {
        val r = Shapes.laps(8); val p = r.at(450.0); assertEquals(16, r.passes(p.lat, p.lon).size)
    }
}
