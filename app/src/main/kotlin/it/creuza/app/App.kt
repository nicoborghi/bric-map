package it.creuza.app

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import it.creuza.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class CreuzaApp : Application() {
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
@Serializable class Pack(val format: Int, val id: String, val name: String, val version: String, val bbox: List<Double>, val files: List<PackFile>, val attribution: String) { val size get() = files.sumOf { it.size } }

class MapData(val pack: Pack, val dir: File) {
    private fun f(s: String) = File(dir, pack.files.first { it.name.endsWith(s) }.name)
    val graph by lazy { TrailGraph(f(".graph")) }
    val dem by lazy { Dem(f(".dem")) }
    val pois by lazy { f(".poi").inputStream().use { PoiIndex.read(it) } }
    val tiles: File get() = pack.files.map { it.name }.first { it.endsWith(".pmtiles") && !it.contains("rilievo") }.let { File(dir, it) }
    val relief: File get() = f("-rilievo.pmtiles")
    val builder by lazy { RouteBuilder(graph, dem, pois) }
    fun covers(lat: Double, lon: Double) = lon in pack.bbox[0]..pack.bbox[2] && lat in pack.bbox[1]..pack.bbox[3]
}

class Progress(val done: Long, val total: Long, val error: String? = null)

/** Pacchetti mappa: elenco, download con ripresa, controllo SHA-256. */
object MapStore {
    internal var BASE = "https://github.com/${BuildConfig.REPO}/releases/download/mappe"
    val current = MutableStateFlow<MapData?>(null)
    val progress = MutableStateFlow<Progress?>(null)
    private var job: Job? = null
    private fun root() = File(G.ctx.filesDir, "maps").apply { mkdirs() }

    fun installed(): List<Pack> = root().listFiles().orEmpty().mapNotNull { d -> File(d, "pack.json").takeIf { it.exists() }?.let { runCatching { CreuzaJson.decodeFromString(Pack.serializer(), it.readText()) }.getOrNull() } }

    fun load() { if (current.value == null) (G.db.get("map")?.let { id -> installed().firstOrNull { it.id == id } } ?: installed().firstOrNull())?.let(::select) }
    fun select(p: Pack) { G.db.put("map", p.id); current.value = MapData(p, File(root(), p.id)) }

    /** Sceglie il pacchetto che contiene il punto, se installato. */
    fun selectFor(lat: Double, lon: Double) { if (current.value?.covers(lat, lon) != true) installed().firstOrNull { lon in it.bbox[0]..it.bbox[2] && lat in it.bbox[1]..it.bbox[3] }?.let(::select) }

    fun bundled(): Pack? = runCatching { G.ctx.assets.open("liguria.json").use { CreuzaJson.decodeFromString(Pack.serializer(), it.readBytes().toString(Charsets.UTF_8)) } }.getOrNull()

    /** Elenco delle zone pubblicate: aggiungerne una non richiede di aggiornare l'app. */
    fun catalog(): List<Pack> = http("$BASE/catalogo.json").use { c -> c.stream.bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() } }
        .map { id -> http("$BASE/$id.json").use { CreuzaJson.decodeFromString(Pack.serializer(), it.stream.readBytes().toString(Charsets.UTF_8)) } }

    fun install(p: Pack, fromAssets: Boolean) {
        if (job?.isActive == true) return
        progress.value = Progress(0, p.size)
        job = G.scope.launch(Dispatchers.IO) {
            try {
                val tmp = File(root(), ".${p.id}").apply { mkdirs() }
                if (root().usableSpace < p.size - (tmp.listFiles()?.sumOf { it.length() } ?: 0) + 50_000_000) throw NoSpace()
                var base = 0L
                for (f in p.files) { fetch(f, File(tmp, f.name), fromAssets) { progress.value = Progress(base + it, p.size) }; base += f.size }
                File(tmp, "pack.json").writeText(CreuzaJson.encodeToString(Pack.serializer(), p))
                val dst = File(root(), p.id)
                // i file della versione precedente possono essere ancora mappati: si sostituisce la cartella intera
                current.value = null
                dst.deleteRecursively()
                check(tmp.renameTo(dst))
                select(p); progress.value = null
            } catch (e: CancellationException) { progress.value = null; throw e
            } catch (e: Exception) {
                load()
                progress.value = Progress(0, p.size, G.ctx.getString(if (e is NoSpace) R.string.map_nospace else if (e is BadHash) R.string.map_badhash else R.string.map_neterror))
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

fun http(url: String, from: Long = 0): Conn {
    var u = URL(url)
    repeat(6) {
        val c = u.openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000; c.instanceFollowRedirects = false
        c.setRequestProperty("User-Agent", "Creuza"); if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
        when (val code = c.responseCode) {
            in 300..399 -> { u = URL(u, c.getHeaderField("Location")); check(u.protocol == "https"); c.disconnect() }
            200, 206 -> return Conn(c.inputStream, code) { c.disconnect() }
            else -> { c.disconnect(); throw java.io.IOException("HTTP $code") }
        }
    }
    throw java.io.IOException("redirect")
}

fun sha(f: File): String { val d = MessageDigest.getInstance("SHA-256"); f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }; return d.digest().joinToString("") { "%02x".format(it) } }
