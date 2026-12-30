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
    /** Con cosa si colora il percorso, uguale in tutte le schermate. */
    var metric: Metric get() = db.get("metric")?.let { m -> Metric.entries.firstOrNull { it.name == m } } ?: Metric.SLOPE; set(v) = db.put("metric", v.name)
    /** Cresce quando cambiano i dati delle uscite passate. */
    val hikesRev = MutableStateFlow(0)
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

class Progress(val done: Long, val total: Long, val error: String? = null, val id: String = "", val step: String? = null)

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
        if (job?.isActive != true) root().listFiles { f -> f.name.startsWith(".$AREA") }?.forEach { it.deleteRecursively() }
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
    /** Quote attorno a un percorso, anche oltre il contorno delle zone: per l'ombra contano i monti vicini, non i confini. */
    fun terrain(r: Route): Elevation { val la = r.lat.min() - .4..r.lat.max() + .4; val lo = r.lon.min() - .6..r.lon.max() + .6
        val l = packs.value.filter { it.bbox[0] < lo.endInclusive && it.bbox[2] > lo.start && it.bbox[1] < la.endInclusive && it.bbox[3] > la.start }.mapNotNull { p -> runCatching { p.bbox to data(p).dem }.getOrNull() }
        return object : Elevation { override fun at(lat: Double, lon: Double): Double { for ((b, d) in l) if (lon >= b[0] && lon <= b[2] && lat >= b[1] && lat <= b[3]) { val z = d.at(lat, lon); if (!z.isNaN()) return z }; return Double.NaN } } }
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

    /** Chi ha finito il benvenuto senza nessuna mappa riceve quella dentro l'app, a meno che l'abbia eliminata lui. */
    fun ensureOwn() { if (G.onboarded && packs.value.isEmpty() && job?.isActive != true && G.db.get("noOwn") == null) bundled()?.let { install(it, true) } }

    fun delete(p: Pack) {
        G.db.put("noOwn", "1")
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
    private val live = java.util.concurrent.ConcurrentHashMap.newKeySet<HttpURLConnection>()
    fun cancel() { job?.cancel(); val l = live.toList(); G.scope.launch(Dispatchers.IO) { l.forEach { runCatching { it.disconnect() } } } }

    // ── Aree da OpenStreetMap ──
    const val AREA = "area-"; const val AREA_KM = 24.0
    internal var OVERPASS = listOf("https://overpass-api.de/api/interpreter", "https://overpass.private.coffee/api/interpreter")
    internal var TERRAIN = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium"
    /** Il centro si arrotonda a un centesimo di grado: riprovando nello stesso posto si riusa ciò che è già arrivato. */
    fun areaBox(lat: Double, lon: Double) = Box.around(Math.round(lat * 100) / 100.0, Math.round(lon * 100) / 100.0, AREA_KM)
    fun areaPack(lat: Double, lon: Double, name: String = "", version: String = "", files: List<PackFile> = emptyList()): Pack { val b = areaBox(lat, lon)
        return Pack(1, "$AREA${Math.round(lat * 100)}_${Math.round(lon * 100)}", name, version, listOf(b.w, b.s, b.e, b.n), files, "© OpenStreetMap contributors (ODbL) · Terrain Tiles") }

    /** Chiede a OpenStreetMap un'area di [AREA_KM] km di lato e la prepara sul telefono, negli stessi formati delle mappe pronte. */
    fun installArea(lat: Double, lon: Double) {
        if (job?.isActive == true) return
        val id = areaPack(lat, lon).id; val b = areaBox(lat, lon); val tmp = File(root(), ".$id"); val out = File(tmp, "out")
        fun say(done: Int, step: Int) { progress.value = Progress(done.toLong(), 100, id = id, step = G.ctx.getString(step)) }
        say(0, R.string.area_ask)
        job = G.scope.launch(Dispatchers.IO) {
            try {
                if (root().usableSpace < 250_000_000) throw NoSpace()
                out.deleteRecursively(); out.mkdirs()
                // due domande alla volta, una per server: di più i server pubblici non ne accettano
                val got = java.util.concurrent.atomic.AtomicInteger(); val two = kotlinx.coroutines.sync.Semaphore(2)
                coroutineScope { Osm.queries(b).forEachIndexed { i, q -> launch { two.acquire(); try { ask(q, File(tmp, "$i.json"), i) } finally { two.release() }; say(15 * got.incrementAndGet(), R.string.area_ask) } } }
                val tiles = Grid.tiles(b); val n = java.util.concurrent.atomic.AtomicInteger(); val gate = kotlinx.coroutines.sync.Semaphore(6)
                coroutineScope { for ((x, y) in tiles) launch { gate.acquire(); try { terrain(x, y, File(tmp, "$x-$y.png")) } finally { gate.release() }; say(60 + 15 * n.incrementAndGet() / tiles.size, R.string.area_heights) } }
                say(76, R.string.area_make)
                fun doc(i: Int) = File(tmp, "$i.json").inputStream().use(Osm::read)
                fun put(s: String, f: (java.io.OutputStream) -> Unit) = File(out, id + s).outputStream().buffered(1 shl 16).use(f)
                // un documento alla volta: i telefoni danno a un'app poca memoria
                val t = TileMaker(b); run { val w = Osm.marks(doc(0)); put(".graph") { Osm.graph(w, b, it) }; t.ways(w) }; ensureActive(); say(80, R.string.area_make)
                val pts = Osm.points(doc(1)); t.points(pts); put(".poi") { Osm.writePoints(pts, it) }
                t.background(doc(2), doc(3)); ensureActive(); say(84, R.string.area_make)
                val g = Grid(b, { x, y -> File(tmp, "$x-$y.png").takeIf { it.length() > 0 }?.let(::pixels) }, t.hasSea); put(".dem", g::write); t.contours(g); ensureActive(); say(90, R.string.area_make)
                put(".pmtiles", t::write); ensureActive(); say(95, R.string.area_make); put("-rilievo.pmtiles") { TileMaker.relief(g, it) }
                val p = areaPack(lat, lon, Osm.nameFor(pts, (b.s + b.n) / 2, (b.w + b.e) / 2) ?: "%.2f, %.2f".format(lat, lon), java.time.LocalDate.now().toString().replace('-', '.'), out.listFiles()!!.sortedBy { it.name }.map { PackFile(it.name, it.length(), sha(it)) })
                File(out, "pack.json").writeText(BricJson.encodeToString(Pack.serializer(), p)); ensureActive()
                val dst = File(root(), id); if (current.value?.pack?.id == id) current.value = null
                synchronized(this@MapStore) { open.keys.removeAll { it.startsWith("$id/") } }
                dst.deleteRecursively(); check(out.renameTo(dst)); tmp.deleteRecursively()
                packs.value = installed(); select(p); progress.value = null
            } catch (e: Throwable) {
                if (!isActive || e is CancellationException) { tmp.deleteRecursively(); progress.value = null; return@launch }
                if (e !is Exception && e !is OutOfMemoryError) throw e
                progress.value = Progress(0, 100, G.ctx.getString(when (e) { is NoSpace -> R.string.map_nospace; is OutOfMemoryError -> R.string.area_big; is Osm.Incomplete, is HttpError -> R.string.area_busy; is java.io.IOException -> R.string.area_net; else -> R.string.area_bad }), id)
            } finally { live.clear() }
        }
    }
    /** I server pubblici rispondono spesso "occupato": si riprova con calma, alternandoli. */
    private suspend fun ask(q: String, dst: File, first: Int) {
        if (dst.exists()) return
        val tmp = File(dst.path + ".tmp"); var last: Exception? = null
        for (k in 0 until 8) {
            if (k > 0) delay(minOf(1500L * k, 6000)); currentCoroutineContext().ensureActive()
            try {
                http(OVERPASS[(first + k) % OVERPASS.size] + "?data=" + java.net.URLEncoder.encode(q, "UTF-8"), wait = 75_000) { live += it }.use { c -> tmp.outputStream().use { c.stream.copyTo(it) } }
                // un errore a metà strada arriva come nota in fondo a una risposta "riuscita"
                val end = java.io.RandomAccessFile(tmp, "r").use { r -> r.seek(maxOf(0, r.length() - 600)); ByteArray((r.length() - r.filePointer).toInt()).also(r::readFully).toString(Charsets.UTF_8) }
                if ("\"remark\"" in end && "error" in end || !end.trimEnd().endsWith("}")) throw Osm.Incomplete(end.takeLast(200))
                check(tmp.renameTo(dst)); return
            } catch (e: java.net.UnknownHostException) { last = e; if (k >= 1) break } catch (e: java.io.IOException) { last = e }
        }
        throw last!!
    }
    /** Un file vuoto vuol dire che lì la tile non esiste. */
    private suspend fun terrain(x: Int, y: Int, dst: File) { if (dst.exists()) return; val tmp = File(dst.path + ".tmp"); var last: Exception? = null
        for (k in 0 until 4) { if (k > 0) delay(800L * k); try { http("$TERRAIN/${Grid.ZOOM}/$x/$y.png").use { c -> tmp.outputStream().use { c.stream.copyTo(it) } }; check(tmp.renameTo(dst)); return } catch (e: HttpError) { if (e.code == 404) { dst.createNewFile(); return }; last = e } catch (e: java.io.IOException) { last = e } }
        throw last!! }
    private fun pixels(f: File): IntArray { val b = android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inScaled = false; inPremultiplied = false }) ?: throw java.io.IOException("tile"); return IntArray(65536).also { b.getPixels(it, 0, 256, 0, 0, 256, 256); b.recycle() } }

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

fun http(url: String, from: Long = 0, wait: Int = 30_000, hold: (HttpURLConnection) -> Unit = {}): Conn {
    var u = URL(url)
    repeat(6) {
        val c = u.openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = wait; c.instanceFollowRedirects = false
        c.setRequestProperty("User-Agent", "Bric/${BuildConfig.VERSION_NAME} (Android)"); if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
        hold(c)
        when (val code = c.responseCode) {
            in 300..399 -> { u = URL(u, c.getHeaderField("Location")); check(u.protocol == "https"); c.disconnect() }
            200, 206 -> return Conn(c.inputStream, code) { c.disconnect() }
            else -> { c.disconnect(); throw HttpError(code) }
        }
    }
    throw java.io.IOException("redirect")
}

fun sha(f: File): String { val d = MessageDigest.getInstance("SHA-256"); f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }; return d.digest().joinToString("") { "%02x".format(it) } }
