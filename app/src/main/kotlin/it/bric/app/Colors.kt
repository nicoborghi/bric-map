package it.bric.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import it.bric.core.*
import kotlinx.coroutines.*

/** Percorso colorato: tratti, un colore per classe e la legenda. */
class Tint(val bands: List<Band>, val colors: List<Color>, val labels: List<String>, val note: String? = null)

object Ramp {
    /** Dal lieve al forte. La luminosità cambia sempre nello stesso verso: si legge anche senza distinguere i colori. */
    fun steps(dark: Boolean) = (if (dark) listOf(0xFF6A4A86, 0xFFA8527F, 0xFFDB6A5B, 0xFFF59E4C, 0xFFFFE08A) else listOf(0xFFEBC64B, 0xFFEE9A33, 0xFFDB5F2E, 0xFFAC2B4C, 0xFF551A5A)).map { Color(it) }
    /** Sole, ombra dei monti, crepuscolo, buio. */
    fun light(dark: Boolean) = (if (dark) listOf(0xFFF7C948, 0xFF4E9BD0, 0xFF9A7BD6, 0xFF5C6780) else listOf(0xFFE9A800, 0xFF4F87B5, 0xFF7A5AA6, 0xFF1F2B45)).map { Color(it) }
}

fun Metric.label() = when (this) { Metric.NONE -> R.string.m_none; Metric.SLOPE -> R.string.m_slope; Metric.ELEVATION -> R.string.m_height; Metric.PACE -> R.string.m_pace; Metric.LIGHT -> R.string.m_light }

fun noonOf(t: Long): Long = java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()).toLocalDate().atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

/** Orizzonte vero del percorso, preparato fuori dall'interfaccia. */
@Composable
fun rememberLight(r: Route?): Light? { val fake = LocalFakeMap.current
    val l by produceState<Light?>(null, r) { value = null; if (r != null && !fake) value = withContext(Dispatchers.Default) { Light(r, MapStore.terrain(r)) } }
    return l }

/** Sole effettivo in un punto nel giorno di [day]: null finché non è pronto. */
class Shine(val from: Long?, val to: Long?)
@Composable
fun rememberShine(l: Light?, s: Double, day: Long): Shine? {
    val noon = noonOf(day); val key = (s / 50).toInt()
    val v by produceState<Shine?>(null, l, key, noon) { value = null; if (l != null) { delay(120); value = withContext(Dispatchers.Default) { l.sun(s, noon).let { Shine(it?.first, it?.second) } } } }
    return v }

/** Colori del percorso secondo [m]. [at] dà l'ora di passaggio prevista; [key] cambia quando cambia quell'ora. */
@Composable
fun rememberPaint(r: Route?, m: Metric, time: TimeProfile?, light: Light?, forward: Boolean, key: Any?, at: (Double) -> Long): Tint? {
    val dark = LocalDark.current; val skies = listOf(t(R.string.l_sun), t(R.string.l_shade), t(R.string.l_dusk), t(R.string.l_night)); val missing = t(R.string.l_missing); val passage by rememberUpdatedState(at)
    val p by produceState<Tint?>(null, r, m, time, light, forward, dark, if (m == Metric.LIGHT) key else null) {
        if (r == null || m == Metric.NONE || m == Metric.LIGHT && light == null || m == Metric.PACE && time == null) { value = null; return@produceState }
        // mentre si trascina l'ora conta solo l'ultima posizione
        if (m == Metric.LIGHT) delay(60)
        value = withContext(Dispatchers.Default) { when (m) {
            Metric.SLOPE -> Tint(Metrics.slopes(r), Ramp.steps(dark), Metrics.SLOPES.map { it.toInt() }.let { l -> listOf("< ${l[0]}%") + l.zipWithNext { a, b -> "$a–$b%" } + "> ${l.last()}%" })
            Metric.ELEVATION -> Metrics.heights(r).let { (b, l) -> Tint(b, Ramp.steps(dark), l.map { it.toInt() }.let { x -> listOf("< ${x[0]} m") + x.zipWithNext { a, c -> "$a–$c" } + "> ${x.last()} m" }) }
            Metric.PACE -> Metrics.paces(r, time!!, forward).let { (b, l) -> Tint(b, Ramp.steps(dark), l.map { Fmt.speed(it / 3.6) }.let { x -> listOf("> ${x[0]} km/h") + x.zipWithNext { a, c -> "$c–$a" } + "< ${x.last()}" }) }
            else -> { val b = Metrics.light(r, light!!, passage); Tint(b, Ramp.light(dark), skies, if (light.complete) null else missing) }
        } }
    }
    return p }

/** Scelta di cosa colorare, con la legenda delle sole classi presenti. */
@Composable
fun MetricPicker(m: Metric, onMetric: (Metric) -> Unit, modifier: Modifier = Modifier) = Row(modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    for (x in listOf(Metric.SLOPE, Metric.LIGHT, Metric.ELEVATION, Metric.PACE, Metric.NONE)) FilterChip(x == m, { onMetric(x) }, { Text(t(x.label())) }, Modifier.height(44.dp)) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Legend(p: Tint?, busy: Boolean, modifier: Modifier = Modifier) {
    if (p == null) { if (busy) Text(t(R.string.l_wait), modifier, style = MaterialTheme.typography.labelMedium); return }
    val sum = DoubleArray(p.colors.size).also { for (b in p.bands) it[b.k] += b.to - b.from }
    Column(modifier) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (k in p.colors.indices) if (sum[k] > 0) Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(13.dp).clip(RoundedCornerShape(3.dp)).background(p.colors[k])); Spacer(Modifier.width(5.dp)); Text("${p.labels[k]} · ${Fmt.km(sum[k])}", style = MaterialTheme.typography.labelMedium) } }
        if (p.note != null) Text(p.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
    }
}
