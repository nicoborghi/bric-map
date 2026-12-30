package it.bric.core

import kotlin.math.*

enum class Sky { SUN, SHADE, DUSK, NIGHT }

/**
 * Luce lungo il percorso con le montagne vere: da ogni punto si guarda verso il sole e si cerca il rilievo più alto,
 * fino a 40 km. Vicino si usano le quote piene, lontano una griglia più larga. L'orizzonte si calcola solo nelle
 * direzioni richieste e poi resta. Il bosco non è considerato. Da non usare sul thread dell'interfaccia.
 */
class Light(val route: Route, private val dem: Elevation) {
    private val n = (route.length / 80).toInt().coerceIn(2, 140)
    private val pts = Array(n + 1) { route.at(route.length * it / n) }
    private val eye = DoubleArray(n + 1) { i -> (dem.at(pts[i].lat, pts[i].lon).takeIf { !it.isNaN() } ?: pts[i].ele) + 1.7 }
    private val rays = HashMap<Int, Float>()
    private var seen = 0; private var asked = 0

    // ── Griglia larga per i monti lontani ─────────────────────
    private val la0 = pts.minOf { it.lat } - FAR / M_PER_DEG; private val la1 = pts.maxOf { it.lat } + FAR / M_PER_DEG
    private val kx = M_PER_DEG * cos(Math.toRadians((la0 + la1) / 2)); private val lo0 = pts.minOf { it.lon } - FAR / kx; private val lo1 = pts.maxOf { it.lon } + FAR / kx
    private val cell = max(110.0, max((la1 - la0) * M_PER_DEG, (lo1 - lo0) * kx) / 900)
    private val w = ((lo1 - lo0) * kx / cell).toInt() + 2; private val h = ((la1 - la0) * M_PER_DEG / cell).toInt() + 2
    private val grid by lazy { FloatArray(w * h).also { g -> for (y in 0 until h) for (x in 0 until w) g[y * w + x] = dem.at(la0 + y * cell / M_PER_DEG, lo0 + x * cell / kx).toFloat() } }
    private fun far(lat: Double, lon: Double): Double {
        val fx = (lon - lo0) * kx / cell; val fy = (lat - la0) * M_PER_DEG / cell; val x = fx.toInt(); val y = fy.toInt()
        if (x < 0 || y < 0 || x >= w - 1 || y >= h - 1) return Double.NaN
        val u = fx - x; val v = fy - y; val g = grid; val i = y * w + x
        return (g[i] * (1 - u) + g[i + 1] * u) * (1 - v) + (g[i + w] * (1 - u) + g[i + w + 1] * u) * v
    }

    /** Altezza in gradi del profilo dei monti visto dal punto [i], in una direzione di [STEP] gradi. */
    private fun ray(i: Int, k: Int): Double = rays.getOrPut(i * 1000 + k) {
        val p = pts[i]; val a = Math.toRadians(k * STEP); val dy = cos(a) / M_PER_DEG; val dx = sin(a) / (M_PER_DEG * cos(Math.toRadians(p.lat)))
        var best = -0.05; var d = 60.0
        while (d < FAR) {
            val la = p.lat + dy * d; val lo = p.lon + dx * d; val z = if (d < NEAR) dem.at(la, lo) else far(la, lo)
            if (d < 10_000) { asked++; if (!z.isNaN()) seen++ }
            // la Terra è curva, la rifrazione ne toglie un ottavo
            if (!z.isNaN()) best = max(best, (z - eye[i] - 0.87 * d * d / 12_742_000) / d)
            d += if (d < NEAR) 30.0 else max(100.0, d * 0.02)
        }
        Math.toDegrees(atan(best)).toFloat()
    }.toDouble()

    private fun skyline(i: Int, az: Double): Double { val x = az / STEP; val k = floor(x).toInt(); val m = (360 / STEP).toInt(); return lerp(ray(i, k % m), ray(i, (k + 1) % m), x - k) }
    private fun index(s: Double) = (s / route.length * n).roundToInt().coerceIn(0, n)

    @Synchronized fun at(s: Double, t: Long): Sky {
        val i = index(s); val (az, el) = Sun.position(t, pts[i].lat, pts[i].lon)
        return when { el < -6 -> Sky.NIGHT; el < RIM -> Sky.DUSK; el - RIM > skyline(i, az) -> Sky.SUN; else -> Sky.SHADE }
    }

    /** Primo e ultimo momento di sole diretto nel giorno che contiene [noon], o null se il sole non arriva mai. */
    @Synchronized fun sun(s: Double, noon: Long): Pair<Long, Long>? {
        val step = 5 * 60_000L; val t = (-144..144).map { noon + it * step }.filter { at(s, it) == Sky.SUN }
        if (t.isEmpty()) return null
        fun edge(lit: Long, dark: Long): Long { var a = lit; var b = dark; while (abs(b - a) > 15_000) { val m = (a + b) / 2; if (at(s, m) == Sky.SUN) a = m else b = m }; return a }
        return edge(t.first(), t.first() - step) to edge(t.last(), t.last() + step)
    }

    /** Falso se intorno mancano le quote di una parte dei monti che potrebbero coprire il sole. */
    @get:Synchronized val complete get() = asked == 0 || seen > asked * 0.9

    companion object { private const val FAR = 40_000.0; private const val NEAR = 1500.0; private const val STEP = 2.5; private const val RIM = -0.27 }
}
