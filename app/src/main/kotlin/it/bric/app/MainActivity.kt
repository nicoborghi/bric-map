package it.bric.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import it.bric.core.*
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable

/** Percorso in preparazione, non ancora salvato o riaperto dall'elenco. */
class Draft(val route: Route, val original: List<List<Pt>>?, val gpx: ByteArray?, val matched: Double, val savedId: Long? = null, val outside: Boolean = false)

sealed class Screen {
    data object Home : Screen(); data object Explore : Screen(); data object Walk : Screen(); data object History : Screen(); data object Settings : Screen(); data object Where : Screen(); data object Maps : Screen()
    class RouteView(val d: Draft) : Screen(); class HikeView(val id: Long) : Screen(); class Postcard(val id: Long) : Screen(); class Dedica(val d: Dedication) : Screen()
}

class Nav { val stack = mutableStateListOf<Screen>(Screen.Home); val top get() = stack.last()
    fun go(s: Screen) { stack += s }; fun back() { if (stack.size > 1) stack.removeAt(stack.size - 1) }
    fun reset(vararg s: Screen) { stack.clear(); stack += Screen.Home; stack += s } }

/** Dati scambiati fra due Bric dentro un normale GPX. */
@Serializable class SharedData(val version: Int = 1, val route: Route, val start: Long? = null, val eta: Long? = null, val position: Double? = null, val stats: HikeStats? = null, val track: List<TrackPt> = emptyList(), val profile: String = "")

class MainActivity : ComponentActivity() {
    val nav = Nav()
    /** Tappe e tratti di matita in preparazione: restano aprendo e chiudendo le schermate. */
    var sketch by mutableStateOf(listOf<Piece>())
    /** Esplora si apre già pronta a scegliere un'area da scaricare. */
    var pickArea = false
    var busy by mutableStateOf<String?>(null); var message by mutableStateOf<String?>(null)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge()
        MapStore.load(); MapStore.ensureOwn()
        G.scope.launch { refreshHikes() }
        G.scope.launch { if (HikeControl.recover() != null) withContext(Dispatchers.Main) { if (nav.top !is Screen.Walk) nav.go(Screen.Walk); startServiceSafe() } }
        setContent {
            val pref by G.themeFlow.collectAsState()
            val dark = pref == "dark" || pref == "auto" && isSystemInDarkTheme()
            LaunchedEffect(dark) { val st = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0); enableEdgeToEdge(st, st) }
            BricTheme(dark) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { Root() } }
        }
        if (b == null) handle(intent)
    }

    fun startServiceSafe() { if (has(android.Manifest.permission.ACCESS_FINE_LOCATION)) runCatching { HikeService.start(this) } }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); handle(i) }
    override fun onStart() { super.onStart(); HikeControl.uiVisible = true; if (HikeControl.active.value != null && HikeService.instance == null) startServiceSafe() }
    override fun onStop() { super.onStop(); HikeControl.uiVisible = false }

    private fun handle(i: Intent?) {
        val u: Uri? = when (i?.action) { Intent.ACTION_VIEW -> i.data; Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java); else -> null }
        if (u != null) open(u) else if (i?.action == Intent.ACTION_SEND) message = getString(R.string.err_link)
    }

    fun open(u: Uri) {
        busy = getString(R.string.reading)
        lifecycleScope().launch {
            try {
                val bytes = withContext(Dispatchers.IO) { contentResolver.openInputStream(u)!!.use { s -> s.readNBytesCompat(40_000_000) } }
                val screen = withContext(Dispatchers.Default) { importBytes(bytes, fileName(u)) }
                nav.go(screen)
            } catch (e: GpxException) { message = getString(when (e.kind) { GpxException.Kind.EMPTY -> R.string.gpx_empty; GpxException.Kind.NOT_GPX -> R.string.gpx_not; GpxException.Kind.BROKEN -> R.string.gpx_broken; GpxException.Kind.NO_ROUTE -> R.string.gpx_none; GpxException.Kind.TOO_SHORT -> R.string.gpx_short; GpxException.Kind.TOO_BIG -> R.string.gpx_big }) } catch (e: CancellationException) { throw e } catch (e: Exception) { message = getString(R.string.err_open) } finally { busy = null }
        }
    }
    private fun lifecycleScope() = G.scope.plus(Dispatchers.Main)
    private fun fileName(u: Uri): String = runCatching { contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: u.lastPathSegment ?: ""

    @Composable
    private fun Root() {
        var onboarding by remember { mutableStateOf(!G.onboarded) }
        if (onboarding && nav.top !is Screen.Dedica) { Onboarding(this) { G.onboarded = true; onboarding = false } } else {
            BackHandler(nav.stack.size > 1) { nav.back() }
            when (val s = nav.top) {
                Screen.Home -> HomeScreen(this); Screen.Explore -> ExploreScreen(this); Screen.Walk -> WalkScreen(this); Screen.History -> HistoryScreen(this); Screen.Settings -> SettingsScreen(this)
                Screen.Where -> WhereScreen(this); Screen.Maps -> MapsScreen(this)
                is Screen.RouteView -> key(s) { RouteScreen(this, s.d) }; is Screen.HikeView -> key(s) { HikeScreen(this, s.id) }; is Screen.Postcard -> PostcardScreen(this, s.id); is Screen.Dedica -> DedicaScreen(s.d) { nav.back() }
            }
        }
        busy?.let { AlertDialog({}, {}, text = { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(32.dp)); Spacer(Modifier.width(18.dp)); Text(it) } }) }
        message?.let { AlertDialog({ message = null }, { TextButton({ message = null }) { Text(t(R.string.ok)) } }, text = { Text(it) }) }
    }

    fun share(uri: Uri?, text: String?, mime: String) {
        val i = Intent(Intent.ACTION_SEND).setType(mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (uri != null) { i.putExtra(Intent.EXTRA_STREAM, uri); i.clipData = android.content.ClipData.newRawUri("", uri) }
        if (text != null) i.putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(i, null))
    }

    fun startHike(r: Route?, name: String) {
        if (HikeControl.active.value == null) HikeControl.start(r, name)
        sketch = emptyList(); startServiceSafe(); nav.reset(Screen.Walk)
    }
}

private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(65536); while (true) { val n = read(b); if (n < 0) break; o.write(b, 0, n); if (o.size() > max) throw GpxException(GpxException.Kind.TOO_BIG) }; return o.toByteArray() }

/** Da un file qualsiasi alla schermata giusta: dedica, percorso di Bric o GPX da agganciare. */
fun importBytes(bytes: ByteArray, file: String): Screen {
    val g = Gpx.parse(bytes)
    g.dedication?.let { return Screen.Dedica(it) }
    val name = g.name.ifEmpty { file.substringBeforeLast('.').replace('_', ' ').trim() }.ifEmpty { G.ctx.getString(R.string.route_default) }.take(80)
    g.bricJson?.let { j -> runCatching { BricJson.decodeFromString(SharedData.serializer(), j) }.getOrNull()?.let { return Screen.RouteView(Draft(it.route.renamed(name), g.segments, bytes, 1.0)) } }
    val d = MapStore.bestFor(g.segments.flatten())?.also { MapStore.select(it.pack) }
    val inside = d != null
    val b = if (d != null) d.builder.build(name, g.segments) else RouteBuilder(null, null, PoiIndex.EMPTY).build(name, g.segments, snap = false)
    return Screen.RouteView(Draft(b.route, g.segments, bytes, b.matchedShare, outside = !inside))
}
