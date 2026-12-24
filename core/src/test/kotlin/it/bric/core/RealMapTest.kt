package it.bric.core

import java.io.File
import kotlin.test.*

/** Prove sul pacchetto vero della Liguria; saltate se BRIC_DATA non è impostata. */
class RealMapTest {
    private val dir = System.getenv("BRIC_DATA")?.let { File(it, "out/liguria") }?.takeIf { File(it, "liguria.graph").exists() }

    @Test fun `Punta Martin e monte di Portofino`() {
        val d = dir ?: return println("Mappa reale assente: prova saltata")
        val g = TrailGraph(File(d, "liguria.graph")); val dem = Dem(File(d, "liguria.dem")); val pois = PoiIndex.read(File(d, "liguria.poi").inputStream())
        for (q in listOf("Punta Martin", "Monte di Portofino", "Monte Antola", "Monte Beigua")) { val p = pois.search(q).first(); println("${p.name} OSM ${p.ele} m, modello ${dem.at(p.lat, p.lon).toInt()} m") }
        val rb = RouteBuilder(g, dem, pois)
        // Camogli San Rocco -> Batterie -> San Fruttuoso, tracciato grossolano come una route a punti radi
        val coarse = listOf("San Rocco", "San Fruttuoso").map { q -> pois.search(q, 50).first { it.lat in 44.30..44.35 && it.lon in 9.13..9.20 }.let { println("$q -> ${it.name} ${it.lat} ${it.lon}"); Pt(it.lat, it.lon) } }
        val t = System.nanoTime(); val b = rb.build("San Fruttuoso", listOf(coarse), MatchParams.SPARSE); val ms = (System.nanoTime() - t) / 1e6
        val r = b.route
        println("San Fruttuoso: ${r.length.toInt()} m, +${r.ascent.toInt()} -${r.descent.toInt()}, agganciato ${(b.matchedShare * 100).toInt()}%, bivi ${r.junctions.size}, segnavia ${r.marks.map { it.osmc }.distinct()}, punti ${r.pois.map { it.type }.distinct()}, ${ms.toInt()} ms")
        println("tempo ${(TimeProfile(r, PaceModel()).total / 60).toInt()} min")
        assertTrue(b.matchedShare > 0.9)
        // tappe toccate sulla mappa, anche lontane fra loro
        fun stop(q: String) = pois.search(q).first().let { Piece.Stop(Pt(it.lat, it.lon), it.name) }
        val t3 = System.nanoTime(); val c = rb.compose("tappe", listOf(Piece.Stop(coarse[0]), stop("Monte di Portofino"), Piece.Stop(coarse[1]), Piece.Stop(coarse[0]))); val m3 = (System.nanoTime() - t3) / 1e6
        println("tappe: ${c.route!!.length.toInt()} m, agganciato ${(c.matchedShare * 100).toInt()}%, ${m3.toInt()} ms"); assertTrue(c.matchedShare > .95); assertTrue(c.route.closed)
        val t4 = System.nanoTime(); val l = rb.compose("lungo", listOf(stop("Monte Beigua"), stop("Monte Antola"))); println("Beigua-Antola: ${l.route!!.length.toInt()} m, agganciato ${(l.matchedShare * 100).toInt()}%, ${((System.nanoTime() - t4) / 1e6).toInt()} ms"); assertTrue(l.matchedShare > .95)
        // GPX rumoroso ricavato dal percorso: deve riagganciarsi con la stessa lunghezza
        val rnd = java.util.Random(1); var nx = 0.0; var ny = 0.0
        val noisy = resample(r.points(), 12.0).map { nx = nx * 0.9 + rnd.nextGaussian() * 2.5; ny = ny * 0.9 + rnd.nextGaussian() * 2.5; Pt(it.lat + ny / M_PER_DEG, it.lon + nx / M_PER_DEG / 0.71) }
        val t2 = System.nanoTime(); val b2 = rb.build("rumore", listOf(noisy)); println("riaggancio ${b2.route.length.toInt()} m, scoperti ${b2.route.unmatched.size}, ${((System.nanoTime() - t2) / 1e6).toInt()} ms")
        assertEquals(r.length, b2.route.length, r.length * 0.05)
        // stima dei rilevamenti con i bivi reali
        for (m in GpsMode.entries) { val s = Sim(r, HikeEngine(r, PaceModel(), Sim.T0, m, dem)).run(r.length * 0.95); println("${m.label}: ${(s.fixes / s.hours).toInt()}/ora, errore max ${s.maxErr.toInt()} m, allarmi ${s.alarms}") }
    }
}
