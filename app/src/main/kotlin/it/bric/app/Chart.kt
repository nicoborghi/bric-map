package it.bric.app

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.dp
import it.bric.core.*
import kotlin.math.max

/** Altimetria: parte percorsa, posizione (vuota se stimata) e punti utili. Trascinando si sceglie un punto. */
@Composable
fun ElevationChart(route: Route, modifier: Modifier = Modifier, s: Double? = null, forward: Boolean = true, estimated: Boolean = false, pick: Double? = null, onPick: ((Double) -> Unit)? = null, paint: Tint? = null) {
    val c = MaterialTheme.colorScheme; val tm = rememberTextMeasurer(); val lab = MaterialTheme.typography.labelSmall.copy(color = c.onSurfaceVariant)
    val dens = LocalDensity.current; val padL = with(dens) { 14.dp.toPx() }
    val desc = t(R.string.chart_desc, Fmt.km(route.length), Fmt.m(route.ascent))
    val cb by rememberUpdatedState(onPick)
    val gest = if (onPick == null) Modifier else Modifier.pointerInput(route) {
        fun at(x: Float) = ((x - padL) / (size.width - 2 * padL)).coerceIn(0f, 1f) * route.length
        detectHorizontalDragGestures(onDragStart = { cb?.invoke(at(it.x)) }) { ch, _ -> ch.consume(); cb?.invoke(at(ch.position.x)) }
    }.pointerInput(route) { detectTapGestures(onLongPress = { cb?.invoke(((it.x - padL) / (size.width - 2 * padL)).coerceIn(0f, 1f) * route.length) }) }
    val pois = remember(route) { val out = ArrayList<RoutePoi>(); for (p in route.pois.filter { it.type != PoiType.PLACE && it.type != PoiType.VIEW }.sortedBy { it.type.ordinal }) if (out.none { kotlin.math.abs(it.s - p.s) < route.length * 0.05 }) out += p; out }
    val mark = with(dens) { 17.dp.toPx() }.toInt()
    Spacer(modifier.semantics { contentDescription = desc }.then(gest).drawWithCache {
        val top = 30.dp.toPx(); val bot = 18.dp.toPx(); val w = size.width - 2 * padL; val h = size.height - top - bot
        val n = (w / 3).toInt().coerceIn(2, 500)
        val z = DoubleArray(n + 1) { route.at(route.length * it / n).ele }
        val mn = z.min(); val mx = z.max(); val span = max(mx - mn, 80.0)
        fun x(d: Double) = padL + (d / route.length * w).toFloat()
        fun y(e: Double) = top + h - ((e - mn) / span * h).toFloat()
        val line = Path().apply { for (i in 0..n) if (i == 0) moveTo(x(0.0), y(z[0])) else lineTo(padL + w * i / n, y(z[i])) }
        val area = Path().apply { addPath(line); lineTo(padL + w, top + h); lineTo(padL, top + h); close() }
        val tMax = tm.measure(Fmt.m(mx), lab); val tMin = tm.measure(Fmt.m(mn), lab); val tEnd = tm.measure(Fmt.km(route.length), lab)
        val icons = pois.map { it to Signs.poi(it.type.code, mark).asImageBitmap() }
        onDrawBehind {
            if (paint == null) {
                drawPath(area, Brush.verticalGradient(listOf(c.primary.copy(alpha = .38f), c.primary.copy(alpha = .10f)), top, top + h))
                drawPath(line, c.primary, style = Stroke(2.6.dp.toPx(), join = StrokeJoin.Round))
            } else {
                for (b in paint.bands) clipRect(x(b.from), 0f, x(b.to), size.height) { drawPath(area, paint.colors[b.k].copy(alpha = .82f)) }
                drawPath(line, c.onSurface, style = Stroke(1.6.dp.toPx(), join = StrokeJoin.Round))
            }
            for (u in route.unmatched) drawRect(c.tertiary.copy(alpha = .18f), Offset(x(u.from), top), Size(x(u.to) - x(u.from), h))
            if (s != null) {
                val a = if (forward) padL else x(s); val b = if (forward) x(s) else padL + w
                if (b > a) clipRect(a, 0f, b, size.height) { drawPath(area, c.surface); drawPath(area, c.outline.copy(alpha = .28f)); drawPath(line, c.outline, style = Stroke(2.6.dp.toPx())) }
            }
            drawLine(c.outlineVariant, Offset(padL, top + h), Offset(padL + w, top + h), 1.dp.toPx())
            drawText(tMin, topLeft = Offset(padL, top + h + 1.dp.toPx())); drawText(tEnd, topLeft = Offset(padL + w - tEnd.size.width, top + h + 1.dp.toPx()))
            val ix = z.indices.maxBy { z[it] }; val mxX = (padL + w * ix / n - tMax.size.width / 2).coerceIn(padL, padL + w - tMax.size.width)
            for ((p, im) in icons) { val px = x(p.s); val py = y(route.at(p.s).ele); drawLine(c.outline.copy(alpha = .5f), Offset(px, py), Offset(px, 12.dp.toPx()), 1.dp.toPx()); drawImage(im, Offset((px - mark / 2f).coerceIn(0f, size.width - mark), 0f)) }
            if (icons.none { kotlin.math.abs(x(it.first.s) - mxX - tMax.size.width / 2) < tMax.size.width / 2 + mark }) drawText(tMax, topLeft = Offset(mxX, y(mx) - tMax.size.height - 1.dp.toPx()))
            fun dot(d: Double, fill: Color, ring: Color, r: Float) { val o = Offset(x(d), y(route.at(d).ele)); drawLine(ring.copy(alpha = .7f), Offset(o.x, top - 4.dp.toPx()), Offset(o.x, top + h), 1.5.dp.toPx()); drawCircle(c.surface, r + 3.dp.toPx(), o); drawCircle(fill, r, o); drawCircle(ring, r, o, style = Stroke(2.5.dp.toPx())) }
            if (s != null) dot(s, if (estimated) c.surface else c.primary, c.primary, 6.5.dp.toPx())
            if (pick != null) dot(pick, c.tertiary, c.tertiary, 9.dp.toPx())
        }
    })
}
private fun androidx.compose.ui.graphics.drawscope.DrawScope.clipRect(l: Float, t: Float, r: Float, b: Float, f: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) = with(drawContext) { canvas.save(); canvas.clipRect(l, t, r, b); f(); canvas.restore() }

/** Percorso fittizio dalle posizioni registrate, per mostrare l'altimetria di un'uscita. */
fun trackRoute(t: List<TrackPt>): Route? {
    if (t.size < 3) return null
    val p = ArrayList<TrackPt>(); for (x in t) if (p.isEmpty() || distM(p.last().lat, p.last().lon, x.lat, x.lon) > 3) p += x
    if (p.size < 3) return null
    val d = DoubleArray(p.size); for (i in 1 until p.size) d[i] = d[i - 1] + distM(p[i - 1].lat, p[i - 1].lon, p[i].lat, p[i].lon)
    var last = p.firstOrNull { !it.ele.isNaN() }?.ele ?: 0.0
    return Route("", DoubleArray(p.size) { p[it].lat }, DoubleArray(p.size) { p[it].lon }, DoubleArray(p.size) { i -> p[i].ele.takeIf { !it.isNaN() }?.also { last = it } ?: last }, d)
}
