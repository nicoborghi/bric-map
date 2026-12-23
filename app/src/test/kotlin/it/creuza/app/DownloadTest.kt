package it.creuza.app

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
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>(); G.init(ctx, Db(ctx, null)); MapStore.current.value = null; MapStore.progress.value = null
        srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { createContext("/") { x ->
            val p = x.requestURI.path.substring(1)
            val body = when (p) { "catalogo.json" -> "t\n".toByteArray(); "t.json" -> json().toByteArray(); else -> served }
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
}
