package mx.xpulse.rutas

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanSessionTest {
    @Test fun cancelledScanCallbacksCannotMutateOrStopANewerScan() {
        val session = ScanSession()
        val first = session.begin()
        assertTrue(session.isCurrent(first))
        session.stop()
        val second = session.begin()
        assertFalse(session.isCurrent(first))
        assertTrue(session.isCurrent(second))
        session.stop()
        assertFalse(session.isCurrent(second))
    }
}
