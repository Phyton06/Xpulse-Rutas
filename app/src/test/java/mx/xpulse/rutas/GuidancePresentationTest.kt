package mx.xpulse.rutas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuidancePresentationTest {
    @Test fun interruptionsPauseArrivalAndClosureAreNotPresentedAsCurrentManeuvers() {
        assertTrue(isGuidanceNotice("Señal GPS interrumpida"))
        assertTrue(isGuidanceNotice("Recalculando recorrido"))
        assertTrue(isGuidanceNotice("Sin recálculo"))
        assertTrue(isGuidanceNotice("Ruta en pausa"))
        assertTrue(isGuidanceNotice("Activa el GPS"))
        assertTrue(isGuidanceNotice("GPS sin permiso"))
        assertTrue(isGuidanceNotice("Llegaste al destino."))
        assertTrue(isGuidanceNotice("Recorrido finalizado."))
        assertFalse(isGuidanceNotice("↰ 120 m"))
    }

    @Test fun manualClosureIsNotReportedAsAnArrivalAndHistoryOutcomeIsExplicit() {
        assertEquals("Recorrido completado agregado al Historial.", tripEndMessage(arrived=true,performed=true,stored=true))
        assertEquals("Recorrido finalizado antes de llegar; se agregó al Historial.", tripEndMessage(arrived=false,performed=true,stored=true))
        assertEquals("No se pudo guardar el Historial.", tripEndMessage(arrived=false,performed=true,stored=false))
        assertEquals("No se agregó al Historial porque el recorrido no llegó a realizarse.", tripEndMessage(arrived=false,performed=false,stored=false))
    }
}
