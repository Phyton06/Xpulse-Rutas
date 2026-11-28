package mx.xpulse.rutas

/** Finalization policy: history must receive a local commit before sync or recovery deletion. */
internal data class FreeRideFinalization(
    val qualified: Boolean,
    val retainRecovery: Boolean,
    val syncAfterLocalCommit: Boolean,
)

internal fun freeRideFinalization(
    meters: Int,
    samples: Int,
    localWriteSucceeded: Boolean,
    hasStarted: Boolean = true,
): FreeRideFinalization {
    val qualified = hasStarted && meters >= 100 && samples >= 2
    return FreeRideFinalization(
        qualified = qualified,
        retainRecovery = qualified && !localWriteSucceeded,
        syncAfterLocalCommit = qualified && localWriteSucceeded,
    )
}
