package mx.xpulse.rutas

/** UI projection of stored identity and live service state; registration alone never confirms BLE readiness. */
internal data class MotorcyclePresentation(
    val registeredName: String?,
    val linkState: String,
    val recordingState: String,
    val registered: Boolean,
    val linkReady: Boolean,
    val recording: Boolean,
)

internal fun motorcyclePresentation(
    registeredName: String?, serviceStatus: String?, ready: Boolean, recording: Boolean,
): MotorcyclePresentation {
    val name = registeredName?.trim()?.takeIf { it.isNotEmpty() }
    val linked = name != null && ready
    val recordingNow = linked && recording
    return MotorcyclePresentation(
        registeredName = name,
        linkState = when {
            name == null -> "Sin moto registrada"
            ready -> "Vínculo confirmado"
            else -> serviceStatus?.takeIf { it.isNotBlank() } ?: "Moto registrada · desconectada"
        },
        recordingState = when {
            recordingNow -> "Registrando en el teléfono"
            name == null -> "Registra una moto para consultar el estado de conducción libre."
            else -> "El registro libre depende del vínculo y la ubicación disponibles."
        },
        registered = name != null,
        linkReady = linked,
        recording = recordingNow,
    )
}
