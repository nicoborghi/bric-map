package it.bric.app

import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import it.bric.core.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress

/** «Scarica quest'area», contro server finti e, con BRIC_NET=1, contro quelli veri. */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [35])
class AreaTest {
    private val servers = MapStore.OVERPASS; private val terrain = MapStore.TERRAIN; private lateinit var srv: HttpServer
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>()); @Volatile private var fail = 0; @Volatile private var truncated = false
    private val trail = """{"elements":[{"type":"way","id":1,"nodes":[1,2],"geometry":[{"lat":46.60,"lon":13.69},{"lat":46.61,"lon":13.71}],"tags":{"highway":"path"}},{"type":"relation","id":5,"tags":{"route":"hiking","ref":"12","osmc:symbol":"red:red:white_bar"},"members":[{"type":"way","ref":1,"role":""}]}]}"""
    private val place = """{"elements":[{"type":"node","id":7,"lat":46.6,"lon":13.7,"tags":{"place":"village","name":"Prova"}}]}"""
    private val png by lazy { val b = android.graphics.Bitmap.createBitmap(256, 256, android.graphics.Bitmap.Config.ARGB_8888); b.eraseColor(android.graphics.Color.rgb(128 + 4, 176, 0)); java.io.ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() }

    @Before fun up() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>(); G.init(ctx, Db(ctx, null)); MapStore.current.value = null; MapStore.packs.value = emptyList(); MapStore.progress.value = null
        srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { executor = java.util.concurrent.Executors.newCachedThreadPool(); createContext("/") { x ->
            val q = java.net.URLDecoder.decode(x.requestURI.rawQuery ?: "", "UTF-8")
            if (x.requestURI.path.endsWith(".png")) { x.sendResponseHeaders(200, png.size.toLong()); x.responseBody.use { it.write(png) }; return@createContext }
            asked += q; if (fail > 0) { fail--; x.sendResponseHeaders(504, -1); x.close(); return@createContext }
            val b = (if (truncated) { truncated = false; """{"elements":[],"remark":"runtime error: Query timed out"}""" } else if ("way[highway]" in q) trail else if ("alpine_hut" in q) place else """{"elements":[]}""").toByteArray()
            x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) } }; start() }
        val u = "http://127.0.0.1:${srv.address.port}"; MapStore.OVERPASS = listOf("$u/a", "$u/b"); MapStore.TERRAIN = "$u/t"
    }
    @After fun down() { srv.stop(0); MapStore.OVERPASS = servers; MapStore.TERRAIN = terrain }
    private fun attendi(s: Int = 60) = runBlocking { repeat(s * 20) { val p = MapStore.progress.value; if (p == null || p.error != null) return@runBlocking; delay(50) }; fail("troppo lento") }

    @Test fun `area pronta nonostante server occupati e risposte tronche`() {
        fail = 1; truncated = true; MapStore.installArea(46.601, 13.702); attendi(); assertNull(MapStore.progress.value?.error); assertEquals(6, asked.size)
        val m = MapStore.current.value!!; assertEquals("Prova", m.pack.name); assertTrue(m.pack.id.startsWith(MapStore.AREA)); assertEquals(1, m.graph.edges); assertEquals("red:red:white_bar\t12\t\t", m.graph.marks(0)); assertEquals(1200.0, m.dem.at(46.6, 13.7), .6)
        assertEquals(m.pack.id, MapStore.packAt(46.6, 13.7)!!.id); assertEquals(1, MapStore.installed().size); assertTrue(m.tiles.length() > 500); MapStore.delete(m.pack); assertTrue(MapStore.installed().isEmpty())
    }
    @Test fun `server sempre occupati, errore chiaro e nuovo tentativo`() {
        fail = 1000; MapStore.installArea(46.6, 13.7); attendi(); fail = 0; assertEquals(G.ctx.getString(R.string.area_busy), MapStore.progress.value!!.error); assertTrue(MapStore.installed().isEmpty())
        MapStore.installArea(46.6, 13.7); attendi(); assertNull(MapStore.progress.value); assertEquals(1, MapStore.installed().size)
    }
    @Test fun `interrotta non lascia niente`() { fail = 1000; MapStore.installArea(46.6, 13.7); Thread.sleep(300); MapStore.cancel(); attendi(); assertNull(MapStore.progress.value); assertEquals(0L, MapStore.partial(MapStore.areaPack(46.6, 13.7).id)); assertTrue(MapStore.installed().isEmpty()) }

    @Test fun `server veri`() {
        Assume.assumeTrue(System.getenv("BRIC_NET") == "1"); MapStore.OVERPASS = servers; MapStore.TERRAIN = terrain
        val t0 = System.nanoTime(); MapStore.installArea(46.41, 11.85); attendi(170); assertNull(MapStore.progress.value?.error); val m = MapStore.current.value!!
        println("    vera: ${m.pack.name}, ${m.pack.size / 1000} kB, archi ${m.graph.edges}, quota ${m.dem.at(46.41, 11.85)}, ${(System.nanoTime() - t0) / 1_000_000_000} s"); assertTrue(m.graph.edges > 1000)
    }
}
