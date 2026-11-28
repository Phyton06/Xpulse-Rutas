package mx.xpulse.rutas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotorcyclePresentationTest {
    @Test fun registeredNameDoesNotImplyReadyBluetoothOrFreeRideRecording() {
        val disconnected = motorcyclePresentation(
            registeredName = "Mi XPulse", serviceStatus = "Buscando la XPulse registrada…", ready = false, recording = false,
        )
        assertEquals("Mi XPulse", disconnected.registeredName)
        assertEquals("Buscando la XPulse registrada…", disconnected.linkState)
        assertFalse(disconnected.linkReady)
        assertFalse(disconnected.recording)

        val unregistered = motorcyclePresentation(
            registeredName = null, serviceStatus = "Vínculo confirmado", ready = true, recording = true,
        )
        assertFalse(unregistered.registered)
        assertFalse(unregistered.linkReady)
        assertFalse(unregistered.recording)
        assertEquals("Sin moto registrada", unregistered.linkState)
    }

    @Test fun confirmedLinkAndServiceOwnedFreeRideRequireTheirActualStates() {
        val ready = motorcyclePresentation("Mi XPulse", "Conectada", ready = true, recording = false)
        assertTrue(ready.linkReady)
        assertFalse(ready.recording)
        assertEquals("Vínculo confirmado", ready.linkState)

        val recording = motorcyclePresentation("Mi XPulse", "Conectada", ready = true, recording = true)
        assertTrue(recording.linkReady)
        assertTrue(recording.recording)
        assertEquals("Registrando en el teléfono", recording.recordingState)

        val staleRecorder = motorcyclePresentation("Mi XPulse", "Desconectada", ready = false, recording = true)
        assertFalse(staleRecorder.recording)
    }
}
