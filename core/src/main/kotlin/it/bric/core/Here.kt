package it.bric.core

/** Cosa segnare sulla mappa: [me] è dove si è davvero, [onRoute] il punto del percorso quando è un altro, [away] la distanza dal percorso. */
class Here(val me: Pt?, val old: Boolean, val onRoute: Pt?, val away: Double?)

/**
 * La posizione misurata si vede sempre. Sul percorso, entro l'errore del GPS, basta un punto solo;
 * altrimenti restano distinti il punto reale e l'avanzamento sul percorso.
 */
fun whereAmI(fix: Fix?, now: Long, route: Route?, s: Double?): Here {
    val q = if (route != null && s != null) route.at(s) else null
    if (fix == null) return Here(null, false, q, null)
    val raw = Pt(fix.lat, fix.lon); val old = now - fix.t > 120_000
    if (route == null) return Here(raw, old, null, null)
    val (x, d) = route.nearest(fix.lat, fix.lon)
    if (old) return Here(raw, true, q, null)
    if (d > fix.acc.coerceIn(15.0, 30.0)) return Here(raw, false, q, d)
    val p = route.at(x)
    return Here(p, false, q?.takeIf { it.distTo(p) > 80 }, d)
}
