package it.bric.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.repeatOnLifecycle
import it.bric.core.*
import kotlinx.coroutines.*

fun MainActivity.has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

@Composable
fun SignIcon(osmc: String, size: Int = 26) { val px = with(LocalDensity.current) { size.dp.toPx() }.toInt(); remember(osmc) { Signs.waymark(osmc, px) }?.let { Image(it.asImageBitmap(), t(R.string.waymark), Modifier.size(size.dp)) } }
@Composable
fun PoiIcon(p: PoiType, size: Int = 24) { val px = with(LocalDensity.current) { size.dp.toPx() }.toInt(); Image(remember(p) { Signs.poi(p.code, px) }.asImageBitmap(), null, Modifier.size(size.dp)) }

// ── Home ──────────────────────────────────────────────────────
@Composable
fun HomeScreen(a: MainActivity) {
    var routes by remember { mutableStateOf(G.db.routes()) }
    val active by HikeControl.active.collectAsState(); val map by MapStore.current.collectAsState()
    var rel by remember { mutableStateOf<Release?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(a::open) }
    LaunchedEffect(Unit) { rel = withContext(Dispatchers.IO) { runCatching { Updater.check(false) }.getOrNull() } }
    HomeContent(routes, active != null, missingMap(), { a.nav.go(Screen.Walk) }, { a.nav.go(Screen.Explore) }, { pick.launch(arrayOf("*/*")) }, { a.nav.go(Screen.Maps) }, a.nav::go,
        { r -> G.db.route(r.id)?.let { a.nav.go(Screen.RouteView(Draft(it, null, null, r.matched, r.id))) } }, rel?.version) { a.nav.go(Screen.Settings) }
}

@Composable
fun HomeContent(routes: List<SavedRoute>, active: Boolean, note: String?, onResume: () -> Unit, onExplore: () -> Unit, onImport: () -> Unit, onMaps: () -> Unit, go: (Screen) -> Unit, onRoute: (SavedRoute) -> Unit, update: String?, onUpdate: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopBar(t(R.string.app_name), null) {
            Box { IconButton({ menu = true }, Modifier.size(56.dp)) { Icon(Ic.Menu, t(R.string.menu)) }
                DropdownMenu(menu, { menu = false }) {
                    @Composable fun i(l: Int, s: Screen) = DropdownMenuItem({ Text(t(l), style = MaterialTheme.typography.bodyLarge) }, { menu = false; go(s) }, Modifier.heightIn(min = 52.dp))
                    i(R.string.history, Screen.History); i(R.string.where, Screen.Where); i(R.string.maps, Screen.Maps); i(R.string.settings, Screen.Settings) } }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(20.dp)) {
            if (active) item { BigButton(t(R.string.resume), Modifier.fillMaxWidth().padding(bottom = 16.dp), Ic.Walk, danger = true, onClick = onResume) }
            if (note != null) item { Notice(note, Modifier.clickable(onClick = onMaps).padding(bottom = 16.dp), strong = true) }
            if (update != null) item { Notice(t(R.string.update_ready, update), Modifier.clickable(onClick = onUpdate).padding(bottom = 16.dp), Ic.Check) }
            item {
                Text(t(R.string.home_title), style = MaterialTheme.typography.headlineLarge)
                Spacer(Modifier.height(16.dp))
                BigButton(t(R.string.explore), Modifier.fillMaxWidth(), Ic.Map, onClick = onExplore); Spacer(Modifier.height(10.dp))
                SoftButton(t(R.string.import_gpx), Modifier.fillMaxWidth(), Ic.File, onClick = onImport)
                Text(t(R.string.my_routes), Modifier.padding(top = 28.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                if (routes.isEmpty()) Text(t(R.string.no_routes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(routes, { it.id }) { r -> ListRow(r.name, "${Fmt.km(r.length)}  ·  ↑ ${Fmt.m(r.up)}  ·  ↓ ${Fmt.m(r.down)}") { onRoute(r) } }
        }
    }
}

@Composable
fun ListRow(title: String, sub: String, badge: String? = null, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
    Row(Modifier.heightIn(min = 68.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
            Row { Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant); if (badge != null) Text("  ·  $badge", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) } }
        Icon(Ic.Chevron, null, tint = MaterialTheme.colorScheme.outline)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

// ── Esplora, tappe e matita ───────────────────────────────────
@Composable
fun ExploreScreen(a: MainActivity) {
    val ctl = remember { MapCtl() }; val packs by MapStore.packs.collectAsState(); val px = LocalDensity.current.density
    var draw by remember { mutableStateOf(false) }; var hand by remember { mutableStateOf(false) }; var sel by remember { mutableStateOf<Int?>(null) }; var made by remember { mutableStateOf(Composed(null, emptyList(), 1.0)) }
    var q by remember { mutableStateOf("") }; var hits by remember { mutableStateOf(listOf<Poi>()) }; var found by remember { mutableStateOf<Poi?>(null) }; var view by remember { mutableStateOf<Triple<Double, Double, Double>?>(null) }; var area by remember { mutableStateOf(a.pickArea) }; val pr by MapStore.progress.collectAsState(); var clear by remember { mutableStateOf(false) }
    val name = t(R.string.drawn_route); val free = t(R.string.free_walk)
    val bare = remember(view, packs) { view.let { it != null && it.third >= 8 && MapStore.packAt(it.first, it.second) == null } }; val busy = pr?.step != null
    fun put(p: List<Piece>) { a.sketch = p; sel = null }
    // il riquadro segue la vista finché non parte la richiesta
    fun frame() { val v = view ?: return; val b = MapStore.areaPack(v.first, v.second).bbox; ctl.fit(listOf(Pt(b[1], b[0]), Pt(b[3], b[2]))) }
    LaunchedEffect(area, view, busy) { if (!area) ctl.regions(emptyList()) else if (!busy) view?.let { ctl.regions(listOf(MapStore.areaPack(it.first, it.second) to "sel")) } }
    LaunchedEffect(packs) { if (area && view?.let { MapStore.packAt(it.first, it.second)?.id?.startsWith(MapStore.AREA) } == true) area = false }
    DisposableEffect(Unit) { a.pickArea = false; onDispose { } }
    BackHandler(area) { area = false }
    LaunchedEffect(q, packs) { delay(200); hits = if (q.length < 2) emptyList() else withContext(Dispatchers.Default) { packs.flatMap { runCatching { MapStore.data(it).pois.search(q) }.getOrDefault(emptyList()) }.distinctBy { Triple(it.name, it.lat, it.lon) }.take(30) } }
    LaunchedEffect(Unit) {
        val f = lastFix(a); f?.let { ctl.pos(Pt(it.lat, it.lon), System.currentTimeMillis() - it.t > 120_000) }
        val pts = a.sketch.flatMap(::piecePts); if (pts.isNotEmpty()) ctl.fit(pts) else if (f != null) ctl.center(f.lat, f.lon, if (MapStore.packAt(f.lat, f.lon) != null) 13.5 else 9.0)
    }
    LaunchedEffect(a.sketch) {
        val p = a.sketch
        made = withContext(Dispatchers.Default) { val b = MapStore.bestFor(p.flatMap(::piecePts))?.builder ?: RouteBuilder(null, null, PoiIndex.EMPTY); runCatching { b.compose(name, p) }.getOrDefault(Composed(null, emptyList(), 1.0)) }
        ctl.route(made.route)
    }
    LaunchedEffect(a.sketch, made, sel) { val m = made; val st = a.sketch.withIndex().filter { it.value is Piece.Stop }; ctl.stops(st.map { (i, x) -> stopAt(x as Piece.Stop, i, m, a.sketch.size) }, st.indexOfFirst { it.index == sel }.takeIf { it >= 0 }) }
    DisposableEffect(Unit) {
        ctl.onIdle = { la, lo, z -> view = Triple(la, lo, z) }
        ctl.onTap = tap@{ la, lo -> if (draw || area) return@tap; found = null; ctl.pick(null); val (p, s) = tapSketch(a.sketch, made, sel, Pt(la, lo), ctl.metersPerPx() * px); a.sketch = p; sel = s }
        onDispose { ctl.onIdle = null; ctl.onTap = null }
    }
    ExploreContent(a.sketch, made, sel, draw, hand, q, hits, found, bare, missingMap(),
        map = { Box(it) { MapPane(ctl, Modifier.fillMaxSize()); if (draw && !hand) PencilLayer(ctl) { p, tol -> put(a.sketch + Piece.Stroke(p, tol)) } } },
        onBack = { a.nav.back() }, onQuery = { q = it }, onHit = { p -> ctl.center(p.lat, p.lon, 14.5); ctl.pick(Pt(p.lat, p.lon)); found = p; q = ""; hits = emptyList() },
        onAddFound = { found?.let { put(a.sketch + Piece.Stop(Pt(it.lat, it.lon), it.name)) }; found = null; ctl.pick(null) },
        onUndo = { put(a.sketch.dropLast(1)) }, onClear = { clear = true }, onDraw = { draw = !draw; hand = false; sel = null }, onHand = { hand = !hand },
        onPosition = { lastFix(a)?.let { ctl.center(it.lat, it.lon, 14.5); ctl.pos(Pt(it.lat, it.lon), System.currentTimeMillis() - it.t > 120_000) } },
        onFromHere = lastFix(a)?.let { f -> { put(listOf(Piece.Stop(Pt(f.lat, f.lon)))); ctl.center(f.lat, f.lon, 14.5) } },
        onLoop = { piecePts(a.sketch.first()).first().let { put(a.sketch + Piece.Stop(it)) } }, onDelete = { sel?.let { i -> put(a.sketch.filterIndexed { k, _ -> k != i }) } }, onMaps = { val v = view; val ready = v == null || v.third < 8 || (MapStore.cachedCatalog() + listOfNotNull(MapStore.bundled())).any { it.covers(v.first, v.second) }
            if (ready) a.nav.go(Screen.Maps) else { draw = false; hand = false; area = true; frame() } },
        onUse = { made.route?.let { r -> val st = a.sketch.filterIsInstance<Piece.Stroke>(); a.nav.go(Screen.RouteView(Draft(r, if (st.size == a.sketch.size) listOf(st.flatMap { it.pts }) else null, null, made.matchedShare))) } },
        start = { StartButton(a, t(R.string.start_free)) { a.startHike(null, free) } },
        area = if (!area) null else ({ AreaPanel(pr, view.let { it != null && it.third >= 6 }, { area = false }, { MapStore.cancel() }) { view?.let { MapStore.installArea(it.first, it.second) } } }))
    if (clear) Confirm(t(R.string.clear), t(R.string.clear_text), t(R.string.clear), { clear = false }) { clear = false; put(emptyList()) }
}

fun piecePts(p: Piece) = when (p) { is Piece.Stop -> listOf(p.p); is Piece.Stroke -> p.pts }
/** La tappa si mostra dove è stata agganciata al sentiero. */
private fun stopAt(x: Piece.Stop, i: Int, m: Composed, n: Int): Pt { val r = m.route; return if (r != null && m.ends.size == n) r.at(m.ends[i]) else x.p }

/**
 * Effetto di un tocco sulla mappa: su una tappa la sceglie, con una tappa scelta la sposta, sul percorso ne inserisce una
 * nel punto giusto, altrove la aggiunge in fondo. [mpp] sono i metri per dp.
 */
fun tapSketch(pieces: List<Piece>, m: Composed, sel: Int?, p: Pt, mpp: Double): Pair<List<Piece>, Int?> {
    val hit = pieces.indices.filter { pieces[it] is Piece.Stop }.map { it to stopAt(pieces[it] as Piece.Stop, it, m, pieces.size).distTo(p) }.filter { it.second < mpp * 24 }.minByOrNull { it.second }?.first
    if (hit != null) return pieces to if (hit == sel) null else hit
    if (sel != null) return pieces.mapIndexed { i, x -> if (i == sel) Piece.Stop(p) else x } to null
    val r = m.route
    if (r != null && m.ends.size == pieces.size) {
        val (s, d) = r.nearest(p.lat, p.lon); val at = m.ends.indexOfFirst { it >= s }
        if (d < mpp * 14 && at > 0 && pieces[at] is Piece.Stop) return pieces.take(at) + Piece.Stop(p) + pieces.drop(at) to at
    }
    return pieces + Piece.Stop(p) to null
}

@Composable
fun ExploreContent(pieces: List<Piece>, m: Composed, sel: Int?, draw: Boolean, hand: Boolean, q: String, hits: List<Poi>, found: Poi?, bare: Boolean, note: String?, map: @Composable (Modifier) -> Unit, onBack: () -> Unit, onQuery: (String) -> Unit, onHit: (Poi) -> Unit, onAddFound: () -> Unit,
                   onUndo: () -> Unit, onClear: () -> Unit, onDraw: () -> Unit, onHand: () -> Unit, onPosition: () -> Unit, onFromHere: (() -> Unit)?, onLoop: () -> Unit, onDelete: () -> Unit, onMaps: () -> Unit, onUse: () -> Unit, area: (@Composable () -> Unit)? = null, start: @Composable () -> Unit) = Box(Modifier.fillMaxSize()) {
    map(Modifier.fillMaxSize())
    Column(Modifier.statusBarsPadding().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundButton(Ic.Back, t(R.string.back), onClick = onBack); Spacer(Modifier.width(8.dp))
            Surface(Modifier.weight(1f), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 3.dp) { val no = androidx.compose.ui.graphics.Color.Transparent
                TextField(q, onQuery, placeholder = { Text(t(R.string.search), maxLines = 1) }, leadingIcon = { Icon(Ic.Search, null) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    colors = TextFieldDefaults.colors(focusedContainerColor = no, unfocusedContainerColor = no, focusedIndicatorColor = no, unfocusedIndicatorColor = no, focusedLeadingIconColor = MaterialTheme.colorScheme.primary, unfocusedLeadingIconColor = MaterialTheme.colorScheme.primary)) }
        }
        if (hits.isNotEmpty()) Surface(Modifier.padding(top = 6.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 3.dp) { LazyColumn(Modifier.heightIn(max = 300.dp)) { items(hits) { p ->
            Row(Modifier.fillMaxWidth().clickable { onHit(p) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) { if (p.type != PoiType.PLACE) { PoiIcon(p.type); Spacer(Modifier.width(10.dp)) }; Text(p.name) } } } }
        if (area == null && (note != null || bare)) Notice(note ?: t(R.string.bare_zone), Modifier.padding(top = 8.dp).clickable(onClick = onMaps), Ic.Download, true)
    }
    Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (pieces.isNotEmpty() && area == null) { RoundButton(Ic.Trash, t(R.string.clear), onClick = onClear); Spacer(Modifier.width(10.dp)); RoundButton(Ic.Undo, t(R.string.undo), onClick = onUndo); Spacer(Modifier.width(10.dp)) }
            RoundButton(Ic.Target, t(R.string.my_position), onClick = onPosition); if (area != null) return@Row; Spacer(Modifier.width(10.dp))
            if (draw) { RoundButton(Ic.Hand, t(R.string.hand), active = hand, onClick = onHand); Spacer(Modifier.width(10.dp)) }
            RoundButton(Ic.Pencil, t(R.string.draw), active = draw && !hand) { if (hand) onHand() else onDraw() }
        }
        Spacer(Modifier.height(10.dp))
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 4.dp) { Column(Modifier.padding(14.dp)) {
            val r = m.route
            if (area != null) area()
            else if (found != null) BigButton(t(R.string.add_stop, found.name), Modifier.fillMaxWidth(), Ic.Map, onClick = onAddFound)
            else if (sel != null) Row(verticalAlignment = Alignment.CenterVertically) {
                val n = pieces.take(sel + 1).count { it is Piece.Stop }
                Column(Modifier.weight(1f)) { Text(t(R.string.stop_n, n), style = MaterialTheme.typography.titleMedium); Text(t(R.string.stop_move), style = MaterialTheme.typography.bodyMedium) }; Spacer(Modifier.width(10.dp)); SoftButton(t(R.string.delete), icon = Ic.Trash, onClick = onDelete) }
            else if (r != null) {
                Row { Datum(Fmt.km(r.length), t(R.string.distance), Modifier.weight(1f)); Datum(Fmt.m(r.ascent), t(R.string.ascent), Modifier.weight(1f)); Datum(Fmt.m(r.descent), t(R.string.descent), Modifier.weight(1f)) }
                if (r.unmatched.isNotEmpty()) Text(t(R.string.straight, Fmt.km(r.unmatched.sumOf { it.length })), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                Spacer(Modifier.height(10.dp)); Row { if (!r.closed) { SoftButton(t(R.string.loop), Modifier.weight(.8f).heightIn(min = 58.dp), onClick = onLoop); Spacer(Modifier.width(10.dp)) }; BigButton(t(R.string.use_route), Modifier.weight(1f), onClick = onUse) }
            } else {
                Text(t(if (hand) R.string.hand_hint else if (draw) R.string.draw_hint else if (pieces.isNotEmpty()) R.string.next_hint else R.string.explore_hint), style = MaterialTheme.typography.bodyMedium)
                if (!draw && pieces.isEmpty()) { Spacer(Modifier.height(10.dp)); if (onFromHere != null) { SoftButton(t(R.string.from_here), Modifier.fillMaxWidth(), Ic.Target, onClick = onFromHere); Spacer(Modifier.height(8.dp)) }; start() }
            }
        } }
    }
}

/** Scelta e preparazione di un'area da OpenStreetMap. [ok] è falso se la vista è troppo larga per capire dove si è. */
@Composable
fun AreaPanel(p: Progress?, ok: Boolean, onClose: () -> Unit, onStop: () -> Unit, onGet: () -> Unit) {
    if (p != null && p.error == null) { val mine = p.step != null
        Text(p.step ?: t(R.string.area_wait), style = MaterialTheme.typography.titleMedium); if (mine) LinearProgressIndicator({ p.done.toFloat() / p.total }, Modifier.fillMaxWidth().padding(vertical = 14.dp).height(8.dp)) else Spacer(Modifier.height(12.dp))
        SoftButton(t(if (mine) R.string.area_stop else R.string.cancel), Modifier.fillMaxWidth(), onClick = if (mine) onStop else onClose); return }
    if (p?.error != null && p.id.startsWith(MapStore.AREA)) { Notice(p.error, strong = true); Spacer(Modifier.height(10.dp)) }
    Text(t(R.string.area_title), style = MaterialTheme.typography.titleMedium); Text(t(if (ok) R.string.area_text else R.string.area_zoom), Modifier.padding(top = 4.dp, bottom = 12.dp), style = MaterialTheme.typography.bodyMedium)
    Row { SoftButton(t(R.string.cancel), Modifier.weight(.8f).heightIn(min = 58.dp), onClick = onClose); Spacer(Modifier.width(10.dp)); BigButton(t(R.string.area_get), Modifier.weight(1f), Ic.Download, enabled = ok, onClick = onGet) }
}

@Suppress("MissingPermission")
fun lastFix(a: MainActivity): Fix? {
    HikeControl.state.value?.lastFix?.let { return it }
    if (!a.has(Manifest.permission.ACCESS_FINE_LOCATION)) return null
    val lm = a.getSystemService(LocationManager::class.java)
    return lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }?.let { Fix(it.time, it.latitude, it.longitude, if (it.hasAltitude()) it.altitude else Double.NaN, it.accuracy.toDouble()) }
}

/** Chiede i permessi solo quando servono, spiegando perché. */
@Composable
fun StartButton(a: MainActivity, label: String, onStart: () -> Unit) {
    var why by remember { mutableStateOf(false) }; var denied by remember { mutableStateOf(false) }; var gps by remember { mutableStateOf(false) }
    fun go() { if (a.getSystemService(LocationManager::class.java).isProviderEnabled(LocationManager.GPS_PROVIDER)) onStart() else gps = true }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (a.has(Manifest.permission.ACCESS_FINE_LOCATION)) go() else denied = true }
    val need = remember { buildList { add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION); if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS); if (Build.VERSION.SDK_INT >= 29 && HikeService.hasSteps(a)) add(Manifest.permission.ACTIVITY_RECOGNITION) } }
    BigButton(label, Modifier.fillMaxWidth(), Ic.Walk) { if (a.has(Manifest.permission.ACCESS_FINE_LOCATION)) go() else why = true }
    if (why) Confirm(t(R.string.perm_title), t(R.string.perm_text), t(R.string.go_on), { why = false }) { why = false; ask.launch(need.toTypedArray()) }
    if (denied) Confirm(t(R.string.perm_title), t(R.string.perm_denied), t(R.string.open_settings), { denied = false }) { denied = false; a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.packageName))) }
    if (gps) Confirm(t(R.string.gps_off_title), t(R.string.gps_off_text), t(R.string.open_settings), { gps = false }) { gps = false; a.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
}

// ── Percorso ──────────────────────────────────────────────────
@Composable
fun RouteScreen(a: MainActivity, d: Draft) {
    var id by remember { mutableStateOf(d.savedId) }; var r by remember { mutableStateOf(d.route) }; var matched by remember { mutableStateOf(d.matched) }
    var name by remember { mutableStateOf(d.route.name) }; var ren by remember { mutableStateOf(false) }; var del by remember { mutableStateOf(false) }; var near by remember { mutableStateOf<Double?>(null) }
    var delay by remember { mutableStateOf(0) }; val ctl = remember { MapCtl() }; val prof = remember { G.profile }; var base by remember { mutableStateOf(d.route) }; var reps by remember { mutableStateOf(1) }; var pick by remember { mutableStateOf<Double?>(null) }; var atEnd by remember { mutableStateOf(false) }
    LaunchedEffect(r) { ctl.route(r); ctl.fit(r.points()) }
    val live = rememberLive(a, true); val gps = live?.fix ?: remember { lastFix(a) }; val head = rememberHeading(a, live != null, gps)
    LaunchedEffect(gps, head, r) { val w = whereAmI(gps, System.currentTimeMillis(), r, null); ctl.me(w.me, head, w.old) }
    LaunchedEffect(r, pick) { ctl.pick(pick?.let { r.at(it) }) }
    var metric by remember { mutableStateOf(G.metric) }; val now = System.currentTimeMillis(); val dep = now + delay * 60_000L; val time = remember(r) { TimeProfile(r, prof.pace) }; val light = rememberLight(r)
    val paint = rememberPaint(r, metric, time, light, true, dep / 300_000) { s -> dep + (time.tau(s) * prof.pace.pauseFactor * 1000).toLong() }
    LaunchedEffect(r, paint) { ctl.paint(r, paint) }
    // se il percorso è già salvato il verso scelto si conserva
    fun reverse() { base = base.reversed(); r = if (reps > 1) base.repeated(reps) else base; pick = pick?.let { (r.length - it).coerceIn(0.0, r.length) }; if (reps == 1) id?.let { G.db.updateRoute(it, r) } }
    fun save(): Long { val i = id; if (i != null && r === d.route) { G.db.renameRoute(i, name); return i }; if (i != null && d.savedId == null) G.db.deleteRoute(i); return G.db.addRoute(r.renamed(name), d.gpx, matched).also { id = it; a.sketch = emptyList() } }
    fun start(x: Route) { if (id == null) save(); a.startHike(x.renamed(name), name) }
    RouteContent(name, r, prof, delay, { delay = it }, id != null, d.outside, reps, { m -> Box(m) { MapPane(ctl, Modifier.fillMaxSize()); if (gps != null) RoundButton(Ic.Target, t(R.string.my_position), Modifier.align(Alignment.BottomEnd).padding(12.dp)) { ctl.center(gps.lat, gps.lon, 15.0) } } }, { a.nav.back() }, { ren = true }, { del = true },
        onAccept = { r = r.accepted(); base = base.accepted() }, onOriginal = if (d.original != null && !d.outside) ({ MapStore.bestFor(d.original.flatten())?.builder?.let { b -> val x = b.build(name, d.original, snap = false).route; r = x; base = x; matched = 0.0 } }) else null,
        onReverse = { reverse() }, onRepeat = { n -> reps = n; pick = null; r = if (n > 1) base.repeated(n) else base }, onSave = { save() },
        onShare = { a.share(G.shareFile("$name.gpx", Gpx.write(name, listOf(r.points()), bricJson = BricJson.encodeToString(SharedData.serializer(), SharedData(route = r))).toByteArray()), null, "application/gpx+xml") },
        startButton = { StartButton(a, t(R.string.start)) {
            val f = (live?.fix ?: lastFix(a))?.takeIf { System.currentTimeMillis() - it.t < 600_000 }; val s = f?.let { r.nearest(it.lat, it.lon) }
            if (r.closed && s != null && s.second < 100 && s.first in 250.0..r.length - 250) near = s.first
            else if (!r.closed && s != null && s.second < 100 && s.first > maxOf(r.length - 250, r.length / 2)) atEnd = true else start(r)
        } }, now = now, pick = pick, onPick = { pick = it }, metric = metric, onMetric = { metric = it; G.metric = it }, paint = paint, shine = rememberShine(light, r.length, dep), shineAt = rememberShine(light.takeIf { pick != null }, pick ?: 0.0, dep))
    if (atEnd) Confirm(t(R.string.end_start_title), t(R.string.end_start_text), t(R.string.reverse), { atEnd = false; start(r) }, no = t(R.string.mid_no)) { atEnd = false; reverse(); start(r) }
    near?.let { s -> Confirm(t(R.string.mid_title), t(R.string.mid_text), t(R.string.mid_yes), { near = null; start(r) }, no = t(R.string.mid_no)) { near = null; start(r.startingAt(s)) } }
    if (ren) NameDialog(t(R.string.rename), name, { ren = false }) { name = it; id?.let { i -> G.db.renameRoute(i, it) }; ren = false }
    if (del) Confirm(t(R.string.delete), t(R.string.delete_route), t(R.string.delete), { del = false }) { id?.let(G.db::deleteRoute); a.nav.back() }
}

@Composable
fun RouteContent(name: String, r: Route, prof: Profile, delayMin: Int, onDelay: (Int) -> Unit, saved: Boolean, outside: Boolean, reps: Int, map: @Composable (Modifier) -> Unit, onBack: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit, onAccept: () -> Unit, onOriginal: (() -> Unit)?,
                 onReverse: () -> Unit, onRepeat: (Int) -> Unit, onSave: () -> Unit, onShare: () -> Unit, startButton: @Composable () -> Unit, now: Long = System.currentTimeMillis(), pick: Double? = null, onPick: ((Double) -> Unit)? = null,
                 metric: Metric = Metric.NONE, onMetric: (Metric) -> Unit = {}, paint: Tint? = null, shine: Shine? = null, shineAt: Shine? = null) {
    var days by remember { mutableStateOf(false) }
    val time = remember(r) { TimeProfile(r, prof.pace) }; val sec = time.total * prof.pace.pauseFactor; val dep = now + delayMin * 60_000L; val eta = dep + (sec * 1000).toLong()
    val e = r.at(r.length); val sunset = Sun.sunset(dep, e.lat, e.lon); val dark = sunset != null && eta > sunset
    Column(Modifier.fillMaxSize()) {
        TopBar(name, onBack) { IconButton(onShare, Modifier.size(52.dp)) { Icon(Ic.Share, t(R.string.share)) }; IconButton(onRename, Modifier.size(52.dp)) { Icon(Ic.Pencil, t(R.string.rename)) }; if (saved) IconButton(onDelete, Modifier.size(52.dp)) { Icon(Ic.Trash, t(R.string.delete)) } }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            map(Modifier.fillMaxWidth().height(300.dp))
            ElevationChart(r, Modifier.fillMaxWidth().height(150.dp).padding(horizontal = 6.dp, vertical = 6.dp), pick = pick, onPick = onPick, paint = paint)
            MetricPicker(metric, onMetric); Legend(paint, metric == Metric.LIGHT, Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            if (metric == Metric.LIGHT) Column(Modifier.padding(horizontal = 20.dp)) { val zero = noonOf(dep) - 12 * 3_600_000L; val h = ((dep - zero) / 60_000L).toFloat()
                Text(t(R.string.l_leave, Fmt.day(dep), Fmt.time(dep)), style = MaterialTheme.typography.titleSmall)
                Slider(h.coerceIn(240f, 1320f), { onDelay(((zero + Math.round(it / 15) * 15 * 60_000L - now) / 60_000L).toInt()) }, valueRange = 240f..1320f) }
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text(if (pick == null) t(R.string.direction_hint) else t(R.string.point_info, Fmt.km(pick), Fmt.m(r.at(pick).ele), Fmt.dur((time.total - time.remaining(pick)) * prof.pace.pauseFactor)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (pick != null && shineAt != null) Text(if (shineAt.to == null) t(R.string.l_never) else t(R.string.l_here, Fmt.time(shineAt.from!!), Fmt.time(shineAt.to)), style = MaterialTheme.typography.bodyMedium)
                SoftButton(t(R.string.reverse), Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp), Ic.Swap, onClick = onReverse)
                Row { Datum(Fmt.dur(sec), t(R.string.duration_with, prof.text()), Modifier.weight(1.3f), true, MaterialTheme.colorScheme.primary); Datum(Fmt.km(r.length), t(R.string.distance), Modifier.weight(1f), true) }
                Spacer(Modifier.height(10.dp))
                Row { Datum("↑ ${Fmt.m(r.ascent)}", t(R.string.ascent), Modifier.weight(1.3f)); Datum("↓ ${Fmt.m(r.descent)}", t(R.string.descent), Modifier.weight(1f)) }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(t(R.string.leaving, if (delayMin == 0) t(R.string.now) else if (noonOf(dep) == noonOf(now)) Fmt.time(dep) else "${Fmt.day(dep)}, ${Fmt.time(dep)}"), style = MaterialTheme.typography.titleMedium)
                        Text(if (shine == null) t(R.string.arrive_sunset, Fmt.time(eta), sunset?.let(Fmt::time) ?: "–") else if (shine.to == null) t(R.string.arrive_never, Fmt.time(eta), sunset?.let(Fmt::time) ?: "–") else t(R.string.arrive_sun, Fmt.time(eta), Fmt.time(shine.to), sunset?.let(Fmt::time) ?: "–"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    FilledTonalIconButton({ onDelay((delayMin - 30).coerceAtLeast(0)) }, Modifier.size(52.dp)) { Text("−", style = MaterialTheme.typography.headlineSmall) }; Spacer(Modifier.width(8.dp))
                    FilledTonalIconButton({ onDelay(delayMin + 30) }, Modifier.size(52.dp)) { Text("+", style = MaterialTheme.typography.headlineSmall) }
                }
                SoftButton(t(R.string.pick_day), Modifier.fillMaxWidth().padding(top = 10.dp), Ic.Sun) { days = true }
                if (dark) Notice(t(R.string.after_dark), Modifier.padding(top = 12.dp), Ic.Sun, true)
                if (outside) Notice(t(R.string.outside), Modifier.padding(top = 12.dp), strong = true)
                if (r.unmatched.isNotEmpty() && !outside) Column(Modifier.padding(top = 12.dp)) {
                    Notice(t(R.string.unmatched, Fmt.km(r.unmatched.sumOf { it.length })), strong = true); Spacer(Modifier.height(8.dp))
                    Row { SoftButton(t(R.string.accept), Modifier.weight(1f)) { onAccept() }; if (onOriginal != null) { Spacer(Modifier.width(10.dp)); SoftButton(t(R.string.keep_original), Modifier.weight(1f)) { onOriginal() } } }
                }
                if (!r.hasElevation) Notice(t(R.string.no_elevation), Modifier.padding(top = 12.dp))
                val signs = r.marks.filter { it.osmc.isNotEmpty() }.groupBy { it.osmc }.entries.sortedByDescending { e2 -> e2.value.sumOf { it.to - it.from } }.take(6)
                if (signs.isNotEmpty()) Section(t(R.string.waymarks)) { for ((k, v) in signs) Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { SignIcon(k, 30); Spacer(Modifier.width(12.dp)); Text(v.first().let { it.ref.ifEmpty { it.name } }.ifEmpty { t(R.string.no_ref) }, Modifier.weight(1f), maxLines = 1); Text(Fmt.km(v.sumOf { it.to - it.from }), color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                val ps = r.pois.filter { it.type in listOf(PoiType.WATER, PoiType.WATER_UNKNOWN, PoiType.HUT, PoiType.BIVOUAC, PoiType.VIEW) }.take(14)
                if (ps.isNotEmpty()) Section(t(R.string.along)) { for (p in ps) PoiRow(p, Fmt.km(p.s)) }
                Section(t(R.string.options)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(t(R.string.repeat, reps), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        FilledTonalIconButton({ onRepeat((reps - 1).coerceAtLeast(1)) }, Modifier.size(52.dp)) { Text("−", style = MaterialTheme.typography.headlineSmall) }; Spacer(Modifier.width(8.dp)); FilledTonalIconButton({ onRepeat((reps + 1).coerceAtMost(20)) }, Modifier.size(52.dp)) { Text("+", style = MaterialTheme.typography.headlineSmall) } }
                }
                Text(t(R.string.disclaimer), Modifier.padding(vertical = 18.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 6.dp) { Row(Modifier.navigationBarsPadding().padding(14.dp)) { if (!saved) { SoftButton(t(R.string.save), Modifier.weight(.6f), onClick = onSave); Spacer(Modifier.width(10.dp)) }; Box(Modifier.weight(1f)) { startButton() } } }
    }
    if (days) DayDialog(dep, { days = false }) { noon -> days = false; onDelay(((noon - noonOf(dep) + dep - now) / 60_000L).toInt()) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayDialog(t0: Long, onNo: () -> Unit, onDay: (Long) -> Unit) { val z = java.time.ZoneId.systemDefault()
    val st = rememberDatePickerState(java.time.Instant.ofEpochMilli(t0).atZone(z).toLocalDate().toEpochDay() * 86_400_000L)
    DatePickerDialog(onNo, { TextButton({ st.selectedDateMillis?.let { onDay(java.time.LocalDate.ofEpochDay(Math.floorDiv(it, 86_400_000L)).atTime(12, 0).atZone(z).toInstant().toEpochMilli()) } ?: onNo() }) { Text(t(R.string.ok)) } }, dismissButton = { TextButton(onNo) { Text(t(R.string.cancel)) } }) { DatePicker(st) }
}

@Composable
fun PoiRow(p: RoutePoi, dist: String) = Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) { PoiIcon(p.type, 26); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(p.name.ifEmpty { p.type.text() }, maxLines = 1); if (p.name.isNotEmpty()) Text(p.type.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Text(dist, style = MaterialTheme.typography.titleSmall) }

// ── Cammino ───────────────────────────────────────────────────
class WalkUi(val st: HikeState, val route: Route?, val stats: HikeStats, val sun: Shine? = null)

@Composable
fun WalkScreen(a: MainActivity) {
    val act by HikeControl.active.collectAsState(); val st by HikeControl.state.collectAsState(); val ctl = remember { MapCtl() }; val scope = rememberCoroutineScope()
    var follow by remember { mutableStateOf(true) }; var pick by remember { mutableStateOf<Double?>(null) }; var passes by remember { mutableStateOf<List<Double>>(emptyList()) }; var end by remember { mutableStateOf(false) }
    var pencil by remember { mutableStateOf(false) }; var hand by remember { mutableStateOf(false) }; var strokes by remember { mutableStateOf(listOf<Pair<List<Pt>, Double>>()) }; var variant by remember { mutableStateOf<Route?>(null) }; var varFrom by remember { mutableStateOf(0.0) }; var first by remember { mutableStateOf(true) }
    val s = st; val route = act?.engine?.route
    // solo a schermo acceso: in tasca non deve girare nulla
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current; var ending by remember { mutableStateOf(false) }
    LaunchedEffect(owner) { owner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { while (true) { HikeControl.refresh(); delay(5000) } } }
    LaunchedEffect(act) { if (act == null && !ending && a.nav.top is Screen.Walk) a.nav.back() }
    var nav by remember { mutableStateOf(false) }; val live = rememberLive(a, s?.gpsOn == true)
    val gps = listOfNotNull(live?.fix, s?.lastFix).maxByOrNull { it.t }; val head = rememberHeading(a, s != null, gps) ?: live?.course
    val here = remember(gps, s, route) { whereAmI(gps, System.currentTimeMillis(), route, s?.s) }; val me = here.me ?: here.onRoute; var tall by remember { mutableStateOf(0) }
    LaunchedEffect(here, head) { ctl.me(here.me, head, here.old); ctl.pos(here.onRoute, true) }
    LaunchedEffect(here, head, nav, follow, pencil, pick) {
        if (nav && follow && me != null && !pencil && pick == null) {
            // senza bussola né movimento si guarda lungo il percorso
            val b = head ?: route?.let { r -> s?.s?.let { x -> val k = if (s.forward) 1 else -1; bearing(r.at(x - 10 * k), r.at(x + 25 * k)).toFloat() } } ?: 0f
            ctl.navigate(me, b, tall) }
    }
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(nav) { view.keepScreenOn = nav; onDispose { view.keepScreenOn = false } }
    LaunchedEffect(s, route, variant, here) {
        if (s == null) return@LaunchedEffect
        val p = me
        ctl.route(variant ?: route, s.s ?: 0.0, s.forward)
        if (route == null) ctl.track(HikeControl.read { it.track.toList() } ?: emptyList())
        if (first && (route != null || p != null)) { first = false; if (route != null) ctl.fit(route.points() + listOfNotNull(here.me), 70) else ctl.center(p!!.lat, p.lon, 15.0) } else if (follow && !nav && p != null && !pencil && pick == null) ctl.center(p.lat, p.lon)
    }
    LaunchedEffect(pick) { ctl.pick(pick?.let { route?.at(it) }) }
    var metric by remember { mutableStateOf(G.metric) }; val pace = act?.profile?.pace; val time = remember(route) { if (route != null && pace != null) TimeProfile(route, pace) else null }; val light = rememberLight(route)
    val fw = s?.forward ?: true; val cur = s?.s ?: 0.0; val t1 = s?.t ?: 0L
    val paint = rememberPaint(route, metric, time, light, fw, (t1 / 300_000) to (cur / 100).toInt()) { x -> val p = time!!; t1 + ((if (fw) p.tau(x) - p.tau(cur) else p.tauRev(cur) - p.tauRev(x)) * (pace?.pauseFactor ?: 1.0) * 1000).toLong() }
    val shine = rememberShine(light, if (fw) route?.length ?: 0.0 else 0.0, if (t1 > 0) t1 else System.currentTimeMillis())
    LaunchedEffect(route, paint, variant != null, cur, fw) { ctl.paint(if (variant == null) route else null, paint, cur, fw) }
    LaunchedEffect(strokes) { val r = route; val b = MapStore.bestFor(strokes.flatMap { it.first })?.builder; if (strokes.isEmpty() || r == null || b == null) { variant = null; return@LaunchedEffect }
        varFrom = HikeControl.state.value?.s ?: 0.0
        // si può partire anche da un punto scelto più avanti sul percorso
        val p0 = strokes[0].first[0]; val from = r.passes(p0.lat, p0.lon, 60.0).firstOrNull { it >= varFrom - 30 }?.coerceAtLeast(varFrom) ?: varFrom
        variant = withContext(Dispatchers.Default) { runCatching { b.variant(r, from, strokes.flatMap { it.first }, MatchParams.pencil(strokes.maxOf { it.second }.coerceIn(20.0, 150.0))).route }.getOrNull() } }
    fun choose(la: Double, lo: Double, list: List<Double>? = null) { val r = route ?: return; val l = list ?: r.passes(la, lo, 60.0).ifEmpty { listOf(r.nearest(la, lo).first) }; passes = l; val cur = s?.s ?: 0.0; pick = l.minBy { kotlin.math.abs(it - cur) } }
    ctl.onPan = { follow = false }; ctl.onLongPress = { la, lo -> if (!pencil) choose(la, lo) }
    fun closePencil() { pencil = false; hand = false; strokes = emptyList(); variant = null }
    BackHandler(pencil || pick != null) { if (pencil) closePencil() else { pick = null; passes = emptyList() } }
    if (s != null) WalkContent(WalkUi(s, route, HikeControl.read { it.stats(s.t) } ?: HikeStats(0.0, 0.0, 0.0, 0.0, 0.0, 0.0), shine), pick, passes, pencil, hand, variant, varFrom,
        map = { m -> Box(m.onSizeChanged { tall = it.height }) { MapPane(ctl, Modifier.fillMaxSize()); if (pencil && !hand) PencilLayer(ctl) { p, tol -> strokes = strokes + (p to tol) } } }, follow = follow,
        onFollow = { follow = true; if (!nav) me?.let { ctl.center(it.lat, it.lon, 15.5) } },
        onPick = { pick = it; passes = emptyList() }, onHere = { pick?.let { HikeControl.event(HikeEvent.Here(System.currentTimeMillis(), it, s.forward)) }; pick = null; passes = emptyList(); HikeService.instance?.reschedule() }, onCancelPick = { pick = null; passes = emptyList() },
        onAmbiguous = { s.s?.let { x -> choose(0.0, 0.0, (s.alternatives + x).sorted()) } }, onPencil = { pencil = !pencil; if (!pencil) closePencil() }, onHand = { hand = !hand }, onUndo = { strokes = strokes.dropLast(1) },
        onAccept = { variant?.let { v -> HikeControl.event(HikeEvent.NewRoute(System.currentTimeMillis(), v, HikeControl.state.value?.s ?: varFrom)) }; closePencil() }, onCancel = { closePencil() },
        onGps = { HikeControl.event(HikeEvent.Gps(System.currentTimeMillis(), !s.gpsOn)); HikeService.instance?.reschedule(true) }, onWhere = { a.nav.go(Screen.Where) }, onShare = { shareHike(a) }, onEnd = { end = true },
        onTurn = { HikeControl.read { it.turnAround(System.currentTimeMillis()) }?.let(HikeControl::event); pick = null; passes = emptyList(); HikeService.instance?.reschedule() },
        nav = nav, onNav = { if (nav && follow) { nav = false; ctl.northUp(me) } else { nav = true; follow = true } }, away = here.away?.takeIf { it > 30 }, metric = metric, onMetric = { metric = it; G.metric = it }, paint = paint)
    if (end) Confirm(t(R.string.end_title), t(R.string.end_text), t(R.string.end_yes), { end = false }) { end = false; ending = true; G.scope.launch(Dispatchers.Main) { val id = withContext(Dispatchers.Default) { HikeControl.finish() }; if (id != null) a.nav.reset(Screen.History, Screen.HikeView(id)) } }
}

/** Messaggio per una persona di fiducia: percorso, avanzamento e rientro previsto, con il GPX completo dei dati elaborati. */
fun shareHike(a: MainActivity) {
    val act = HikeControl.active.value ?: return; val st = HikeControl.state.value ?: return
    val r = act.engine.route; val track = HikeControl.read { it.track.toList() }.orEmpty(); val stats = HikeControl.read { it.stats(st.t) }
    val p = if (r != null && st.s != null) r.at(st.s!!) else st.lastFix?.let { Pt(it.lat, it.lon) }
    val txt = buildString {
        append(a.getString(R.string.share_head, act.hike.name, Fmt.time(act.hike.start)))
        st.eta?.let { append("\n" + a.getString(R.string.share_eta, Fmt.time(it), Fmt.km(st.remainingDist))) }
        p?.let { append("\n" + a.getString(if (st.estimated) R.string.share_pos_est else R.string.share_pos, Fmt.time(st.t), Fmt.coord(it.lat), Fmt.coord(it.lon))) }
    }
    val route = r ?: trackRoute(track)
    val uri = route?.let { G.shareFile("${act.hike.name}.gpx", Gpx.write(act.hike.name, listOf(it.points()), description = txt, bricJson = BricJson.encodeToString(SharedData.serializer(), SharedData(route = it, start = act.hike.start, eta = st.eta, position = st.s, stats = stats, track = track, profile = act.profile.name))).toByteArray()) }
    a.share(uri, txt, if (uri != null) "application/gpx+xml" else "text/plain")
}

@Composable
fun WalkContent(u: WalkUi, pick: Double?, passes: List<Double>, pencil: Boolean, hand: Boolean, variant: Route?, varFrom: Double, map: @Composable (Modifier) -> Unit, follow: Boolean, onFollow: () -> Unit, onPick: (Double) -> Unit, onHere: () -> Unit, onCancelPick: () -> Unit, onAmbiguous: () -> Unit,
                onPencil: () -> Unit, onHand: () -> Unit, onUndo: () -> Unit, onAccept: () -> Unit, onCancel: () -> Unit, onGps: () -> Unit, onWhere: () -> Unit, onShare: () -> Unit, onEnd: () -> Unit, onTurn: () -> Unit = {}, nav: Boolean = false, onNav: () -> Unit = {}, away: Double? = null, metric: Metric = Metric.NONE, onMetric: (Metric) -> Unit = {}, paint: Tint? = null) {
    val s = u.st; val r = u.route; val c = MaterialTheme.colorScheme; var menu by remember { mutableStateOf(false) }; var tint by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(c.surface)) {
        // dati principali
        Column(Modifier.statusBarsPadding().padding(horizontal = 18.dp, vertical = 8.dp)) {
            if (r != null) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Datum(if (s.arrived) t(R.string.arrived_short) else (if (s.estimated) "~" else "") + Fmt.time(s.eta ?: s.t), t(R.string.eta), Modifier.weight(1f), true, c.primary)
                    Datum(if (s.arrived) Fmt.dur(u.stats.totalSec) else Fmt.dur(s.remainingSec), t(if (s.arrived) R.string.total_time else R.string.remaining), Modifier.weight(1f), true)
                }
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${Fmt.km(s.remainingDist)}   ↑ ${Fmt.m(s.remainingUp)}   ↓ ${Fmt.m(s.remainingDown)}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    r.mark(s.s ?: 0.0)?.takeIf { it.osmc.isNotEmpty() }?.let { SignIcon(it.osmc, 28); if (it.ref.isNotEmpty()) Text(" ${it.ref}", style = MaterialTheme.typography.titleSmall) }
                }
            } else Row { Datum(Fmt.km(u.stats.distance), t(R.string.distance), Modifier.weight(1f), true, c.primary); Datum(Fmt.dur(u.stats.totalSec), t(R.string.total_time), Modifier.weight(1f), true) }
        }
        BrickLine()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            map(Modifier.fillMaxSize())
            Column(Modifier.align(Alignment.TopStart).padding(12.dp).padding(end = 76.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.offRoute) Chip(t(R.string.off_title), Ic.Warn, true)
                if (away != null) Chip(t(R.string.away, Fmt.km(away)), Ic.Target, false)
                if (s.arrived) Chip(t(R.string.arrived), Ic.Check, false)
                if (!s.gpsOn) Chip(t(R.string.gps_is_off), Ic.Target, false, onGps) else if (s.estimated && s.lastFix != null) Chip(t(R.string.estimated), Ic.Target, false) else if (s.lastFix == null) Chip(t(R.string.searching), Ic.Target, false)
                if (s.alternatives.isNotEmpty() && !pencil && pick == null) Chip(t(R.string.ambiguous), Ic.Target, false, onAmbiguous)
                if (s.paused) Chip(t(R.string.paused), Ic.Check, false)
                if (s.afterSunset && !s.arrived) Chip(t(R.string.sunset_chip, Fmt.time(s.sunset!!)), Ic.Sun, true)
                if (pencil && variant == null) Chip(t(if (hand) R.string.hand_hint else R.string.variant_hint), if (hand) Ic.Hand else Ic.Pencil, false)
            }
            if (r != null && !pencil && metric != Metric.NONE) Surface(Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 24.dp, end = 86.dp).clickable { tint = true }, shape = MaterialTheme.shapes.medium, color = c.surfaceContainer.copy(alpha = .92f)) { Legend(paint, metric == Metric.LIGHT, Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) }
            Column(Modifier.align(Alignment.BottomEnd).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box { RoundButton(Ic.Menu, t(R.string.menu)) { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        @Composable fun i(l: Int, f: () -> Unit) = DropdownMenuItem({ Text(t(l), style = MaterialTheme.typography.bodyLarge) }, { menu = false; f() }, Modifier.heightIn(min = 54.dp))
                        if (r != null) i(R.string.color_by) { tint = true }
                        if (r != null && !pencil) i(R.string.turn, onTurn)
                        i(if (s.gpsOn) R.string.gps_turn_off else R.string.gps_turn_on, onGps); i(R.string.share_trip, onShare); i(R.string.where, onWhere); i(R.string.end_yes, onEnd) } }
                if (pencil) RoundButton(Ic.Hand, t(R.string.hand), active = hand, onClick = onHand)
                if (r != null) RoundButton(if (pencil) Ic.Close else Ic.Pencil, t(R.string.variant), active = pencil, onClick = onPencil)
                if (!pencil) RoundButton(Ic.Nav, t(R.string.nav), active = nav && follow, onClick = onNav)
                if (!follow) RoundButton(Ic.Target, t(R.string.my_position), onClick = onFollow)
            }
        }
        Surface(color = c.surfaceContainer, shadowElevation = 8.dp) { Column(Modifier.navigationBarsPadding().fillMaxWidth()) {
            when {
                variant != null && r != null -> VariantPanel(r, variant, varFrom, s, onUndo, onAccept, onCancel)
                r == null -> Column(Modifier.padding(16.dp)) { DataGrid(u); Spacer(Modifier.height(12.dp)); SoftButton(t(R.string.end_yes), Modifier.fillMaxWidth(), onClick = onEnd) }
                else -> {
                    val pager = rememberPagerState { 2 }; val ps = rememberCoroutineScope()
                    HorizontalPager(pager, Modifier.height(if (pick != null) 170.dp else 206.dp), userScrollEnabled = pick == null) { p ->
                        if (p == 0) Column {
                            NextPois(s)
                            ElevationChart(r, Modifier.fillMaxWidth().weight(1f).padding(horizontal = 4.dp), s.s, s.forward, s.estimated, pick, onPick, paint)
                        } else Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) { DataGrid(u) }
                    }
                    if (pick != null) Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 12.dp)) {
                        if (passes.size > 1) { Text(t(R.string.which_pass), style = MaterialTheme.typography.bodyMedium); Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { passes.forEachIndexed { i, x -> FilterChip(x == pick, { onPick(x) }, { Text(t(R.string.pass_n, i + 1, Fmt.km(x))) }, Modifier.height(48.dp)) } } }
                        Row { SoftButton(t(R.string.cancel), Modifier.weight(.7f), onClick = onCancelPick); Spacer(Modifier.width(10.dp)); BigButton(t(R.string.here_at, Fmt.km(pick)), Modifier.weight(1.3f), Ic.Check, onClick = onHere) }
                    } else Row(Modifier.fillMaxWidth().clickable { ps.launch { pager.animateScrollToPage(1 - pager.currentPage) } }.padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center) { repeat(2) { Box(Modifier.padding(3.dp).size(if (pager.currentPage == it) 18.dp else 7.dp, 7.dp).clip(MaterialTheme.shapes.small).background(if (pager.currentPage == it) c.primary else c.outlineVariant)) } }
                }
            }
        } }
    }
    if (tint) AlertDialog({ tint = false }, { TextButton({ tint = false }) { Text(t(R.string.close)) } }, title = { Text(t(R.string.color_by)) }, text = { Column {
        for (m in listOf(Metric.SLOPE, Metric.LIGHT, Metric.ELEVATION, Metric.PACE, Metric.NONE)) Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).clickable { onMetric(m); tint = false }, verticalAlignment = Alignment.CenterVertically) { RadioButton(m == metric, null); Spacer(Modifier.width(12.dp)); Text(t(m.label()), style = MaterialTheme.typography.bodyLarge) } } })
}

@Composable
private fun NextPois(s: HikeState) = Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
    val l = s.nextPois.filter { it.first.type != PoiType.PLACE && it.first.type != PoiType.PEAK && it.first.type != PoiType.SADDLE }.sortedBy { it.second }.take(2)
    if (l.isEmpty()) Text(t(R.string.drag_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    for ((p, d) in l) Row(verticalAlignment = Alignment.CenterVertically) { PoiIcon(p.type, 20); Text(" " + t(when (p.type) { PoiType.WATER -> R.string.water_in; PoiType.WATER_UNKNOWN -> R.string.waterq_in; PoiType.HUT -> R.string.hut_in; PoiType.BIVOUAC -> R.string.biv_in; else -> R.string.view_in }, Fmt.km(d)), style = MaterialTheme.typography.labelMedium, maxLines = 1) }
}

@Composable
private fun Chip(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, strong: Boolean, onClick: (() -> Unit)? = null) { val c = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.medium, color = if (strong) c.tertiary else c.surfaceContainer, shadowElevation = 2.dp, modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier) { Row(Modifier.heightIn(min = if (onClick != null) 48.dp else 38.dp).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, Modifier.size(18.dp), tint = if (strong) c.onTertiary else c.primary); Spacer(Modifier.width(8.dp)); Text(text, style = MaterialTheme.typography.labelMedium, color = if (strong) c.onTertiary else c.onSurface) } } }

@Composable
private fun DataGrid(u: WalkUi) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { val x = u.stats; val s = u.st
    Row { Datum(Fmt.km(x.distance), t(R.string.walked), Modifier.weight(1f)); Datum("↑ ${Fmt.m(x.ascent)}", t(R.string.climbed), Modifier.weight(1f)); Datum("↓ ${Fmt.m(x.descent)}", t(R.string.descended), Modifier.weight(1f)) }
    Row { Datum(Fmt.dur(x.movingSec), t(R.string.moving), Modifier.weight(1f)); Datum(Fmt.dur(x.pauseSec), t(R.string.pauses), Modifier.weight(1f)); if (u.sun != null) Datum(u.sun.to?.let(Fmt::time) ?: "–", t(R.string.sun_end), Modifier.weight(1f)) else Datum(s.sunset?.let(Fmt::time) ?: "–", t(R.string.sunset), Modifier.weight(1f)) }
    Row { Datum(s.lastFix?.let { "± ${Fmt.m(it.acc)}" } ?: "–", t(R.string.accuracy), Modifier.weight(1f)); Datum(s.lastFix?.let { Fmt.age((s.t - it.t).coerceAtLeast(0)) } ?: "–", t(R.string.last_fix), Modifier.weight(1f)); Datum(u.route?.let { r -> s.s?.let { Fmt.m(r.at(it).ele) } } ?: "–", t(R.string.altitude), Modifier.weight(1f)) }
}

@Composable
private fun VariantPanel(old: Route, v: Route, from: Double, s: HikeState, onUndo: () -> Unit, onAccept: () -> Unit, onCancel: () -> Unit) {
    val d = remember(v) { compareRoutes(old, v, from.coerceAtMost(minOf(old.length, v.length) - 1), G.profile.pace) }; val eta = (s.eta ?: s.t) + (d.seconds * 1000).toLong()
    Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(t(R.string.variant_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); IconButton(onUndo, Modifier.size(48.dp)) { Icon(Ic.Undo, t(R.string.undo)) } }
        Row { Datum(Fmt.signed(d.seconds, Fmt::dur), t(R.string.time), Modifier.weight(1f), color = MaterialTheme.colorScheme.primary); Datum(Fmt.signed(d.distance, Fmt::km), t(R.string.distance), Modifier.weight(1f)); Datum(Fmt.time(eta), t(R.string.new_eta), Modifier.weight(1f)) }
        Spacer(Modifier.height(8.dp))
        Row { Datum(Fmt.signed(d.ascent, Fmt::m), t(R.string.ascent), Modifier.weight(1f)); Datum(Fmt.signed(d.descent, Fmt::m), t(R.string.descent), Modifier.weight(1f)); Datum("${Math.round(d.slopeOld * 100)}% → ${Math.round(d.slopeNew * 100)}%", t(R.string.mean_slope), Modifier.weight(1f)) }
        s.sunset?.let { val m = (it - eta) / 1000.0; Text(if (m >= 0) t(R.string.before_sunset, Fmt.dur(m)) else t(R.string.past_sunset, Fmt.dur(m)), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = if (m < 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant) }
        if (v.unmatched.isNotEmpty()) Text(t(R.string.unmatched, Fmt.km(v.unmatched.sumOf { it.length })), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        Row(Modifier.padding(top = 12.dp)) { SoftButton(t(R.string.cancel), Modifier.weight(1f), onClick = onCancel); Spacer(Modifier.width(10.dp)); BigButton(t(R.string.accept_it), Modifier.weight(1f), Ic.Check, onClick = onAccept) }
    }
}
