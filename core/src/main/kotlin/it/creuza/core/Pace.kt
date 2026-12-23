package it.creuza.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/** Funzione di Tobler, m/s, con pendenza in dz/dx. */
fun tobler(slope: Double) = 6.0 / 3.6 * exp(-3.5 * abs(slope + 0.05))

@Serializable
class PaceBin(var weight: Double = 0.0, var mean: Double = 0.0)

/**
 * Velocità personale: per ogni fascia di pendenza il logaritmo del rapporto con Tobler.
 * Le fasce con pochi dati tendono alla media personale, che a sua volta tende al profilo di partenza.
 */
@Serializable
class PaceModel(
    val base: Double = 0.85,
    val bins: List<PaceBin> = List(EDGES.size + 1) { PaceBin() },
    var walkSec: Double = 0.0,
    var pauseSec: Double = 0.0,
    val priorPause: Double = 0.12,
) {
    private fun globalMean(): Double {
        val w = bins.sumOf { it.weight }
        return bins.sumOf { it.weight * it.mean } / (w + PRIOR_GLOBAL)
    }

    private fun binMean(i: Int, g: Double) = (bins[i].weight * bins[i].mean + PRIOR_BIN * g) / (bins[i].weight + PRIOR_BIN)

    fun speed(slope: Double, g: Double = globalMean()): Double {
        // interpolazione fra i centri delle fasce, per evitare gradini
        val i = CENTERS.indexOfFirst { slope < it }
        val m = when (i) {
            0 -> binMean(0, g)
            -1 -> binMean(bins.size - 1, g)
            else -> lerp(binMean(i - 1, g), binMean(i, g), (slope - CENTERS[i - 1]) / (CENTERS[i] - CENTERS[i - 1]))
        }
        return (tobler(slope.coerceIn(-0.7, 0.7)) * base * exp(m)).coerceAtLeast(0.08)
    }

    fun mean() = globalMean()

    /** Aggiorna con un tratto camminato: [parts] = (pendenza, metri). Tempi al netto delle pause. */
    fun learn(parts: List<Pair<Double, Double>>, seconds: Double) {
        val exp = parts.sumOf { it.second / (tobler(it.first.coerceIn(-0.7, 0.7)) * base) }
        if (seconds < 15 || exp <= 0 || parts.sumOf { it.second } < 15) return
        val obs = ln(exp / seconds)
        if (abs(obs) > 1.4) return // velocità inverosimile: pausa non riconosciuta o errore GPS
        val g = globalMean()
        for ((sl, d) in parts) {
            val b = bins[binOf(sl)]
            val w = seconds * (d / (tobler(sl.coerceIn(-0.7, 0.7)) * base)) / exp
            val c = if (b.weight > 300) b.mean else g
            val x = c + (obs - c).coerceIn(-CLIP, CLIP)
            b.mean = (b.mean * b.weight + x * w) / (b.weight + w)
            b.weight = minOf(b.weight + w, MAX_WEIGHT)
        }
        walkSec += seconds
    }

    fun learnPause(seconds: Double) { pauseSec += seconds }

    val pauseFactor get() = 1 + (pauseSec + priorPause * PRIOR_PAUSE) / (walkSec + PRIOR_PAUSE)

    fun copy(base: Double = this.base) = PaceModel(base, bins.map { PaceBin(it.weight, it.mean) }, walkSec, pauseSec, priorPause)

    companion object {
        val EDGES = doubleArrayOf(-0.30, -0.20, -0.12, -0.05, 0.05, 0.12, 0.20, 0.30)
        val CENTERS = doubleArrayOf(-0.37, -0.25, -0.16, -0.085, 0.0, 0.085, 0.16, 0.25, 0.37)
        const val PRIOR_GLOBAL = 900.0; const val PRIOR_BIN = 1200.0; const val PRIOR_PAUSE = 4 * 3600.0
        const val CLIP = 0.45; const val MAX_WEIGHT = 60 * 3600.0
        fun binOf(s: Double): Int { val i = EDGES.indexOfFirst { s < it }; return if (i < 0) EDGES.size else i }
        fun rangeLabel(i: Int): String {
            fun p(v: Double) = "${Math.round(abs(v) * 100)}"
            return when { i == 0 -> "oltre ${p(EDGES[0])}%"; i == EDGES.size -> "oltre ${p(EDGES.last())}%"
                i == 4 -> "piano"; i < 4 -> "${p(EDGES[i])}–${p(EDGES[i - 1])}%"; else -> "${p(EDGES[i - 1])}–${p(EDGES[i])}%" }
        }
    }
}

/** Tempo di cammino cumulato lungo il percorso, nei due sensi, senza pause. */
class TimeProfile(val route: Route, pace: PaceModel) {
    private val fwd = DoubleArray(route.size); private val rev = DoubleArray(route.size)

    init {
        val g = pace.mean()
        for (i in 1 until route.size) {
            val d = route.dist[i] - route.dist[i - 1]
            val sl = route.slope(i - 1)
            fwd[i] = fwd[i - 1] + d / pace.speed(sl, g)
            rev[i] = rev[i - 1] + d / pace.speed(-sl, g)
        }
    }

    private fun interp(a: DoubleArray, s: Double): Double {
        val x = s.coerceIn(0.0, route.length); val i = route.indexAt(x)
        val d = route.dist[i + 1] - route.dist[i]
        return lerp(a[i], a[i + 1], if (d == 0.0) 0.0 else (x - route.dist[i]) / d)
    }

    val total get() = fwd.last()
    fun tau(s: Double) = interp(fwd, s)
    fun tauRev(s: Double) = interp(rev, s)
    fun remaining(s: Double) = total - tau(s)

    private fun invert(a: DoubleArray, t: Double): Double {
        if (t <= 0) return 0.0
        if (t >= a.last()) return route.length
        var lo = 0; var hi = a.size - 1
        while (hi - lo > 1) { val m = (lo + hi) / 2; if (a[m] <= t) lo = m else hi = m }
        return lerp(route.dist[lo], route.dist[hi], (t - a[lo]) / (a[hi] - a[lo]).coerceAtLeast(1e-9))
    }

    /** Progressiva raggiunta camminando [sec] secondi da [s]. */
    fun advance(s: Double, sec: Double, forward: Boolean = true) = if (forward) invert(fwd, tau(s) + sec) else invert(rev, tauRev(s) - sec)
}

@Serializable
class Profile(val id: String, val name: String, val pace: PaceModel) {
    companion object {
        fun defaults() = listOf(Profile("normale", "Normale", PaceModel(0.85)), Profile("tranquilla", "Tranquilla", PaceModel(0.70, priorPause = 0.18)),
            Profile("zaino", "Zaino pesante", PaceModel(0.68, priorPause = 0.15)))
    }
}
