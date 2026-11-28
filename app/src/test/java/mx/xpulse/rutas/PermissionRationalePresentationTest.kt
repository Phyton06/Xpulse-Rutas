package mx.xpulse.rutas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionRationalePresentationTest {
    @Test fun locationRationaleExplainsRouteUseAndSystemOwnership() {
        val rationale = permissionRationale(PermissionReason.PRECISE_LOCATION)
        assertEquals("Tu ubicación para la ruta", rationale.title)
        assertTrue(rationale.body.contains("origen"))
        assertTrue(rationale.body.contains("Android"))
        assertEquals("Continuar", rationale.primaryLabel)
        assertEquals("Ahora no", rationale.secondaryLabel)
        assertNotNull(rationale.systemPromptLabel)
    }

    @Test fun nearbyDeviceRationaleDoesNotPersonalizeTheAndroidPrompt() {
        val rationale = permissionRationale(PermissionReason.NEARBY_DEVICES)
        assertEquals("Encontrar tu moto", rationale.title)
        assertTrue(rationale.body.contains("dispositivos cercanos"))
        assertTrue(rationale.body.contains("Android"))
        assertEquals("A continuación, Android solicitará el permiso.", rationale.systemPromptLabel)
    }

    @Test fun notificationRationaleSeparatesNotificationFromGpsAndBackup() {
        val rationale = permissionRationale(PermissionReason.CONNECTION_NOTIFICATIONS)
        assertEquals("Conexión con la moto", rationale.title)
        assertTrue(rationale.body.contains("panel de notificaciones"))
        assertFalse(rationale.body.contains("GPS confirmado"))
        assertFalse(rationale.body.contains("respaldo completado"))
        assertEquals("A continuación, Android solicitará el permiso.", rationale.systemPromptLabel)
    }

    @Test fun backgroundLocationRationaleDistinguishesScreenOffFromBackgroundStart() {
        val rationale = permissionRationale(PermissionReason.BACKGROUND_LOCATION)
        assertEquals("Registro automático", rationale.title)
        assertTrue(rationale.body.contains("pantalla bloqueada"))
        assertTrue(rationale.body.contains("reiniciar"))
        assertTrue(rationale.body.contains("no garantiza"))
        assertEquals("Abrir ajustes", rationale.primaryLabel)
        assertEquals("Ahora no", rationale.secondaryLabel)
        assertFalse(rationale.body.contains("grabar siempre"))
    }
}
