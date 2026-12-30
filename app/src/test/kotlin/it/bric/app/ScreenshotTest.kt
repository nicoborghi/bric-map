package it.bric.app

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import it.bric.core.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Genera le schermate in app/build/schermate. La mappa nativa è sostituita da uno sfondo. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-w412dp-h892dp-xhdpi")
class ScreenshotTest {
    @get:Rule val rule = createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val out = File("build/schermate").apply { mkdirs() }
    private val t0 = 1_798_009_200_000L
    private val route: Route by lazy {
        val d = System.getenv("BRIC_DATA")?.let { File(it, "out/liguria") }?.takeIf { File(it, "liguria.graph").exists() }
        if (d == null) demoRoute() else { val pois = PoiIndex.read(File(d, "liguria.poi").inputStream()); fun f(q: String) = pois.search(q, 50).first { it.lat in 44.30..44.36 && it.lon in 9.13..9.21 }.let { Pt(it.lat, it.lon) }
            RouteBuilder(TrailGraph(File(d, "liguria.graph")), Dem(File(d, "liguria.dem")), pois).build("San Rocco, San Fruttuoso e ritorno dal Monte", listOf(listOf(f("San Rocco"), f("San Fruttuoso"), f("Monte di Portofino"), f("San Rocco"))), MatchParams.SPARSE).route }
    }
    @Before fun setup() { HikeControl.active.value = null; G.init(ctx, Db(ctx, null)) }

    private fun shot(name: String, dark: Boolean = false, c: @Composable () -> Unit) {
        rule.setContent { CompositionLocalProvider(LocalFakeMap provides true) { BricTheme(dark) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { c() } } } }
        repeat(40) { rule.waitForIdle(); if (name.first() == '1' && name[1] in '0'..'3') { rule.mainClock.advanceTimeBy(100); Thread.sleep(100) } }; rule.onRoot().captureToImage().asAndroidBitmap().let { b -> File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun walkUi(frac: Double, gps: Boolean = true): WalkUi { HikeControl.start(route, route.name, t0); val t = walk(route, t0, 0.0, route.length * frac, .8); if (!gps) HikeControl.event(HikeEvent.Gps(t, false))
        val x = t + if (gps) 0 else 900_000; return WalkUi(HikeControl.read { it.state(x) }!!, route, HikeControl.read { it.stats(x) }!!) }
    @Composable private fun Walk(u: WalkUi, pick: Double? = null, passes: List<Double> = emptyList(), variant: Route? = null, hand: Boolean = false) = WalkContent(u, pick, passes, variant != null, hand, variant, u.st.s ?: 0.0, { MapPane(MapCtl(), it) }, true, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})

    @Test fun home() = shot("1-home") { HomeContent(listOf(SavedRoute(1, "Anello del Monte di Portofino", t0, 11200.0, 640.0, 640.0, 1.0), SavedRoute(2, "Punta Martin da Acquasanta", t0, 9800.0, 870.0, 870.0, .97)), false, null, {}, {}, {}, {}, {}, {}, null) {} }
    @Test fun percorso() = shot("2-percorso") { RouteContent(route.name, route, Profile.defaults()[0], 0, {}, false, false, 1, { MapPane(MapCtl(), it) }, {}, {}, {}, {}, {}, {}, {}, {}, {}, { BigButton(t(R.string.start), Modifier.fillMaxWidth(), Ic.Walk) {} }, now = t0 + 4 * 3_600_000) }
    private fun light() = System.getenv("BRIC_DATA")?.let { File(it, "out/liguria/liguria.dem") }?.takeIf { it.exists() }?.let { Light(route, Dem(it)) }
    private fun tinted(name: String, m: Metric, dark: Boolean, l: Light?, shine: Shine?) { val now = t0 + 4 * 3_600_000; val time = TimeProfile(route, PaceModel())
        shot(name, dark) { val p = rememberPaint(route, m, time, l, true, 0) { now + (time.tau(it) * 1000).toLong() }
            if (p != null) assert(p.bands.last().to > route.length - 1)
            RouteContent(route.name, route, Profile.defaults()[0], 0, {}, false, false, 1, { MapPane(MapCtl(), it.height(120.dp)) }, {}, {}, {}, {}, {}, {}, {}, {}, {}, { BigButton(t(R.string.start), Modifier.fillMaxWidth(), Ic.Walk) {} }, now = now, pick = route.length * .4, metric = m, paint = p, shine = shine, shineAt = shine) } }
    @Test fun `percorso per pendenza`() = tinted("10-pendenza", Metric.SLOPE, false, null, null)
    @Test fun `percorso per pendenza scuro`() = tinted("11-pendenza-scuro", Metric.SLOPE, true, null, null)
    @Test fun `percorso per luce`() { val l = light() ?: return; tinted("12-luce", Metric.LIGHT, false, l, l.sun(route.length * .4, noonOf(t0)).let { Shine(it?.first, it?.second) }) }
    @Test fun `cammino per pendenza`() { val u = walkUi(.35); shot("13-cammino-pendenza") { val p = rememberPaint(route, Metric.SLOPE, null, null, true, 0) { 0L }
        WalkContent(u, null, emptyList(), false, false, null, 0.0, { MapPane(MapCtl(), it) }, true, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, metric = Metric.SLOPE, paint = p) } }
    @Test fun cammino() { val u = walkUi(.35); shot("3-cammino") { Walk(u) } }
    @Test fun `cammino scuro`() { val u = walkUi(.35); shot("4-cammino-scuro", true) { Walk(u) } }
    @Test fun `cammino stimato`() { val u = walkUi(.5, false); shot("5-stimato") { Walk(u) } }
    @Test fun `sono qui`() { val u = walkUi(.2); shot("6-sono-qui") { Walk(u, route.length * .6, listOf(route.length * .2, route.length * .6)) } }
    @Test fun variante() { val u = walkUi(.3); val v = route.cut(0.0, route.length * .8); shot("7-variante") { Walk(u, variant = v) } }
    @Test fun uscita() { HikeControl.start(route, route.name, t0); val t = walk(route, t0, 0.0, route.length, .8); val d = loadHike(HikeControl.finish(t)!!)
        shot("8-uscita") { Column { TopBar(route.name, {}); HikeSummary(d.hike, d.stats, d.profile) { MapPane(MapCtl(), it) } } }
        val b = PostcardArt.draw(null, "San Rocco, San Fruttuoso e ritorno dal Monte", Fmt.date(t0), d.stats, d.engine.track, d.profile, ctx.resources.getFont(R.font.bricolage)); File(out, "9-cartolina.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    @Test fun `dove sono`() = shot("a-dove-sono") { WhereContent(Fix(t0, 44.33645, 9.15863, 221.0, 6.0), 221.0, t0 + 14_000, true, { MapPane(MapCtl(), it) }, {}, {}, {}, {}, {}) }
    private fun pack(id: String, n: String, mb: Long, v: String = "2026.12") = Pack(1, id, n, v, listOf(7.0, 43.0, 10.0, 45.0), listOf(PackFile(id, mb * 1_000_000, "")), "")
    @Composable private fun Mappe() { val l = pack("liguria", "Liguria e confini", 251); val p = pack("piemonte", "Piemonte", 402); MapsContent(listOf(l), listOf(l, pack("emilia-romagna", "Emilia-Romagna", 310), p, pack("toscana", "Toscana", 355), pack("valle-d-aosta", "Valle d'Aosta", 60)), Progress(120_000_000, 402_000_000, id = "piemonte"), setOf("toscana"), "liguria", false, 41_000_000_000, { MapPane(MapCtl(), it) }, {}, {}, {}, {}, {}, {}, {}) }
    @Composable private fun Esplora(pieces: List<Piece>, m: Composed, sel: Int? = null, draw: Boolean = false, hand: Boolean = false, area: (@Composable () -> Unit)? = null) = ExploreContent(pieces, m, sel, draw, hand, "", emptyList(), null, pieces.isEmpty(), null, { MapPane(MapCtl(), it) }, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, area) { BigButton(t(R.string.start_free), Modifier.fillMaxWidth(), Ic.Walk) {} }
    @Test fun mappe() = shot("f-mappe") { Mappe() }
    @Test fun `esplora vuota`() = shot("g-esplora") { Esplora(emptyList(), Composed(null, emptyList(), 1.0)) }
    @Test fun tappe() = shot("h-tappe") { Esplora(List(3) { Piece.Stop(route.at(route.length * it / 2)) }, Composed(route.cut(0.0, route.length * .7), listOf(0.0, 1.0, 2.0), 1.0)) }
    @Test fun `tappa scelta`() = shot("i-tappa-scelta", true) { Esplora(List(3) { Piece.Stop(route.at(route.length * it / 2)) }, Composed(route, listOf(0.0, 1.0, 2.0), 1.0), 1) }
    @Test @Config(qualifiers = "en-w412dp-h892dp-xhdpi") fun `inglese percorso`() = shot("j-en-percorso") { RouteContent(route.name, route, Profile.defaults()[0], 0, {}, false, false, 1, { MapPane(MapCtl(), it) }, {}, {}, {}, {}, {}, {}, {}, {}, {}, { BigButton(t(R.string.start), Modifier.fillMaxWidth(), Ic.Walk) {} }, now = t0 + 4 * 3_600_000) }
    @Test @Config(qualifiers = "en-w412dp-h892dp-xhdpi") fun `inglese mappe`() = shot("k-en-mappe") { Mappe() }
    @Test @Config(qualifiers = "en-w412dp-h892dp-xhdpi") fun `inglese cammino`() { val u = walkUi(.35); shot("l-en-cammino") { Walk(u) } }
    @Test @Config(qualifiers = "en-w320dp-h640dp-xhdpi", fontScale = 1.3f) fun `schermo piccolo`() = shot("m-en-piccolo") { Esplora(List(2) { Piece.Stop(route.at(route.length * it)) }, Composed(route.cut(0.0, route.length * .7), listOf(0.0, 1.0), 1.0)) }
    private fun zone() = listOf(pack("abruzzo", "Abruzzo", 199), pack("liguria", "Liguria e confini", 251), pack("piemonte", "Piemonte", 405), pack("toscana", "Toscana", 337))
    @Test fun icone() = shot("q-icone") { Column { for (r in listOf(R.drawable.ic_bg to R.drawable.ic_fg, 0 to R.drawable.ic_mono)) Box(Modifier.padding(20.dp).size(216.dp).background(androidx.compose.ui.graphics.Color.DarkGray)) { if (r.first != 0) androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(r.first), null, Modifier.fillMaxSize()); androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(r.second), null, Modifier.fillMaxSize()) }
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.ic_note), null, Modifier.padding(20.dp).size(96.dp).background(androidx.compose.ui.graphics.Color.DarkGray)) } }
    @Test fun `area da scegliere`() = shot("p-area") { Esplora(emptyList(), Composed(null, emptyList(), 1.0)) { AreaPanel(null, true, {}, {}) {} } }
    @Test fun `esplora scuro`() = shot("p-esplora-scuro", true) { Esplora(emptyList(), Composed(null, emptyList(), 1.0)) }
    @Test fun `area in preparazione`() = shot("p-area-2") { Esplora(emptyList(), Composed(null, emptyList(), 1.0)) { AreaPanel(Progress(45, 100, step = t(R.string.area_ask)), true, {}, {}) {} } }
    @Test fun `scelta della zona`() = shot("n-scelta-zona") { OnboardingFrame(1, t(R.string.ob2_title), zoneButton(zone().first { it.id == "liguria" }, "liguria"), {}) { Text(t(R.string.ob2_text), style = MaterialTheme.typography.bodyLarge); Spacer(Modifier.height(18.dp)); FirstMapContent(emptyList(), zone(), null, "liguria", {}, {}) } }
    @Test fun `elenco delle zone`() = shot("o-elenco-zone") { Box(Modifier.padding(24.dp)) { ZoneList(zone(), "liguria") {} } }
    @Test fun matita() = shot("p-matita") { Esplora(emptyList(), Composed(null, emptyList(), 1.0), draw = true) }
    @Test fun mano() = shot("q-mano") { Esplora(emptyList(), Composed(null, emptyList(), 1.0), draw = true, hand = true) }
    @Test fun benvenuto() = shot("b-benvenuto") { OnboardingFrame(0, "Bric", t(R.string.begin), {}) { Text(t(R.string.ob1_text), style = MaterialTheme.typography.titleLarge) } }
    @Test fun dedica() = shot("c-dedica") { DedicaScreen(Dedication("Titolo di prova", "Qui comparirà il testo della dedica.\n\nSu più righe.", "Firma")) {} }
    @Test fun segnavia() = shot("d-segnavia") { Column(Modifier.padding(30.dp)) { for (l in listOf("red:white::⸫:red", "red:white:red_triangle", "red:white:red_triangle_line", "red:white:red_dot", "red:white::●●:red", "red:white:red_x", "red:white:red_cross", "red:white:red_diamond_line", "red:white::■■:red", "red:white::=:red", "red:white::❚❚:red", "red:red:white_stripe:AV:black", "blue:green:blue_lower:SL:white", "blue:blue:shell_modern", "red:green:yellow_dot", "red:white:red_lower").chunked(4)) Row { for (x in l) Box(Modifier.padding(10.dp)) { SignIcon(x, 64) } }; Row { for (p in PoiType.entries) Box(Modifier.padding(4.dp)) { PoiIcon(p, 40) } } } }
    @Test fun impostazioni() = shot("e-tema-scuro-home", true) { HomeContent(emptyList(), true, t(R.string.map_prep, 40), {}, {}, {}, {}, {}, {}, "1.1.0") {} }

    // ── Schermate del README, con la mappa disegnata a parte da tools/readme_shots.py ──
    private val readme = System.getenv("BRIC_README")?.let(::File)
    private val tratto by lazy { route.cut(0.0, route.length * .8) }
    private val tappe get() = listOf(0.0, .5, .8).map { route.at(route.length * it) }
    @Test fun `readme 1, dati per la mappa`() {
        org.junit.Assume.assumeTrue(readme != null && File(readme, "simboli.txt").exists()); val d = readme!!
        fun line(r: Route, a: Double, b: Double) = r.slice(a, b).joinToString(",", "[", "]") { "[${it.lon},${it.lat}]" }
        fun pt(p: Pt) = "[${p.lon},${p.lat}]"
        val s = walkUi(.22).st.s!!
        File(d, "percorso.json").writeText("""{"tutto":${line(route, 0.0, route.length)},"tratto":${line(tratto, 0.0, tratto.length)},"fatto":${line(route, 0.0, s)},"resto":${line(route, s, route.length)},"qui":${pt(route.at(s))},"tappe":${tappe.map(::pt)}}""")
        val out = File(d, "simboli").apply { mkdirs() }
        File(d, "simboli.txt").readLines().forEachIndexed { i, id -> Signs.image(id, 48)?.let { b -> File(out, "$i.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
    }
    private fun readmeShot(n: String, c: @Composable () -> Unit) { val f = File(readme ?: File("manca"), "mappa-$n.png"); org.junit.Assume.assumeTrue(f.exists())
        val img = android.graphics.BitmapFactory.decodeFile(f.path).asImageBitmap(); shot("readme-$n") { CompositionLocalProvider(LocalFakeMapImage provides img) { c() } } }
    @Test fun `readme tappe`() = readmeShot("tappe") { Esplora(tappe.map { Piece.Stop(it) }, Composed(tratto, listOf(0.0, 1.0, 2.0), 1.0)) }
    @Test fun `readme percorso`() = readmeShot("percorso") { RouteContent(route.name, route, Profile.defaults()[0], 0, {}, false, false, 1, { MapPane(MapCtl(), it) }, {}, {}, {}, {}, {}, {}, {}, {}, {}, { BigButton(t(R.string.start), Modifier.fillMaxWidth(), Ic.Walk) {} }, now = t0 + 4 * 3_600_000) }
    @Test fun `readme cammino`() { if (readme != null) { val u = walkUi(.22); readmeShot("cammino") { Walk(u) } } }
}
