package it.bric.app

import it.bric.core.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Stile completato sul telefono e tocchi sulla mappa in Esplora. */
class MapStyleTest {
    private val zone = MapData(Pack(1, "t", "T", "1", listOf(7.0, 43.0, 10.0, 45.0), listOf("t.pmtiles", "t-rilievo.pmtiles", "t.graph", "t.dem", "t.poi").map { PackFile(it, 1, "") }, ""), File("/maps/t"))

    @Test fun `stile con e senza zona`() {
        for (n in listOf("light", "dark")) { val js = File("src/main/assets/style-$n.json").readText()
            for ((w, z) in listOf("/w/mondo.pmtiles" to zone, "/w/mondo.pmtiles" to null, null to zone, null to null)) {
                val s = mapStyle(js, w, z); assertFalse(s, s.contains(Regex("\\{[A-Z]+\\}"))); assertFalse(s.contains("null"))
                val o = Json.parseToJsonElement(s).jsonObject; val src = o["sources"]!!.jsonObject.keys
                assertEquals(w != null, "world" in src); assertEquals(z != null, "map" in src && "relief" in src)
                val l = o["layers"]!!.jsonArray.map { it.jsonObject }; assertTrue(l.isNotEmpty()); for (x in l) x["source"]?.let { assertTrue(it.jsonPrimitive.content in src) }
                assertEquals(l.size, l.map { it["id"] }.distinct().size)
                val ids = l.map { it["id"]!!.jsonPrimitive.content }; if (w != null && z != null) assertTrue(ids.indexOf("world-land") < ids.indexOf("cover") && ids.indexOf("cover") < ids.indexOf("land-wood"))
            } }
    }

    @Test fun `tocchi, tappe aggiunte, scelte, spostate e inserite`() {
        fun p(x: Double, y: Double) = Pt(44.0 + y / 111195, 9.0 + x / 111195 / Math.cos(Math.toRadians(44.0)))
        val rb = RouteBuilder(null, null, PoiIndex.EMPTY); fun make(l: List<Piece>) = rb.compose("x", l)
        fun at(q: Piece) = (q as Piece.Stop).p
        var l: List<Piece> = emptyList(); l = tapSketch(l, make(l), null, p(0.0, 0.0), 5.0).first; l = tapSketch(l, make(l), null, p(2000.0, 0.0), 5.0).first; assertEquals(2, l.size)
        // sul tracciato: tappa inserita in mezzo e già scelta; il tocco dopo la sposta
        val (ins, sel) = tapSketch(l, make(l), null, p(1000.0, 20.0), 5.0); assertEquals(3, ins.size); assertEquals(1, sel)
        val (mv, no) = tapSketch(ins, make(ins), sel, p(1000.0, 800.0), 5.0); assertNull(no); assertEquals(p(1000.0, 800.0), at(mv[1])); assertEquals(3, mv.size)
        assertEquals(2, tapSketch(mv, make(mv), null, p(2010.0, 10.0), 5.0).second); assertNull(tapSketch(mv, make(mv), 2, p(2010.0, 10.0), 5.0).second)
        assertEquals(4, tapSketch(mv, make(mv), null, p(3000.0, 900.0), 5.0).first.size)
    }

    @Test fun `la mappa del mondo è inclusa`() {
        val f = File("src/main/assets/mondo.pmtiles"); assertTrue(f.length() > 1_000_000); assertEquals("PMTiles", f.inputStream().use { String(it.readNBytes(7)) })
    }

    @Test fun `italiano e inglese hanno gli stessi testi`() {
        fun keys(d: String) = Regex("<string name=\"(\\w+)\">(.*?)</string>").findAll(File("src/main/res/$d/strings.xml").readText()).associate { m -> m.groupValues[1] to Regex("%\\d\\$\\w").findAll(m.groupValues[2]).map { it.value }.sorted().toList() }
        assertEquals(keys("values"), keys("values-it"))
    }
}
