package mx.xpulse.rutas

import mx.xpulse.rutas.navigation.Point

/** Keep an explicitly selected planner origin when a destination or waypoint is edited. */
internal fun resolvePlannerOrigin(explicit: Boolean, selected: Point?, lastFix: Point?, menuFix: Point?): Point? =
    if (explicit) selected ?: lastFix ?: menuFix else lastFix ?: menuFix ?: selected
