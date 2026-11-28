package mx.xpulse.rutas

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleSignInPresentationTest {
    @Test fun cancellationProviderTokenAndExchangeFailuresHaveDistinctRetryCopy() {
        val cancellation = googleSignInFailureMessage(GoogleSignInFailure.CANCELLED)
        val provider = googleSignInFailureMessage(GoogleSignInFailure.PROVIDER)
        val token = googleSignInFailureMessage(GoogleSignInFailure.TOKEN)
        val exchange = googleSignInFailureMessage(GoogleSignInFailure.EXCHANGE)

        assertTrue(cancellation.contains("No se inició la sesión"))
        assertNotEquals(cancellation, provider)
        assertNotEquals(provider, token)
        assertNotEquals(token, exchange)
        assertFalse(exchange.contains("Comprueba tu conexión"))
        assertTrue(exchange.contains("Inténtalo de nuevo"))
    }
}
