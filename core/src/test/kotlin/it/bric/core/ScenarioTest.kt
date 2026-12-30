package it.bric.core

import kotlin.math.*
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
        // la strada fatta resta quella misurata: indicare il giro non ne inventa
        assertEquals(before, e.stats(s.t).distance, lap * 0.15)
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
        assertFalse(e.forward); assertEquals(d, e.stats(s.t).distance, 60.0, "il GPS misurato prevale")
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

    /** Anello che non si chiude (700 m fra i due capi): è il caso che gonfiava le uscite. */
    private fun openLoop() = Shapes.route("aperto", (0..200).map { val a = 0.45 + it / 200.0 * (2 * PI - 0.9); xy(1300 * sin(a), 1300 - 1300 * cos(a)) })

    @Test fun `la distanza è quella camminata, in qualunque verso e con i salti del GPS`() {
        val r = openLoop(); val close = r.at(r.length).distTo(r.at(0.0)); assertTrue(!r.closed && close > 600)
        // al contrario e poi dritti fino alla macchina; da metà; fuori percorso all'inizio
        val back = r.points().asReversed()
        val truths = mapOf("dritto" to r, "rovescio" to r.reversed(), "rovescio e rientro" to Shapes.route("v", back + r.pt(0) + r.pt(r.size - 1)),
            "da metà" to Shapes.route("v", r.reversed().cut(r.length / 2, r.length).points() + r.reversed().cut(0.0, r.length / 2).points()), "avanti e indietro" to Shapes.route("v", r.cut(0.0, 2000.0).points() + r.cut(0.0, 2000.0).points().asReversed()))
        for ((nome, v) in truths) for (k in seeds) for (noise in listOf(6.0, 12.0)) {
            val e = engine(r); val s = Sim(r, e, truth = v, seed = k, noise = noise, jumps = setOf(3, 11, 25, 45, 55), pauses = listOf(1300.0 to 1500.0)); s.run(); s.finish()
            assertEquals(v.length, e.stats(s.t).distance, v.length * 0.04 + 250, "$nome $k $noise") // 250 m: due misure perse al giro di boa e in fondo
            assertTrue(e.track.all { v.nearest(it.lat, it.lon).second < 60 }, "$nome $k $noise: punto dove non si è stati")
            assertTrue(e.track.zipWithNext().all { (a, b) -> a.t <= b.t }, "$nome $k: tempi in disordine")
            assertEquals(climb(v.ele).first, e.stats(s.t).ascent, 60.0, "$nome $k $noise salita")
        }
    }

    @Test fun `il percorso scelto non cambia la strada fatta`() {
        val r = openLoop()
        for (k in seeds) { val s = Sim(r, engine(r), truth = r.reversed(), seed = k).run(); s.finish()
            val d = listOf(r, r.reversed(), null).map { HikeEngine.replay(it, PaceModel(), Sim.T0, GpsMode.BALANCED, Shapes.dem, s.raw, s.events).stats(s.t).distance }
            assertEquals(d[0], d[1], 5.0); assertEquals(d[0], d[2], d[0] * 0.05) }
    }

    @Test fun `ricostruire la traccia a ogni misura costa poco`() {
        // sei ore a schermo acceso, una misura ogni 5 s
        val r = Shapes.laps(6, 1500.0); val e = engine(r); val rnd = java.util.Random(1); var ms = 0.0; var worst = 0.0
        for (i in 0 until 4300) { val p = r.at(i * 4.0); e.fix(Fix(Sim.T0 + i * 5000L, p.lat + rnd.nextGaussian() * 5e-5, p.lon + rnd.nextGaussian() * 5e-5, Double.NaN, 8.0))
            if (i % 40 == 0) { val a = System.nanoTime(); e.stats(Sim.T0 + i * 5000L); val d = (System.nanoTime() - a) / 1e6; if (i > 2000) { ms += d; worst = max(worst, d) } } }
        println("TRACCIA media ${"%.1f".format(ms / 57)} ms, massimo ${"%.1f".format(worst)} ms"); assertEquals(4299 * 4.0, e.stats(Sim.T0 + 4300 * 5000L).distance, 900.0); assertTrue(ms / 57 < 150)
    }
}
