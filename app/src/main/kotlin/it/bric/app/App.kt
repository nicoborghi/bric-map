package it.bric.app

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import it.bric.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class BricApp : Application() {
    override fun onCreate() { super.onCreate(); G.init(this) }
}

/** Dipendenze dell'app: una sola istanza per processo. */
object G {
    lateinit var ctx: Context; private set
    lateinit var db: Db; private set
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val maps = MapStore

    fun init(c: Context, database: Db? = null) { ctx = c.applicationContext; db = database ?: Db(ctx) }

    var profileId: String get() = db.get("profile") ?: "normale"; set(v) = db.put("profile", v)
    val profile: Profile get() = db.profiles().let { l -> l.firstOrNull { it.id == profileId } ?: l.first() }
    var mode: GpsMode get() = db.get("mode")?.let { m -> GpsMode.entries.firstOrNull { it.name == m } } ?: GpsMode.BALANCED; set(v) = db.put("mode", v.name)
    /** vibrate, sound, both, none */
    var alert: String get() = db.get("alert") ?: "vibrate"; set(v) = db.put("alert", v)
    /** auto, light, dark */
    var theme: String get() = db.get("theme") ?: "auto"; set(v) { db.put("theme", v); themeFlow.value = v }
    val themeFlow by lazy { MutableStateFlow(theme) }
    var onboarded: Boolean get() = db.get("onboarded") == "1"; set(v) = db.put("onboarded", if (v) "1" else "0")

    fun shareFile(name: String, bytes: ByteArray): Uri {
        val f = File(ctx.cacheDir, "share").apply { mkdirs() }.resolve(name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_"))
        f.writeBytes(bytes)
        return FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    }
}

@Serializable class PackFile(val name: String, val size: Long, val sha256: String)

/** Zona scaricabile. [outline] sono gli anelli del contorno [lon, lat, lon, lat, …]; senza, la zona è il rettangolo [bbox]. */
@Serializable class Pack(val format: Int, val id: String, val name: String, val version: String, val bbox: List<Double>, val files: List<PackFile>, val attribution: String, val outline: List<List<Double>>? = null) {
    val size get() = files.sumOf { it.size }
    val rings get() = outline ?: bbox.let { (w, s, e, n) -> listOf(listOf(w, s, e, s, e, n, w, n, w, s)) }
    fun covers(lat: Double, lon: Double) = lon in bbox[0]..bbox[2] && lat in bbox[1]..bbox[3] && (outline == null || outline.any { inside(it, lat, lon) })
    private fun inside(r: List<Double>, lat: Double, lon: Double): Boolean {
        var c = false; var j = r.size - 2
        for (i in r.indices step 2) { if ((r[i + 1] > lat) != (r[j + 1] > lat) && lon < (r[j] - r[i]) * (lat - r[i + 1]) / (r[j + 1] - r[i + 1]) + r[i]) c = !c; j = i }
        return c
    }
    /** Contorno come geometria GeoJSON. */
    fun geometry() = rings.joinToString(",", "{\"type\":\"MultiPolygon\",\"coordinates\":[", "]}") { r -> r.chunked(2).joinToString(",", "[[", "]]") { "[${it[0]},${it[1]}]" } }
}
@Serializable class Catalog(val packs: List<Pack>)

class MapData(val pack: Pack, val dir: File) {
    private fun f(s: String) = File(dir, pack.files.first { it.name.endsWith(s) }.name)
    val graph by lazy { TrailGraph(f(".graph")) }
    val dem by lazy { Dem(f(".dem")) }
    val pois by lazy { f(".poi").inputStream().use { PoiIndex.read(it) } }
    val tiles: File get() = pack.files.map { it.name }.first { it.endsWith(".pmtiles") && !it.contains("rilievo") }.let { File(dir, it) }
    val relief: File get() = f("-rilievo.pmtiles")
    val builder by lazy { RouteBuilder(graph, dem, pois) }
    fun covers(lat: Double, lon: Double) = pack.covers(lat, lon)
}

class Progress(val done: Long, val total: Long, val error: String? = null, val id: String = "")

/** Pacchetti mappa: elenco, download con ripresa, controllo SHA-256, eliminazione. */
object MapStore {
    internal var BASE = "https://github.com/${BuildConfig.REPO}/releases/download/mappe"
    val current = MutableStateFlow<MapData?>(null)
    val packs = MutableStateFlow<List<Pack>>(emptyList())
    val progress = MutableStateFlow<Progress?>(null)
    /** Mappa del mondo inclusa nell'app, copiata su file perché la libreria la legge da lì. */
    val world = MutableStateFlow<File?>(null)
    private var job: Job? = null
    private val open = HashMap<String, MapData>()
    private fun root() = File(G.ctx.filesDir, "maps").apply { mkdirs() }

    fun installed(): List<Pack> = root().listFiles().orEmpty().filter { !it.name.startsWith(".") }.mapNotNull { d -> File(d, "pack.json").takeIf { it.exists() }?.let { runCatching { BricJson.decodeFromString(Pack.serializer(), it.readText()) }.getOrNull() } }.sortedBy { it.name }

    fun load() {
        packs.value = installed()
        if (current.value == null) (G.db.get("map")?.let { id -> packs.value.firstOrNull { it.id == id } } ?: packs.value.firstOrNull())?.let(::select)
        if (world.value == null) G.scope.launch(Dispatchers.IO) { runCatching { prepareWorld() } }
    }
    private fun prepareWorld() {
        val dst = File(root(), "mondo.pmtiles"); val size = G.ctx.assets.openFd("mondo.pmtiles").use { it.length }
        if (dst.length() != size) { val tmp = File(root(), "mondo.tmp"); G.ctx.assets.open("mondo.pmtiles").use { i -> tmp.outputStream().use { i.copyTo(it) } }; dst.delete(); check(tmp.renameTo(dst)) }
        world.value = dst
    }
    @Synchronized fun data(p: Pack): MapData = open.getOrPut("${p.id}/${p.version}") { MapData(p, File(root(), p.id)) }
    fun select(p: Pack) { if (current.value?.pack?.id == p.id && current.value?.pack?.version == p.version) return; G.db.put("map", p.id); current.value = data(p) }

    /** Zona installata che contiene il punto; se più d'una, resta quella [prefer]. */
    fun packAt(lat: Double, lon: Double, prefer: String? = current.value?.pack?.id): Pack? { val l = packs.value.filter { it.covers(lat, lon) }; return l.firstOrNull { it.id == prefer } ?: l.firstOrNull() }
    fun selectFor(lat: Double, lon: Double) { packAt(lat, lon)?.let(::select) }
    /** Zona installata che contiene la maggior parte dei punti; null se nessuna ne contiene. */
    fun bestFor(pts: List<Pt>): MapData? { val q = if (pts.size > 400) pts.filterIndexed { i, _ -> i % (pts.size / 200) == 0 } else pts; val cur = current.value?.pack?.id
        return packs.value.map { p -> p to q.count { p.covers(it.lat, it.lon) } }.filter { it.second > 0 }.maxWithOrNull(compareBy({ it.second }, { it.first.id == cur }))?.let { data(it.first) } }
    /** Quote di tutte le zone installate: un'uscita non dipende dalla mappa mostrata in quel momento. */
    val dem = object : Elevation { override fun at(lat: Double, lon: Double): Double { for (p in packs.value) if (p.covers(lat, lon)) { val z = runCatching { data(p).dem.at(lat, lon) }.getOrDefault(Double.NaN); if (!z.isNaN()) return z }; return Double.NaN } }

    fun bundled(): Pack? = runCatching { G.ctx.assets.open("liguria.json").use { BricJson.decodeFromString(Pack.serializer(), it.readBytes().toString(Charsets.UTF_8)) } }.getOrNull()

    /** Elenco delle zone pubblicate: aggiungerne una non richiede di aggiornare l'app. */
    fun catalog(): List<Pack> { val s = http("$BASE/catalogo.json").use { it.stream.readBytes().toString(Charsets.UTF_8) }; val l = BricJson.decodeFromString(Catalog.serializer(), s).packs.filter { it.format == 1 }; File(root(), "catalogo.json").writeText(s); return l }
    private fun parse(s: String) = BricJson.decodeFromString(Catalog.serializer(), s).packs.filter { it.format == 1 }
    /** Ultimo elenco letto, o quello incluso nell'app: le zone si vedono anche senza rete. */
    fun cachedCatalog(): List<Pack> = runCatching { parse(File(root(), "catalogo.json").readText()) }.recoverCatching { parse(G.ctx.assets.open("catalogo.json").use { it.readBytes().toString(Charsets.UTF_8) }) }.getOrDefault(emptyList())

    /** Byte di un download interrotto. */
    fun partial(id: String): Long = File(root(), ".$id").listFiles()?.sumOf { it.length() } ?: 0
    fun discard(id: String) { File(root(), ".$id").deleteRecursively(); if (progress.value?.id == id) progress.value = null }
    fun freeSpace() = root().usableSpace

    fun delete(p: Pack) {
        val was = current.value?.pack?.id == p.id
        packs.value = packs.value.filter { it.id != p.id }
        synchronized(this) { open.keys.removeAll { it.startsWith(p.id + "/") } }
        if (was) { current.value = null; packs.value.firstOrNull()?.let(::select) }
        File(root(), p.id).deleteRecursively()
    }

    fun install(p: Pack, fromAssets: Boolean) {
        if (job?.isActive == true) return
        progress.value = Progress(partial(p.id), p.size, id = p.id)
        job = G.scope.launch(Dispatchers.IO) {
            try {
                val tmp = File(root(), ".${p.id}").apply { mkdirs() }
                if (root().usableSpace < p.size - (tmp.listFiles()?.sumOf { it.length() } ?: 0) + 50_000_000) throw NoSpace()
                var base = 0L
                for (f in p.files) { fetch(f, File(tmp, f.name), fromAssets) { progress.value = Progress(base + it, p.size, id = p.id) }; base += f.size }
                File(tmp, "pack.json").writeText(BricJson.encodeToString(Pack.serializer(), p))
                val dst = File(root(), p.id)
                // i file della versione precedente possono essere ancora mappati: si sostituisce la cartella intera
                if (current.value?.pack?.id == p.id) current.value = null
                synchronized(this@MapStore) { open.keys.removeAll { it.startsWith(p.id + "/") } }
                dst.deleteRecursively()
                check(tmp.renameTo(dst))
                packs.value = installed(); select(p); progress.value = null
            } catch (e: CancellationException) { progress.value = null; throw e
            } catch (e: Exception) {
                load()
                progress.value = Progress(0, p.size, G.ctx.getString(if (e is NoSpace) R.string.map_nospace else if (e is BadHash) R.string.map_badhash else if (e is HttpError && e.code == 404) R.string.map_unavail else R.string.map_neterror), p.id)
            }
        }
    }
    fun cancel() { job?.cancel() }

    class BadHash : Exception(); class NoSpace : Exception()

    private suspend fun fetch(f: PackFile, dst: File, assets: Boolean, onProgress: (Long) -> Unit) {
        if (dst.length() == f.size && sha(dst) == f.sha256) { onProgress(f.size); return }
        if (dst.length() >= f.size) dst.delete()
        val have = if (assets) 0L else dst.length()
        val src = if (assets) Conn(G.ctx.assets.open(f.name), 200) {} else http("$BASE/${f.name}", have)
        src.use { c ->
            val append = c.code == 206
            var n = if (append) have else 0L; var last = 0L
            java.io.FileOutputStream(dst, append).use { o ->
                val buf = ByteArray(1 shl 16)
                while (true) { currentCoroutineContext().ensureActive(); val k = c.stream.read(buf); if (k < 0) break; o.write(buf, 0, k); n += k; if (n - last > 1_000_000) { last = n; onProgress(n) } }
            }
        }
        if (dst.length() < f.size) throw java.io.IOException("incompleto")
        if (sha(dst) != f.sha256) { dst.delete(); throw BadHash() }
    }
}

class Conn(val stream: InputStream, val code: Int, private val onClose: () -> Unit) : AutoCloseable { override fun close() { stream.close(); onClose() } }

class HttpError(val code: Int) : java.io.IOException("HTTP $code")

fun http(url: String, from: Long = 0): Conn {
    var u = URL(url)
    repeat(6) {
        val c = u.openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000; c.instanceFollowRedirects = false
        c.setRequestProperty("User-Agent", "Bric"); if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
        when (val code = c.responseCode) {
            in 300..399 -> { u = URL(u, c.getHeaderField("Location")); check(u.protocol == "https"); c.disconnect() }
            200, 206 -> return Conn(c.inputStream, code) { c.disconnect() }
            else -> { c.disconnect(); throw HttpError(code) }
        }
    }
    throw java.io.IOException("redirect")
}

fun sha(f: File): String { val d = MessageDigest.getInstance("SHA-256"); f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }; return d.digest().joinToString("") { "%02x".format(it) } }
