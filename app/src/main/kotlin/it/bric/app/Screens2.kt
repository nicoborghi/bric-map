package it.bric.app

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.graphics.*
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import it.bric.core.*
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

// ── Cronologia ────────────────────────────────────────────────
@Composable
fun HistoryScreen(a: MainActivity) { val rev by G.hikesRev.collectAsState(); val l = remember(rev) { G.db.hikes() }
    Column(Modifier.fillMaxSize()) { TopBar(t(R.string.history), { a.nav.back() })
        if (l.isEmpty()) Text(t(R.string.no_hikes), Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge)
        LazyColumn(contentPadding = PaddingValues(20.dp)) { items(l, { it.id }) { h -> ListRow(h.name, "${Fmt.day(h.start)}  ·  ${Fmt.km(h.stats?.distance ?: 0.0)}  ·  ${Fmt.dur(h.stats?.totalSec ?: 0.0)}", if (h.edits.isNotEmpty()) t(R.string.edited) else null) { a.nav.go(Screen.HikeView(h.id)) } } } } }

class HikeData(val hike: Hike, val engine: HikeEngine, val stats: HikeStats, val profile: Route?)
fun loadHike(id: Long, edits: List<Edit>? = null): HikeData { val h = G.db.hike(id)!!
    val e = HikeEngine.replay(G.db.hikeRoute(id), PaceModel(), h.start, GpsMode.valueOf(h.mode), MapStore.dem, G.db.fixes(id), G.db.events(id), edits ?: h.edits)
    return HikeData(h, e, e.stats(h.end ?: h.start), trackRoute(e.track)) }

/** Cambia quando cambia il modo di ricostruire le uscite: quelle passate si rifanno una volta dai dati grezzi. */
const val TRACK_VERSION = "2"
fun refreshHikes() {
    if (G.db.get("track") == TRACK_VERSION) return
    var ok = true
    for (h in G.db.hikes()) runCatching { G.db.setEdits(h.id, h.edits, loadHike(h.id).stats) }.onFailure { ok = false }
    if (ok) G.db.put("track", TRACK_VERSION)
    G.hikesRev.value++
}

/** Cosa si può salvare di un'uscita: la strada fatta ripulita, le misure grezze, il percorso di partenza. */
enum class Export { CLEAN, RAW, PLAN }
fun exportHike(x: HikeData, e: Export): Pair<String, ByteArray>? { val n = x.hike.name; val c = G.ctx
    fun file(k: Int) = "$n - ${c.getString(k)}.gpx"
    return when (e) {
        Export.CLEAN -> { val tr = x.engine.track; val r = trackRoute(tr); if (tr.size < 2) null else file(R.string.gpx_f_clean) to Gpx.write(n, listOf(tr.map { Pt(it.lat, it.lon, it.ele, it.t) }), bricJson = r?.let { BricJson.encodeToString(SharedData.serializer(), SharedData(route = it.renamed(n), start = x.hike.start, stats = x.stats, track = tr)) }).toByteArray() }
        Export.RAW -> G.db.fixes(x.hike.id).takeIf { it.size > 1 }?.let { f -> file(R.string.gpx_f_raw) to Gpx.write(n, listOf(f.map { Pt(it.lat, it.lon, it.ele, it.t) })).toByteArray() }
        Export.PLAN -> G.db.hikeRoute(x.hike.id)?.let { r -> file(R.string.gpx_f_plan) to Gpx.write(n, listOf(r.points()), bricJson = BricJson.encodeToString(SharedData.serializer(), SharedData(route = r))).toByteArray() }
    } }

@Composable
fun HikeScreen(a: MainActivity, id: Long) {
    var d by remember { mutableStateOf<HikeData?>(null) }; var edits by remember { mutableStateOf<List<Edit>?>(null) }; val ctl = remember { MapCtl() }; val scope = rememberCoroutineScope()
    var edit by remember { mutableStateOf(false) }; var ren by remember { mutableStateOf(false) }; var del by remember { mutableStateOf(false) }; var save by remember { mutableStateOf(false) }; var range by remember { mutableStateOf(0f..1f) }; var first by remember { mutableStateOf(true) }; var was by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(edits) { d = withContext(Dispatchers.Default) { edits?.let { e -> loadHike(id, e).also { G.db.setEdits(id, e, it.stats) } } ?: loadHike(id) }; d?.let { ctl.track(it.engine.track); if (first && it.engine.track.size > 1) { first = false; ctl.fit(it.engine.track.map { p -> Pt(p.lat, p.lon) }) } } }
    val x = d
    Column(Modifier.fillMaxSize()) {
        TopBar(x?.hike?.name ?: "", { a.nav.back() }) { IconButton({ ren = true }, Modifier.size(52.dp)) { Icon(Ic.Pencil, t(R.string.rename)) }; IconButton({ del = true }, Modifier.size(52.dp)) { Icon(Ic.Trash, t(R.string.delete)) } }
        if (x == null) { Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }; return@Column }
        val cur = edits ?: x.hike.edits; val t0 = x.hike.start; val t1 = x.hike.end ?: t0; fun at(f: Float) = t0 + ((t1 - t0) * f.toDouble()).toLong()
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            HikeSummary(x.hike.copy(edits = cur), x.stats, x.profile) { MapPane(ctl, it) }
            Column(Modifier.padding(horizontal = 20.dp).navigationBarsPadding()) {
                BigButton(t(R.string.postcard), Modifier.fillMaxWidth()) { a.nav.go(Screen.Postcard(id)) }; Spacer(Modifier.height(10.dp))
                Row { SoftButton(t(R.string.export_gpx), Modifier.weight(1f), Ic.Share) { save = true }
                    Spacer(Modifier.width(10.dp)); SoftButton(t(if (edit) R.string.close else R.string.correct), Modifier.weight(1f), Ic.Pencil) { edit = !edit } }
                if (edit) Section(t(R.string.corrections)) {
                    Text(t(R.string.edit_hint), style = MaterialTheme.typography.bodyMedium)
                    RangeSlider(range, { range = it; ctl.pick(x.engine.track.minByOrNull { p -> kotlin.math.abs(p.t - at(it.start)) }?.let { p -> Pt(p.lat, p.lon) }) }, Modifier.padding(vertical = 8.dp))
                    Text("${Fmt.time(at(range.start))} – ${Fmt.time(at(range.endInclusive))}", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(8.dp))
                    val a0 = at(range.start); val a1 = at(range.endInclusive); fun add(e: Edit) { edits = cur + e; range = 0f..1f; ctl.pick(null) }
                    SoftButton(t(R.string.edit_trim), Modifier.fillMaxWidth()) { add(Edit.Trim(a0, a1)) }; Spacer(Modifier.height(8.dp))
                    SoftButton(t(R.string.edit_drop), Modifier.fillMaxWidth()) { add(Edit.Drop(a0, a1)) }; Spacer(Modifier.height(8.dp))
                    Row { SoftButton(t(R.string.edit_pause), Modifier.weight(1f)) { add(Edit.SetPause(a0, a1, true)) }; Spacer(Modifier.width(8.dp)); SoftButton(t(R.string.edit_nopause), Modifier.weight(1f)) { add(Edit.SetPause(a0, a1, false)) } }
                    x.engine.route?.let { r -> Spacer(Modifier.height(14.dp)); Text(t(R.string.edit_was, Fmt.time(a0)), style = MaterialTheme.typography.bodyMedium)
                        ElevationChart(r, Modifier.fillMaxWidth().height(140.dp), pick = was, onPick = { was = it; ctl.pick(r.at(it)) }); was?.let { w -> SoftButton(t(R.string.here_at, Fmt.km(w)), Modifier.fillMaxWidth()) { add(Edit.WasHere(a0, w)); was = null } } }
                    if (cur.isNotEmpty()) { Spacer(Modifier.height(10.dp)); Row { SoftButton(t(R.string.undo_last), Modifier.weight(1f), Ic.Undo) { edits = cur.dropLast(1) }; Spacer(Modifier.width(8.dp)); SoftButton(t(R.string.undo_all), Modifier.weight(1f)) { edits = emptyList() } } }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
    if (ren && x != null) NameDialog(t(R.string.rename), x.hike.name, { ren = false }) { n -> G.db.renameHike(id, n); ren = false; scope.launch { d = withContext(Dispatchers.Default) { loadHike(id) } } }
    if (save && x != null) AlertDialog({ save = false }, { TextButton({ save = false }) { Text(t(R.string.cancel)) } }, title = { Text(t(R.string.gpx_title)) }, text = { Column {
        for ((e, l, s) in listOf(Triple(Export.CLEAN, R.string.gpx_clean, R.string.gpx_clean_t), Triple(Export.RAW, R.string.gpx_raw, R.string.gpx_raw_t), Triple(Export.PLAN, R.string.gpx_plan, R.string.gpx_plan_t))) if (e != Export.PLAN || x.engine.route != null)
            Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { save = false; scope.launch { val f = withContext(Dispatchers.Default) { exportHike(x, e) }; if (f != null) a.share(G.shareFile(f.first, f.second), null, "application/gpx+xml") else a.message = a.getString(R.string.gpx_none) } }.padding(vertical = 10.dp, horizontal = 6.dp)) { Text(t(l), style = MaterialTheme.typography.titleMedium); Text(t(s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } } })
    if (del) Confirm(t(R.string.delete), t(R.string.delete_hike), t(R.string.delete), { del = false }) { G.db.deleteHike(id); a.nav.back() }
}

@Composable
fun HikeSummary(h: Hike, s: HikeStats, p: Route?, map: @Composable (Modifier) -> Unit) {
    map(Modifier.fillMaxWidth().height(300.dp)); if (p != null) ElevationChart(p, Modifier.fillMaxWidth().height(140.dp).padding(6.dp))
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row { Text(Fmt.date(h.start), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); if (h.edits.isNotEmpty()) Text(t(R.string.edited), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Row { Datum(Fmt.km(s.distance), t(R.string.distance), Modifier.weight(1f), true, MaterialTheme.colorScheme.primary); Datum(Fmt.dur(s.totalSec), t(R.string.total_time), Modifier.weight(1f), true) }
        Row { Datum("↑ ${Fmt.m(s.ascent)}", t(R.string.ascent), Modifier.weight(1f)); Datum("↓ ${Fmt.m(s.descent)}", t(R.string.descent), Modifier.weight(1f)) }
        Row { Datum(Fmt.dur(s.movingSec), t(R.string.moving), Modifier.weight(1f)); Datum(Fmt.dur(s.pauseSec), t(R.string.pauses), Modifier.weight(1f)) }
        if (s.estimatedDistance > 100) Text(t(R.string.est_part, Fmt.km(s.estimatedDistance)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ── Cartolina ─────────────────────────────────────────────────
object PostcardArt {
    const val W = 1080; const val H = 1350
    fun draw(photo: Bitmap?, name: String, date: String, s: HikeStats, track: List<TrackPt>, profile: Route?, face: Typeface): Bitmap {
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (photo != null) { val k = max(W / photo.width.toFloat(), H / photo.height.toFloat()); val w = W / k; val h = H / k; val l = (photo.width - w) / 2; val t = (photo.height - h) / 2
            c.drawBitmap(photo, Rect(l.toInt(), t.toInt(), (l + w).toInt(), (t + h).toInt()), Rect(0, 0, W, H), p) } else backdrop(c, p)
        p.shader = LinearGradient(0f, 0f, 0f, 360f, 0x99081C1E.toInt(), 0, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, W.toFloat(), 360f, p)
        p.shader = LinearGradient(0f, H - 640f, 0f, H.toFloat(), intArrayOf(0, 0xB3081C1E.toInt(), 0xEB081C1E.toInt()), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP); c.drawRect(0f, H - 640f, W.toFloat(), H.toFloat(), p); p.shader = null
        fun f(w: Int) = if (Build.VERSION.SDK_INT >= 28) Typeface.create(face, w, false) else Typeface.create(face, if (w > 550) Typeface.BOLD else Typeface.NORMAL)
        p.color = 0xFFFFFFFF.toInt(); p.typeface = f(700); p.textSize = 78f
        // titolo su due righe al massimo
        val words = name.split(' '); val lines = ArrayList<String>(); for (w in words) if (lines.isNotEmpty() && p.measureText(lines.last() + " " + w) < W - 144) lines[lines.size - 1] += " $w" else lines += w
        var y = 134f; for ((i, l) in lines.take(2).withIndex()) { var x = if (i == 1 && lines.size > 2) "$l…" else l; while (p.measureText(x) > W - 144 && x.length > 4) x = x.dropLast(2) + "…"; c.drawText(x, 72f, y, p); y += 84f }
        p.typeface = f(500); p.textSize = 36f; p.alpha = 225; c.drawText(date, 72f, y - 22f, p); p.alpha = 255
        // traccia, al centro
        if (track.size > 1) { val la0 = track.minOf { it.lat }; val la1 = track.maxOf { it.lat }; val lo0 = track.minOf { it.lon }; val lo1 = track.maxOf { it.lon }; val kx = Math.cos(Math.toRadians((la0 + la1) / 2)); val box = RectF(150f, 330f, W - 150f, 850f)
            val sc = min(box.width() / max((lo1 - lo0) * kx, 1e-5), box.height() / max(la1 - la0, 1e-5)); val ox = box.centerX() - (lo0 + lo1) / 2 * kx * sc; val oy = box.centerY() + (la0 + la1) / 2 * sc
            fun px(t: TrackPt) = (t.lon * kx * sc + ox).toFloat()
            fun py(t: TrackPt) = (oy - t.lat * sc).toFloat()
            val path = Path(); track.forEachIndexed { i, t -> if (i == 0) path.moveTo(px(t), py(t)) else path.lineTo(px(t), py(t)) }
            p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
            p.color = 0x59081C1E; p.strokeWidth = 25f; c.drawPath(path, p); p.color = 0xFFF6F3EC.toInt(); p.strokeWidth = 17f; c.drawPath(path, p); p.color = 0xFFC4542F.toInt(); p.strokeWidth = 5.5f; c.drawPath(path, p)
            p.style = Paint.Style.FILL; for ((q, col) in listOf(track.last() to 0xFFC4542F.toInt(), track.first() to 0xFF0F6466.toInt())) { p.color = -1; c.drawCircle(px(q), py(q), 19f, p); p.color = col; c.drawCircle(px(q), py(q), 12.5f, p) } }
        // altimetria
        if (profile != null) { val z = DoubleArray(301) { profile.at(profile.length * it / 300).ele }; val mn = z.min(); val sp = max(z.max() - mn, 80.0); val x0 = 72f; val w = W - 144f; val y1 = 1090f; val hh = 130f
            val l = Path(); for (i in 0..300) { val x = x0 + w * i / 300; val yy = (y1 - (z[i] - mn) / sp * hh).toFloat(); if (i == 0) l.moveTo(x, yy) else l.lineTo(x, yy) }
            val ar = Path(l); ar.lineTo(x0 + w, y1); ar.lineTo(x0, y1); ar.close(); p.style = Paint.Style.FILL; p.shader = LinearGradient(0f, y1 - hh, 0f, y1, 0xB37CC9C6.toInt(), 0x267CC9C6, Shader.TileMode.CLAMP); c.drawPath(ar, p); p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = 5f; p.color = 0xFFF6F3EC.toInt(); c.drawPath(l, p); p.style = Paint.Style.FILL }
        // dati
        val vals = listOf(Fmt.km(s.distance) to G.ctx.getString(R.string.distance), "↑ ${Fmt.m(s.ascent)}" to G.ctx.getString(R.string.ascent), Fmt.dur(s.movingSec) to G.ctx.getString(R.string.moving))
        vals.forEachIndexed { i, (v, l) -> val x = 72f + i * (W - 144f) / 3; p.color = -1; p.typeface = f(700); p.textSize = 60f; val m = p.measureText(v); if (m > 300) p.textSize *= 300 / m; c.drawText(v, x, 1190f, p); p.typeface = f(400); p.textSize = 32f; p.alpha = 205; c.drawText(l, x, 1234f, p); p.alpha = 255 }
        // filo di mattoni e firma
        p.color = 0xFFC4542F.toInt(); var x = 72f; while (x < W - 260) { c.drawRect(x, 1290f, x + 34, 1297f, p); x += 42 }; p.color = -1; p.typeface = f(600); p.textSize = 34f; p.textAlign = Paint.Align.RIGHT; c.drawText("Bric", W - 72f, 1304f, p); p.textAlign = Paint.Align.LEFT
        return b
    }

    /** Senza foto: crinali a strati, mare e sole basso. */
    private fun backdrop(c: Canvas, p: Paint) {
        p.shader = LinearGradient(0f, 0f, 0f, 800f, intArrayOf(0xFF1D5F68.toInt(), 0xFF6FB0AE.toInt(), 0xFFF3D9B0.toInt()), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP); c.drawRect(0f, 0f, W.toFloat(), 820f, p); p.shader = null
        p.color = 0xFFFBE9C6.toInt(); c.drawCircle(800f, 600f, 62f, p)
        p.shader = LinearGradient(0f, 760f, 0f, H.toFloat(), 0xFF86BDBB.toInt(), 0xFF0E4A4F.toInt(), Shader.TileMode.CLAMP); c.drawRect(0f, 760f, W.toFloat(), H.toFloat(), p); p.shader = null
        val r = java.util.Random(7)
        for ((k, col) in listOf(0xFF5C9A9A, 0xFF35787B, 0xFF1D5C60, 0xFF0E4347).withIndex()) { val q = Path(); val base = 700f + k * 95; val amp = 95f + k * 22; val a = r.nextFloat() * 6; q.moveTo(0f, H.toFloat())
            for (x in 0..W step 12) { val u = x / W.toFloat(); val fall = if (k < 2) 1 - u * .85f else .45f + .55f * Math.abs(u - .55f); val y = base - amp * fall * (1.2f + Math.sin(u * 5.0 + a).toFloat() * .55f + Math.sin(u * 13.0 + a * 2).toFloat() * .22f + Math.sin(u * 31.0 + a).toFloat() * .07f); q.lineTo(x.toFloat(), y) }
            q.lineTo(W.toFloat(), H.toFloat()); q.close(); p.color = col.toInt(); c.drawPath(q, p) }
    }
}

@Composable
fun PostcardScreen(a: MainActivity, id: Long) {
    var bmp by remember { mutableStateOf<Bitmap?>(null) }; var uri by remember { mutableStateOf<Uri?>(null) }; val face = remember { a.resources.getFont(R.font.bricolage) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) uri = it }
    LaunchedEffect(uri) { bmp = withContext(Dispatchers.Default) { val d = loadHike(id); val ph = uri?.let { runCatching { photo(a, it) }.getOrNull() }; PostcardArt.draw(ph, d.hike.name, Fmt.date(d.hike.start), d.stats, d.engine.track, d.profile, face) } }
    Column(Modifier.fillMaxSize()) { TopBar(t(R.string.postcard), { a.nav.back() })
        Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp), Alignment.Center) { bmp?.let { Image(it.asImageBitmap(), t(R.string.postcard), contentScale = ContentScale.Fit) } ?: CircularProgressIndicator() }
        Row(Modifier.navigationBarsPadding().padding(16.dp)) { SoftButton(t(R.string.choose_photo), Modifier.weight(1f)) { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }; Spacer(Modifier.width(10.dp))
            BigButton(t(R.string.share), Modifier.weight(1f), Ic.Share, bmp != null) { bmp?.let { b -> val o = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 93, o); a.share(G.shareFile("bric.jpg", o.toByteArray()), null, "image/jpeg") } } } }
}

private fun photo(a: MainActivity, u: Uri): Bitmap {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; a.contentResolver.openInputStream(u)!!.use { BitmapFactory.decodeStream(it, null, o) }
    var k = 1; while (min(o.outWidth, o.outHeight) / (k * 2) >= 1080) k *= 2
    val b = a.contentResolver.openInputStream(u)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = k }) }!!
    val rot = a.contentResolver.openInputStream(u)!!.use { androidx.exifinterface.media.ExifInterface(it).rotationDegrees }
    return if (rot == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
}

// ── Dove sono ─────────────────────────────────────────────────
@Suppress("MissingPermission")
@Composable
fun WhereScreen(a: MainActivity) {
    var f by remember { mutableStateOf(lastFix(a)) }; var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) f = lastFix(a) }; val ok = a.has(Manifest.permission.ACCESS_FINE_LOCATION)
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    androidx.lifecycle.compose.LifecycleStartEffect(ok) { val lm = a.getSystemService(LocationManager::class.java)
        val l = LocationListenerCompat { f = Fix(it.time, it.latitude, it.longitude, if (it.hasAltitude()) it.altitude else Double.NaN, it.accuracy.toDouble()) }
        if (ok) runCatching { LocationManagerCompat.requestLocationUpdates(lm, LocationManager.GPS_PROVIDER, LocationRequestCompat.Builder(2000).setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY).build(), l, a.mainLooper) }
        onStopOrDispose { runCatching { LocationManagerCompat.removeUpdates(lm, l) } } }
    val ele = f?.let { x -> MapStore.dem.at(x.lat, x.lon).takeIf { !it.isNaN() } ?: x.ele.takeIf { !it.isNaN() } }
    val ctl = remember { MapCtl() }; var follow by remember { mutableStateOf(true) }; var first by remember { mutableStateOf(true) }
    LaunchedEffect(f) { val x = f ?: return@LaunchedEffect; ctl.pos(Pt(x.lat, x.lon), System.currentTimeMillis() - x.t > 120_000); if (first) { first = false; ctl.center(x.lat, x.lon, 15.0) } else if (follow) ctl.center(x.lat, x.lon) }
    DisposableEffect(Unit) { ctl.onPan = { follow = false }; onDispose { ctl.onPan = null } }
    val copied = t(R.string.copied)
    WhereContent(f, ele, now, ok, { MapPane(ctl, it) }, { a.nav.back() }, { ask.launch(Manifest.permission.ACCESS_FINE_LOCATION) }, { f?.let { follow = true; ctl.center(it.lat, it.lon, 15.0) } },
        { f?.let { a.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("", Fmt.latLon(it.lat, it.lon))); if (Build.VERSION.SDK_INT < 33) android.widget.Toast.makeText(a, copied, android.widget.Toast.LENGTH_SHORT).show() } },
        { f?.let { a.share(null, a.getString(R.string.where_msg, Fmt.coord(it.lat), Fmt.coord(it.lon), Fmt.time(it.t), it.acc.toInt()), "text/plain") } })
}

/** Mappa a tutto schermo e, in basso, un riquadro con le coordinate da copiare o condividere. */
@Composable
fun WhereContent(f: Fix?, ele: Double?, now: Long, ok: Boolean, map: @Composable (Modifier) -> Unit, onBack: () -> Unit, onAsk: () -> Unit, onCenter: () -> Unit, onCopy: () -> Unit, onShare: () -> Unit) = Column(Modifier.fillMaxSize()) { TopBar(t(R.string.where), onBack)
    Box(Modifier.weight(1f)) {
        map(Modifier.fillMaxSize())
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp)) {
            if (f != null) { RoundButton(Ic.Target, t(R.string.my_position), Modifier.align(Alignment.End), onClick = onCenter); Spacer(Modifier.height(10.dp)) }
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 4.dp) { Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (!ok) { Text(t(R.string.perm_text), style = MaterialTheme.typography.bodyMedium); Spacer(Modifier.height(12.dp)); BigButton(t(R.string.go_on), Modifier.fillMaxWidth(), onClick = onAsk) }
                else if (f == null) Text(t(R.string.searching_long), style = MaterialTheme.typography.titleMedium) else {
                    SelectionContainer { Text(Fmt.latLon(f.lat, f.lon), style = MaterialTheme.typography.headlineMedium, maxLines = 1) }
                    Spacer(Modifier.height(10.dp)); Row { Datum(ele?.let(Fmt::m) ?: "–", t(R.string.altitude), Modifier.weight(1f)); Datum("± ${Fmt.m(f.acc)}", t(R.string.accuracy), Modifier.weight(1f)); Datum(Fmt.age((now - f.t).coerceAtLeast(0)), t(R.string.age), Modifier.weight(1f)) }
                    if (now - f.t > 120_000) Notice(t(R.string.old_fix), Modifier.padding(top = 12.dp))
                    Spacer(Modifier.height(14.dp)); Row { SoftButton(t(R.string.copy), Modifier.weight(1f), Ic.Copy, onClick = onCopy); Spacer(Modifier.width(10.dp)); SoftButton(t(R.string.share), Modifier.weight(1f), Ic.Share, onClick = onShare) } }
            } }
        }
    } }

// ── Dedica ────────────────────────────────────────────────────
@Composable
fun DedicaScreen(d: Dedication, onClose: () -> Unit) = Column(Modifier.fillMaxSize().background(Pal.Teal).systemBarsPadding().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
        Text(d.title, style = MaterialTheme.typography.displayMedium, color = Pal.Stone); Spacer(Modifier.height(16.dp)); BrickLine(Modifier.width(120.dp), Pal.BrickLight); Spacer(Modifier.height(24.dp))
        Text(d.text, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.W400, lineHeight = androidx.compose.ui.unit.TextUnit(32f, androidx.compose.ui.unit.TextUnitType.Sp)), color = Pal.Stone)
        if (d.signature.isNotEmpty()) Text(d.signature, Modifier.fillMaxWidth().padding(top = 28.dp), style = MaterialTheme.typography.headlineSmall, color = Pal.Stone, textAlign = TextAlign.End) }
    Button(onClose, Modifier.fillMaxWidth().heightIn(min = 58.dp), colors = ButtonDefaults.buttonColors(Pal.Stone, Pal.TealDeep), shape = MaterialTheme.shapes.medium) { Text(t(R.string.lets_walk), style = MaterialTheme.typography.labelLarge) } }

// ── Mappe ─────────────────────────────────────────────────────
/** Elenco pubblicato: subito l'ultimo letto, poi quello aggiornato. Il secondo valore dice se la lettura è fallita. */
@Composable
private fun rememberCatalog(again: Int): Pair<List<Pack>, Boolean> { var l by remember { mutableStateOf(emptyList<Pack>()) }; var bad by remember { mutableStateOf(false) }
    LaunchedEffect(again) { bad = false; withContext(Dispatchers.IO) { val old = MapStore.cachedCatalog(); val b = MapStore.bundled(); l = if (b != null && old.none { it.id == b.id }) old + b else old
        runCatching { MapStore.catalog() }.onSuccess { n -> l = if (b != null && n.none { it.id == b.id }) n + b else n }.onFailure { bad = true } } }
    return l to bad }

/** Se la zona è già dentro l'app si copia da lì, altrimenti si scarica. */
private fun getMap(p: Pack) { val b = MapStore.bundled(); val own = b != null && b.id == p.id && b.version == p.version; MapStore.install(if (own) b!! else p, own) }

@Composable
fun MapsScreen(a: MainActivity) {
    val packs by MapStore.packs.collectAsState(); val pr by MapStore.progress.collectAsState(); val hike by HikeControl.active.collectAsState(); var n by remember { mutableStateOf(0) }; val (cat, bad) = rememberCatalog(n)
    var sel by remember { mutableStateOf<String?>(null) }; var del by remember { mutableStateOf<Pack?>(null) }; val ctl = remember { MapCtl() }; val shown = remember(packs, cat) { (packs + cat.filter { c -> packs.none { it.id == c.id } }).sortedBy { it.name } }
    LaunchedEffect(shown, sel) { ctl.regions(shown.map { p -> p to if (p.id == sel) "sel" else if (packs.any { it.id == p.id }) "on" else "off" }) }
    LaunchedEffect(Unit) { ctl.center(42.2, 12.3, 4.2) }
    SideEffect { ctl.onTap = { la, lo -> val h = shown.filter { it.covers(la, lo) }; val i = h.indexOfFirst { it.id == sel }; sel = if (h.isEmpty()) null else h[(i + 1) % h.size].id } }
    val half = remember(pr == null, packs) { shown.filter { MapStore.partial(it.id) > 0 }.map { it.id }.toSet() }
    MapsContent(packs, cat, pr, half, sel, bad, MapStore.freeSpace(), { MapPane(ctl, it) }, { a.nav.back() }, { sel = it }, ::getMap, { MapStore.cancel() }, { del = it }, { n++ }) { a.pickArea = true; a.nav.reset(Screen.Explore) }
    del?.let { p -> if (packs.none { it.id == p.id }) { LaunchedEffect(p) { MapStore.discard(p.id); del = null } }
        else if (hike != null) AlertDialog({ del = null }, { TextButton({ del = null }) { Text(t(R.string.ok)) } }, text = { Text(t(R.string.map_busy)) })
        else Confirm(t(R.string.map_delete, p.name), t(R.string.map_delete_text), t(R.string.delete), { del = null }) { MapStore.delete(p); del = null } }
}

@Composable
fun MapsContent(packs: List<Pack>, cat: List<Pack>, pr: Progress?, half: Set<String>, sel: String?, bad: Boolean, free: Long, map: @Composable (Modifier) -> Unit, onBack: () -> Unit, onSelect: (String?) -> Unit, onGet: (Pack) -> Unit, onPause: () -> Unit, onDelete: (Pack) -> Unit, onRetry: () -> Unit, onArea: () -> Unit) = Column(Modifier.fillMaxSize()) { TopBar(t(R.string.maps), onBack)
    map(Modifier.fillMaxWidth().height(280.dp))
    val busy = pr != null && pr.error == null
    @Composable fun row(p: Pack, have: Pack?) { val mine = pr?.id == p.id; val on = p.id == sel
        Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(if (on) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent).clickable { onSelect(if (on) null else p.id) }.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(Modifier.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(p.name, style = MaterialTheme.typography.titleMedium); Text(if (mine && busy) t(R.string.map_loading, pr!!.done / 1_000_000, pr.total / 1_000_000) else t(R.string.map_size, p.size / 1_000_000) + if (have != null && have.version == p.version) "  ·  " + have.version else if (have != null) "  ·  " + t(R.string.map_newer) else if (p.id in half) "  ·  " + t(R.string.map_half) else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (mine && busy) IconButton(onPause, Modifier.size(52.dp)) { Icon(Ic.Close, t(R.string.pause_dl)) } else {
                    if (have == null || have.version != p.version) IconButton({ onGet(p) }, Modifier.size(52.dp), enabled = !busy) { Icon(Ic.Download, t(R.string.map_get, p.name, p.size / 1_000_000)) }
                    if (have != null || p.id in half) IconButton({ onDelete(p) }, Modifier.size(52.dp), enabled = !busy) { Icon(Ic.Trash, t(R.string.delete)) } } }
            if (mine && busy) LinearProgressIndicator({ if (pr!!.total > 0) pr.done.toFloat() / pr.total else 0f }, Modifier.fillMaxWidth().padding(vertical = 8.dp).height(8.dp))
            if (mine && pr?.error != null) Notice(pr.error, Modifier.padding(vertical = 6.dp), strong = true) } }
    val rest = cat.filter { c -> packs.none { it.id == c.id } }; val list = rememberLazyListState()
    LaunchedEffect(sel) { val i = packs.indexOfFirst { it.id == sel }; val k = rest.indexOfFirst { it.id == sel }; if (i >= 0) list.animateScrollToItem(i + if (pr?.step != null) 1 else 0) else if (k >= 0) list.animateScrollToItem(packs.size + 1 + k) }
    LazyColumn(Modifier.weight(1f), list, PaddingValues(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 40.dp)) {
        if (pr?.step != null) item { Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Text(pr.step, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); IconButton(onPause, Modifier.size(52.dp)) { Icon(Ic.Close, t(R.string.area_stop)) } }
            LinearProgressIndicator({ pr.done.toFloat() / pr.total }, Modifier.fillMaxWidth().padding(vertical = 8.dp).height(8.dp)) } }
        items(packs, { "on" + it.id }) { p -> row(cat.firstOrNull { it.id == p.id } ?: p, p) }
        item { Text(t(R.string.map_space, packs.sumOf { it.size } / 1_000_000, Fmt.gb(free)), Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (rest.isNotEmpty()) Text(t(R.string.map_more), Modifier.padding(start = 12.dp, top = 10.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary) }
        items(rest, { "off" + it.id }) { p -> row(p, null) }
        item { Column(Modifier.padding(12.dp)) { Text(t(R.string.area_else), Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.bodyMedium); SoftButton(t(R.string.area_pick), Modifier.fillMaxWidth(), Ic.Map, enabled = !busy, onClick = onArea) } }
        item { if (bad) Column(Modifier.padding(12.dp)) { Notice(t(R.string.map_nolist), strong = cat.isEmpty()); Spacer(Modifier.height(10.dp)); SoftButton(t(R.string.retry), Modifier.fillMaxWidth(), onClick = onRetry) }
            Text(t(R.string.attribution_long), Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Cosa dire quando non c'è nessuna mappa: si sta preparando, qualcosa è andato storto, o manca davvero. */
@Composable
fun missingMap(): String? { val packs by MapStore.packs.collectAsState(); val p by MapStore.progress.collectAsState()
    return if (packs.isNotEmpty()) null else p?.let { it.error ?: it.step ?: t(R.string.map_prep, (100 * it.done / it.total.coerceAtLeast(1)).toInt()) } ?: t(R.string.no_map) }

/** Benvenuto: si sceglie la prima zona; all'inizio è proposta la Liguria. */
@Composable
fun FirstMapContent(packs: List<Pack>, cat: List<Pack>, p: Progress?, id: String, onPick: (String) -> Unit, onPause: () -> Unit) { var open by remember { mutableStateOf(false) }
    if (p != null && p.error == null) { Text((cat.firstOrNull { it.id == p.id }?.let { it.name + "  ·  " } ?: "") + t(R.string.map_loading, p.done / 1_000_000, p.total / 1_000_000), style = MaterialTheme.typography.bodyLarge); LinearProgressIndicator({ if (p.total > 0) p.done.toFloat() / p.total else 0f }, Modifier.fillMaxWidth().padding(vertical = 14.dp).height(8.dp)); SoftButton(t(R.string.pause_dl), Modifier.fillMaxWidth(), onClick = onPause); return }
    if (packs.isNotEmpty()) { Notice(t(R.string.map_active, packs[0].name, packs[0].version), icon = Ic.Check); return }
    val x = cat.firstOrNull { it.id == id } ?: cat.firstOrNull() ?: run { Text(t(R.string.map_listing)); return }
    if (p?.error != null) { Notice(p.error, strong = true); Spacer(Modifier.height(12.dp)) }
    Surface({ open = true }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) { Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(t(R.string.map_zone), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(x.name, style = MaterialTheme.typography.titleMedium) }
        Text(t(R.string.map_change), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) } }
    if (open) AlertDialog({ open = false }, { TextButton({ open = false }) { Text(t(R.string.cancel)) } }, title = { Text(t(R.string.map_pick)) }, text = { ZoneList(cat, x.id) { onPick(it); open = false } }) }

@Composable
fun ZoneList(cat: List<Pack>, id: String, onPick: (String) -> Unit) { val st = rememberLazyListState(cat.indexOfFirst { it.id == id }.coerceAtLeast(0))
    LazyColumn(Modifier.heightIn(max = 440.dp), st) { items(cat, { it.id }) { p -> Row(Modifier.fillMaxWidth().clickable { onPick(p.id) }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(p.id == id, null); Spacer(Modifier.width(12.dp)); Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge); Text(t(R.string.map_size, p.size / 1_000_000), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } } } }

// ── Batteria: istruzioni per marca ────────────────────────────
fun brandHelp(): Int = when (Build.MANUFACTURER.lowercase()) { "huawei", "honor" -> R.string.bat_huawei; "samsung" -> R.string.bat_samsung; "xiaomi", "redmi", "poco" -> R.string.bat_xiaomi; "oppo", "realme", "oneplus", "vivo" -> R.string.bat_oppo; else -> R.string.bat_generic }
fun batteryOk(a: MainActivity) = a.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(a.packageName)

@Suppress("BatteryLife")
@Composable
fun BatteryHelp(a: MainActivity) { var ok by remember { mutableStateOf(batteryOk(a)) }; val l = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { ok = batteryOk(a) }
    Text(t(R.string.bat_why), style = MaterialTheme.typography.bodyLarge); Spacer(Modifier.height(14.dp))
    if (ok) Notice(t(R.string.bat_ok), icon = Ic.Check) else BigButton(t(R.string.bat_allow), Modifier.fillMaxWidth()) { runCatching { l.launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + a.packageName))) }.onFailure { l.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }
    Text(t(brandHelp()), Modifier.padding(vertical = 14.dp), style = MaterialTheme.typography.bodyMedium)
    SoftButton(t(R.string.open_settings), Modifier.fillMaxWidth()) { val hw = Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"))
        if (Build.MANUFACTURER.lowercase() !in listOf("huawei", "honor") || runCatching { a.startActivity(hw) }.isFailure) a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.packageName))) } }

/** Il pulsante del secondo passo installa la zona proposta: andando avanti si ha sempre una mappa. */
@Composable
fun Onboarding(a: MainActivity, onDone: () -> Unit) { var step by remember { mutableStateOf(0) }; val packs by MapStore.packs.collectAsState(); val pr by MapStore.progress.collectAsState()
    val cat = rememberCatalog(0).first.sortedBy { it.name }; var id by remember { mutableStateOf("liguria") }; val own = remember { MapStore.bundled()?.id }
    val get = if (step == 1 && packs.isEmpty() && (pr == null || pr?.error != null)) cat.firstOrNull { it.id == id } ?: cat.firstOrNull() else null
    OnboardingFrame(step, t(listOf(R.string.ob1_title, R.string.ob2_title, R.string.ob3_title)[step]), if (get != null) zoneButton(get, own) else t(listOf(R.string.begin, R.string.go_on, R.string.finish)[step]), { get?.let(::getMap); if (step < 2) step++ else onDone() }) {
        when (step) { 0 -> Text(t(R.string.ob1_text), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.W400)); 1 -> { Text(t(R.string.ob2_text), style = MaterialTheme.typography.bodyLarge); Spacer(Modifier.height(18.dp)); FirstMapContent(packs, cat, pr, id, { id = it }) { MapStore.cancel() } }; else -> BatteryHelp(a) } } }

@Composable
fun zoneButton(p: Pack, own: String?) = if (p.id == own) t(R.string.map_own, p.name) else t(R.string.map_get, p.name, p.size / 1_000_000)

@Composable
fun OnboardingFrame(step: Int, title: String, button: String, onNext: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxWidth().height(if (step == 0) 300.dp else 150.dp).background(Pal.Teal)) {
        Image(androidx.compose.ui.res.painterResource(R.drawable.panorama), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
    BrickLine()
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp)) { Text(title, style = MaterialTheme.typography.displaySmall); Spacer(Modifier.height(14.dp)); content() }
    BigButton(button, Modifier.navigationBarsPadding().padding(20.dp).fillMaxWidth(), onClick = onNext) }

// ── Impostazioni ──────────────────────────────────────────────
@Composable
fun SettingsScreen(a: MainActivity) {
    var profs by remember { mutableStateOf(G.db.profiles()) }; var sel by remember { mutableStateOf(G.profile.id) }; var mode by remember { mutableStateOf(G.mode) }; var alert by remember { mutableStateOf(G.alert) }; val theme by G.themeFlow.collectAsState()
    var new by remember { mutableStateOf(false) }; var del by remember { mutableStateOf<Profile?>(null) }; val scope = rememberCoroutineScope(); var rel by remember { mutableStateOf<Release?>(null) }; var upd by remember { mutableStateOf("") }; var file by remember { mutableStateOf<java.io.File?>(null) }
    val out = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u -> if (u != null) scope.launch { a.message = withContext(Dispatchers.IO) { runCatching { a.contentResolver.openOutputStream(u)!!.use { it.write(Backup.export(G.db)) }; a.getString(R.string.backup_done) }.getOrElse { a.getString(R.string.backup_fail) } } } }
    val inp = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) scope.launch { a.message = withContext(Dispatchers.IO) { runCatching { val n = Backup.import(G.db, Backup.parse(a.contentResolver.openInputStream(u)!!.use { it.readBytes() })); G.db.put("track", ""); refreshHikes(); a.getString(R.string.restore_done, n) }.getOrElse { a.getString(R.string.restore_fail) } }; profs = G.db.profiles() } }
    fun check() { upd = a.getString(R.string.checking); scope.launch { val r = withContext(Dispatchers.IO) { runCatching { Updater.check(true) } }; rel = r.getOrNull(); upd = if (r.isFailure) a.getString(R.string.check_fail) else if (rel == null) a.getString(R.string.up_to_date) else "" } }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { Updater.check(false) }.getOrNull() }?.let { rel = it } }
    Column(Modifier.fillMaxSize()) { TopBar(t(R.string.settings), { a.nav.back() }); Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding()) {
        Section(t(R.string.pace)) { for (p in profs) Row(Modifier.fillMaxWidth().clickable { sel = p.id; G.profileId = p.id }.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) { RadioButton(p.id == sel, null); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(p.text(), style = MaterialTheme.typography.titleSmall); Text(if (p.pace.walkSec < 1800) t(R.string.pace_new) else t(R.string.pace_learned, Fmt.dur(p.pace.walkSec), Fmt.speed(p.pace.speed(0.0))), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (p.id !in listOf("normale", "tranquilla", "zaino")) IconButton({ del = p }, Modifier.size(48.dp)) { Icon(Ic.Trash, t(R.string.delete)) } }
            SoftButton(t(R.string.new_profile), Modifier.fillMaxWidth()) { new = true } }
        Section(t(R.string.gps_mode)) { Choice(listOf(GpsMode.PRECISE to t(R.string.mode_precise), GpsMode.BALANCED to t(R.string.mode_balanced), GpsMode.SAVER to t(R.string.mode_saver)), mode) { mode = it; G.mode = it }; Text(t(when (mode) { GpsMode.PRECISE -> R.string.mode1; GpsMode.BALANCED -> R.string.mode2; else -> R.string.mode3 }), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall) }
        Section(t(R.string.alert)) { Choice(listOf("vibrate" to t(R.string.a_vib), "sound" to t(R.string.a_snd), "both" to t(R.string.a_both), "none" to t(R.string.a_none)), alert) { alert = it; G.alert = it; if (it != "none") HikeService.channels(a) } }
        Section(t(R.string.theme)) { Choice(listOf("auto" to t(R.string.th_auto), "light" to t(R.string.th_light), "dark" to t(R.string.th_dark)), theme) { G.theme = it } }
        Section(t(R.string.battery)) { BatteryHelp(a) }
        Section(t(R.string.data)) { Text(t(R.string.data_text), style = MaterialTheme.typography.bodyMedium); Spacer(Modifier.height(10.dp)); Row { SoftButton(t(R.string.export), Modifier.weight(1f)) { out.launch("bric-${java.time.LocalDate.now()}.bric") }; Spacer(Modifier.width(10.dp)); SoftButton(t(R.string.import_), Modifier.weight(1f)) { inp.launch(arrayOf("*/*")) } } }
        Section(t(R.string.updates)) { Text(t(R.string.version, BuildConfig.VERSION_NAME) + if (upd.isNotEmpty()) "  ·  $upd" else ""); Spacer(Modifier.height(10.dp))
            rel?.let { r -> Text(t(R.string.news, r.version), style = MaterialTheme.typography.titleSmall); Text(r.notes.replace(Regex("[#*`]"), "").trim(), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
                BigButton(t(R.string.install_update), Modifier.fillMaxWidth()) { file?.let { Updater.install(a, it) } ?: scope.launch { runCatching { withContext(Dispatchers.IO) { Updater.download(r) { upd = "${(it * 100).toInt()}%" } } }.onSuccess { upd = ""; file = it; Updater.install(a, it) }.onFailure { upd = a.getString(if (it is SecurityException) R.string.bad_apk else R.string.check_fail) } } } } ?: SoftButton(t(R.string.check_updates), Modifier.fillMaxWidth()) { check() } }
        Section(t(R.string.credits)) { Text(t(R.string.attribution_long), style = MaterialTheme.typography.bodySmall) }; Spacer(Modifier.height(30.dp)) } }
    if (new) NameDialog(t(R.string.new_profile_from, profs.first { it.id == sel }.text()), "", { new = false }) { n -> val b = profs.first { it.id == sel }; val p = Profile("p" + System.currentTimeMillis(), n, b.pace.copy()); G.db.saveProfile(p); G.profileId = p.id; sel = p.id; profs = G.db.profiles(); new = false }
    del?.let { p -> Confirm(t(R.string.delete), t(R.string.delete_profile, p.text()), t(R.string.delete), { del = null }) { G.db.deleteProfile(p.id); if (sel == p.id) { G.profileId = "normale"; sel = "normale" }; profs = G.db.profiles(); del = null } }
}
