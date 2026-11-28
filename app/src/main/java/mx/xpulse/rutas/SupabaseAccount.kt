package mx.xpulse.rutas

import android.content.Context
import android.net.Network
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

internal fun syncSessionMatches(expectedOwner: String, currentOwner: String?, expectedGeneration: String, currentGeneration: String?): Boolean =
    expectedOwner == currentOwner && expectedGeneration == currentGeneration

internal fun shouldUploadRouteSnapshot(
    revision: Long?, pendingOnly: Boolean, forceUpload: Boolean, pullOnly: Boolean = false,
): Boolean = !pullOnly && (revision != null || (forceUpload && !pendingOnly))

internal class RetryableAccountSyncFailure(message: String) : java.io.IOException(message)

/** Public project key only. User data is protected by Supabase Auth and row-level security. */
internal class SupabaseAccount(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val userId: String? get() = prefs.getString("user_id", null)
    val email: String? get() = prefs.getString("email", null)

    /** Exchange on the worker, persist only after the still-live login screen accepts the result. */
    fun exchangeGoogle(idToken: String, nonce: String): JSONObject =
        request("POST", "/auth/v1/token?grant_type=id_token",
            JSONObject().put("provider", "google").put("id_token", idToken).put("nonce", nonce), false)

    fun acceptGoogle(result: JSONObject) = synchronized(sessionLock) {
        cancelSyncConnectionsLocked(null)
        saveSession(result, result.getJSONObject("user").optString("email"))
        prefs.edit().putString(SESSION_GENERATION, java.util.UUID.randomUUID().toString()).commit()
    }

    fun signOut() = synchronized(sessionLock) {
        cancelSyncConnectionsLocked(userId)
        prefs.edit().clear().apply()
    }

    fun sync(
        library: RouteLibrary, pendingOnly: Boolean = false, forceUpload: Boolean = false,
        pullOnly: Boolean = false, network: Network? = null,
    ) {
        val owner = library.userId ?: return
        synchronized(syncLock(owner)) { syncLocked(library, owner, pendingOnly, forceUpload, pullOnly, network) }
    }

    private fun syncLocked(
        library: RouteLibrary, owner: String, pendingOnly: Boolean, forceUpload: Boolean,
        pullOnly: Boolean, network: Network?,
    ) {
        check(owner == userId && owner == library.userId) { "La cuenta cambió." }
        if (pendingOnly && library.pendingSyncRevision() == null) return
        val generation = sessionGeneration(owner)
        val token = validToken(owner, network, generation)
        assertSession(owner, generation)
        val remote = request("GET", "/rest/v1/rpc/leer_biblioteca", null, true, token,
            network = network, sessionOwner = owner, sessionGeneration = generation)
        synchronized(sessionLock) {
            check(syncSessionMatches(owner, userId, generation, prefs.getString(SESSION_GENERATION, null))) {
                "La cuenta cambió."
            }
            // Do not merge a GET response after sign-out/relogin advanced this owner's generation.
            library.mergeSnapshot(remote)
        }
        val (revision, snapshot) = library.syncSnapshot()
        if (!shouldUploadRouteSnapshot(revision, pendingOnly, forceUpload, pullOnly)) return
        assertSession(owner, generation)
        request("POST", "/rest/v1/rpc/guardar_biblioteca",
            JSONObject().put("datos", snapshot), true, token, network = network,
            sessionOwner = owner, sessionGeneration = generation)
        if (revision != null) {
            val stillCurrent = synchronized(sessionLock) {
                syncSessionMatches(owner, userId, generation, prefs.getString(SESSION_GENERATION, null))
            }
            if (stillCurrent && !library.acknowledgeSync(revision)) library.pendingSyncRevision()?.let {
                RouteSyncScheduler.enqueue(context, owner, it)
            }
        }
    }

    private fun sessionGeneration(owner: String): String = synchronized(sessionLock) {
        check(owner == userId) { "La cuenta cambió." }
        prefs.getString(SESSION_GENERATION, null) ?: java.util.UUID.randomUUID().toString().also {
            check(prefs.edit().putString(SESSION_GENERATION, it).commit())
        }
    }

    private fun assertSession(owner: String, generation: String) = synchronized(sessionLock) {
        check(syncSessionMatches(owner, userId, generation, prefs.getString(SESSION_GENERATION, null))) { "La cuenta cambió." }
    }

    private fun registerSyncConnection(owner: String, generation: String, connection: HttpURLConnection) =
        synchronized(sessionLock) {
            if (!syncSessionMatches(owner, userId, generation, prefs.getString(SESSION_GENERATION, null))) {
                connection.disconnect()
                error("La cuenta cambió.")
            }
            activeSyncConnections.getOrPut(owner to generation) { mutableSetOf() }.add(connection)
        }

    private fun assertSyncConnectionCurrent(owner: String?, generation: String?, connection: HttpURLConnection) {
        if (owner == null || generation == null) return
        synchronized(sessionLock) {
            check(syncSessionMatches(owner, userId, generation, prefs.getString(SESSION_GENERATION, null)) &&
                activeSyncConnections[owner to generation]?.contains(connection) == true) { "La cuenta cambió." }
        }
    }

    private fun unregisterSyncConnection(owner: String, generation: String, connection: HttpURLConnection) =
        synchronized(sessionLock) {
            activeSyncConnections[owner to generation]?.let { connections ->
                connections.remove(connection)
                if (connections.isEmpty()) activeSyncConnections.remove(owner to generation)
            }
        }

    private fun saveSession(data: JSONObject, email: String) {
        val id = data.getJSONObject("user").getString("id")
        val file = context.getFileStreamPath("route-library-$id.json")
        val legacy = context.getFileStreamPath("route-library.json")
        val migration = context.getSharedPreferences("xpulse_library_migration", Context.MODE_PRIVATE)
        if (!file.exists() && legacy.exists() && !migration.contains("legacy_owner")) {
            legacy.copyTo(file)
            migration.edit().putString("legacy_owner", id).apply()
        }
        prefs.edit().putString("user_id", id).putString("email", email)
            .putString("access_token", data.getString("access_token"))
            .putString("refresh_token", data.getString("refresh_token"))
            .putLong("expires_at", System.currentTimeMillis() + data.optLong("expires_in", 3600) * 1000L)
            .apply()
    }

    private fun validToken(owner: String, network: Network?, generation: String): String = synchronized(refreshLock) {
        val refresh = synchronized(sessionLock) {
            check(owner == userId) { "La cuenta cambió." }
            if (System.currentTimeMillis() < prefs.getLong("expires_at", 0L) - 60_000L)
                prefs.getString("access_token", null)?.let { return it }
            prefs.getString("refresh_token", null) ?: error("Inicia sesión otra vez.")
        }
        // An offline/temporary failure must not discard local access or saved routes.
        val result = try {
            request("POST", "/auth/v1/token?grant_type=refresh_token",
                JSONObject().put("refresh_token", refresh), false, network = network,
                sessionOwner = owner, sessionGeneration = generation)
        } catch (e: RejectedRefresh) {
            synchronized(sessionLock) {
                if (owner == userId && refresh == prefs.getString("refresh_token", null)) signOut()
            }; throw e
        }
        synchronized(sessionLock) {
            check(owner == userId && refresh == prefs.getString("refresh_token", null) &&
                result.getJSONObject("user").getString("id") == owner) { "La cuenta cambió." }
            saveSession(result, email.orEmpty())
            result.getString("access_token")
        }
    }

    private class RejectedRefresh : Exception("La sesión venció. Inicia sesión con Google.")

    private fun request(method: String, path: String, body: JSONObject?, auth: Boolean,
        token: String? = null, prefer: String? = null, network: Network? = null,
        sessionOwner: String? = null, sessionGeneration: String? = null): JSONObject {
        val syncTransport = path.endsWith("grant_type=refresh_token") || path.startsWith("/rest/v1/rpc/")
        try {
            val url = URL("$URL_BASE$path")
            val connection = (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
            if (sessionOwner != null && sessionGeneration != null)
                registerSyncConnection(sessionOwner, sessionGeneration, connection)
            try {
                connection.requestMethod = method
                connection.connectTimeout = 12_000
                connection.readTimeout = 18_000
                connection.setRequestProperty("apikey", PUBLISHABLE_KEY)
                connection.setRequestProperty("Accept", "application/json")
                if (auth) connection.setRequestProperty("Authorization", "Bearer ${requireNotNull(token)}")
                if (prefer != null) connection.setRequestProperty("Prefer", prefer)
                assertSyncConnectionCurrent(sessionOwner, sessionGeneration, connection)
                if (body != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                }
                assertSyncConnectionCurrent(sessionOwner, sessionGeneration, connection)
                val status = connection.responseCode
                val raw = (if (status in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (status !in 200..299) {
                    val code = runCatching { JSONObject(raw).optString("error_code") }.getOrDefault("")
                    if (path.endsWith("grant_type=refresh_token") && (status == 401 || code in setOf(
                        "refresh_token_not_found", "refresh_token_already_used", "session_not_found", "session_expired", "user_not_found"))) throw RejectedRefresh()
                    if (status == 408 || status == 429 || status >= 500) {
                        throw RetryableAccountSyncFailure("No se pudo conectar con Supabase ($status).")
                    }
                    val message = when (code) {
                        "invalid_credentials" -> "Correo o contraseña incorrectos."
                        "email_not_confirmed" -> "Confirma tu correo antes de entrar."
                        "user_already_exists", "email_exists" -> "Ya existe una cuenta con ese correo."
                        "otp_expired" -> "El código venció. Solicita uno nuevo."
                        "otp_disabled" -> "La verificación por código no está disponible."
                        "over_email_send_rate_limit", "over_request_rate_limit" -> "Espera un momento antes de intentarlo otra vez."
                        "provider_disabled" -> "El acceso con Google todavía no está habilitado."
                        else -> when (status) {
                            400 -> "No se pudo completar la solicitud. Revisa los datos e intenta otra vez."
                            401, 403 -> "La sesión venció. Entra de nuevo."
                            404 -> "Falta configurar el respaldo en Supabase."
                            429 -> "Demasiados intentos. Espera un momento."
                            else -> "No se pudo conectar con Supabase ($status)."
                        }
                    }
                    error(message)
                }
                return if (raw.isBlank()) JSONObject() else if (raw.startsWith("["))
                    JSONObject().put("rows", JSONArray(raw)) else JSONObject(raw)
            } finally {
                connection.disconnect()
                if (sessionOwner != null && sessionGeneration != null)
                    unregisterSyncConnection(sessionOwner, sessionGeneration, connection)
            }
        } catch (failure: RetryableAccountSyncFailure) {
            throw failure
        } catch (failure: java.io.IOException) {
            if (!syncTransport) throw failure
            throw RetryableAccountSyncFailure("No se pudo conectar con Supabase.").also { it.initCause(failure) }
        }
    }

    companion object {
        private val sessionLock = Any()
        private val refreshLock = Any()
        private val syncLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()
        private val activeSyncConnections = mutableMapOf<Pair<String, String>, MutableSet<HttpURLConnection>>()
        private fun cancelSyncConnectionsLocked(owner: String?) {
            val matching = activeSyncConnections.keys.filter { owner == null || it.first == owner }
            matching.forEach { key ->
                activeSyncConnections.remove(key)?.forEach { connection -> runCatching { connection.disconnect() } }
            }
        }
        private const val SESSION_GENERATION = "session_generation"
        const val PREFS = "xpulse_supabase_account"
        private fun syncLock(owner: String): Any = syncLocks.computeIfAbsent(owner) { Any() }
        private const val URL_BASE = "https://wjbexykluohhgaagbhwy.supabase.co"
        private const val PUBLISHABLE_KEY = "sb_publishable_TPjjORI_4WzukRVBTtDAzg_eKQAXmsd"
        fun currentUserId(context: Context): String? =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("user_id", null)
        internal fun withCurrentOwner(context: Context, owner: String, action: () -> Unit): Boolean =
            synchronized(sessionLock) {
                if (currentUserId(context) != owner) false else {
                    action()
                    true
                }
            }
    }
}
