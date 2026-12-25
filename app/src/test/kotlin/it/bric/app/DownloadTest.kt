package it.bric.app

import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.Random

/** Download della mappa contro un server locale: interruzione, ripresa e file danneggiato. */
@RunWith(RobolectricTestRunner::class)
class DownloadTest {
    private val data = ByteArray(3_000_000).also { Random(1).nextBytes(it) }
    private val hash = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
    private var served = data; private val ranges = ArrayList<String?>(); private var cut = false
    private val names = listOf("t.pmtiles", "t-rilievo.pmtiles", "t.graph", "t.dem", "t.poi")
    private lateinit var srv: HttpServer

    @Before fun up() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>(); G.init(ctx, Db(ctx, null)); MapStore.current.value = null; MapStore.packs.value = emptyList(); MapStore.progress.value = null
        srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { createContext("/") { x ->
            val p = x.requestURI.path.substring(1); if (p.startsWith("manca")) { x.sendResponseHeaders(404, -1); x.close(); return@createContext }
            val body = when (p) { "catalogo.json" -> """{"packs":[${json()}]}""".toByteArray(); else -> served }
            val r = x.requestHeaders.getFirst("Range"); if (p in names) ranges += r
            val from = r?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            x.sendResponseHeaders(if (r != null) 206 else 200, (body.size - from).toLong())
            if (cut && p == "t.graph") { cut = false; x.responseBody.write(body, 0, 1_200_000); x.responseBody.flush(); x.close() } else x.responseBody.use { it.write(body, from, body.size - from) }
        }; start() }
        MapStore.BASE = "http://127.0.0.1:${srv.address.port}"
    }
    @After fun down() = srv.stop(0)
    private fun json() = """{"format":1,"id":"t","name":"Test","version":"1","bbox":[7,43,10,45],"attribution":"","files":[${names.joinToString(",") { """{"name":"$it","size":${data.size},"sha256":"$hash"}""" }}]}"""
    private fun attendi() = runBlocking { repeat(400) { val p = MapStore.progress.value; if (p == null || p.error != null) return@runBlocking; delay(25) }; fail("troppo lento") }

    @Test fun `interrotto, riprende da dove era e verifica`() {
        val p = MapStore.catalog().single(); assertEquals(15_000_000L, p.size)
        cut = true; MapStore.install(p, false); attendi(); assertNotNull(MapStore.progress.value!!.error); assertNull(MapStore.current.value); assertTrue(MapStore.installed().isEmpty())
        MapStore.install(p, false); attendi(); assertNull(MapStore.progress.value); assertEquals("t", MapStore.current.value!!.pack.id)
        assertTrue("nessuna ripresa: $ranges", ranges.any { it != null && it != "bytes=0-" }); assertArrayEquals(data, File(MapStore.current.value!!.tiles.path).readBytes())
    }

    @Test fun `file danneggiato rifiutato`() {
        served = data.copyOf().also { it[5] = (it[5] + 1).toByte() }
        MapStore.install(MapStore.catalog().single(), false); attendi(); assertNotNull(MapStore.progress.value!!.error); assertNull(MapStore.current.value)
    }

    @Test fun `più zone, scelta automatica ed eliminazione`() {
        val a = MapStore.catalog().single(); MapStore.install(a, false); attendi()
        val b = Pack(1, "b", "B", "1", listOf(10.0, 43.0, 12.0, 45.0), a.files, "", listOf(listOf(10.5, 43.0, 12.0, 43.0, 12.0, 45.0, 10.5, 45.0))); MapStore.install(b, false); attendi()
        assertEquals(listOf("b", "t"), MapStore.packs.value.map { it.id }.sorted()); assertEquals("b", MapStore.current.value!!.pack.id)
        // il contorno conta più del rettangolo
        assertNull(MapStore.packAt(44.0, 10.2)); assertEquals("t", MapStore.packAt(44.0, 8.0)!!.id); assertEquals("b", MapStore.packAt(44.0, 11.0)!!.id); assertNull(MapStore.packAt(50.0, 8.0))
        MapStore.selectFor(44.0, 8.0); assertEquals("t", MapStore.current.value!!.pack.id); assertEquals("b", MapStore.bestFor(listOf(it.bric.core.Pt(44.0, 8.0), it.bric.core.Pt(44.0, 11.0), it.bric.core.Pt(44.1, 11.0)))!!.pack.id)
        val dir = File(MapStore.current.value!!.tiles.path).parentFile!!; assertTrue(dir.exists()); MapStore.delete(MapStore.packs.value.first { it.id == "t" })
        assertFalse(dir.exists()); assertEquals(listOf("b"), MapStore.installed().map { it.id }); assertEquals("b", MapStore.current.value!!.pack.id)
        MapStore.delete(MapStore.packs.value.single()); assertNull(MapStore.current.value); assertTrue(MapStore.installed().isEmpty())
        assertEquals(listOf("t"), MapStore.cachedCatalog().map { it.id })
    }

    @Test fun `download a metà, eliminabile`() {
        cut = true; val p = MapStore.catalog().single(); MapStore.install(p, false); attendi(); assertTrue(MapStore.partial("t") > 1_000_000); MapStore.discard("t"); assertEquals(0L, MapStore.partial("t")); assertNull(MapStore.progress.value)
    }

    @Test fun `senza sito le zone si vedono e l'errore è chiaro`() {
        MapStore.BASE += "/manca"; val l = MapStore.cachedCatalog(); assertEquals(setOf("emilia-romagna", "villach"), l.map { it.id }.toSet()); assertTrue(runCatching { MapStore.catalog() }.isFailure)
        MapStore.install(l.first { it.id == "villach" }, false); attendi(); assertEquals(G.ctx.getString(R.string.map_unavail), MapStore.progress.value!!.error)
    }

    /** Con la Liguria dentro l'app (-PbundleMap): chi non ha scelto niente la riceve, chi l'ha eliminata no. */
    @Test fun `mappa inclusa installata da sola`() {
        org.junit.Assume.assumeTrue(MapStore.bundled() != null)
        MapStore.ensureOwn(); assertNull("prima del benvenuto", MapStore.progress.value)
        G.onboarded = true; MapStore.ensureOwn(); assertNotNull(MapStore.progress.value); attendi(); assertNull(MapStore.progress.value?.error); assertEquals("liguria", MapStore.current.value!!.pack.id)
        MapStore.delete(MapStore.current.value!!.pack); MapStore.ensureOwn(); assertNull(MapStore.progress.value); assertTrue(MapStore.packs.value.isEmpty())
    }
}
