package mx.xpulse.rutas

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import org.json.JSONArray
import org.json.JSONException

internal enum class BetaUpdateJobResult { COMPLETE, RETRY }

internal class BetaUpdateJobRun(private val stopExecutor: Executor = transportStopExecutor) {
    private enum class State { ACTIVE, PUBLISHING, CANCELLED }

    private val state = AtomicReference(State.ACTIVE)
    private val transport = AtomicReference<Transport?>(null)

    val isCancelled: Boolean get() = state.get() == State.CANCELLED

    // The caller checks for cancellation after registration, including when stop saw no transport yet.
    fun attachTransport(disconnect: () -> Unit): Transport = Transport(disconnect).also { transport.set(it) }

    fun closeTransport(value: Transport) {
        transport.compareAndSet(value, null)
        value.close()
    }

    fun cancel() {
        if (state.getAndSet(State.CANCELLED) == State.CANCELLED) return
        transport.getAndSet(null)?.let { active ->
            stopExecutor.execute {
                try {
                    active.disconnectForStop()
                } catch (_: RuntimeException) {
                    Log.w("BetaUpdateJob", "Unable to disconnect stopped updater transport")
                }
            }
        }
    }

    // Claiming publication is its linearization point. A winning publication finishes, but stop
    // can mark the run cancelled while it does I/O and prevents any subsequent publication.
    fun <T> publish(block: () -> T): T {
        ensureActive()
        if (!state.compareAndSet(State.ACTIVE, State.PUBLISHING)) {
            ensureActive()
            error("Beta update publication already in progress")
        }
        try {
            return block()
        } finally {
            state.compareAndSet(State.PUBLISHING, State.ACTIVE)
        }
    }

    fun ensureActive() {
        if (isCancelled || Thread.currentThread().isInterrupted) throw CancellationException("Updater job stopped")
    }

    internal class Transport(private val disconnect: () -> Unit) {
        private var closed = false

        @Synchronized
        fun disconnectForStop() {
            if (!closed) disconnect()
        }

        // The worker still closes its request: a stop may have disconnected before it opened.
        @Synchronized
        fun close() {
            closed = true
            disconnect()
        }
    }

    private companion object {
        val transportStopExecutor = Executors.newSingleThreadExecutor { task ->
            Thread(task, "xpulse-beta-stop").apply { isDaemon = true }
        }
    }
}

internal class BetaUpdateJobService : JobService() {
    private val running = ConcurrentHashMap<Int, BetaUpdateJobRun>()

    override fun onStartJob(params: JobParameters): Boolean {
        val run = BetaUpdateJobRun()
        if (running.putIfAbsent(params.jobId, run) != null) {
            jobFinished(params, true)
            return false
        }
        executor.execute {
            var shouldRetry = false
            try {
                run.ensureActive()
                val network = params.network ?: throw IOException("No validated update network")
                val connectivity = getSystemService(ConnectivityManager::class.java)
                val capabilities = connectivity?.getNetworkCapabilities(network)
                shouldRetry = if (capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true) {
                    true
                } else {
                    GitHubBetaUpdater(applicationContext).checkAndDownload(network, run) == BetaUpdateJobResult.RETRY
                }
            } catch (_: CancellationException) {
                shouldRetry = false
            } catch (_: IOException) {
                shouldRetry = !run.isCancelled
            } catch (_: Exception) {
                Log.w(TAG, "Beta update check failed; periodic check remains scheduled")
                shouldRetry = false
            } finally {
                mainExecutor.execute {
                    if (running.remove(params.jobId, run) && !run.isCancelled) {
                        jobFinished(params, shouldRetry)
                    }
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val run = running[params.jobId] ?: return false
        run.cancel()
        running.remove(params.jobId, run)
        return true
    }

    private companion object {
        const val TAG = "BetaUpdateJob"
        val executor = Executors.newSingleThreadExecutor { task ->
            Thread(task, "xpulse-beta-update").apply { isDaemon = true }
        }
    }
}


internal data class PendingBetaUpdate(
    val file: File,
    val versionName: String,
    val versionCode: Long,
    val sha256: String,
) {
    val identityPath: String get() = "/$versionName/$versionCode/$sha256"
}

internal object BetaUpdateStorage {
    private const val PREFERENCES = "xpulse_beta_update"
    private const val LAST_CHECK_KEY = "last_check_at"
    private const val VERSION_KEY = "pending_version"
    private const val VERSION_CODE_KEY = "pending_version_code"
    private const val SHA256_KEY = "pending_sha256"
    private const val DIRECTORY = "verified-beta-updates"
    private val versionPattern = Regex("\\d+\\.\\d+\\.\\d+-beta\\.\\d+")

    fun lastCheckAt(context: Context): Long = preferences(context).getLong(LAST_CHECK_KEY, 0L)

    fun recordCheck(context: Context, checkedAt: Long) {
        preferences(context).edit().putLong(LAST_CHECK_KEY, checkedAt).apply()
    }

    fun directory(context: Context): File = File(context.noBackupFilesDir, DIRECTORY)

    fun pending(context: Context): PendingBetaUpdate? {
        val values = preferences(context).all
        val version = values[VERSION_KEY] as? String ?: return null
        if (!versionPattern.matches(version)) return null
        val versionCode = values[VERSION_CODE_KEY] as? Long ?: return null
        val digest = values[SHA256_KEY] as? String ?: return null
        if (versionCode <= 0 || !digest.matches(Regex("[0-9a-f]{64}"))) return null
        val directory = directory(context)
        val file = File(directory, "xpulse-rutas-$version.apk")
        val attributes = try {
            Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
        } catch (_: NoSuchFileException) {
            return null
        }
        if (!attributes.isRegularFile || attributes.size() <= 0L) return null
        if (file.canonicalFile.parentFile != directory.canonicalFile) return null
        return PendingBetaUpdate(file, version, versionCode, digest)
    }

    @Synchronized
    fun promote(
        context: Context,
        downloadedFile: File,
        versionName: String,
        versionCode: Long,
        sha256: String,
    ): PendingBetaUpdate? {
        if (!versionPattern.matches(versionName) || versionCode <= 0 || !sha256.matches(Regex("[0-9a-f]{64}"))) return null
        val directory = directory(context)
        if (!directory.exists() && !directory.mkdirs()) return null
        val previous = pending(context)
        val target = File(directory, "xpulse-rutas-$versionName.apk")
        if (previous?.file == target || !downloadedFile.renameTo(target)) return null
        val saved = preferences(context).edit()
            .putString(VERSION_KEY, versionName)
            .putLong(VERSION_CODE_KEY, versionCode)
            .putString(SHA256_KEY, sha256)
            .commit()
        if (!saved) {
            target.delete()
            return null
        }
        previous?.file?.delete()
        return PendingBetaUpdate(target, versionName, versionCode, sha256)
    }

    @Synchronized
    fun clear(context: Context, expected: PendingBetaUpdate) {
        if (pending(context) != expected) return
        expected.file.delete()
        preferences(context).edit()
            .remove(VERSION_KEY)
            .remove(VERSION_CODE_KEY)
            .remove(SHA256_KEY)
            .commit()
    }

    @Synchronized
    fun postIfCurrent(context: Context, expected: PendingBetaUpdate, post: () -> Unit) {
        if (pending(context) == expected) post()
    }

    private fun preferences(context: Context) = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}

internal object BetaUpdateApkVerifier {
    fun inspect(context: Context, apkFile: File): BetaApkMetadata? = inspect(context, apkFile, retryUnreadableArchive = false)

    private fun inspect(context: Context, apkFile: File, retryUnreadableArchive: Boolean): BetaApkMetadata? {
        if (!hasValidApkSize(apkFile)) return null
        val packageInfo = context.packageManager.getPackageArchiveInfo(
            apkFile.absolutePath,
            PackageManager.GET_SIGNING_CERTIFICATES,
        )
        if (packageInfo == null) {
            // Android does not distinguish parsing failure from I/O here. A retained APK whose
            // digest still matches has already passed this check, so retry rather than clear it.
            if (retryUnreadableArchive) throw IOException("Unable to read retained APK metadata")
            return null
        }
        val signers = packageInfo.signingInfo?.apkContentsSigners
            ?.mapTo(linkedSetOf(), ::signatureSha256)
            .orEmpty()
        if (signers.isEmpty()) return null
        val minSdkVersion = packageInfo.applicationInfo?.minSdkVersion ?: return null
        return BetaApkMetadata(
            packageName = packageInfo.packageName,
            versionName = packageInfo.versionName,
            versionCode = packageInfo.longVersionCode,
            signingCertificateSha256 = signers,
            minSdkVersion = minSdkVersion,
        )
    }

    fun installed(context: Context): InstalledBetaApp? {
        val packageInfo = try {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        val signers = packageInfo.signingInfo?.apkContentsSigners
            ?.mapTo(linkedSetOf(), ::signatureSha256)
            .orEmpty()
        if (signers.isEmpty()) return null
        return InstalledBetaApp(packageInfo.versionName, packageInfo.longVersionCode, signers)
    }

    fun verifyPending(
        context: Context,
        pending: PendingBetaUpdate,
        checkpoint: () -> Unit = {},
        retryUnreadableArchive: Boolean = false,
    ): Boolean {
        if (!hasValidApkSize(pending.file)) return false
        val matchesDigest = BetaUpdatePolicy.matchesSha256(pending.file.inputStream(), pending.sha256, checkpoint)
        if (!matchesDigest) return false
        checkpoint()
        val apk = inspect(context, pending.file, retryUnreadableArchive) ?: return false
        checkpoint()
        val installed = installed(context) ?: return false
        return apk.versionCode == pending.versionCode &&
            BetaUpdatePolicy.isCompatibleApk(
                pending.versionName,
                context.packageName,
                installed.versionCode,
                installed.signingCertificateSha256,
                apk,
                Build.VERSION.SDK_INT,
            )
    }

    private fun hasValidApkSize(file: File): Boolean {
        val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
        return attributes.isRegularFile && attributes.size() in 1..GitHubBetaUpdater.MAX_APK_BYTES
    }

    private fun signatureSha256(signature: Signature): String = BetaUpdatePolicy.sha256Hex(signature.toByteArray())
}

internal data class InstalledBetaApp(
    val versionName: String?,
    val versionCode: Long,
    val signingCertificateSha256: Set<String>,
)

internal fun checkWithPendingBetaUpdate(
    run: BetaUpdateJobRun,
    lookup: () -> PendingBetaUpdate?,
    verify: (PendingBetaUpdate) -> Boolean,
    clear: (PendingBetaUpdate) -> Unit,
    notify: (PendingBetaUpdate) -> Unit,
    checkReleases: (PendingBetaUpdate?) -> BetaUpdateJobResult,
): BetaUpdateJobResult {
    run.ensureActive()
    val pending: PendingBetaUpdate?
    val retained = try {
        pending = lookup()
        pending?.takeIf(verify)
    } catch (_: IOException) {
        // A failed read says nothing about the verified offer. Do not clear it or run the throttle.
        run.ensureActive()
        return BetaUpdateJobResult.RETRY
    }
    if (pending != null && retained == null) run.publish { clear(pending) }
    if (retained != null) run.publish { notify(retained) }
    return checkReleases(retained)
}

internal class GitHubBetaUpdater(private val context: Context) {
    fun checkAndDownload(network: Network, run: BetaUpdateJobRun): BetaUpdateJobResult = checkWithPendingBetaUpdate(
        run,
        lookup = { BetaUpdateStorage.pending(context) },
        verify = { BetaUpdateApkVerifier.verifyPending(context, it, run::ensureActive, retryUnreadableArchive = true) },
        clear = { BetaUpdateStorage.clear(context, it) },
        notify = { BetaUpdateNotifications.post(context, it) },
    ) { retained -> checkReleases(network, run, retained) }

    private fun checkReleases(network: Network, run: BetaUpdateJobRun, retained: PendingBetaUpdate?): BetaUpdateJobResult {
        val elapsed = System.currentTimeMillis() - BetaUpdateStorage.lastCheckAt(context)
        if (elapsed in 0L until CHECK_INTERVAL_MS) return BetaUpdateJobResult.COMPLETE
        val releases = try {
            fetchReleases(network, run)
        } catch (_: RejectedUpdateResponse) {
            return recordCompletedCheck(run)
        } catch (_: JSONException) {
            return recordCompletedCheck(run)
        }
        val installed = BetaUpdateApkVerifier.installed(context) ?: return BetaUpdateJobResult.RETRY
        val candidates = BetaUpdatePolicy.orderedCandidates(releases, installed.versionName, retained?.versionName)
        var retry = false
        for (candidate in candidates) {
            run.ensureActive()
            try {
                if (downloadCandidate(network, run, candidate, installed, retained)) break
            } catch (_: RejectedUpdateResponse) {
                // A permanently unavailable or malformed asset does not hide the next candidate.
            } catch (_: IOException) {
                run.ensureActive()
                // Keep looking, but do not throttle the retry of an unresolved higher-priority release.
                retry = true
            }
        }
        return if (retry) BetaUpdateJobResult.RETRY else recordCompletedCheck(run)
    }

    private fun downloadCandidate(
        network: Network,
        run: BetaUpdateJobRun,
        candidate: BetaUpdateCandidate,
        installed: InstalledBetaApp,
        retained: PendingBetaUpdate?,
    ): Boolean {
        if (candidate.apk.size != null && candidate.apk.size !in 1..MAX_APK_BYTES) return false
        if (candidate.checksum.size != null && candidate.checksum.size !in 1..MAX_CHECKSUM_BYTES) return false
        val checksumBytes = requestBytes(
            network,
            candidate.checksum.downloadUrl,
            accept = "application/octet-stream",
            maxBytes = MAX_CHECKSUM_BYTES,
            allowedInitialHosts = RELEASE_ASSET_HOSTS,
            allowedRedirectHosts = RELEASE_REDIRECT_HOSTS,
            run = run,
        )
        val expectedDigest = BetaUpdatePolicy.parseSha256(String(checksumBytes, Charsets.UTF_8)) ?: return false
        run.ensureActive()
        val directory = BetaUpdateStorage.directory(context)
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Unable to create update directory")
        val temporary = File.createTempFile("download-", ".apk", directory)
        try {
            downloadApk(network, candidate.apk.downloadUrl, temporary, candidate.apk.size, run)
            if (!BetaUpdatePolicy.matchesSha256(temporary.inputStream(), expectedDigest, run::ensureActive)) return false
            run.ensureActive()
            val apk = BetaUpdateApkVerifier.inspect(context, temporary) ?: return false
            run.ensureActive()
            if (!BetaUpdatePolicy.isCompatibleApk(
                    candidate,
                    context.packageName,
                    installed.versionCode,
                    installed.signingCertificateSha256,
                    apk,
                    Build.VERSION.SDK_INT,
                    retainedVersionCode = retained?.versionCode ?: installed.versionCode,
                )
            ) return false

            return run.publish {
                val verified = BetaUpdateStorage.promote(
                    context, temporary, candidate.versionName, apk.versionCode, expectedDigest,
                ) ?: throw IOException("Unable to store verified update")
                BetaUpdateNotifications.post(context, verified)
                true
            }
        } finally {
            temporary.delete()
        }
    }

    private fun recordCompletedCheck(run: BetaUpdateJobRun): BetaUpdateJobResult = run.publish {
        BetaUpdateStorage.recordCheck(context, System.currentTimeMillis())
        BetaUpdateJobResult.COMPLETE
    }

    private fun fetchReleases(network: Network, run: BetaUpdateJobRun): List<BetaRelease> {
        val bytes = requestBytes(
            network,
            RELEASES_URL,
            accept = "application/vnd.github+json",
            maxBytes = MAX_API_BYTES,
            allowedInitialHosts = API_HOSTS,
            allowedRedirectHosts = API_HOSTS,
            run = run,
        )
        val json = JSONArray(String(bytes, Charsets.UTF_8))
        return buildList(json.length()) {
            for (index in 0 until json.length()) {
                val release = json.optJSONObject(index) ?: continue
                val assets = release.optJSONArray("assets") ?: JSONArray()
                add(
                    BetaRelease(
                        tagName = release.optString("tag_name"),
                        draft = release.optBoolean("draft", true),
                        prerelease = release.optBoolean("prerelease", false),
                        publishedAt = release.optString("published_at"),
                        assets = buildList(assets.length()) {
                            for (assetIndex in 0 until assets.length()) {
                                val asset = assets.optJSONObject(assetIndex) ?: continue
                                add(
                                    BetaReleaseAsset(
                                        name = asset.optString("name"),
                                        downloadUrl = asset.optString("browser_download_url"),
                                        size = asset.optLong("size", -1L).takeIf { it >= 0L },
                                    ),
                                )
                            }
                        },
                    ),
                )
            }
        }
    }

    private fun requestBytes(
        network: Network,
        initialUrl: String,
        accept: String,
        maxBytes: Long,
        allowedInitialHosts: Set<String>,
        allowedRedirectHosts: Set<String>,
        run: BetaUpdateJobRun,
    ): ByteArray {
        return withResponse(network, initialUrl, accept, allowedInitialHosts, allowedRedirectHosts, run) { connection ->
            val size = connection.contentLengthLong
            if (size > maxBytes) throw RejectedUpdateResponse("Updater response exceeded size limit")
            connection.inputStream.use { input -> readBounded(input, maxBytes, run) }
        }
    }

    private fun downloadApk(
        network: Network,
        url: String,
        destination: File,
        expectedLength: Long?,
        run: BetaUpdateJobRun,
    ) {
        withResponse(network, url, "application/vnd.android.package-archive", RELEASE_ASSET_HOSTS, RELEASE_REDIRECT_HOSTS, run) { connection ->
            val length = connection.contentLengthLong
            if (length == 0L || length > MAX_APK_BYTES || (expectedLength != null && length >= 0L && length != expectedLength)) {
                throw RejectedUpdateResponse("APK response has an invalid size")
            }
            var total = 0L
            connection.inputStream.use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        run.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        total += count
                        if (total > MAX_APK_BYTES || (expectedLength != null && total > expectedLength)) {
                            throw RejectedUpdateResponse("APK exceeded declared size")
                        }
                        output.write(buffer, 0, count)
                    }
                    run.ensureActive()
                    if (length >= 0L && total != length) throw IOException("APK download was incomplete")
                    if (total == 0L || (expectedLength != null && total != expectedLength)) {
                        throw RejectedUpdateResponse("APK has an invalid size")
                    }
                    output.fd.sync()
                }
            }
        }
    }

    private fun <T> withResponse(
        network: Network,
        initialUrl: String,
        accept: String,
        allowedInitialHosts: Set<String>,
        allowedRedirectHosts: Set<String>,
        run: BetaUpdateJobRun,
        consume: (HttpsURLConnection) -> T,
    ): T {
        var current = initialUrl
        for (redirectCount in 0..MAX_REDIRECTS) {
            run.ensureActive()
            val hosts = if (redirectCount == 0) allowedInitialHosts else allowedRedirectHosts
            if (!BetaUpdatePolicy.isTrustedDownloadUrl(current, hosts)) {
                throw RejectedUpdateResponse("Updater URL authority was not allowed")
            }
            val url = URI(current).toURL()
            val connection = network.openConnection(url) as? HttpsURLConnection
                ?: throw RejectedUpdateResponse("Updater requires HTTPS")
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.useCaches = false
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("User-Agent", USER_AGENT)
            if (url.host.equals("api.github.com", ignoreCase = true)) {
                connection.setRequestProperty("X-GitHub-Api-Version", GITHUB_API_VERSION)
            }
            val transport = run.attachTransport(connection::disconnect)
            try {
                run.ensureActive()
                val status = connection.responseCode
                if (status in REDIRECT_STATUS_CODES) {
                    if (redirectCount == MAX_REDIRECTS) throw RejectedUpdateResponse("Too many updater redirects")
                    val location = connection.getHeaderField("Location")
                        ?: throw RejectedUpdateResponse("Missing redirect target")
                    current = BetaUpdatePolicy.resolveDownloadRedirect(current, location, allowedRedirectHosts)
                        ?: throw RejectedUpdateResponse("Invalid redirect target")
                    continue
                }
                val rateLimited = status == 403 && (connection.getHeaderField("X-RateLimit-Remaining") == "0" ||
                    connection.getHeaderField("Retry-After") != null)
                if (status < 0 || BetaUpdatePolicy.isRetryableHttpStatus(status, rateLimited)) {
                    throw IOException("Transient GitHub response: $status")
                }
                if (status != HttpURLConnection.HTTP_OK) throw RejectedUpdateResponse("GitHub response rejected: $status")
                run.ensureActive()
                return consume(connection)
            } finally {
                run.closeTransport(transport)
            }
        }
        throw RejectedUpdateResponse("Updater redirect limit exceeded")
    }

    private fun readBounded(input: java.io.InputStream, maxBytes: Long, run: BetaUpdateJobRun): ByteArray {
        val output = ByteArrayOutputStream(minOf(maxBytes, 32 * 1024L).toInt())
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            run.ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            total += count
            if (total > maxBytes) throw RejectedUpdateResponse("Updater response exceeded size limit")
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private class RejectedUpdateResponse(message: String) : IOException(message)

    internal companion object {
        private val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)
        const val MAX_APK_BYTES = 250L * 1024 * 1024
        const val CHECK_INTERVAL_MS = 12L * 60 * 60 * 1_000
        const val MAX_API_BYTES = 1L * 1024 * 1024
        const val MAX_CHECKSUM_BYTES = 4L * 1024
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val MAX_REDIRECTS = 4
        const val GITHUB_API_VERSION = "2022-11-28"
        const val USER_AGENT = "XPulse-Rutas-Android-Updater"
        const val RELEASES_URL = "https://api.github.com/repos/Phyton06/Xpulse-Rutas/releases?per_page=100"
        val API_HOSTS = setOf("api.github.com")
        val RELEASE_ASSET_HOSTS = setOf("github.com")
        val RELEASE_REDIRECT_HOSTS = setOf(
            "github.com",
            "release-assets.githubusercontent.com",
            "objects.githubusercontent.com",
            "github-production-release-asset-2e65be.s3.amazonaws.com",
        )
    }
}

internal object BetaUpdateNotifications {
    private const val CHANNEL_ID = "xpulse_beta_updates"
    private const val NOTIFICATION_ID = 41_083
    private val startupExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "xpulse-beta-notification").apply { isDaemon = true }
    }

    fun showPending(context: Context) {
        val appContext = context.applicationContext
        startupExecutor.execute {
            try {
                BetaUpdateStorage.pending(appContext)?.let { post(appContext, it) }
            } catch (_: IOException) {
                Log.w("BetaUpdateNotifications", "Pending beta update could not be read")
            }
        }
    }

    fun post(context: Context, pending: PendingBetaUpdate) {
        BetaUpdateStorage.postIfCurrent(context, pending) {
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return@postIfCurrent
            val manager = context.getSystemService(NotificationManager::class.java) ?: return@postIfCurrent
            if (!manager.areNotificationsEnabled()) return@postIfCurrent
            if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Actualizaciones de XPulse Rutas", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "Avisos cuando se descarga una nueva versión beta."
                    },
                )
            }
            val intent = Intent(context, BetaUpdateInstallActivity::class.java)
                .setAction(BetaUpdateInstallActivity.ACTION_INSTALL)
                .setData(Uri.parse("xpulse-update://install${pending.identityPath}"))
            val pendingIntent = PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.xpulse_icon_final)
                .setContentTitle("Actualización beta disponible")
                .setContentText("La versión ${pending.versionName} se descargó. Toca para revisar e instalar.")
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pendingIntent)
                .build()
            manager.notify(NOTIFICATION_ID, notification)
        }
    }
}
