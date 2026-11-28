package mx.xpulse.rutas

/** Native view model for one recorded trip; GPS measurements remain separate from a fallback plan. */
internal data class HistoryPresentation(
    val title: String,
    val provenance: String,
    val hasRecordedTrace: Boolean,
    val hasPlannedGeometry: Boolean,
    val distanceMeters: Int,
    val durationMillis: Long,
    val averageKmh: Double,
    val estimatedFuelLiters: Double,
    val stopCount: Int,
    val hasSampleTimes: Boolean,
    val outcome: String,
)

internal fun historyPresentation(trip: Trip, route: SavedRoute?): HistoryPresentation {
    val hasRecordedTrace = trip.track.size >= 2
    val hasPlannedGeometry = route?.steps?.any { it.geometry.size >= 2 } == true
    return HistoryPresentation(
        title = route?.title ?: if (hasRecordedTrace) "Recorrido registrado" else "Registro sin ruta disponible",
        provenance = when {
            hasRecordedTrace -> "RECORRIDO GPS REGISTRADO"
            hasPlannedGeometry -> "RECORRIDO REGISTRADO · SIN TRAZA GPS · PLAN DISPONIBLE"
            else -> "REGISTRO SIN MAPA DISPONIBLE"
        },
        hasRecordedTrace = hasRecordedTrace,
        hasPlannedGeometry = hasPlannedGeometry,
        distanceMeters = trip.meters,
        durationMillis = (trip.endedAt - trip.startedAt).coerceAtLeast(0L),
        averageKmh = trip.averageKmh,
        estimatedFuelLiters = trip.estimatedFuelLiters,
        stopCount = trip.stopMarkers.size,
        hasSampleTimes = trip.hasSampleTimes,
        outcome = if (trip.arrived) "Completado" else "Finalizado",
    )
}
