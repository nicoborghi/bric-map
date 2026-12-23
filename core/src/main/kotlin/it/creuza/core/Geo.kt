package it.creuza.core

import kotlin.math.*

const val M_PER_DEG = 111_195.0

data class Pt(val lat: Double, val lon: Double, val ele: Double = Double.NaN, val t: Long = 0L)

/** Distanza in metri: approssimazione locale, errore trascurabile sotto qualche decina di km. */
fun distM(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
    val y = (bLat - aLat) * M_PER_DEG
    val x = (bLon - aLon) * M_PER_DEG * cos(Math.toRadians((aLat + bLat) / 2))
    return hypot(x, y)
}

fun Pt.distTo(o: Pt) = distM(lat, lon, o.lat, o.lon)

fun bearing(a: Pt, b: Pt): Double {
    val y = b.lat - a.lat
    val x = (b.lon - a.lon) * cos(Math.toRadians(a.lat))
    return (Math.toDegrees(atan2(x, y)) + 360) % 360
}

fun angleDiff(a: Double, b: Double): Double {
    val d = abs(a - b) % 360
    return if (d > 180) 360 - d else d
}

/** Proiezione di p sul segmento ab: (frazione 0..1, distanza in metri). */
inline fun projectOnSegment(
    pLat: Double, pLon: Double, aLat: Double, aLon: Double, bLat: Double, bLon: Double,
    out: (f: Double, d: Double) -> Unit,
) {
    val k = cos(Math.toRadians(pLat))
    val bx = (bLon - aLon) * k; val by = bLat - aLat
    val px = (pLon - aLon) * k; val py = pLat - aLat
    val l2 = bx * bx + by * by
    val f = if (l2 == 0.0) 0.0 else ((px * bx + py * by) / l2).coerceIn(0.0, 1.0)
    out(f, hypot(px - f * bx, py - f * by) * M_PER_DEG)
}

fun lerp(a: Double, b: Double, f: Double) = a + (b - a) * f
fun lerp(a: Pt, b: Pt, f: Double) = Pt(lerp(a.lat, b.lat, f), lerp(a.lon, b.lon, f), lerp(a.ele, b.ele, f))

fun polylineLength(p: List<Pt>): Double {
    var s = 0.0
    for (i in 1 until p.size) s += p[i - 1].distTo(p[i])
    return s
}

/** Punti equispaziati lungo la spezzata, estremi compresi. */
fun resample(p: List<Pt>, step: Double): List<Pt> {
    if (p.size < 2) return p
    val out = ArrayList<Pt>()
    out += p[0]
    var carry = 0.0
    for (i in 1 until p.size) {
        val d = p[i - 1].distTo(p[i])
        var at = step - carry
        while (at < d) {
            out += lerp(p[i - 1], p[i], at / d)
            at += step
        }
        carry = d - (at - step)
    }
    if (out.last().distTo(p.last()) > 0.5) out += p.last()
    return out
}

/** Dislivello con isteresi: conta solo variazioni che superano [threshold] metri. */
fun climb(ele: DoubleArray, from: Int = 0, to: Int = ele.size - 1, threshold: Double = 5.0): Pair<Double, Double> {
    var up = 0.0; var down = 0.0
    if (to <= from) return 0.0 to 0.0
    var ref = ele[from]
    var ext = ref
    var dir = 0
    for (i in from..to) {
        val e = ele[i]
        if (e.isNaN()) continue
        if (ref.isNaN()) { ref = e; ext = e; continue }
        when (dir) {
            0 -> if (abs(e - ref) >= threshold) { dir = if (e > ref) 1 else -1; ext = e }
            1 -> if (e > ext) ext = e else if (ext - e >= threshold) { up += ext - ref; ref = ext; ext = e; dir = -1 }
            else -> if (e < ext) ext = e else if (e - ext >= threshold) { down += ref - ext; ref = ext; ext = e; dir = 1 }
        }
    }
    if (dir == 1) up += ext - ref
    if (dir == -1) down += ref - ext
    return up to down
}
