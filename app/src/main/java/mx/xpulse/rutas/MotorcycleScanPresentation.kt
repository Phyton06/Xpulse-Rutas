package mx.xpulse.rutas

internal enum class MotorcycleScanFailure { BLUETOOTH_OFF, PERMISSION_DENIED, NO_RESULTS, SCAN_FAILED }

/** Rejects late callbacks and timeouts from a scan that was cancelled or superseded. */
internal class ScanSession {
    private var generation = 0
    fun begin(): Int = ++generation
    fun stop() { generation++ }
    fun isCurrent(candidate: Int): Boolean = candidate == generation
}

internal fun motorcycleScanMessage(failure: MotorcycleScanFailure): String = when (failure) {
    MotorcycleScanFailure.BLUETOOTH_OFF -> "Bluetooth está apagado. Enciéndelo para buscar moto."
    MotorcycleScanFailure.PERMISSION_DENIED -> "Falta el permiso de dispositivos cercanos para buscar moto. Autorízalo y vuelve a intentarlo."
    MotorcycleScanFailure.NO_RESULTS -> "No se encontró una moto. Acércala, enciéndela y vuelve a buscar."
    MotorcycleScanFailure.SCAN_FAILED -> "Falló la búsqueda Bluetooth. Puedes intentarlo de nuevo."
}
