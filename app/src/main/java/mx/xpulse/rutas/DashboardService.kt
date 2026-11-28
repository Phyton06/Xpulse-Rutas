package mx.xpulse.rutas

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.ActivityManager
import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.AtomicFile
import java.io.File
import kotlin.math.hypot
import org.json.JSONArray
import org.json.JSONObject
import mx.xpulse.rutas.navigation.LegStep
import mx.xpulse.rutas.navigation.Point
import mx.xpulse.rutas.protocol.FrameFields

/** Keeps the motorcycle's BLE link alive while XPulse Rutas is in the background. */
class DashboardService : Service() {
    inner class LocalBinder : Binder() { val service: DashboardService get() = this@DashboardService }

    private val binder = LocalBinder()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var dashboard: Dashboard
    private val statusListeners = linkedSetOf<(String, Boolean) -> Unit>()
    private var address: String? = null
    private var label = "Moto sin conectar"
    private var ready = false
    private var hasConnectedBefore = false
    private var isForeground = false
    private var userStopped = false
    private var retryCount = 0
    private val locationManager by lazy { getSystemService(LocationManager::class.java) }
    private var owner: String? = null
    private fun ownsSession() = owner != null && owner == SupabaseAccount.currentUserId(this)
    private val sessionChanges = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        if (!ownsSession()) { userStopped = true; stopSelf() }
    }
    private val rideFile by lazy { AtomicFile(File(filesDir, "background-free-ride-$owner.json")) }
    private var rideStartedAt = 0L
    private val ridePoints = mutableListOf<TrackSample>()
    private var rideRecording = false
    private var guidedMode = false
    private var rideRecoveryUnavailable = false
    private var rideStorageWarning: String? = null
    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!ownsSession() || !rideRecording || !location.hasAccuracy() || location.accuracy > 75f) return
            val point = Point(location.latitude, location.longitude)
            val previous = ridePoints.lastOrNull()?.point
            if (previous == null) ridePoints += TrackSample(point, location.time)
            else {
                val (x, y) = point.offsetFrom(previous)
                if (hypot(x, y) >= 5.0 || System.currentTimeMillis() - (ridePoints.lastOrNull()?.timestamp ?: location.time) >= 30_000L) ridePoints += TrackSample(point, location.time)
            }
            persistRide()
        }
    }
    private val retry = Runnable { connectSaved() }

    override fun onCreate() {
        super.onCreate()
        owner = SupabaseAccount.currentUserId(this)
        if (owner == null) { stopSelf(); return }
        getSharedPreferences(SupabaseAccount.PREFS, MODE_PRIVATE).registerOnSharedPreferenceChangeListener(sessionChanges)
        createNotificationChannel()
        address = preferences.getString(KEY_ADDRESS, null)
        hasConnectedBefore = preferences.getBoolean(KEY_EVER_CONNECTED, address != null)
        restoreRide()
        dashboard = Dashboard(this, handler) { newLabel, connected ->
            if (!ownsSession()) { stopSelf(); return@Dashboard }
            label = newLabel
            ready = connected
            if (connected) {
                hasConnectedBefore = true
                preferences.edit().putBoolean(KEY_EVER_CONNECTED, true).apply()
                startAsForeground()
            } else if (hasConnectedBefore && isForeground) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                isForeground = false
                getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            } else if (!connected) {
                getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            }
            updateNotification()
            notifyStatus()
            if (connected) startFreeRideRecorder()
            else if (rideRecording && label != "Moto sin conectar" && !label.startsWith("Conectando") && !label.startsWith("Buscando")) {
                finishFreeRideRecorder()
            }
            notifyStatus()
            if (newLabel.startsWith("Conectando")) {
                handler.removeCallbacks(retry)
                retryCount = 0
            } else if (!connected && !userStopped && address != null) {
                scheduleRetry()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (owner == null || owner != SupabaseAccount.currentUserId(this)) { stopSelf(startId); return START_NOT_STICKY }
        if (intent?.action == ACTION_GUIDED_START) {
            guidedMode = true
            finishFreeRideRecorder()
            return START_STICKY
        }
        if (intent?.action == ACTION_GUIDED_STOP) {
            guidedMode = false
            if (ready) startFreeRideRecorder()
            return START_STICKY
        }
        if (intent?.action == ACTION_DISCONNECT) {
            userStopped = true
            address = null
            preferences.edit().remove(KEY_ADDRESS).apply()
            handler.removeCallbacks(retry)
            dashboard.disconnect()
            finishFreeRideRecorder()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        intent?.getStringExtra(EXTRA_ADDRESS)?.let { newAddress ->
            address = newAddress
            preferences.edit().putString(KEY_ADDRESS, newAddress).apply()
        }
        userStopped = false
        if (ready) startAsForeground()
        if (address != null) {
            if (!dashboard.connected) connectSaved()
            else if (ready) startFreeRideRecorder()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = if (owner != null && owner == SupabaseAccount.currentUserId(this)) binder else null

    fun addStatusListener(listener: (String, Boolean) -> Unit, notifyCurrent: Boolean = true) {
        statusListeners += listener
        if (notifyCurrent) listener(label, ready)
    }

    fun removeStatusListener(listener: (String, Boolean) -> Unit) {
        statusListeners -= listener
    }

    private fun notifyStatus() {
        statusListeners.toList().forEach { listener -> runCatching { listener(label, ready) } }
    }

    fun isConnected() = dashboard.connected
    fun isReady() = ready
    fun isRecordingFreeRide() = rideRecording
    fun currentLabel() = label
    fun rideStorageWarning() = rideStorageWarning
    fun send(frame: FrameFields?) = dashboard.send(frame)

    private fun connectSaved() {
        if (owner == null || owner != SupabaseAccount.currentUserId(this)) { stopSelf(); return }
        val saved = address ?: return
        if (dashboard.connected) return
        val device = runCatching {
            getSystemService(BluetoothManager::class.java).adapter?.getRemoteDevice(saved)
        }.getOrNull()
        if (device == null) {
            publish("No se encontró la moto registrada", false)
            scheduleRetry()
            return
        }
        runCatching { dashboard.connect(device) }.onFailure {
            publish("No se pudo iniciar la conexión Bluetooth", false)
            scheduleRetry()
        }
    }

    private fun scheduleRetry() {
        if (userStopped || address == null || handler.hasCallbacks(retry)) return
        val delay = minOf(20_000L, 1_500L shl retryCount.coerceAtMost(4))
        retryCount++
        publish("Buscando la XPulse registrada…", false)
        handler.postDelayed(retry, delay)
    }

    private fun publish(value: String, connected: Boolean) {
        label = value
        ready = connected
        updateNotification()
        notifyStatus()
    }

    @Suppress("MissingPermission")
    private fun startFreeRideRecorder() {
        if (rideRecording || guidedMode) return
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (rideRecoveryUnavailable || (!fine && !coarse) || !locationAccessAvailableNow()) return
        if (rideStartedAt == 0L) rideStartedAt = System.currentTimeMillis()
        rideRecording = true
        runCatching {
            val last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            if (last != null) locationListener.onLocationChanged(last)
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_500L, 0f, locationListener, Looper.getMainLooper())
        }.onFailure { rideRecording = false }
        if (!persistRide()) rideStorageWarning = "No se pudo actualizar el respaldo local de la conducción."
        updateNotification()
        notifyStatus()
    }

    private fun finishFreeRideRecorder() {
        if (!rideRecording && rideStartedAt == 0L) return
        runCatching { locationManager.removeUpdates(locationListener) }
        rideRecording = false
        val meters = ridePoints.map { it.point }.zipWithNext().sumOf { (a, b) ->
            val (x, y) = b.offsetFrom(a)
            hypot(x, y)
        }.toInt()
        val points = ridePoints.toList()
        val couldSave = freeRideFinalization(meters, points.size, localWriteSucceeded = false,
            hasStarted = rideStartedAt != 0L).qualified
        val localWriteSucceeded = if (couldSave) {
            val route = SavedRoute(
                "free-$rideStartedAt", "Conducción libre", listOf(
                    LegStep(points.map { it.point }, 0.0, null, "", "Conducción libre")
                ),
            )
            val rideOwner = owner
            if (rideOwner == null) false else recordRideConfirmed(this, rideOwner,
                route, Trip(route.id, rideStartedAt, System.currentTimeMillis(), meters, false, points))
        } else false
        val finalization = freeRideFinalization(meters, points.size, localWriteSucceeded,
            hasStarted = rideStartedAt != 0L)
        if (finalization.retainRecovery) {
            rideStorageWarning = "No se pudo guardar el recorrido en Historial. Se conserva en el teléfono para reintentarlo."
            if (!persistRide()) rideStorageWarning = "No se pudo guardar el recorrido ni actualizar su respaldo local."
            updateNotification()
            notifyStatus()
            return
        }
        ridePoints.clear()
        rideStartedAt = 0L
        rideFile.delete()
        rideStorageWarning = null
        updateNotification()
        notifyStatus()
    }

    private fun persistRide(): Boolean {
        if (rideStartedAt == 0L) return true
        val data = JSONObject().put("started", rideStartedAt).put("points", JSONArray(ridePoints.map {
            JSONArray(listOf(it.point.latitude, it.point.longitude, it.timestamp))
        }))
        val output = runCatching { rideFile.startWrite() }.getOrElse { return false }
        return try {
            output.write(data.toString().toByteArray(Charsets.UTF_8))
            rideFile.finishWrite(output)
            true
        } catch (error: Exception) {
            runCatching { rideFile.failWrite(output) }
            false
        }
    }

    private fun restoreRide() {
        if (!rideFile.baseFile.exists()) return
        runCatching {
            val data = JSONObject(String(rideFile.readFully(), Charsets.UTF_8))
            rideStartedAt = data.getLong("started")
            val points = data.getJSONArray("points")
            repeat(points.length()) { index ->
                val pair = points.getJSONArray(index)
                ridePoints += TrackSample(Point(pair.getDouble(0), pair.getDouble(1)), if (pair.length() > 2) pair.getLong(2) else rideStartedAt)
            }
            rideStorageWarning = null
        }.onFailure {
            rideStartedAt = 0L
            ridePoints.clear()
            rideRecoveryUnavailable = true
            rideStorageWarning = "No se pudo recuperar el registro anterior; el archivo local se conservó."
        }
    }

    private fun startAsForeground() {
        val notification = notification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                var serviceTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                val hasLocationPermission = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (hasLocationPermission && locationAccessAvailableNow()) {
                    serviceTypes = serviceTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                }
                startForeground(NOTIFICATION_ID, notification, serviceTypes)
            } else startForeground(NOTIFICATION_ID, notification)
            isForeground = true
        } catch (_: RuntimeException) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        }
    }

    /** A location FGS launched while the app is visible can keep recording after the screen locks.
     *  A companion/boot launch in the background still requires Android's always-location grant. */
    private fun locationAccessAvailableNow(): Boolean {
        val always = Build.VERSION.SDK_INT < 29 ||
            checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (always) return true
        val process = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(process)
        return process.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(CHANNEL_ID, "Conexión con la moto", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Mantiene y recupera el enlace Bluetooth con la moto XPulse."
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle(if (ready) "Moto conectada" else "Conexión con XPulse activa")
                .setContentText(when {
                    rideRecording -> "Conducción libre guardándose en este teléfono."
                    ready && Build.VERSION.SDK_INT >= 29 &&
                        checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED ->
                        "Permite ubicación todo el tiempo para registrar viajes automáticos."
                    ready -> "La moto seguirá conectada con la pantalla apagada."
                    else -> label
                })
                .setContentIntent(openApp)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle(if (ready) "Moto conectada" else "Conexión con XPulse activa")
                .setContentText(when {
                    rideRecording -> "Conducción libre guardándose en este teléfono."
                    ready && Build.VERSION.SDK_INT >= 29 &&
                        checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED ->
                        "Permite ubicación todo el tiempo para registrar viajes automáticos."
                    ready -> "La moto seguirá conectada con la pantalla apagada."
                    else -> label
                })
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
        }
    }

    private fun updateNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        if (ready && address != null) manager.notify(NOTIFICATION_ID, notification())
        else {
            if (isForeground) stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
            manager.cancel(NOTIFICATION_ID)
        }
    }

    override fun onDestroy() {
        getSharedPreferences(SupabaseAccount.PREFS, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(sessionChanges)
        userStopped = true
        handler.removeCallbacksAndMessages(null)
        statusListeners.clear()
        if (::dashboard.isInitialized) dashboard.disconnect()
        runCatching { locationManager.removeUpdates(locationListener) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    companion object {
        const val ACTION_CONNECT = "mx.xpulse.rutas.action.CONNECT"
        const val ACTION_ENSURE = "mx.xpulse.rutas.action.ENSURE"
        const val ACTION_DISCONNECT = "mx.xpulse.rutas.action.DISCONNECT"
        const val ACTION_GUIDED_START = "mx.xpulse.rutas.action.GUIDED_START"
        const val ACTION_GUIDED_STOP = "mx.xpulse.rutas.action.GUIDED_STOP"
        const val EXTRA_ADDRESS = "device_address"
        const val PREFS = "xpulse_dashboard_service"
        const val KEY_ADDRESS = "device_address"
        internal fun hasSavedMotorcycle(context: android.content.Context): Boolean =
            context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString(KEY_ADDRESS, null) != null
        private const val KEY_EVER_CONNECTED = "ever_connected"
        private const val CHANNEL_ID = "dashboard_connection"
        private const val NOTIFICATION_ID = 42

        fun start(context: Context, action: String, address: String? = null) {
            if (SupabaseAccount.currentUserId(context) == null) return
            val intent = Intent(context, DashboardService::class.java).setAction(action)
            if (address != null) intent.putExtra(EXTRA_ADDRESS, address)
            context.startService(intent)
        }

        fun stop(context: Context) = start(context, ACTION_DISCONNECT)
        fun guided(context: Context, active: Boolean) =
            start(context, if (active) ACTION_GUIDED_START else ACTION_GUIDED_STOP)
    }

    private val preferences by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
}
