package it.bric.app

import android.graphics.PointF
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import it.bric.core.*
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.*
import org.maplibre.android.style.sources.GeoJsonSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.util.Locale

/** Nei test di schermata la mappa nativa non esiste: al suo posto uno sfondo. */
val LocalFakeMap = staticCompositionLocalOf { false }
val LocalFakeMapImage = staticCompositionLocalOf<ImageBitmap?> { null }

/** Contenuti da disegnare sopra la mappa. Tenuto fuori dalla vista, così sopravvive al cambio di stile. */
class MapCtl {
    var map: MapLibreMap? = null; private var style: Style? = null
    private val data = HashMap<String, String>()
    private var pendingFit: Pair<List<Pt>, Int>? = null; private var pendingCenter: Triple<Double, Double, Double>? = null
    var onTap: ((Double, Double) -> Unit)? = null; var onLongPress: ((Double, Double) -> Unit)? = null; var onPan: (() -> Unit)? = null
    /** Centro della vista e zoom, a mappa ferma. */
    var onIdle: ((Double, Double, Double) -> Unit)? = null

    private fun set(id: String, json: String) { if (data[id] == json) return; data[id] = json; style?.getSourceAs<GeoJsonSource>(id)?.setGeoJson(json) }
    private fun line(p: List<Pt>): String = buildString { append("{\"type\":\"LineString\",\"coordinates\":["); p.forEachIndexed { i, x -> if (i > 0) append(','); append(String.format(Locale.ROOT, "[%.6f,%.6f]", x.lon, x.lat)) }; append("]}") }
    private fun coll(f: List<String>) = f.joinToString(",", "{\"type\":\"FeatureCollection\",\"features\":[", "]}")
    private fun feat(g: String, props: String = "") = "{\"type\":\"Feature\",\"properties\":{$props},\"geometry\":$g}"
    private fun lines(l: List<List<Pt>>) = coll(l.filter { it.size > 1 }.map { feat(line(it)) })
    private fun point(p: Pt, props: String = "") = feat("{\"type\":\"Point\",\"coordinates\":[${p.lon},${p.lat}]}", props)

    fun route(r: Route?, s: Double = 0.0, forward: Boolean = true) {
        if (r == null) { listOf("todo", "done", "unmatched", "ends").forEach { set(it, EMPTY) }; return }
        val a = if (forward) s else r.length; val b = if (forward) r.length else s
        set("todo", lines(listOf(if (forward) r.slice(a.coerceIn(0.0, r.length), b) else r.slice(s, 0.0))))
        set("done", lines(listOf(if (forward) (if (s > 5) r.slice(0.0, s) else emptyList()) else r.slice(s, r.length))))
        set("unmatched", lines(r.unmatched.map { r.slice(it.from, it.to) }))
        set("ends", coll(listOf(point(r.at(if (forward) r.length else 0.0), "\"k\":\"end\""), point(r.at(if (forward) 0.0 else r.length), "\"k\":\"start\""))))
    }
    /** Colori sopra il percorso, solo sulla parte ancora da fare. */
    fun paint(r: Route?, p: Tint?, s: Double = 0.0, forward: Boolean = true) {
        if (r == null || p == null) { set("paint", EMPTY); return }
        val a = if (forward) s else 0.0; val b = if (forward) r.length else s
        set("paint", coll(p.bands.mapNotNull { x -> val u = maxOf(a, x.from); val v = minOf(b, x.to); if (v - u < 1) null else feat(line(r.slice(u, v)), "\"c\":\"${String.format(Locale.ROOT, "#%06X", p.colors[x.k].toArgb() and 0xFFFFFF)}\"") }))
    }
    fun track(p: List<TrackPt>) {
        val m = ArrayList<List<Pt>>(); val e = ArrayList<List<Pt>>()
        var i = 1
        while (i < p.size) { val est = p[i].estimated; val seg = arrayListOf(Pt(p[i - 1].lat, p[i - 1].lon)); while (i < p.size && p[i].estimated == est) { seg += Pt(p[i].lat, p[i].lon); i++ }; (if (est) e else m) += seg }
        set("track", lines(m)); set("trackest", lines(e))
    }
    fun draft(p: List<Pt>) = set("draft", lines(listOf(p)))
    fun pos(p: Pt?, estimated: Boolean) = set("pos", if (p == null) EMPTY else coll(listOf(point(p, "\"est\":$estimated"))))
    /** Dove si è davvero, con la direzione se nota. */
    fun me(p: Pt?, heading: Float?, old: Boolean) = set("me", if (p == null) EMPTY else coll(listOf(point(p, "\"i\":\"${if (old) "me-old" else if (heading != null) "me-dir" else "me"}\",\"r\":${heading ?: 0f}"))))
    /** Tappe numerate; [sel] è quella scelta. */
    fun stops(p: List<Pt>, sel: Int?) = set("stops", coll(p.mapIndexed { i, x -> point(x, "\"n\":\"${i + 1}\",\"sel\":${i == sel}") }))
    /** Contorni delle zone: "on" sul telefono, "off" da scaricare, "sel" scelta. */
    fun regions(l: List<Pair<Pack, String>>) = set("regions", coll(l.map { (p, k) -> feat(p.geometry(), "\"k\":\"$k\"") }))
    fun pick(p: Pt?) = set("pick", if (p == null) EMPTY else coll(listOf(point(p))))

    fun fit(p: List<Pt>, pad: Int = 90) {
        if (p.isEmpty()) return
        val m = map; if (m == null || style == null) { pendingFit = p to pad; return }
        if (p.size == 1) { center(p[0].lat, p[0].lon, 14.0); return }
        val b = LatLngBounds.Builder().apply { p.forEach { include(LatLng(it.lat, it.lon)) } }.build()
        m.moveCamera(CameraUpdateFactory.newLatLngBounds(b, pad))
    }
    fun center(lat: Double, lon: Double, zoom: Double? = null) { val m = map; if (m == null) { pendingCenter = Triple(lat, lon, zoom ?: 14.0); return }
        m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(LatLng(lat, lon)).zoom(zoom ?: m.cameraPosition.zoom).build())) }
    /** Vista da navigatore: vicina, inclinata, con la direzione di marcia in alto e più strada davanti. */
    fun navigate(p: Pt, bearing: Float, height: Int) { val m = map ?: return
        m.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(LatLng(p.lat, p.lon)).zoom(17.0).tilt(40.0).bearing(bearing.toDouble()).padding(0.0, height * .35, 0.0, 0.0).build()), 450) }
    /** Di nuovo dall'alto, col nord in su. */
    fun northUp(p: Pt?) { val m = map ?: return; val t = p?.let { LatLng(it.lat, it.lon) } ?: m.cameraPosition.target
        m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(t).zoom(15.0).tilt(0.0).bearing(0.0).padding(0.0, 0.0, 0.0, 0.0).build())) }
    /** Sposta e ingrandisce tenendo sotto le dita lo stesso punto: [from] e [to] sono il centro delle dita prima e dopo. */
    fun drag(from: Offset, to: Offset, scale: Float) {
        val m = map ?: return; val t = m.cameraPosition.target ?: return; val c = m.projection.toScreenLocation(t); val z = m.cameraPosition.zoom
        val nz = (z + kotlin.math.log2(scale.toDouble())).coerceIn(m.minZoomLevel, m.maxZoomLevel); val o = dragCenter(Offset(c.x, c.y), from, to, Math.pow(2.0, nz - z).toFloat())
        val p = m.projection.fromScreenLocation(PointF(o.x, o.y)); center(p.latitude, p.longitude, nz)
    }
    fun toPt(o: Offset): Pt? = map?.projection?.fromScreenLocation(PointF(o.x, o.y))?.let { Pt(it.latitude, it.longitude) }
    fun metersPerPx(): Double = map?.let { it.projection.getMetersPerPixelAtLatitude(it.cameraPosition.target?.latitude ?: 44.4) } ?: 5.0

    fun attach(m: MapLibreMap) {
        map = m
        m.uiSettings.apply { isLogoEnabled = false; isAttributionEnabled = false; isTiltGesturesEnabled = false; setCompassMargins(0, 160, 24, 0) }
        m.addOnMapClickListener { onTap?.invoke(it.latitude, it.longitude); onTap != null }
        m.addOnMapLongClickListener { onLongPress?.invoke(it.latitude, it.longitude); onLongPress != null }
        m.addOnCameraMoveStartedListener { if (it == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) onPan?.invoke() }
        m.addOnCameraIdleListener { m.cameraPosition.let { c -> c.target?.let { onIdle?.invoke(it.latitude, it.longitude, c.zoom) } } }
        pendingCenter?.let { center(it.first, it.second, it.third) } ?: if (pendingFit == null) MapStore.current.value?.pack?.bbox.let { b -> if (b != null) center((b[1] + b[3]) / 2, (b[0] + b[2]) / 2, 8.5) else center(42.2, 12.3, 5.0) } else Unit
        pendingCenter = null
    }

    fun styled(s: Style, dark: Boolean) {
        style = s
        val teal = if (dark) "#4FC4BE" else "#0F6466"; val stone = if (dark) "#0B1314" else "#FFFFFF"; val brick = if (dark) "#F08A66" else "#B8492A"
        val under = if (s.getLayer("contour-label") != null) "contour-label" else null
        fun src(id: String) = s.addSource(GeoJsonSource(id, data[id] ?: EMPTY))
        fun ln(id: String, source: String, color: String, w: Float, vararg p: PropertyValue<*>) {
            val l = LineLayer(id, source).withProperties(PropertyFactory.lineColor(color), PropertyFactory.lineWidth(w), PropertyFactory.lineCap("round"), PropertyFactory.lineJoin("round"), *p)
            if (under != null) s.addLayerBelow(l, under) else s.addLayer(l)
        }
        listOf("todo", "done", "paint", "unmatched", "track", "trackest", "draft", "ends", "pos", "pick", "stops", "regions", "me").forEach(::src)
        fun byKind(on: String, sel: String, off: String) = Expression.match(Expression.get("k"), Expression.literal("on"), Expression.color(android.graphics.Color.parseColor(on)), Expression.literal("sel"), Expression.color(android.graphics.Color.parseColor(sel)), Expression.color(android.graphics.Color.parseColor(off)))
        s.addLayer(FillLayer("regions-f", "regions").withProperties(PropertyFactory.fillColor(byKind(teal, brick, if (dark) "#9FB0AE" else "#5C7071")), PropertyFactory.fillOpacity(.22f)))
        s.addLayer(LineLayer("regions-l", "regions").withProperties(PropertyFactory.lineColor(byKind(teal, brick, if (dark) "#9FB0AE" else "#5C7071")), PropertyFactory.lineWidth(1.6f)))
        ln("done-l", "done", if (dark) "#5E7675" else "#7F9A99", 5f, PropertyFactory.lineOpacity(.85f))
        ln("todo-c", "todo", stone, 9f); ln("todo-l", "todo", teal, 5.5f)
        ln("paint-l", "paint", teal, 6.5f, PropertyFactory.lineCap("butt"), PropertyFactory.lineColor(Expression.toColor(Expression.get("c"))))
        ln("un-c", "unmatched", stone, 9f); ln("un-l", "unmatched", brick, 5f, PropertyFactory.lineCap("butt"), PropertyFactory.lineDasharray(arrayOf(1.6f, 1f)))
        ln("track-l", "track", if (dark) "#F2B84B" else "#C98A1B", 4f); ln("trackest-l", "trackest", if (dark) "#F2B84B" else "#C98A1B", 3.5f, PropertyFactory.lineCap("butt"), PropertyFactory.lineDasharray(arrayOf(1f, 1.2f)))
        ln("draft-c", "draft", stone, 9f); ln("draft-l", "draft", brick, 5.5f)
        // frecce nel verso di marcia
        s.addImage("verso", arrow(teal, stone))
        s.addLayer(SymbolLayer("todo-a", "todo").withProperties(PropertyFactory.symbolPlacement("line"), PropertyFactory.symbolSpacing(80f), PropertyFactory.iconImage("verso"), PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconIgnorePlacement(true)))
        s.addLayer(CircleLayer("ends-l", "ends").withProperties(PropertyFactory.circleRadius(6.5f), PropertyFactory.circleColor(Expression.match(Expression.get("k"), Expression.literal("start"), Expression.color(android.graphics.Color.parseColor(teal)), Expression.color(android.graphics.Color.parseColor(brick)))), PropertyFactory.circleStrokeColor("#FFFFFF"), PropertyFactory.circleStrokeWidth(2.5f)))
        val est = Expression.toBool(Expression.get("est"))
        s.addLayer(CircleLayer("pos-l", "pos").withProperties(PropertyFactory.circleRadius(9f), PropertyFactory.circleColor(Expression.switchCase(est, Expression.color(android.graphics.Color.WHITE), Expression.color(android.graphics.Color.parseColor("#0F8C8F")))),
            PropertyFactory.circleStrokeColor(Expression.switchCase(est, Expression.color(android.graphics.Color.parseColor("#0F8C8F")), Expression.color(android.graphics.Color.WHITE))), PropertyFactory.circleStrokeWidth(3.5f)))
        s.addLayer(CircleLayer("pick-l", "pick").withProperties(PropertyFactory.circleRadius(11f), PropertyFactory.circleColor(brick), PropertyFactory.circleStrokeColor("#FFFFFF"), PropertyFactory.circleStrokeWidth(3.5f)))
        s.addLayer(CircleLayer("stops-l", "stops").withProperties(PropertyFactory.circleRadius(13f), PropertyFactory.circleColor(Expression.switchCase(Expression.toBool(Expression.get("sel")), Expression.color(android.graphics.Color.parseColor("#B8492A")), Expression.color(android.graphics.Color.parseColor("#0F6466")))), PropertyFactory.circleStrokeColor("#FFFFFF"), PropertyFactory.circleStrokeWidth(2.5f)))
        s.addLayer(SymbolLayer("stops-n", "stops").withProperties(PropertyFactory.textField(Expression.get("n")), PropertyFactory.textFont(arrayOf("NotoSansMedium")), PropertyFactory.textSize(13f), PropertyFactory.textColor("#FFFFFF"), PropertyFactory.textAllowOverlap(true), PropertyFactory.textIgnorePlacement(true)))
        s.addImage("me", spot(Kind.STILL)); s.addImage("me-dir", spot(Kind.HEADING)); s.addImage("me-old", spot(Kind.OLD))
        s.addLayer(SymbolLayer("me-l", "me").withProperties(PropertyFactory.iconImage(Expression.get("i")), PropertyFactory.iconRotate(Expression.get("r")), PropertyFactory.iconRotationAlignment("map"), PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconIgnorePlacement(true)))
        pendingFit?.let { pendingFit = null; fit(it.first, it.second) }
    }
    private enum class Kind { STILL, HEADING, OLD }
    /** Pallino blu della posizione vera; con la direzione ha una punta verso l'alto. */
    private fun spot(kind: Kind): android.graphics.Bitmap {
        val n = 52 * G.ctx.resources.displayMetrics.density; val b = android.graphics.Bitmap.createBitmap(n.toInt(), n.toInt(), android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b); val k = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG); val h = n / 2; val fill = android.graphics.Color.parseColor(if (kind == Kind.OLD) "#8A9499" else "#1A73E8")
        val tip = android.graphics.Path().apply { moveTo(h, n * .03f); lineTo(h + n * .17f, n * .34f); lineTo(h - n * .17f, n * .34f); close() }
        fun paint(color: Int, grow: Float) { k.color = color; if (kind == Kind.HEADING) { k.style = android.graphics.Paint.Style.FILL_AND_STROKE; k.strokeJoin = android.graphics.Paint.Join.ROUND; k.strokeWidth = grow * 2; c.drawPath(tip, k) }; k.style = android.graphics.Paint.Style.FILL; c.drawCircle(h, h, n * .19f + grow, k) }
        paint(android.graphics.Color.WHITE, n * .05f); paint(fill, 0f)
        return b
    }
    /** Punta verso destra: la mappa la ruota lungo la linea. */
    private fun arrow(fill: String, edge: String): android.graphics.Bitmap {
        val n = 18 * G.ctx.resources.displayMetrics.density; val b = android.graphics.Bitmap.createBitmap(n.toInt(), n.toInt(), android.graphics.Bitmap.Config.ARGB_8888)
        val p = android.graphics.Path().apply { moveTo(n * .2f, n * .14f); lineTo(n * .88f, n * .5f); lineTo(n * .2f, n * .86f); lineTo(n * .38f, n * .5f); close() }
        val k = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG); val c = android.graphics.Canvas(b)
        k.color = android.graphics.Color.parseColor(edge); k.style = android.graphics.Paint.Style.STROKE; k.strokeWidth = n * .16f; k.strokeJoin = android.graphics.Paint.Join.ROUND; c.drawPath(p, k)
        k.color = android.graphics.Color.parseColor(fill); k.style = android.graphics.Paint.Style.FILL; c.drawPath(p, k)
        return b
    }
    fun detach() { map = null; style = null }
    companion object { const val EMPTY = "{\"type\":\"FeatureCollection\",\"features\":[]}" }
}

/** Completa lo stile: mondo sempre, zona solo se installata. */
fun mapStyle(json: String, world: String?, zone: MapData?): String {
    val o = Json.parseToJsonElement(json).jsonObject
    val gone = buildSet { if (world == null) add("world"); if (zone == null) { add("map"); add("relief") } }
    val out = JsonObject(o.toMutableMap().apply {
        put("sources", JsonObject(o["sources"]!!.jsonObject.filterKeys { it !in gone }))
        put("layers", JsonArray(o["layers"]!!.jsonArray.filter { it.jsonObject["source"]?.jsonPrimitive?.content !in gone }))
    }).toString()
    // senza zona il contorno è un triangolino in Antartide: non copre nulla
    return out.replace("\"{OUTLINE}\"", zone?.pack?.geometry() ?: "{\"type\":\"Polygon\",\"coordinates\":[[[0,-89],[0.01,-89],[0,-89.01],[0,-89]]]}")
        .replace("{WORLD}", "pmtiles://file://$world").replace("{MAP}", "pmtiles://file://${zone?.tiles?.path}").replace("{RELIEF}", "pmtiles://file://${zone?.relief?.path}")
}

/** Sfondo della mappa. Mostra la zona installata sotto il centro della vista e cambia da sola spostandosi. */
@Composable
fun MapPane(ctl: MapCtl, modifier: Modifier = Modifier) {
    val dark = LocalDark.current
    LocalFakeMapImage.current?.let { Image(it, null, modifier, contentScale = androidx.compose.ui.layout.ContentScale.Crop); return }
    if (LocalFakeMap.current) { Box(modifier.background(if (dark) Color(0xFF1F2F28) else Color(0xFFD5DEC6))); return }
    val ctx = LocalContext.current; val dens = LocalDensity.current.density
    val cur by MapStore.current.collectAsState(); val packs by MapStore.packs.collectAsState(); val world by MapStore.world.collectAsState()
    var here by remember { mutableStateOf(cur?.pack?.id) }
    LaunchedEffect(cur) { cur?.let { here = it.pack.id } }
    val data = packs.firstOrNull { it.id == here }?.let(MapStore::data) ?: cur
    val view = remember { MapLibre.getInstance(ctx); MapView(ctx).apply { onCreate(null) } }
    var ready by remember { mutableStateOf<MapLibreMap?>(null) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, view) {
        var started = false; var resumed = false
        fun up(s: Lifecycle.State) { if (s.isAtLeast(Lifecycle.State.STARTED) && !started) { view.onStart(); started = true }; if (s.isAtLeast(Lifecycle.State.RESUMED) && !resumed) { view.onResume(); resumed = true } }
        fun down(stop: Boolean) { if (resumed) { view.onPause(); resumed = false }; if (stop && started) { view.onStop(); started = false } }
        val o = LifecycleEventObserver { _, e -> when (e) { Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> up(owner.lifecycle.currentState); Lifecycle.Event.ON_PAUSE -> down(false); Lifecycle.Event.ON_STOP -> down(true); else -> {} } }
        owner.lifecycle.addObserver(o); up(owner.lifecycle.currentState)
        view.addOnStyleImageMissingListener { id -> val n = (24 * dens).toInt(); Signs.image(id, n)?.let { b -> ready?.style?.addImage(id, b) } }
        // la mappa sta anche dentro schermate che scorrono: il gesto resta suo
        @Suppress("ClickableViewAccessibility") view.setOnTouchListener { v, _ -> v.parent?.requestDisallowInterceptTouchEvent(true); false }
        view.getMapAsync { m -> ctl.attach(m); ready = m
            m.addOnCameraIdleListener { val c = m.cameraPosition; c.target?.let { p -> if (c.zoom >= 7) MapStore.packAt(p.latitude, p.longitude, here)?.let { here = it.id } } } }
        onDispose { owner.lifecycle.removeObserver(o); down(true); ctl.detach(); view.onDestroy() }
    }
    LaunchedEffect(ready, data, dark, world) {
        val m = ready ?: return@LaunchedEffect
        val d = data; val w = world?.path
        val json = withContext(Dispatchers.Default) { mapStyle(ctx.assets.open(if (dark) "style-dark.json" else "style-light.json").use { it.readBytes().toString(Charsets.UTF_8) }, w, d) }
        m.setStyle(Style.Builder().fromJson(json)) { ctl.styled(it, dark) }
    }
    Box(modifier) {
        AndroidView({ view }, Modifier.fillMaxSize())
        Text(t(R.string.attribution_short), Modifier.align(Alignment.BottomStart).background(MaterialTheme.colorScheme.surface.copy(alpha = .7f)).padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall.copy(fontSize = androidx.compose.ui.unit.TextUnit(10f, androidx.compose.ui.unit.TextUnitType.Sp)))
    }
}

/** Punto dello schermo che diventa il nuovo centro della vista [c], perché ciò che era in [from] finisca in [to] con la scala data. */
fun dragCenter(c: Offset, from: Offset, to: Offset, scale: Float) = from + (c - to) / scale

/** Matita: con un dito raccoglie il tratto e lo restituisce in coordinate geografiche, con due sposta e ingrandisce la mappa. */
@Composable
fun PencilLayer(ctl: MapCtl, modifier: Modifier = Modifier, onStroke: (List<Pt>, Double) -> Unit) { val dens = LocalDensity.current
    PencilArea(modifier.fillMaxSize(), ctl::drag) { l -> val g = l.mapNotNull { ctl.toPt(it) }; if (g.size > 1) onStroke(g, ctl.metersPerPx() * with(dens) { 16.dp.toPx() }) } }

@Composable
fun PencilArea(modifier: Modifier, onDrag: (Offset, Offset, Float) -> Unit, onStroke: (List<Offset>) -> Unit) {
    val stroke by rememberUpdatedState(onStroke); val dragging by rememberUpdatedState(onDrag)
    val pts = remember { mutableStateListOf<Offset>() }
    val c = MaterialTheme.colorScheme.tertiary
    Canvas(modifier.pointerInput(Unit) {
        awaitEachGesture {
            val first = awaitFirstDown(); pts.clear(); var drawing = false; var moved = false
            while (true) {
                val e = awaitPointerEvent(); val down = e.changes.filter { it.pressed }
                if (e.changes.any { it.isConsumed }) { pts.clear(); return@awaitEachGesture }
                if (down.isEmpty()) break
                // il secondo dito annulla il tratto; da lì in poi il gesto non disegna più, anche se ne resta uno solo
                if (down.size > 1) { moved = true; drawing = false; pts.clear() }
                val old = down.filter { it.previousPressed }
                if (moved) { if (old.size > 1) { val a = e.calculateCentroid(false); val b = e.calculateCentroid(true); val k = e.calculateZoom(); if (a.isSpecified && b.isSpecified) { if (a != b || k != 1f) dragging(a, b, k) } } }
                else { val p = down[0].position; if (!drawing && (p - first.position).getDistance() > viewConfiguration.touchSlop) { drawing = true; pts += first.position }; if (drawing) pts += p }
                e.changes.forEach { it.consume() }
            }
            val g = if (drawing) pts.toList() else emptyList()
            pts.clear(); if (g.size > 1) stroke(g)
        }
    }) {
        if (pts.size > 1) drawPath(Path().apply { moveTo(pts[0].x, pts[0].y); for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y) }, c.copy(alpha = .8f), style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
