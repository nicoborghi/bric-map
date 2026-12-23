package it.creuza.app

import android.graphics.*
import it.creuza.core.*
import kotlin.math.min

/** Disegna i segnavia dipinti (osmc:symbol) e i simboli dei punti utili. */
object Signs {
    private val COL = mapOf("black" to 0xFF1B1B1B, "blue" to 0xFF1F5FA8, "brown" to 0xFF7A4B26, "gray" to 0xFF8A8A8A, "green" to 0xFF2E7D32, "orange" to 0xFFE8861A, "purple" to 0xFF7B3FA0, "red" to 0xFFC8281E, "white" to 0xFFFFFFFF, "yellow" to 0xFFF2C81B).mapValues { it.value.toInt() }
    private val cache = HashMap<String, Bitmap>()

    @Synchronized fun waymark(osmc: String, size: Int): Bitmap? {
        val w = Osmc.parse(osmc) ?: return null
        return cache.getOrPut("$osmc@$size") { draw(w, size) }
    }

    private fun draw(w: Waymark, n: Int): Bitmap {
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); val c = Canvas(b); val s = n / 24f
        val p = Paint(Paint.ANTI_ALIAS_FLAG); val r = RectF(1.5f * s, 1.5f * s, 22.5f * s, 22.5f * s)
        c.save(); c.clipPath(Path().apply { addRoundRect(r, 3 * s, 3 * s, Path.Direction.CW) })
        val bg = COL[w.background] ?: Color.WHITE
        if (w.backShape == "circle" || w.backShape == "round") { p.color = Color.WHITE; c.drawRect(r, p); p.color = bg; p.style = Paint.Style.STROKE; p.strokeWidth = 2 * s; c.drawCircle(12 * s, 12 * s, 9 * s, p); p.style = Paint.Style.FILL } else { p.color = bg; c.drawRect(r, p) }
        for ((col, shape) in w.fore) shape(c, p, shape, COL[col] ?: Color.BLACK, s)
        if (w.text.isNotEmpty()) {
            val tc = COL[w.textColor] ?: Color.BLACK
            // sulle bandierine bianco-rosse il numero sta sulla striscia
            text(c, p, w.text, tc, s)
        }
        c.restore()
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f * s; p.color = 0xB0333333.toInt(); c.drawRoundRect(r, 3 * s, 3 * s, p)
        return b
    }

    private fun text(c: Canvas, p: Paint, t: String, col: Int, s: Float) {
        p.style = Paint.Style.FILL; p.color = col
        // simboli FIE scritti come caratteri: si disegnano, così non dipendono dai font del telefono
        val f = when (t) { "⸫", "∴" -> "dots3"; "●●" -> "dot_x2"; "●●●" -> "dot_x3"; "■■" -> "sq_x2"; "■" -> "rectangle"; "=" -> "bars_h"; "❚❚", "||", "▮▮" -> "bars_v"; "△△", "▲▲" -> "tri_x2"; "●" -> "dot"; "◆◆" -> "dia_x2"; else -> null }
        if (f != null) { shape(c, p, f, col, s); return }
        p.typeface = Typeface.DEFAULT_BOLD; p.textAlign = Paint.Align.CENTER; p.textSize = 12 * s
        val w = p.measureText(t); if (w > 18 * s) p.textSize *= 18 * s / w
        c.drawText(t, 12 * s, 12 * s - (p.ascent() + p.descent()) / 2, p)
    }

    private fun poly(c: Canvas, p: Paint, s: Float, vararg v: Float) { val q = Path(); for (i in v.indices step 2) if (i == 0) q.moveTo(v[0] * s, v[1] * s) else q.lineTo(v[i] * s, v[i + 1] * s); q.close(); c.drawPath(q, p) }

    private fun shape(c: Canvas, p: Paint, raw: String, col: Int, s: Float) {
        p.color = col; p.style = Paint.Style.FILL
        val line = raw.endsWith("_line"); val n = raw.removeSuffix("_line")
        if (line) { p.style = Paint.Style.STROKE; p.strokeWidth = 2.2f * s; p.strokeJoin = Paint.Join.MITER }
        fun tri(x: Float, y: Float, r: Float) = poly(c, p, s, x, y - r, x + r * .95f, y + r * .75f, x - r * .95f, y + r * .75f)
        fun dia(x: Float, y: Float, r: Float) = poly(c, p, s, x, y - r, x + r * .8f, y, x, y + r, x - r * .8f, y)
        when (n) {
            "dot", "disk" -> c.drawCircle(12 * s, 12 * s, 6 * s, p)
            "circle", "bowl", "wheel" -> { p.style = Paint.Style.STROKE; p.strokeWidth = 2.4f * s; c.drawCircle(12 * s, 12 * s, 6 * s, p) }
            "dot_x2" -> { c.drawCircle(7.5f * s, 12 * s, 3.4f * s, p); c.drawCircle(16.5f * s, 12 * s, 3.4f * s, p) }
            "dot_x3" -> for (x in listOf(5.7f, 12f, 18.3f)) c.drawCircle(x * s, 12 * s, 2.6f * s, p)
            "dots3" -> { c.drawCircle(12 * s, 7.6f * s, 2.9f * s, p); c.drawCircle(7.4f * s, 15.8f * s, 2.9f * s, p); c.drawCircle(16.6f * s, 15.8f * s, 2.9f * s, p) }
            "sq_x2" -> { c.drawRect(4.5f * s, 9 * s, 10.5f * s, 15 * s, p); c.drawRect(13.5f * s, 9 * s, 19.5f * s, 15 * s, p) }
            "bars_h" -> { c.drawRect(5 * s, 7 * s, 19 * s, 10.5f * s, p); c.drawRect(5 * s, 13.5f * s, 19 * s, 17 * s, p) }
            "bars_v" -> { c.drawRect(7 * s, 5 * s, 10.5f * s, 19 * s, p); c.drawRect(13.5f * s, 5 * s, 17 * s, 19 * s, p) }
            "tri_x2", "triangle_x2" -> { tri(7.3f, 12.5f, 4.4f); tri(16.7f, 12.5f, 4.4f) }
            "dia_x2", "diamond_x2" -> { dia(7.3f, 12f, 5f); dia(16.7f, 12f, 5f) }
            "triangle" -> tri(12f, 13f, 7.5f)
            "triangle_turned" -> { c.save(); c.rotate(180f, 12 * s, 12 * s); tri(12f, 13f, 7.5f); c.restore() }
            "diamond" -> dia(12f, 12f, 8f)
            "rectangle" -> c.drawRect(6 * s, 7 * s, 18 * s, 17 * s, p)
            "stripe" -> c.drawRect(8 * s, 0f, 16 * s, 24 * s, p)
            "bar" -> c.drawRect(0f, 8 * s, 24 * s, 16 * s, p)
            "lower" -> c.drawRect(0f, 12 * s, 24 * s, 24 * s, p)
            "upper" -> c.drawRect(0f, 0f, 24 * s, 12 * s, p)
            "left" -> c.drawRect(0f, 0f, 12 * s, 24 * s, p); "right" -> c.drawRect(12 * s, 0f, 24 * s, 24 * s, p)
            "fork" -> { c.drawRect(0f, 9.5f * s, 13 * s, 14.5f * s, p); poly(c, p, s, 11f, 9.5f, 24f, 2f, 24f, 8f, 13f, 14.5f); poly(c, p, s, 11f, 14.5f, 24f, 22f, 24f, 16f, 13f, 9.5f) }
            "cross" -> { c.drawRect(9.8f * s, 4.5f * s, 14.2f * s, 19.5f * s, p); c.drawRect(4.5f * s, 9.8f * s, 19.5f * s, 14.2f * s, p) }
            "x", "hiker_x" -> { c.save(); c.rotate(45f, 12 * s, 12 * s); c.drawRect(9.9f * s, 3.5f * s, 14.1f * s, 20.5f * s, p); c.drawRect(3.5f * s, 9.9f * s, 20.5f * s, 14.1f * s, p); c.restore() }
            "arch" -> { p.style = Paint.Style.STROKE; p.strokeWidth = 3 * s; c.drawArc(6 * s, 6 * s, 18 * s, 20 * s, 180f, 180f, false, p) }
            "corner" -> poly(c, p, s, 0f, 0f, 24f, 24f, 0f, 24f)
            "backslash" -> poly(c, p, s, 0f, 0f, 6f, 0f, 24f, 18f, 24f, 24f, 18f, 24f, 0f, 6f); "slash" -> poly(c, p, s, 24f, 0f, 24f, 6f, 6f, 24f, 0f, 24f, 0f, 18f, 18f, 0f)
            "star" -> { val q = Path(); for (i in 0 until 10) { val a = Math.PI * i / 5 - Math.PI / 2; val r = if (i % 2 == 0) 8f else 3.4f; val x = (12 + r * Math.cos(a)).toFloat() * s; val y = (12 + r * Math.sin(a)).toFloat() * s; if (i == 0) q.moveTo(x, y) else q.lineTo(x, y) }; q.close(); c.drawPath(q, p) }
            "shell", "shell_modern" -> { p.color = COL["yellow"]!!; p.style = Paint.Style.STROKE; p.strokeWidth = 1.8f * s; for (y in listOf(4f, 7f, 10f, 12f, 14f, 17f, 20f)) c.drawLine(5 * s, 12 * s, 19 * s, y * s, p) }
            else -> c.drawCircle(12 * s, 12 * s, 4 * s, p)
        }
        p.style = Paint.Style.FILL
    }

    @Synchronized fun poi(kind: String, n: Int): Bitmap = cache.getOrPut("poi:$kind@$n") {
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); val c = Canvas(b); val s = n / 24f; val p = Paint(Paint.ANTI_ALIAS_FLAG)
        if (kind == "peak") { p.color = 0xFF6B4A2B.toInt(); poly(c, p, s, 12f, 5f, 20f, 19f, 4f, 19f); return@getOrPut b }
        if (kind == "saddle") { p.color = 0xFF6B4A2B.toInt(); p.style = Paint.Style.STROKE; p.strokeWidth = 2.6f * s; c.drawArc(5 * s, -1 * s, 19 * s, 15 * s, 20f, 140f, false, p); return@getOrPut b }
        val bg = when (kind) { "water" -> 0xFF1565A8.toInt(); "water_unknown" -> Color.WHITE; "hut", "bivouac" -> 0xFF8E3B20.toInt(); else -> 0xFF0F6466.toInt() }
        p.color = Color.WHITE; c.drawCircle(12 * s, 12 * s, 11.5f * s, p); p.color = bg; c.drawCircle(12 * s, 12 * s, 10 * s, p)
        val fg = if (kind == "water_unknown") 0xFF1565A8.toInt() else Color.WHITE; p.color = fg
        when (kind) {
            "water", "water_unknown" -> {
                if (kind == "water_unknown") { p.style = Paint.Style.STROKE; p.strokeWidth = 1.8f * s; c.drawCircle(12 * s, 12 * s, 9.6f * s, p) }
                val q = Path().apply { moveTo(12 * s, 5 * s); cubicTo(9.5f * s, 9 * s, 7.6f * s, 11 * s, 7.6f * s, 13.8f * s); cubicTo(7.6f * s, 16.5f * s, 9.5f * s, 18.2f * s, 12 * s, 18.2f * s); cubicTo(14.5f * s, 18.2f * s, 16.4f * s, 16.5f * s, 16.4f * s, 13.8f * s); cubicTo(16.4f * s, 11 * s, 14.5f * s, 9 * s, 12 * s, 5 * s); close() }
                c.drawPath(q, p)
            }
            "hut" -> { poly(c, p, s, 12f, 5.5f, 19f, 12f, 17f, 12f, 17f, 17.5f, 7f, 17.5f, 7f, 12f, 5f, 12f); p.color = bg; c.drawRect(10.6f * s, 13 * s, 13.4f * s, 17.5f * s, p) }
            "bivouac" -> { poly(c, p, s, 12f, 6f, 19f, 17.5f, 5f, 17.5f); p.color = bg; poly(c, p, s, 12f, 11f, 14.5f, 17.5f, 9.5f, 17.5f) }
            else -> { p.style = Paint.Style.STROKE; p.strokeWidth = 2 * s; c.drawArc(5 * s, 8 * s, 19 * s, 18 * s, 200f, 140f, false, p); c.drawArc(5 * s, 5 * s, 19 * s, 15 * s, 20f, 140f, false, p); p.style = Paint.Style.FILL; c.drawCircle(12 * s, 11.8f * s, 2.4f * s, p) }
        }
        b
    }

    fun image(id: String, n: Int): Bitmap? = when { id.startsWith("poi|") -> poi(id.substring(4), n); id.startsWith("osmc|") -> waymark(id.substring(5), n) ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888); else -> null }
}
