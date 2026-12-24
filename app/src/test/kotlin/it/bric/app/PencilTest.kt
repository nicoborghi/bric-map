package it.bric.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import it.bric.core.Pt
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Con un dito si disegna, con due si sposta la mappa e non nasce nessun tratto. */
@RunWith(RobolectricTestRunner::class)
class PencilTest {
    @get:Rule val rule = createComposeRule()
    private val strokes = ArrayList<List<Offset>>(); private val drags = ArrayList<Triple<Offset, Offset, Float>>()
    private fun gesture(b: TouchInjectionScope.() -> Unit) { rule.setContent { PencilArea(Modifier.fillMaxSize(), { a, z, k -> drags += Triple(a, z, k) }) { strokes += it } }; rule.onRoot().performTouchInput(b); rule.waitForIdle() }

    @Test fun `un dito disegna`() { gesture { down(Offset(50f, 50f)); repeat(5) { moveBy(Offset(20f, 10f)) }; up() }
        assertEquals(1, strokes.size); assertEquals(Offset(50f, 50f), strokes[0].first()); assertEquals(Offset(150f, 100f), strokes[0].last()); assertTrue(drags.isEmpty()) }

    @Test fun `un tocco non disegna`() { gesture { down(Offset(50f, 50f)); up() }; assertTrue(strokes.isEmpty()) }

    @Test fun `due dita spostano, anche a tratto cominciato`() { gesture {
            down(0, Offset(50f, 50f)); moveBy(0, Offset(40f, 0f)); down(1, Offset(150f, 50f)); repeat(4) { updatePointerBy(0, Offset(0f, 10f)); updatePointerBy(1, Offset(0f, 10f)); move() }
            up(1); repeat(4) { moveBy(0, Offset(30f, 0f)) }; up(0) }
        assertTrue("tratto creato", strokes.isEmpty()); assertEquals(40f, drags.sumOf { (it.second - it.first).y.toDouble() }.toFloat(), .5f); assertTrue(drags.all { it.third in .99f..1.01f }) }

    @Test fun `allargando le dita si ingrandisce`() { gesture { down(0, Offset(100f, 100f)); down(1, Offset(200f, 100f)); updatePointerBy(0, Offset(-50f, 0f)); updatePointerBy(1, Offset(50f, 0f)); move(); up(1); up(0) }
        assertTrue(strokes.isEmpty()); assertEquals(2f, drags.fold(1f) { a, x -> a * x.third }, .05f) }

    @Test fun `il punto sotto le dita resta lì`() {
        val c = Offset(200f, 400f); val from = Offset(100f, 100f); val to = Offset(130f, 160f)
        for (k in listOf(.5f, 1f, 3f)) { val n = dragCenter(c, from, to, k); assertEquals(0f, (c + (from - n) * k - to).getDistance(), .01f) }
    }
}
