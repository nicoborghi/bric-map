package it.bric.core

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import javax.xml.parsers.SAXParserFactory

/** File che non si può usare; il testo per chi legge lo sceglie l'app, nella lingua del telefono. */
class GpxException(val kind: Kind) : Exception(kind.name) { enum class Kind { EMPTY, NOT_GPX, BROKEN, NO_ROUTE, TOO_SHORT, TOO_BIG } }

/** Contenuto utile di un GPX. [segments] contiene tracce, oppure route se le tracce mancano. */
class GpxData(
    val name: String,
    val segments: List<List<Pt>>,
    val waypoints: List<Pair<Pt, String>>,
    val isRoute: Boolean,
    /** JSON di Bric nelle estensioni, se il file viene dall'app. */
    val bricJson: String?,
    val dedication: Dedication?,
) {
    val hasElevation get() = segments.flatten().let { p -> p.isNotEmpty() && p.count { !it.ele.isNaN() } > p.size * 0.8 }
}

data class Dedication(val title: String, val text: String, val signature: String)

object Gpx {
    const val NS = "https://nicoborghi.github.io/bric-map/gpx/1"

    fun looksLikeGpx(head: ByteArray): Boolean = decode(head).contains("<gpx", ignoreCase = true) ||
        Regex("<\\w+:gpx").containsMatchIn(decode(head))

    private fun decode(b: ByteArray): String = when {
        b.size > 1 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> String(b, Charsets.UTF_16LE)
        b.size > 1 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> String(b, Charsets.UTF_16BE)
        else -> String(b, Charsets.UTF_8)
    }

    fun parse(bytes: ByteArray): GpxData {
        if (bytes.isEmpty()) throw GpxException(GpxException.Kind.EMPTY)
        if (!looksLikeGpx(bytes.copyOf(minOf(bytes.size, 8192)))) throw GpxException(GpxException.Kind.NOT_GPX)
        val h = Handler()
        val f = SAXParserFactory.newInstance().apply { isNamespaceAware = false }
        try {
            f.newSAXParser().parse(InputSource(ByteArrayInputStream(bytes)), h)
        } catch (e: Exception) {
            // Alcuni siti hanno codifiche dichiarate male: secondo tentativo in latin1, senza prologo
            try {
                h.reset()
                val s = String(bytes, Charsets.ISO_8859_1).replace(Regex("^[^<]*<\\?xml.*?\\?>", RegexOption.DOT_MATCHES_ALL), "")
                f.newSAXParser().parse(InputSource(StringReader(s.trim())), h)
            } catch (e2: Exception) {
                if (h.tracks.sumOf { it.size } < 2 && h.routes.sumOf { it.size } < 2) throw GpxException(GpxException.Kind.BROKEN)
            }
        }
        h.flush()
        val tr = h.tracks.filter { it.size >= 2 }
        val rt = h.routes.filter { it.size >= 2 }
        if (tr.isEmpty() && rt.isEmpty() && h.dedText == null) throw GpxException(GpxException.Kind.NO_ROUTE)
        return GpxData(
            name = (h.trkName ?: h.metaName ?: "").trim(),
            segments = tr.ifEmpty { rt },
            waypoints = h.wpts,
            isRoute = tr.isEmpty() && rt.isNotEmpty(),
            bricJson = h.json,
            dedication = h.dedText?.let { Dedication(h.dedTitle.orEmpty(), it, h.dedSign.orEmpty()) },
        )
    }

    private class Handler : DefaultHandler() {
        val tracks = ArrayList<MutableList<Pt>>(); val routes = ArrayList<MutableList<Pt>>(); val wpts = ArrayList<Pair<Pt, String>>()
        var metaName: String? = null; var trkName: String? = null
        var json: String? = null; var dedTitle: String? = null; var dedText: String? = null; var dedSign: String? = null
        private val path = ArrayList<String>(); private val text = StringBuilder()
        private var lat = Double.NaN; private var lon = Double.NaN; private var ele = Double.NaN; private var t = 0L; private var wname = ""

        fun reset() { tracks.clear(); routes.clear(); wpts.clear(); path.clear(); text.setLength(0); metaName = null; trkName = null }
        fun flush() {}

        // Niente entità esterne
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))

        override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
            // il parser di Android può lasciare vuoto uno dei due nomi
            val n = qName.orEmpty().ifEmpty { localName.orEmpty() }.substringAfter(':').lowercase()
            path += n; text.setLength(0)
            when (n) {
                "trkseg" -> tracks += ArrayList<Pt>()
                "rte" -> routes += ArrayList<Pt>()
                "trkpt", "rtept", "wpt" -> {
                    lat = a.getValue("lat")?.trim()?.replace(',', '.')?.toDoubleOrNull() ?: Double.NaN
                    lon = a.getValue("lon")?.trim()?.replace(',', '.')?.toDoubleOrNull() ?: Double.NaN
                    ele = Double.NaN; t = 0; wname = ""
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) { text.append(ch, start, length) }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val n = qName.orEmpty().ifEmpty { localName.orEmpty() }.substringAfter(':').lowercase()
            val parent = path.getOrNull(path.size - 2)
            val v = text.toString().trim()
            when (n) {
                "ele" -> if (parent in PTS) ele = v.replace(',', '.').toDoubleOrNull() ?: Double.NaN
                "time" -> if (parent in PTS) t = parseTime(v)
                "name" -> when (parent) {
                    "metadata", "gpx" -> metaName = v.ifEmpty { null }
                    "trk", "rte" -> if (trkName == null) trkName = v.ifEmpty { null }
                    in PTS -> wname = v
                }
                "trkpt", "rtept", "wpt" -> if (lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)) {
                    val p = Pt(lat, lon, ele, t)
                    when (n) {
                        "trkpt" -> { if (tracks.isEmpty()) tracks += ArrayList<Pt>(); tracks.last() += p }
                        "rtept" -> { if (routes.isEmpty()) routes += ArrayList<Pt>(); routes.last() += p }
                        else -> wpts += p to wname
                    }
                }
                "dati" -> json = v
                "titolo" -> if (parent == "dedica") dedTitle = v
                "testo" -> if (parent == "dedica") dedText = v
                "firma" -> if (parent == "dedica") dedSign = v
            }
            path.removeAt(path.size - 1); text.setLength(0)
        }

        private fun parseTime(s: String): Long = try { Instant.parse(s).toEpochMilli() } catch (_: Exception) {
            try { OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (_: Exception) { 0L }
        }

        companion object { val PTS = setOf("trkpt", "rtept", "wpt") }
    }

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun write(name: String, segments: List<List<Pt>>, waypoints: List<Pair<Pt, String>> = emptyList(), description: String = "", bricJson: String? = null): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Bric\" xmlns=\"http://www.topografix.com/GPX/1/1\" xmlns:bric=\"$NS\">\n")
        sb.append("<metadata><name>${esc(name)}</name>")
        if (description.isNotEmpty()) sb.append("<desc>${esc(description)}</desc>")
        if (bricJson != null) sb.append("<extensions><bric:dati>${esc(bricJson)}</bric:dati></extensions>")
        sb.append("</metadata>\n")
        for ((p, n) in waypoints) { pt(sb, "wpt", p, n); sb.append('\n') }
        sb.append("<trk><name>${esc(name)}</name>\n")
        for (s in segments) {
            sb.append("<trkseg>\n")
            for (p in s) { pt(sb, "trkpt", p, null); sb.append('\n') }
            sb.append("</trkseg>\n")
        }
        return sb.append("</trk>\n</gpx>\n").toString()
    }

    private fun pt(sb: StringBuilder, tag: String, p: Pt, name: String?) {
        sb.append(String.format(Locale.ROOT, "<%s lat=\"%.6f\" lon=\"%.6f\">", tag, p.lat, p.lon))
        if (!p.ele.isNaN()) sb.append(String.format(Locale.ROOT, "<ele>%.1f</ele>", p.ele))
        if (p.t > 0) sb.append("<time>${Instant.ofEpochMilli(p.t / 1000 * 1000)}</time>")
        if (!name.isNullOrEmpty()) sb.append("<name>${esc(name)}</name>")
        sb.append("</$tag>")
    }
}
