package mx.xpulse.rutas

internal enum class GoogleSignInFailure { CANCELLED, PROVIDER, TOKEN, EXCHANGE }

/** Retry guidance for the existing Google-only gate; no failure is mislabeled as connectivity. */
internal fun googleSignInFailureMessage(failure: GoogleSignInFailure): String = when (failure) {
    GoogleSignInFailure.CANCELLED -> "No se inició la sesión. Puedes volver a intentarlo con Google."
    GoogleSignInFailure.PROVIDER -> "No se pudo elegir una cuenta de Google. Inténtalo de nuevo."
    GoogleSignInFailure.TOKEN -> "No se pudo leer la cuenta seleccionada. Inténtalo de nuevo."
    GoogleSignInFailure.EXCHANGE -> "No se pudo completar el acceso con Google. Inténtalo de nuevo."
}
