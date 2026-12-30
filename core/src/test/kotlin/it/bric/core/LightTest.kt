package it.bric.core

import java.io.File
import java.time.LocalDate
import kotlin.math.*
import kotlin.test.*

class LightTest {
    private val day = LocalDate.of(2026, 12, 30); private val noon = day.toEpochDay() * 86_400_000L + 11 * 3_600_000L
    private fun world(z: (Double, Double) -> Double) = object : Elevation { override fun at(lat: Double, lon: Double) = z((lon - 8.95) * M_PER_DEG * cos(Math.toRadians(44.45)), (lat - 44.45) * M_PER_DEG) }
    private fun route(d: Elevation) = RouteBuilder(null, d, PoiIndex.EMPTY).build("x", listOf(listOf(xy(0.0, 0.0), xy(0.0, 800.0))), snap = false).route

    @Test fun `posizione del sole coerente con alba e tramonto`() {
        for (d in listOf(day, LocalDate.of(2026, 6, 21), LocalDate.of(2026, 3, 20))) for (set in listOf(true, false)) {
            val (az, el) = Sun.position(Sun.event(d, 46.47, 13.67, set)!!, 46.47, 13.67)
            assertEquals(-0.27, el, 0.12, "$d $set"); assertTrue(if (set) az in 230.0..310.0 else az in 50.0..130.0) }
        // mezzogiorno solare del 30 dicembre a 46,47° N: 90 - 46,47 - 23,15
        val top = (0..1440).map { Sun.position(noon - 12 * 3_600_000L + it * 60_000L, 46.47, 13.67) }.maxBy { it.second }
        assertEquals(20.4, top.second, 0.15); assertEquals(180.0, top.first, 0.5)
    }

    @Test fun `in pianura il sole effettivo è quello dell'almanacco`() {
        val d = world { _, _ -> 100.0 }; val (a, b) = Light(route(d), d).sun(400.0, noon)!!
        assertEquals(0.0, (b - Sun.event(day, 44.45, 8.95, true)!!) / 60_000.0, 4.0); assertEquals(0.0, (a - Sun.event(day, 44.45, 8.95, false)!!) / 60_000.0, 4.0)
    }

    @Test fun `una cresta a ovest anticipa il tramonto`() {
        // muro alto 900 m a 5 km: 10,2 gradi verso ovest, meno in obliquo
        val d = world { x, _ -> if (x in -5300.0..-5000.0) 1000.0 else 100.0 }; val l = Light(route(d), d); val b = l.sun(400.0, noon)!!.second
        val (az, el) = Sun.position(b, 44.45, 8.95)
        assertEquals(Math.toDegrees(atan(898.0 / (5000 / abs(sin(Math.toRadians(az)))))), el + 0.27, 0.6)
        assertTrue(Sun.event(day, 44.45, 8.95, true)!! - b > 45 * 60_000); assertEquals(Sky.SHADE, l.at(400.0, b + 20 * 60_000)); assertEquals(Sky.NIGHT, l.at(400.0, noon + 9 * 3_600_000L)); assertTrue(l.complete)
    }

    @Test fun `sotto una parete a sud d'inverno il sole non arriva`() {
        val d = world { _, y -> if (y < -300) 900.0 else 100.0 }; assertNull(Light(route(d), d).sun(0.0, noon))
    }

    @Test fun `quote mancanti dichiarate`() {
        val d = world { x, _ -> if (x < -2000) Double.NaN else 100.0 }; val l = Light(route(d), d); l.sun(400.0, noon); assertFalse(l.complete)
    }

    @Test fun `tratti di pendenza`() {
        val d = world { _, y -> if (y < 1000) 100.0 else if (y < 2000) 100 + (y - 1000) * 0.25 else 350.0 }
        val r = RouteBuilder(null, d, PoiIndex.EMPTY).build("x", listOf(listOf(xy(0.0, 0.0), xy(0.0, 3000.0))), snap = false).route
        val b = Metrics.slopes(r); assertEquals(0.0, b.first().from); assertEquals(r.length, b.last().to, 0.01); b.zipWithNext().forEach { (x, y) -> assertEquals(x.to, y.from, 0.01); assertNotEquals(x.k, y.k) }
        val steep = b.filter { it.k == 3 }.sumOf { it.to - it.from }; assertEquals(1000.0, steep, 120.0); assertEquals(3, b.maxOf { it.k })
        assertEquals(b.map { it.k }, Metrics.slopes(r.reversed()).map { it.k }.reversed())
        assertTrue(Metrics.bands(1000.0) { if ((it / 20).toInt() % 2 == 0) 0 else 1 }.all { it.to - it.from >= 60 })
    }

    @Test fun `luce su un percorso vero`() {
        val f = System.getenv("BRIC_DATA")?.let { File(it, "out/liguria/liguria.dem") }?.takeIf { it.exists() } ?: return
        val dem = Dem(f); val r = RouteBuilder(null, dem, PoiIndex.EMPTY).build("x", listOf((0..60).map { Pt(44.55 + it * 0.0008, 9.40 + 0.004 * sin(it / 6.0)) }), snap = false).route
        val t0 = System.nanoTime(); val l = Light(r, dem); val b = Metrics.light(r, l) { s -> noon + (s * 1200).toLong() }; val t1 = System.nanoTime(); val u = l.sun(r.length / 2, noon); val t2 = System.nanoTime()
        println("LUCE ${r.length.toInt()} m: ${(t1 - t0) / 1_000_000} ms, giornata ${(t2 - t1) / 1_000_000} ms, $b sole ${u?.let { java.util.Date(it.first).toString() + " - " + java.util.Date(it.second) }} pianura ${java.util.Date(Sun.sunset(noon, 44.57, 9.40)!!)} completa ${l.complete}")
    }
}
