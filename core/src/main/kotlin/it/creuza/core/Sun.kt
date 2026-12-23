package it.creuza.core

import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.*

/** Alba e tramonto (algoritmo NOAA semplificato, errore tipico di un minuto). Non considera i monti attorno. */
object Sun {
    /** Millisecondi UTC, o null se il sole non sorge/tramonta. [zenith] 90.833 = tramonto, 96 = fine crepuscolo civile. */
    fun event(date: LocalDate, lat: Double, lon: Double, set: Boolean, zenith: Double = 90.833): Long? {
        val day0 = date.toEpochDay() * 86_400_000L
        var t = day0 + 43_200_000L
        repeat(3) {
            val jc = (t / 86_400_000.0 + 2440587.5 - 2451545.0) / 36525
            val l0 = (280.46646 + jc * (36000.76983 + jc * 0.0003032)) % 360
            val m = Math.toRadians(357.52911 + jc * (35999.05029 - 0.0001537 * jc))
            val e = 0.016708634 - jc * 0.000042037
            val c = sin(m) * (1.914602 - jc * 0.004817) + sin(2 * m) * 0.019993 + sin(3 * m) * 0.000289
            val om = Math.toRadians(125.04 - 1934.136 * jc)
            val lam = Math.toRadians(l0 + c - 0.00569 - 0.00478 * sin(om))
            val eps = Math.toRadians(23.4392911 - 0.0130042 * jc + 0.00256 * cos(om))
            val decl = asin(sin(eps) * sin(lam))
            val y = tan(eps / 2).pow(2); val l = Math.toRadians(l0)
            val eot = 4 * Math.toDegrees(y * sin(2 * l) - 2 * e * sin(m) + 4 * e * y * sin(m) * cos(2 * l) - y * y / 2 * sin(4 * l) - 1.25 * e * e * sin(2 * m))
            val ph = Math.toRadians(lat)
            val ch = cos(Math.toRadians(zenith)) / (cos(ph) * cos(decl)) - tan(ph) * tan(decl)
            if (ch !in -1.0..1.0) return null
            val ha = Math.toDegrees(acos(ch))
            t = day0 + ((720 - 4 * (lon + (if (set) -ha else ha)) - eot) * 60_000).toLong()
        }
        return t
    }

    fun sunset(at: Long, lat: Double, lon: Double, zone: ZoneId = ZoneId.of("Europe/Rome")): Long? =
        event(java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate(), lat, lon, true)
}
