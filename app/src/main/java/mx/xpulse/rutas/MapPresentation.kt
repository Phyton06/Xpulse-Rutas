package mx.xpulse.rutas

/** An idle planner has no route sheet; planned, recorded and guided routes supply real content. */
internal fun shouldShowRouteSheet(mapVisible: Boolean, hasRoute: Boolean, guided: Boolean, history: Boolean) =
    guided || history || (mapVisible && hasRoute)

/** Route choices are editable plan controls, not controls for guidance or recorded history. */
internal fun shouldShowRouteChoices(hasRoute: Boolean, guided: Boolean, history: Boolean) =
    hasRoute && !guided && !history

private val guidanceNoticeTitles = setOf(
    "Recorrido iniciado", "Acércate al punto de partida", "Señal GPS interrumpida",
    "Recalculando recorrido", "Ruta actualizada", "Sin recálculo", "Ruta en pausa",
    "Reanudando ruta…", "Activa el GPS", "GPS sin permiso", "Llegaste al destino.", "Recorrido finalizado.",
)

/** Distinguishes a transient guide state from an instruction that has a matched route maneuver. */
internal fun isGuidanceNotice(title: String) = title in guidanceNoticeTitles

/** Keeps arrival separate from a manually ended trip and reports the actual history-save outcome. */
internal fun tripEndMessage(arrived: Boolean, performed: Boolean, stored: Boolean) = when {
    stored && arrived -> "Recorrido completado agregado al Historial."
    stored -> "Recorrido finalizado antes de llegar; se agregó al Historial."
    performed -> "No se pudo guardar el Historial."
    else -> "No se agregó al Historial porque el recorrido no llegó a realizarse."
}

private val feedbackCategories = setOf("Gasolineras", "Restaurantes", "Farmacias", "Cajeros")

internal fun isTransientMapFeedback(title: String, busy: Boolean): Boolean =
    busy || title.startsWith("No se encontró") || title.startsWith("No se pudo") ||
        title == "Sin Internet" || title == "Sin recálculo" || title in feedbackCategories

internal fun shouldKeepRouteSummary(hasRoute: Boolean, guided: Boolean, history: Boolean, transient: Boolean) =
    hasRoute && !guided && !history && transient

internal fun shouldShowPlannerDetails(
    hasRoute: Boolean, guided: Boolean, history: Boolean, expanded: Boolean, hasRecordedTrack: Boolean
) = when {
    guided -> false
    history -> hasRecordedTrack
    else -> hasRoute && expanded
}
