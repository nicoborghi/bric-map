package it.bric.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import it.bric.core.PoiType
import it.bric.core.Profile
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs
import kotlin.math.roundToInt

/** Colori: mare, ardesia, acciottolato, mattone. */
object Pal {
    val Teal = Color(0xFF0F6466); val TealDeep = Color(0xFF0B4A4D); val TealLight = Color(0xFF7CC9C6); val Stone = Color(0xFFF6F3EC); val Stone2 = Color(0xFFE9E3D6)
    val Slate = Color(0xFF22393B); val SlateSoft = Color(0xFF5C7071); val Brick = Color(0xFFB8492A); val BrickLight = Color(0xFFEE8A68); val Ochre = Color(0xFFC98A1B); val Night = Color(0xFF111A1B); val Night2 = Color(0xFF1C2829)
}

private val LightC = lightColorScheme(primary = Pal.Teal, onPrimary = Color.White, primaryContainer = Color(0xFFCFE6E3), onPrimaryContainer = Pal.TealDeep, secondary = Pal.SlateSoft, onSecondary = Color.White,
    secondaryContainer = Pal.Stone2, onSecondaryContainer = Pal.Slate, tertiary = Pal.Brick, onTertiary = Color.White, tertiaryContainer = Color(0xFFF7DDD2), onTertiaryContainer = Color(0xFF6B2410), background = Pal.Stone, onBackground = Pal.Slate, surface = Pal.Stone, onSurface = Pal.Slate,
    surfaceVariant = Pal.Stone2, onSurfaceVariant = Color(0xFF4A5E5F), surfaceContainer = Color(0xFFFDFBF7), surfaceContainerHigh = Color(0xFFFDFBF7), surfaceContainerLow = Color(0xFFFBF8F2), surfaceContainerHighest = Pal.Stone2, outline = Color(0xFF8F9B98), outlineVariant = Color(0xFFD6CFC0), error = Color(0xFFA32B17))
private val DarkC = darkColorScheme(primary = Pal.TealLight, onPrimary = Color(0xFF00302F), primaryContainer = Color(0xFF17484A), onPrimaryContainer = Color(0xFFCFEBE8), secondary = Color(0xFFA9BCBB), onSecondary = Pal.Night,
    secondaryContainer = Color(0xFF2A393A), onSecondaryContainer = Color(0xFFDDE7E5), tertiary = Pal.BrickLight, onTertiary = Color(0xFF45150A), tertiaryContainer = Color(0xFF5A2414), onTertiaryContainer = Color(0xFFFFDCCF), background = Pal.Night, onBackground = Color(0xFFE6ECEA), surface = Pal.Night, onSurface = Color(0xFFE6ECEA),
    surfaceVariant = Color(0xFF2A393A), onSurfaceVariant = Color(0xFFB4C4C2), surfaceContainer = Pal.Night2, surfaceContainerHigh = Color(0xFF233132), surfaceContainerLow = Color(0xFF162122), surfaceContainerHighest = Color(0xFF2A393A), outline = Color(0xFF7F9190), outlineVariant = Color(0xFF344546), error = Color(0xFFFFB4A0))

@OptIn(ExperimentalTextApi::class)
private fun face(w: Int) = Font(R.font.bricolage, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
val Display = FontFamily(face(400), face(500), face(600), face(700), face(800))
val LocalDark = staticCompositionLocalOf { false }

@Composable
fun BricTheme(dark: Boolean, content: @Composable () -> Unit) {
    fun s(size: Int, w: Int, lh: Float = 1.25f) = TextStyle(fontFamily = Display, fontWeight = FontWeight(w), fontSize = size.sp, lineHeight = (size * lh).sp, fontFeatureSettings = "tnum")
    val ty = Typography(displayLarge = s(52, 700, 1.05f), displayMedium = s(40, 700, 1.05f), displaySmall = s(32, 700, 1.1f), headlineLarge = s(30, 700), headlineMedium = s(26, 700), headlineSmall = s(22, 600), titleLarge = s(20, 600), titleMedium = s(17, 600), titleSmall = s(15, 600),
        bodyLarge = s(17, 400, 1.4f), bodyMedium = s(15, 400, 1.4f), bodySmall = s(13, 400, 1.35f), labelLarge = s(16, 600), labelMedium = s(13, 500), labelSmall = s(12, 500))
    CompositionLocalProvider(LocalDark provides dark) {
        MaterialTheme(if (dark) DarkC else LightC, typography = ty, shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(18.dp), extraLarge = RoundedCornerShape(24.dp)), content = content)
    }
}

@Composable fun t(id: Int, vararg a: Any) = stringResource(id, *a)

object Ic {
    private fun v(d: String) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).addPath(PathParser().parsePathString(d).toNodes(), fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd).build()
    val Back = v("M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z")
    val Close = v("M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z")
    val Menu = v("M3,18h18v-2H3v2zM3,13h18v-2H3v2zM3,6v2h18V6H3z")
    val Pencil = v("M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25zM20.71,7.04c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34c-0.39,-0.39 -1.02,-0.39 -1.41,0l-1.83,1.83 3.75,3.75 1.83,-1.83z")
    val Hand = v("M23,5.5V20c0,2.2 -1.8,4 -4,4h-7.3c-1.08,0 -2.1,-0.43 -2.85,-1.19L1,14.83s1.26,-1.23 1.3,-1.25c0.22,-0.19 0.49,-0.29 0.79,-0.29 0.22,0 0.42,0.06 0.6,0.16C3.73,13.46 8,15.91 8,15.91V4c0,-0.83 0.67,-1.5 1.5,-1.5S11,3.17 11,4v7h1V1.5C12,0.67 12.67,0 13.5,0S15,0.67 15,1.5V11h1V2.5C16,1.67 16.67,1 17.5,1S19,1.67 19,2.5V11h1V5.5C20,4.67 20.67,4 21.5,4S23,4.67 23,5.5z")
    val Target = v("M12,8c-2.21,0 -4,1.79 -4,4s1.79,4 4,4 4,-1.79 4,-4 -1.79,-4 -4,-4zM20.94,11c-0.46,-4.17 -3.77,-7.48 -7.94,-7.94V1h-2v2.06C6.83,3.52 3.52,6.83 3.06,11H1v2h2.06c0.46,4.17 3.77,7.48 7.94,7.94V23h2v-2.06c4.17,-0.46 7.48,-3.77 7.94,-7.94H23v-2h-2.06zM12,19c-3.87,0 -7,-3.13 -7,-7s3.13,-7 7,-7 7,3.13 7,7 -3.13,7 -7,7z")
    val Search = v("M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z")
    val Share = v("M18,16.08c-0.76,0 -1.44,0.3 -1.96,0.77L8.91,12.7c0.05,-0.23 0.09,-0.46 0.09,-0.7s-0.04,-0.47 -0.09,-0.7l7.05,-4.11c0.54,0.5 1.25,0.81 2.04,0.81 1.66,0 3,-1.34 3,-3s-1.34,-3 -3,-3 -3,1.34 -3,3c0,0.24 0.04,0.47 0.09,0.7L8.04,9.81C7.5,9.31 6.79,9 6,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3c0.79,0 1.5,-0.31 2.04,-0.81l7.12,4.16c-0.05,0.21 -0.08,0.43 -0.08,0.65 0,1.61 1.31,2.92 2.92,2.92s2.92,-1.31 2.92,-2.92 -1.31,-2.92 -2.92,-2.92z")
    val File = v("M14,2H6c-1.1,0 -1.99,0.9 -1.99,2L4,20c0,1.1 0.89,2 1.99,2H18c1.1,0 2,-0.9 2,-2V8l-6,-6zM13,9V3.5L18.5,9H13z")
    val Nav = v("M12,2L4.5,20.29l0.71,0.71L12,18l6.79,3 0.71,-0.71z")
    val Swap = v("M6.99,11L3,15l3.99,4v-3H14v-2H6.99v-3zM21,9l-3.99,-4v3H10v2h7.01v3L21,9z")
    val Undo = v("M12.5,8c-2.65,0 -5.05,0.99 -6.9,2.6L2,7v9h9l-3.62,-3.62c1.39,-1.16 3.16,-1.88 5.12,-1.88 3.54,0 6.55,2.31 7.6,5.5l2.37,-0.78C21.08,11.03 17.15,8 12.5,8z")
    val Chevron = v("M10,6L8.59,7.41 13.17,12l-4.58,4.59L10,18l6,-6z")
    val Map = v("M20.5,3l-0.16,0.03L15,5.1 9,3 3.36,4.9c-0.21,0.07 -0.36,0.25 -0.36,0.48V20.5c0,0.28 0.22,0.5 0.5,0.5l0.16,-0.03L9,18.9l6,2.1 5.64,-1.9c0.21,-0.07 0.36,-0.25 0.36,-0.48V3.5c0,-0.28 -0.22,-0.5 -0.5,-0.5zM15,19l-6,-2.11V5l6,2.11V19z")
    val Copy = v("M16,1H4c-1.1,0 -2,0.9 -2,2v14h2V3h12V1zM19,5H8c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2V7c0,-1.1 -0.9,-2 -2,-2zM19,21H8V7h11v14z")
    val Download = v("M19,9h-4V3H9v6H5l7,7 7,-7zM5,18v2h14v-2H5z")
    val Check = v("M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z")
    val Walk = v("M13.5,5.5c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM9.8,8.9L7,23h2.1l1.8,-8 2.1,2v6h2v-7.5l-2.1,-2 0.6,-3C14.8,12 16.8,13 19,13v-2c-1.9,0 -3.5,-1 -4.3,-2.4l-1,-1.6c-0.4,-0.6 -1,-1 -1.7,-1 -0.3,0 -0.5,0.1 -0.8,0.1L6,8.3V13h2V9.6l1.8,-0.7")
    val Sun = v("M12,7a5,5 0 1,0 0,10a5,5 0 1,0 0,-10zM11,1h2v3h-2zM11,20h2v3h-2zM1,11h3v2H1zM20,11h3v2h-3zM4.2,5.6l1.4,-1.4 2.1,2.1 -1.4,1.4zM16.3,17.7l1.4,-1.4 2.1,2.1 -1.4,1.4zM18.4,4.2l1.4,1.4 -2.1,2.1 -1.4,-1.4zM6.3,16.3l1.4,1.4 -2.1,2.1 -1.4,-1.4z")
    val Drop = v("M12,2.5C9,6.5 6,10.2 6,14a6,6 0 0,0 12,0C18,10.2 15,6.5 12,2.5z")
    val Trash = v("M6,19c0,1.1 0.9,2 2,2h8c1.1,0 2,-0.9 2,-2V7H6v12zM19,4h-3.5l-1,-1h-5l-1,1H5v2h14V4z")
    val Warn = v("M1,21h22L12,2 1,21zM13,18h-2v-2h2v2zM13,14h-2v-4h2v4z")
}

@Composable fun PoiType.text() = t(when (this) { PoiType.WATER -> R.string.poi_water; PoiType.WATER_UNKNOWN -> R.string.poi_water_unknown; PoiType.HUT -> R.string.poi_hut; PoiType.BIVOUAC -> R.string.poi_bivouac; PoiType.VIEW -> R.string.poi_view; PoiType.PEAK -> R.string.poi_peak; PoiType.SADDLE -> R.string.poi_saddle; PoiType.PLACE -> R.string.poi_place })
/** I tre profili iniziali seguono la lingua del telefono, quelli creati dopo tengono il loro nome. */
@Composable fun Profile.text() = when (id) { "normale" -> t(R.string.prof_normale); "tranquilla" -> t(R.string.prof_tranquilla); "zaino" -> t(R.string.prof_zaino); else -> name }

object Fmt {
    private val it: Locale get() = Locale.getDefault()
    fun km(m: Double): String = if (abs(m) < 1000) "${(m / 10).roundToInt() * 10} m" else String.format(it, if (abs(m) < 100_000) "%.1f km" else "%.0f km", m / 1000)
    fun m(v: Double) = "${v.roundToInt()} m"
    fun dur(sec: Double): String { val x = (abs(sec) / 60).roundToInt(); return if (x < 60) "$x min" else "${x / 60} h ${"%02d".format(x % 60)}" }
    fun signed(v: Double, f: (Double) -> String) = (if (v >= 0) "+" else "−") + f(abs(v))
    fun time(ms: Long): String = SimpleDateFormat("HH:mm", it).format(Date(ms))
    fun date(ms: Long): String = DateFormat.getDateInstance(DateFormat.LONG, it).format(Date(ms))
    fun day(ms: Long): String = SimpleDateFormat("EEE d MMM yyyy", it).format(Date(ms))
    /** Formato accettato dalle app di mappe e comprensibile a voce. */
    fun latLon(lat: Double, lon: Double) = "${coord(lat)}, ${coord(lon)}"
    fun gb(b: Long): String = String.format(it, "%.1f GB", b / 1e9)
    fun speed(ms: Double) = String.format(it, "%.1f", ms * 3.6)
    fun coord(v: Double) = String.format(Locale.ROOT, "%.5f", v)
    fun age(ms: Long): String { val s = ms / 1000; return if (s < 60) "$s s" else if (s < 3600) "${s / 60} min" else "${s / 3600} h ${s / 60 % 60} min" }
}

// ── Componenti ────────────────────────────────────────────────
@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) =
    Button(onClick, modifier.heightIn(min = 58.dp), enabled, shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        colors = if (danger) ButtonDefaults.buttonColors(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary) else ButtonDefaults.buttonColors()) {
        if (icon != null) { Icon(icon, null, Modifier.size(22.dp)); Spacer(Modifier.width(10.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }

@Composable
fun SoftButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) =
    FilledTonalButton(onClick, modifier.heightIn(min = 54.dp), enabled, shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        if (icon != null) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }

@Composable
fun RoundButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, active: Boolean = false, onClick: () -> Unit) =
    Surface(onClick, modifier.size(56.dp), shape = RoundedCornerShape(16.dp), color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 3.dp) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, label, Modifier.size(26.dp), tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary) }
    }

@Composable
fun Datum(value: String, label: String, modifier: Modifier = Modifier, big: Boolean = false, color: Color = MaterialTheme.colorScheme.onSurface) = Column(modifier) {
    Text(value, style = if (big) MaterialTheme.typography.displaySmall else MaterialTheme.typography.titleLarge, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Notice(text: String, modifier: Modifier = Modifier, icon: ImageVector = Ic.Warn, strong: Boolean = false) {
    val c = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(if (strong) c.tertiaryContainer else c.secondaryContainer).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = if (strong) c.tertiary else c.primary); Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = if (strong) c.onTertiaryContainer else c.onSecondaryContainer)
    }
}

/** Intestazione con il filo di mattoni in testa. */
@Composable
fun TopBar(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) = Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
    Row(Modifier.statusBarsPadding().heightIn(min = 60.dp).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onBack, Modifier.size(56.dp)) { Icon(Ic.Back, t(R.string.back)) } else Spacer(Modifier.width(20.dp))
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); actions()
    }
    BrickLine()
}

@Composable
fun BrickLine(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.tertiary) = Canvas(modifier.fillMaxWidth().height(3.dp)) {
    val w = 14.dp.toPx(); val g = 3.dp.toPx(); var x = 0f
    while (x < size.width) { drawRect(color, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Size(w, size.height), alpha = .85f); x += w + g }
}

@Composable
fun <T> Choice(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onSelect: (T) -> Unit) = Row(modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp)) {
    for ((v, l) in options) Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(MaterialTheme.shapes.small).background(if (v == selected) MaterialTheme.colorScheme.primary else Color.Transparent).clickable { onSelect(v) }.padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        Text(l, style = MaterialTheme.typography.labelMedium, color = if (v == selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 22.dp)) { Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary); Spacer(Modifier.height(8.dp)); content() }

@Composable
fun Confirm(title: String, text: String, yes: String, onNo: () -> Unit, no: String = t(R.string.cancel), onYes: () -> Unit) = AlertDialog(onNo, { TextButton(onYes) { Text(yes) } }, dismissButton = { TextButton(onNo) { Text(no) } }, title = { Text(title) }, text = { Text(text) })

@Composable
fun NameDialog(title: String, initial: String, onNo: () -> Unit, onYes: (String) -> Unit) {
    var v by remember { mutableStateOf(initial) }
    AlertDialog(onNo, { TextButton({ onYes(v.trim()) }, enabled = v.isNotBlank()) { Text(t(R.string.save)) } }, dismissButton = { TextButton(onNo) { Text(t(R.string.cancel)) } }, title = { Text(title) }, text = { OutlinedTextField(v, { v = it }, singleLine = true) })
}
