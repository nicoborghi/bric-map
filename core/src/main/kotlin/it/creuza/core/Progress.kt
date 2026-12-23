package it.creuza.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

data class Estimate(val s: Double, val forward: Boolean, val confidence: Double, val alternatives: List<Double>)

/**
 * Filtro bayesiano sulla distanza progressiva: ogni cella del percorso, nei due versi, porta una probabilità.
 * Incroci, andata e ritorno e giri ripetuti sono ipotesi distinte che il tempo e la velocità personale separano.
 */
class ProgressFilter(val route: Route, private var time: TimeProfile) {
    private val n = max(20, min(6000, (route.length / 10).toInt() + 1))
    private val ds = route.length / (n - 1)
    private val pos = Array(n) { route.at(it * ds) }
    private var tf = DoubleArray(n) { time.tau(it * ds) }
    private var tr = DoubleArray(n) { time.tauRev(it * ds) }
    private var pf = DoubleArray(n); private var pr = DoubleArray(n)
    private var held = false
    private var lostFixes = 0
    var estimate = Estimate(0.0, true, 1.0, emptyList()); private set

    init { reset(0.0) }

    /** Partenza probabile all'inizio, ma un punto intermedio o il verso opposto restano possibili. */
    private fun reset(s: Double) {
        val u = 0.25 / n
        for (i in 0 until n) { val d = abs(i * ds - s); pf[i] = u * 0.8 + 0.75 * exp(-0.5 * (d / 40).pow(2)); pr[i] = u * 0.2 }
        // arrivo al contrario: si parte dalla fine del tracciato
        if (!route.closed) for (i in 0 until n) pr[i] += 0.10 * exp(-0.5 * ((n - 1 - i) * ds / 40).pow(2)) else for (i in 0 until n) pr[i] += 0.03 * exp(-0.5 * ((n - 1 - i) * ds / 40).pow(2))
        // partenza e arrivo coincidono: nessuno comincia un giro già finito
        if (route.closed) for (i in 0 until n) if (i * ds > route.length - 200) pf[i] = 0.0
        normalize()
    }

    fun updateTimes(t: TimeProfile) { time = t; tf = DoubleArray(n) { t.tau(it * ds) }; tr = DoubleArray(n) { t.tauRev(it * ds) } }

    /** "Sono qui": azzera tutte le altre ipotesi. */
    fun correct(s: Double, forward: Boolean = true) {
        for (i in 0 until n) { val g = exp(-0.5 * ((i * ds - s) / 25).pow(2)); pf[i] = if (forward) g else 0.02 * g; pr[i] = if (forward) 0.02 * g else g }
        normalize(); held = true; lostFixes = 0
        estimate = Estimate(s, forward, 1.0, emptyList())
    }

    private fun normalize(): Double {
        var t = 0.0
        for (i in 0 until n) t += pf[i] + pr[i]
        if (t > 0) for (i in 0 until n) { pf[i] /= t; pr[i] /= t }
        return t
    }

    /** Avanza di [dt] secondi di cammino. Il passo reale varia attorno a quello previsto. */
    fun predict(dt: Double) {
        if (dt < 0.5) return
        val spread = if (dt > 600) 0.27 else 0.38
        val turn = 1 - exp(-dt / 3600 * 0.25)
        val a = DoubleArray(n); val b = DoubleArray(n)
        fun move(src: DoubleArray, dst: DoubleArray, tau: DoubleArray, dir: Int) {
            for (i in 0 until n) {
                val p = src[i]
                if (p < 1e-10) continue
                var j = i; var left = 0.0
                while (true) {
                    val k = j + dir
                    if (k !in 0 until n) { dst[j] += p * (1 - left); break }
                    val mid = abs((tau[j] + tau[k]) / 2 - tau[i]) / dt
                    val c = cdf(mid, spread)
                    dst[j] += p * (c - left); left = c
                    if (mid > 2.6) { dst[k] += p * (1 - left); break }
                    j = k
                }
            }
        }
        move(pf, a, tf, 1); move(pr, b, tr, -1)
        for (i in 0 until n) { pf[i] = a[i] * (1 - turn) + b[i] * turn; pr[i] = b[i] * (1 - turn) + a[i] * turn }
    }

    /** 85% attorno al passo previsto, 15% più lento per pause non riconosciute. */
    private fun cdf(k: Double, sd: Double) = 0.85 * phi((k - 0.97) / sd) / phi((3.0 - 0.97) / sd) + 0.15 * k.coerceIn(0.0, 1.0)

    private fun phi(x: Double): Double { // approssimazione logistica della normale
        return 1 / (1 + exp(-0.07056 * x * x * x - 1.5976 * x))
    }

    /** Incorpora una posizione misurata. [weight] < 1 per rilevamenti ravvicinati, i cui errori sono correlati. */
    fun update(lat: Double, lon: Double, acc: Double, weight: Double = 1.0) {
        val sg = sqrt(max(acc, 5.0).pow(2) + 14.0 * 14.0)
        var before = 0.0; var hit = 0.0
        val lk = DoubleArray(n)
        for (i in 0 until n) {
            val d = distM(lat, lon, pos[i].lat, pos[i].lon)
            lk[i] = exp(-0.5 * (d / sg).pow(2))
            before += pf[i] + pr[i]; hit += (pf[i] + pr[i]) * lk[i]
        }
        if (hit < 1e-5) {
            lostFixes++
            // Dopo più posizioni incompatibili si riaprono tutte le ipotesi, privilegiando quelle vicine nel tempo
            if (lostFixes >= 4) {
                val t0 = tf[(estimate.s / ds).toInt().coerceIn(0, n - 1)]
                for (i in 0 until n) { val w = exp(-abs(tf[i] - t0) / (if (held) 900.0 else 2400.0)); pf[i] = pf[i] * 0.2 + w / n * (if (estimate.forward) 1.0 else 0.3); pr[i] = pr[i] * 0.2 + w / n * (if (estimate.forward) 0.15 else 1.0) }
                normalize()
                if ((0 until n).any { lk[it] > 0.05 }) { for (i in 0 until n) { pf[i] *= lk[i] + 1e-4; pr[i] *= lk[i] + 1e-4 }; normalize(); summarize(); lostFixes = 0 }
            }
            return
        }
        lostFixes = 0
        for (i in 0 until n) { val l = (lk[i] + 1e-4).pow(weight); pf[i] *= l; pr[i] *= l }
        normalize(); summarize()
    }

    private fun summarize() {
        val w = max(2, (70 / ds).toInt())
        val cum = DoubleArray(n + 1)
        for (i in 0 until n) cum[i + 1] = cum[i] + pf[i] + pr[i]
        fun mass(i: Int) = cum[min(n, i + w + 1)] - cum[max(0, i - w)]
        fun peak(skip: List<Int>): Int { var b = -1; var m = 0.0; for (i in 0 until n) if (skip.none { abs(it - i) < 3 * w }) { val x = mass(i); if (x > m) { m = x; b = i } }; return b }
        val best = peak(emptyList())
        val alts = ArrayList<Int>()
        while (alts.size < 6) { val k = peak(alts + best); if (k < 0 || mass(k) < 0.12) break; alts += k }
        var s = 0.0; var f = 0.0; var m = 0.0
        for (i in max(0, best - w)..min(n - 1, best + w)) { val p = pf[i] + pr[i]; s += p * i * ds; f += pf[i]; m += p }
        estimate = Estimate(s / m, f >= m / 2, m, alts.map { it * ds })
    }
}
