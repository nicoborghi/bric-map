package it.bric.core

import kotlin.math.abs

/** Tratto del percorso con lo stesso colore; [k] è la classe. */
data class Band(val from: Double, val to: Double, val k: Int)

/** Con cosa colorare il percorso. */
enum class Metric { NONE, SLOPE, ELEVATION, PACE, LIGHT }

object Metrics {
    /** Limiti delle classi di pendenza, in percento: salita e discesa contano uguale. */
    val SLOPES = doubleArrayOf(5.0, 12.0, 20.0, 30.0)

    /** Classi lungo il percorso, unendo i tratti troppo corti per vedersi. */
    fun bands(length: Double, shortest: Double = 60.0, step: Double = 20.0, k: (Double) -> Int): List<Band> {
        val n = (length / step).toInt().coerceAtLeast(1); val out = ArrayList<Band>()
        for (i in 0 until n) { val a = length * i / n; val b = length * (i + 1) / n; val c = k((a + b) / 2); val l = out.lastOrNull(); if (l != null && l.k == c) out[out.size - 1] = l.copy(to = b) else out += Band(a, b, c) }
        while (out.size > 1) {
            val i = out.indices.minBy { out[it].to - out[it].from }; val x = out[i]
            if (x.to - x.from >= shortest) break
            // passa al vicino di classe più simile, a parità al più lungo
            val j = listOf(i - 1, i + 1).filter { it in out.indices }.minWith(compareBy({ abs(out[it].k - x.k) }, { out[it].from - out[it].to }))
            out[j] = out[j].copy(from = minOf(out[j].from, x.from), to = maxOf(out[j].to, x.to)); out.removeAt(i)
            var q = 1; while (q < out.size) if (out[q].k == out[q - 1].k) { out[q - 1] = out[q - 1].copy(to = out[q].to); out.removeAt(q) } else q++
        }
        return out
    }

    fun classOf(v: Double, limits: DoubleArray) = limits.count { v >= it }

    /** Pendenza in percento su 80 m attorno al punto: più corta segue gli errori delle quote. */
    fun slope(r: Route, s: Double): Double { val a = (s - 40).coerceAtLeast(0.0); val b = (s + 40).coerceAtMost(r.length); return if (b - a < 1) 0.0 else (r.at(b).ele - r.at(a).ele) / (b - a) * 100 }

    /** Quattro limiti tondi che dividono i valori in cinque parti. */
    fun limits(min: Double, max: Double, round: Double) = DoubleArray(4) { Math.round((min + (max - min) * (it + 1) / 5) / round) * round }

    fun slopes(r: Route) = bands(r.length) { classOf(abs(slope(r, it)), SLOPES) }
    fun heights(r: Route): Pair<List<Band>, DoubleArray> { val l = limits(r.ele.min(), r.ele.max(), if (r.ele.max() - r.ele.min() > 250) 50.0 else 10.0); return bands(r.length) { classOf(r.at(it).ele, l) } to l }
    /** Velocità prevista in km/h, dalla più rapida alla più lenta. */
    fun paces(r: Route, t: TimeProfile, forward: Boolean = true): Pair<List<Band>, DoubleArray> {
        fun v(s: Double): Double { val a = (s - 40).coerceAtLeast(0.0); val b = (s + 40).coerceAtMost(r.length); val dt = if (forward) t.tau(b) - t.tau(a) else t.tauRev(b) - t.tauRev(a); return (b - a) / dt.coerceAtLeast(0.1) * 3.6 }
        val l = doubleArrayOf(4.0, 3.2, 2.4, 1.6)
        return bands(r.length) { s -> val x = v(s); l.count { x < it } } to l
    }
    /** [at] dà l'ora di passaggio prevista in un punto. */
    fun light(r: Route, l: Light, at: (Double) -> Long) = bands(r.length, 80.0, 80.0) { l.at(it, at(it)).ordinal }
}
