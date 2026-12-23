package it.creuza.core

/** Segnavia da `osmc:symbol`: waycolor:background:foreground[:foreground2][:text:textcolor]. */
data class Waymark(val background: String, val backShape: String, val fore: List<Pair<String, String>>, val text: String, val textColor: String)

object Osmc {
    val COLORS = setOf("black", "blue", "brown", "gray", "green", "orange", "purple", "red", "white", "yellow")

    private fun split(s: String): Pair<String, String> {
        if (s in COLORS) return s to ""
        val c = s.substringBefore('_')
        return if (c in COLORS) c to s.substringAfter('_', "") else "black" to s
    }

    fun parse(v: String): Waymark? {
        val p = v.trim().split(':').map { it.trim() }
        if (p.size < 2 || p[1].isEmpty() && p.size < 3) return null
        val (bg, shape) = if (p[1].isEmpty()) "white" to "" else split(p[1])
        var text = ""; var tc = "black"
        val fore = ArrayList<Pair<String, String>>()
        val rest = p.drop(2)
        val hasText = rest.size >= 2 && rest.last() in COLORS && rest[rest.size - 2].let { it !in COLORS && !(it.substringBefore('_') in COLORS && it.contains('_')) }
        val f = if (hasText) { text = rest[rest.size - 2]; tc = rest.last(); rest.dropLast(2) } else rest
        for (x in f) if (x.isNotEmpty()) split(x).let { if (it.second.isNotEmpty()) fore += it }
        return Waymark(bg, shape, fore, text, tc)
    }

    private val COL = mapOf("ross" to "red", "giall" to "yellow", "blu" to "blue", "azzurr" to "blue", "verd" to "green", "bianc" to "white", "ner" to "black", "arancio" to "orange")
    private val SHAPE = listOf("triangolo" to "triangle", "rombo" to "diamond", "losanga" to "diamond", "cerchi" to "circle", "croc" to "cross", "quadrat" to "rectangle", "rettangol" to "rectangle",
        "pallin" to "dot", "punt" to "dot", "linee" to "bar", "linea" to "bar", "stella" to "star")

    /** Ripiego sul tag `symbol` descrittivo italiano ("due pallini rossi", "triangolo rosso vuoto"). */
    fun fromText(s: String): String? {
        val t = s.lowercase()
        val color = COL.entries.filter { t.contains(it.key) }.minByOrNull { t.indexOf(it.key) }?.value ?: return null
        var shape = SHAPE.firstOrNull { t.contains(it.first) }?.second ?: return null
        val n = when { Regex("\\b(due|2|doppi\\w*)\\b").containsMatchIn(t) -> 2; Regex("\\b(tre|3)\\b").containsMatchIn(t) -> 3; else -> 1 }
        if (t.contains("vuot") && shape in setOf("triangle", "diamond", "circle", "rectangle")) shape += "_line"
        if (shape == "circle" && t.contains("pien")) shape = "dot"
        if (n > 1) shape += "_x$n"
        val bg = if (color == "white") "black" else "white"
        return "$color:$bg:${color}_$shape"
    }
}
