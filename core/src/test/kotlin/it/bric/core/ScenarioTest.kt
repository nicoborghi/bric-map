package it.bric.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.test.*

/** Scenari della sezione 10.4 del brief, su più semi casuali. */
class ScenarioTest {
    private fun engine(r: Route?, pace: PaceModel = PaceModel(), mode: GpsMode = GpsMode.BALANCED) = HikeEngine(r, pace, Sim.T0, mode, Shapes.dem)
    private val seeds = 1L..12L

    @Test fun `percorso a 8, l'incrocio non fa saltare l'avanzamento`() {
        val r = Shapes.figure8()
        for (k in seeds) { val s = Sim(r, engine(r), seed = k, factor = 0.7 + 0.03 * k).run(r.length * 0.97)
            assertTrue(s.maxErr < 250, "seme $k: errore ${s.maxErr}"); assertEquals(0, s.alarms) }
    }

    @Test fun `andata e ritorno sullo stesso sentiero`() {
        val r = Shapes.outAndBack()
        for (k in seeds) { val e = engine(r); val s = Sim(r, e, seed = k, factor = 0.7 + 0.03 * k).run(r.length * 0.75)
            assertTrue(s.maxErr < 300, "seme $k: errore ${s.maxErr}")
            assertTrue(e.state(s.t).forward); assertTrue(abs(e.positionAt(s.t) - s.s) < 120) }
    }

    @Test fun `otto salite e discese con GPS spento per 2 giri, poi correzione manuale`() {
        val r = Shapes.laps(8); val lap = r.length / 8
        var good = 0
        for (k in seeds) {
            val e = engine(r); val s = Sim(r, e, seed = k, factor = 0.75 + 0.02 * k, gpsOff = lap * 2.2..lap * 4.2)
            s.run(lap * 4.6)
            // ipotesi plausibile: posizione fisica giusta e giro coerente col tempo trascorso
            val est = e.positionAt(s.t); val a = r.at(est); val b = r.at(s.s)
            assertTrue(a.distTo(b) < 150, "seme $k: ${a.distTo(b)}")
            if (abs(est - s.s) < 150) good++
            assertTrue(e.track.any { it.estimated })
            // l'utente sposta il punto sul giro giusto e da lì la stima lo rispetta
            e.event(HikeEvent.Here(s.t, s.s)); assertEquals(s.s, e.positionAt(s.t), 1.0)
            s.maxErr = 0.0; s.run(lap * 7.5)
            assertTrue(s.maxErr < 250, "seme $k dopo correzione: ${s.maxErr}")
        }
        println("8 ripetute, giro indovinato senza correzione: $good/${seeds.count()}")
        assertTrue(good >= 8)
    }

    @Test fun `correzione dal secondo al quarto giro prevale`() {
        val r = Shapes.laps(8); val lap = r.length / 8
        val e = engine(r); val truth = r.cut(lap * 2, r.length) // chi cammina è già due giri più avanti di quanto l'app creda
        val s = Sim(r, e, truth = truth).run(lap * 1.4)
        assertTrue(e.positionAt(s.t) < lap * 1.7)
        val before = e.stats(s.t).distance; val etaBefore = e.state(s.t).eta!!
        e.event(HikeEvent.Here(s.t, s.s + lap * 2))
        assertTrue(e.state(s.t).eta!! < etaBefore)
        assertEquals(before + 2 * lap, e.stats(s.t).distance, lap * 0.15)
        s.run(lap * 3); assertEquals(lap * 5, e.positionAt(s.t), 200.0)
    }

    @Test fun `anello non risulta completato all'inizio`() {
        val r = Shapes.loop()
        for (k in seeds) { val e = engine(r); val s = Sim(r, e, seed = k)
            s.idle(180.0); assertFalse(e.state(s.t).arrived)
            s.run(r.length * 0.9) { assertFalse(e.state(it.t).arrived) }
            s.run(); s.idle(120.0); assertTrue(e.state(s.t).arrived, "seme $k: arrivo non riconosciuto") }
    }

    @Test fun `partenza intermedia e giro al contrario`() {
        val r = Shapes.loop()
        for (k in seeds) {
            val m = r.startingAt(1500.0); assertEquals(r.length, m.length, 30.0)
            val s = Sim(m, engine(m), seed = k).run(m.length * 0.9); assertTrue(s.maxErr < 250)
            val e = engine(r); val v = Sim(r, e, truth = r.reversed(), seed = k).run(r.length * 0.4)
            assertFalse(e.state(v.t).forward, "seme $k: verso non riconosciuto")
            assertEquals(r.length - v.s, e.positionAt(v.t), 200.0); assertEquals(v.s, e.stats(v.t).distance, 250.0, "seme $k: strada mai fatta")
        }
    }

    @Test fun `verso invertito in cammino`() {
        for ((nome, r) in listOf("anello" to Shapes.loop(), "linea" to Shapes.route("linea", Shapes.line()))) for (k in seeds) for (at in listOf(0.0, 100.0, 1500.0)) {
            val e = engine(r); val s = Sim(r, e, truth = r.reversed(), seed = k)
            if (at > 0) s.run(at)
            // premuto quando il verso mostrato è ancora quello del file; altrimenti è già stato riconosciuto
            if (!e.forward) { assertEquals(r.length - s.s, e.positionAt(s.t), 250.0, "$nome $k $at"); continue }
            val ev = e.turnAround(s.t); e.event(ev); s.events += ev
            if (nome == "linea" && at == 0.0) continue // senza posizioni non si può sapere da che capo si parte
            assertTrue(e.forward); assertEquals(s.s, e.positionAt(s.t), 120.0, "$nome $k $at")
            s.maxErr = 0.0; s.run(); s.idle(120.0); s.finish()
            assertTrue(s.maxErr < 250, "$nome $k $at: ${s.maxErr}"); assertTrue(e.state(s.t).arrived, "$nome $k $at")
            assertEquals(r.length, e.stats(s.t).distance, r.length * 0.08, "$nome $k $at")
            val x = HikeEngine.replay(r, PaceModel(), Sim.T0, GpsMode.BALANCED, Shapes.dem, s.raw, s.events, learn = true)
            assertEquals(e.stats(s.t).distance, x.stats(s.t).distance, 1.0)
        }
    }

    @Test fun `sono qui non cambia il verso`() {
        val r = Shapes.loop(); val e = engine(r); val s = Sim(r, e, truth = r.reversed()).run(r.length * 0.4)
        assertFalse(e.forward); val d = e.stats(s.t).distance
        e.event(HikeEvent.Here(s.t, r.length - s.s - 300, e.forward))
        assertFalse(e.forward); assertEquals(d + 300, e.stats(s.t).distance, 120.0)
    }

    @Test fun `linea percorsa dalla fine senza dire niente`() {
        val r = Shapes.route("linea", Shapes.line())
        for (k in seeds) { val e = engine(r); val s = Sim(r, e, truth = r.reversed(), seed = k).run(r.length * 0.5)
            assertFalse(e.forward, "seme $k"); assertEquals(r.length - s.s, e.positionAt(s.t), 200.0); assertEquals(s.s, e.stats(s.t).distance, 250.0) }
    }

    @Test fun `correzione a posteriori prima di un'inversione`() {
        val r = Shapes.loop(); val e = engine(r); val s = Sim(r, e, truth = r.reversed()); s.events += e.turnAround(s.t + 600_000).also { }
        s.run(1200.0); s.finish()
        val ed = listOf(Edit.WasHere(Sim.T0 + 300_000, 300.0))
        val x = HikeEngine.replay(r, PaceModel(), Sim.T0, GpsMode.BALANCED, Shapes.dem, s.raw, s.events, ed)
        assertTrue(x.track.any { it.t == Sim.T0 + 300_000 && abs(it.s - 300) < 1 }, "punto indicato non rispettato")
    }

    @Test fun `la posizione vera si vede sempre`() {
        val r = Shapes.route("linea", Shapes.line()); val p = r.at(1000.0); val now = Sim.T0
        fun at(dx: Double, age: Long = 0) = whereAmI(Fix(now - age, p.lat, p.lon + dx / 79_000, Double.NaN, 8.0), now, r, 1000.0)
        at(5.0).let { assertNull(it.onRoute); assertTrue(it.me!!.distTo(p) < 10) }
        at(200.0).let { assertEquals(200.0, it.me!!.distTo(p), 5.0); assertNotNull(it.onRoute); assertEquals(200.0, it.away!!, 25.0) }
        at(5.0, 600_000).let { assertTrue(it.old); assertNotNull(it.me); assertNotNull(it.onRoute) }
        whereAmI(Fix(now, r.at(2500.0).lat, r.at(2500.0).lon, Double.NaN, 8.0), now, r, 1000.0).let { assertTrue(it.me!!.distTo(r.at(2500.0)) < 10); assertNotNull(it.onRoute) }
        assertNull(whereAmI(null, now, r, 0.0).me)
    }

    @Test fun `salti brevi del GPS non danno allarme`() {
        val r = Shapes.outAndBack()
        for (k in seeds) { val s = Sim(r, engine(r), seed = k, jumps = setOf(10, 25, 26, 40), noise = 10.0).run(r.length * 0.8)
            assertEquals(0, s.alarms, "seme $k"); assertTrue(s.maxErr < 350, "seme $k ${s.maxErr}") }
    }

    @Test fun `vera deviazione prolungata`() {
        val base = Shapes.line(); val r = Shapes.route("linea", base)
        val dev = Shapes.route("devia", base.take(50) + (1..40).map { xy(60 * kotlin.math.sin(49 / 8.0) + it * 25.0, 49 * 30.0 + it * 5.0) })
        for (k in seeds) { val s = Sim(r, engine(r), truth = dev, seed = k); var left = 0L
            s.run { if (left == 0L && r.nearest(it.truth.at(it.s).lat, it.truth.at(it.s).lon).second > 60) left = it.t }
            assertEquals(1, s.alarms, "seme $k"); assertTrue(s.alarmAt - left < 6 * 60_000, "ritardo ${(s.alarmAt - left) / 1000}s") }
    }

    @Test fun `pausa pranzo riconosciuta ed esclusa dalla velocità`() {
        val r = Shapes.outAndBack()
        for (steps in listOf(true, false)) for (k in seeds) {
            val p = PaceModel(); val e = engine(r, p); val s = Sim(r, e, seed = k, factor = 0.85, pauses = listOf(2500.0 to 2700.0), useSteps = steps).run()
            s.finish(); val ps = e.stats(s.t).pauseSec
            assertTrue(ps in 2200.0..3100.0, "seme $k passi=$steps: $ps")
            assertTrue(abs(p.mean()) < 0.12, "velocità inquinata dalla pausa: ${p.mean()}")
        }
    }

    @Test fun `il modello impara il passo reale`() {
        val r = Shapes.outAndBack(5000.0)
        val p = PaceModel(); val t0 = TimeProfile(r, PaceModel()).total
        Sim(r, HikeEngine(r, p, Sim.T0, dem = Shapes.dem), factor = 0.6).run()
        val t1 = TimeProfile(r, p).total; val real = t0 * 0.85 / 0.6
        println("tempo previsto ${t0.toInt()} -> ${t1.toInt()}, reale ${real.toInt()}")
        assertTrue(abs(t1 - real) < abs(t0 - real) * 0.35)
    }

    @Test fun `processo chiuso, lo stato si ricostruisce identico`() {
        val r = Shapes.figure8(); val p = PaceModel(); val e = engine(r, p)
        val s = Sim(r, e, pauses = listOf(900.0 to 600.0)).run(r.length * 0.6)
        val e2 = HikeEngine.replay(r, PaceModel(), Sim.T0, GpsMode.BALANCED, Shapes.dem, s.raw, s.events, learn = true)
        assertEquals(e.positionAt(s.t), e2.positionAt(s.t), 1.0); assertEquals(e.stats(s.t).distance, e2.stats(s.t).distance, 1.0)
        assertEquals(e.state(s.t).eta!! / 1000.0, e2.state(s.t).eta!! / 1000.0, 5.0)
    }

    @Test fun `correzioni a posteriori reversibili`() {
        val r = Shapes.outAndBack(); val e = engine(r); val s = Sim(r, e, pauses = listOf(2000.0 to 900.0)).run(); s.finish()
        fun rep(ed: List<Edit>) = HikeEngine.replay(r, PaceModel(), Sim.T0, GpsMode.BALANCED, Shapes.dem, s.raw, s.events, ed).stats(s.t)
        val plain = rep(emptyList()); assertEquals(r.length, plain.distance, r.length * 0.05)
        val cut = rep(listOf(Edit.Trim(Sim.T0, Sim.T0 + (s.t - Sim.T0) / 2))); assertTrue(cut.distance < plain.distance * 0.7 && cut.totalSec < plain.totalSec * 0.55)
        val np = rep(listOf(Edit.SetPause(Sim.T0, s.t, false))); assertEquals(0.0, np.pauseSec)
        assertEquals(plain, rep(emptyList()))
    }

    @Test fun `cammino libero senza percorso`() {
        val r = Shapes.outAndBack(); val e = engine(null); val s = Sim(r, e).run(); s.finish()
        val st = e.stats(s.t); println("libero: ${st.distance.toInt()} m su ${r.length.toInt()}")
        assertEquals(r.length, st.distance, r.length * 0.10); assertNull(e.state(s.t).eta)
    }

    @Test fun `budget GPS e CPU`() {
        // bivi ogni 600 m circa, come su un sentiero ligure
        val b = Shapes.route("lungo", Shapes.line(9000.0)); val r = Route(b.name, b.lat, b.lon, b.ele, b.dist, junctions = DoubleArray(14) { 300.0 + it * 620 })
        for (m in GpsMode.entries) {
            val e = engine(r, mode = m); val s = Sim(r, e)
            val c0 = java.lang.management.ManagementFactory.getThreadMXBean().currentThreadCpuTime; s.run()
            val cpu = (java.lang.management.ManagementFactory.getThreadMXBean().currentThreadCpuTime - c0) / 1e9
            println("${m.label}: ${(s.fixes / s.hours).toInt()} rilevamenti/ora, errore massimo ${s.maxErr.toInt()} m, CPU simulatore ${"%.2f".format(cpu / s.hours)} s/ora")
            if (m == GpsMode.BALANCED) assertTrue(s.fixes / s.hours <= 60, "troppi rilevamenti: ${s.fixes / s.hours}")
        }
    }
}
