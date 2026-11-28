package mx.xpulse.rutas

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MotorcycleScanPresentationTest {
    @Test fun bluetoothOffPermissionDeniedEmptyAndScanFailureStayDistinct() {
        val bluetoothOff = motorcycleScanMessage(MotorcycleScanFailure.BLUETOOTH_OFF)
        val permission = motorcycleScanMessage(MotorcycleScanFailure.PERMISSION_DENIED)
        val empty = motorcycleScanMessage(MotorcycleScanFailure.NO_RESULTS)
        val failed = motorcycleScanMessage(MotorcycleScanFailure.SCAN_FAILED)

        assertTrue(bluetoothOff.contains("Bluetooth está apagado"))
        assertTrue(permission.contains("dispositivos cercanos"))
        assertTrue(empty.contains("No se encontró una moto"))
        assertTrue(failed.contains("Falló la búsqueda Bluetooth"))
        assertNotEquals(bluetoothOff, permission)
        assertNotEquals(permission, empty)
        assertNotEquals(empty, failed)
    }
}
