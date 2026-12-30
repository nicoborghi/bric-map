package it.bric.app

import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import it.bric.core.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Random
import kotlin.math.cos

fun demoRoute(): Route { val p = (0..150).map { val a = it / 150.0 * 6.28; Pt(44.40 + 0.012 * Math.sin(a), 8.80 + 0.018 * (1 - cos(a)), 300 + 250 * Math.sin(a / 2)) }; return RouteBuilder(null, null, PoiIndex.EMPTY).build("Giro di prova", listOf(p), snap = false).route }

/** Cammina sul percorso inviando posizioni a HikeControl, come farebbe il servizio. */
fun walk(r: Route, t0: Long, from: Double, to: Double, v: Double = 1.0, startAt: Long = t0): Long { val rnd = Random(1); var s = from; var t = startAt
    while (s < to) { t += 30_000; s += 30 * v; val p = r.at(s); HikeControl.fix(Fix(t, p.lat + rnd.nextGaussian() * 4e-5, p.lon + rnd.nextGaussian() * 4e-5, p.ele, 8.0)) }; return t }

@RunWith(RobolectricTestRunner::class)
class DataTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    @Before fun setup() { HikeControl.active.value = null; HikeControl.state.value = null; G.init(ctx, Db(ctx, null)) }

    @Test fun `aggiornamento dalla prima versione senza perdere dati`() {
        val f = ctx.getDatabasePath("vecchio.db").apply { parentFile!!.mkdirs(); delete() }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { d -> Db.V1.forEach(d::execSQL); d.version = 1
            d.execSQL("INSERT INTO hike(name,start,end,profile,mode) VALUES('Antola',1000,2000,'normale','BALANCED')"); d.execSQL("INSERT INTO fix VALUES(1,1500,44.5,9.1,NULL,8.0)"); d.execSQL("INSERT INTO kv VALUES('theme','dark')") }
        Db(ctx, "vecchio.db").use { db -> val h = db.hikes().single(); assertEquals("Antola", h.name); assertEquals("", h.note); assertEquals(1, db.fixes(h.id).size); assertEquals("dark", db.get("theme")); assertEquals(Db.VERSION, db.readableDatabase.version) }
    }

    @Test fun `processo chiuso, l'uscita si recupera e continua`() {
        val r = demoRoute(); val t0 = 1_798_009_200_000L; HikeControl.start(r, "Giro", t0)
        val t1 = walk(r, t0, 0.0, 2500.0); val before = HikeControl.read { it.positionAt(t1) }!!; val dist = HikeControl.read { it.stats(t1).distance }!!
        HikeControl.active.value = null; HikeControl.state.value = null // il processo muore, resta solo il database
        val a = HikeControl.recover()!!; assertEquals("Giro", a.hike.name); assertEquals(before, a.engine.positionAt(t1), 30.0); assertEquals(dist, a.engine.stats(t1).distance, 30.0)
        val t2 = walk(r, t0, 2530.0, 4000.0, startAt = t1); assertEquals(4000.0, a.engine.positionAt(t2), 100.0)
        val id = HikeControl.finish(t2)!!; assertNull(G.db.activeHike()); assertEquals(4000.0, G.db.hike(id)!!.stats!!.distance, 200.0); assertNull(HikeControl.recover())
    }

    @Test fun `esporta e reimporta su installazione pulita`() {
        val r = demoRoute(); val t0 = 1_798_009_200_000L; G.db.addRoute(r, "<gpx/>".toByteArray(), 0.9); G.mode = GpsMode.SAVER
        HikeControl.start(r, "Giro", t0); HikeControl.event(HikeEvent.Here(t0 + 1000, 50.0)); val t = walk(r, t0, 50.0, 3000.0); val id = HikeControl.finish(t)!!
        val ed = listOf<Edit>(Edit.Trim(t0, t - 600_000)); G.db.setEdits(id, ed, loadHike(id, ed).stats); val old = loadHike(id).stats
        val bytes = Backup.export(G.db); val clean = Db(ctx, null)
        assertEquals(2, Backup.import(clean, Backup.parse(bytes))); assertEquals(0, Backup.import(clean, Backup.parse(bytes)))
        val a = G.db; val h0 = a.hikes().single(); val h1 = clean.hikes().single()
        assertEquals(h0.copy(id = 0), h1.copy(id = 0)); assertEquals(a.fixes(h0.id), clean.fixes(h1.id)); assertEquals(a.events(h0.id).toString(), clean.events(h1.id).toString())
        assertEquals("SAVER", clean.get("mode")); assertArrayEquals(a.routeGpx(1), clean.routeGpx(1)); assertEquals(a.profiles().map { it.pace.mean() }, clean.profiles().map { it.pace.mean() })
        G.init(ctx, clean); assertEquals(old, loadHike(h1.id).stats)
        assertThrows(IllegalArgumentException::class.java) { Backup.parse("non un backup".toByteArray()) }
    }

    @Test fun `importa gpx, dedica e giro condiviso`() {
        val r = demoRoute(); val g = Gpx.write("Sentiero", listOf(r.points())).toByteArray()
        (importBytes(g, "x.gpx") as Screen.RouteView).d.let { assertTrue(it.outside); assertEquals("Sentiero", it.route.name); assertTrue(it.route.hasElevation) }
        val sh = Gpx.write("Con dati", listOf(r.points()), bricJson = BricJson.encodeToString(SharedData.serializer(), SharedData(route = r, eta = 5)))
        assertEquals(r.length, (importBytes(sh.toByteArray(), "") as Screen.RouteView).d.route.length, 0.0)
        val ded = ProcessBuilder("python3", "../tools/make_dedica.py", "--titolo", "Per <te>", "--firma", "N", "-").redirectErrorStream(true).start().run { outputStream.use { it.write("Prima riga\nSeconda & ultima".toByteArray()) }; inputStream.readBytes() }
        assertEquals(Dedication("Per <te>", "Prima riga\nSeconda & ultima", "N"), (importBytes(ded, "") as Screen.Dedica).d)
    }

    @Test fun `scelta della versione da GitHub`() {
        assertTrue(Updater.newer("1.0.10", "1.0.9")); assertFalse(Updater.newer("1.0.0", "1.0.0")); assertTrue(Updater.newer("1.1", "1.0.9"))
        fun rel(tag: String, pre: Boolean = false) = """{"tag_name":"$tag","body":"Novità","draft":false,"prerelease":$pre,"assets":[{"name":"bric.apk","size":10,"browser_download_url":"https://x/a.apk"},{"name":"bric.apk.sha256","size":1,"browser_download_url":"https://x/a.sha"}]}"""
        val r = Updater.parse("[${rel("mappe")},${rel("v2.0.0", true)},${rel("v1.2.0")}]")!!; assertEquals("1.2.0", r.version); assertEquals("https://x/a.apk", r.apk); assertNull(Updater.parse("[]"))
    }


    @Test fun `uscite passate ricalcolate e GPX scelto`() {
        val r = demoRoute(); val t0 = 1_798_009_200_000L; HikeControl.start(r.reversed(), "Al contrario", t0)
        val t1 = walk(r, t0, 0.0, r.length, .8); val id = HikeControl.finish(t1)!!; val good = G.db.hike(id)!!.stats!!.distance
        assertEquals(r.length, good, r.length * .08 + 150)
        // un'uscita salvata dalle versioni di prima, con la distanza gonfiata
        G.db.endHike(id, t1, HikeStats(59_300.0, 3957.0, 3957.0, 1.0, 0.0, 44_000.0)); G.db.put("track", ""); refreshHikes()
        assertEquals(good, G.db.hike(id)!!.stats!!.distance, 1.0)
        val x = loadHike(id); val c = Gpx.parse(exportHike(x, Export.CLEAN)!!.second); val raw = Gpx.parse(exportHike(x, Export.RAW)!!.second)
        assertEquals(good, c.segments.sumOf { polylineLength(it) }, 30.0); assertEquals(G.db.fixes(id).size, raw.segments.sumOf { it.size }); assertNotNull(exportHike(x, Export.PLAN))
        // il verso è quello camminato, non quello del percorso
        assertTrue(c.segments[0][0].distTo(r.at(0.0)) < 100)
    }
}
