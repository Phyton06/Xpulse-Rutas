package mx.xpulse.rutas

internal enum class AccountSyncState { READY, OFFLINE, SYNCING, SUCCEEDED, FAILED }

internal fun accountSignOutAllowed(
    serviceStateKnown: Boolean,
    serviceRecording: Boolean,
    guidedActive: Boolean,
    activityRecording: Boolean,
): Boolean = serviceStateKnown && !serviceRecording && !guidedActive && !activityRecording

/** Activity-scoped, owner-keyed state survives dismissing and reopening the account sheet. */
internal class AccountSyncTracker {
    private val states = mutableMapOf<String, AccountSyncState>()

    fun stateFor(owner: String): AccountSyncState = states[owner] ?: AccountSyncState.READY

    fun tryBegin(owner: String): Boolean {
        if (stateFor(owner) == AccountSyncState.SYNCING) return false
        states[owner] = AccountSyncState.SYNCING
        return true
    }

    fun finish(owner: String, outcome: AccountSyncState) {
        if (stateFor(owner) == AccountSyncState.SYNCING) states[owner] = outcome
    }
}

internal data class AccountSyncContent(
    val message: String,
    val actionLabel: String,
    val canRetry: Boolean,
)

internal fun accountSyncContent(state: AccountSyncState): AccountSyncContent = when (state) {
    AccountSyncState.READY -> AccountSyncContent(
        "Puedes iniciar la sincronización cuando tengas Internet.", "Sincronizar", true,
    )
    AccountSyncState.OFFLINE -> AccountSyncContent(
        "Sin conexión. Tus rutas siguen guardadas en este teléfono.", "Intentar de nuevo", true,
    )
    AccountSyncState.SYNCING -> AccountSyncContent(
        "Sincronizando tus rutas…", "Sincronizando…", false,
    )
    AccountSyncState.SUCCEEDED -> AccountSyncContent(
        "Sincronización completada. Tus rutas están respaldadas.", "Sincronizar de nuevo", true,
    )
    AccountSyncState.FAILED -> AccountSyncContent(
        "No se pudo sincronizar. Tus rutas siguen guardadas en este teléfono.", "Reintentar", true,
    )
}
