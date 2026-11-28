package mx.xpulse.rutas

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.Locale
import java.util.concurrent.Executors

internal class MenuLocation(
    private val context: Context,
    private val label: (String, String) -> Unit,
    private val position: (Location) -> Unit,
) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val names = Executors.newSingleThreadExecutor()
    private var request: CancellationSignal? = null
    private var generation = 0
    private val timeout = Runnable {
        request?.cancel()
        request = null
        label("Sin señal", "Toca para reintentar")
    }

    fun allowed() = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun refresh() {
        cancel()
        if (!allowed()) {
            label("Ubicación no disponible", "Toca para activar la ubicación")
            return
        }
        val providers = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { manager.hasProvider(it) && manager.isProviderEnabled(it) }
        val provider = providers.firstOrNull()
        if (provider == null || !manager.isLocationEnabled) {
            label("Ubicación desactivada", "Activa la ubicación del teléfono")
            return
        }
        val cached = providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos in 0..60_000_000_000L }
            .maxByOrNull { it.elapsedRealtimeNanos }
        if (cached != null) {
            publish(cached)
            return
        }
        label("Buscando tu ubicación…", "Esperando señal GPS")
        val signal = CancellationSignal()
        request = signal
        handler.postDelayed(timeout, 18_000)
        runCatching {
            manager.getCurrentLocation(provider, signal, context.mainExecutor) { fix ->
                if (request !== signal) return@getCurrentLocation
                handler.removeCallbacks(timeout)
                request = null
                if (fix != null) publish(fix) else label("Sin señal", "Toca para reintentar")
            }
        }.onFailure { timeout.run(); handler.removeCallbacks(timeout) }
    }

    @Suppress("DEPRECATION")
    private fun publish(fix: Location) {
        position(fix)
        val coords = String.format(Locale.US, "%.4f°, %.4f°", fix.latitude, fix.longitude)
        label("Ubicación actual", coords)
        if (!Geocoder.isPresent()) return
        val token = generation
        names.execute {
            val address = runCatching {
                Geocoder(context, Locale.forLanguageTag("es-MX"))
                    .getFromLocation(fix.latitude, fix.longitude, 1)?.firstOrNull()
            }.getOrNull() ?: return@execute
            val place = listOfNotNull(address.subLocality, address.locality ?: address.subAdminArea)
                .filter(String::isNotBlank).distinct().joinToString(", ").ifBlank { "Ubicación actual" }
            val street = listOfNotNull(address.thoroughfare, address.subThoroughfare)
                .filterNotNull().filter(String::isNotBlank).joinToString(" ")
            val details = listOfNotNull(street, address.subLocality, address.postalCode)
                .filter(String::isNotBlank).distinct().joinToString(", ").ifBlank { coords }
            handler.post { if (token == generation) label(place, details) }
        }
    }

    fun cancel() {
        generation++
        handler.removeCallbacks(timeout)
        request?.cancel()
        request = null
    }
    fun close() { cancel(); names.shutdownNow() }
}
