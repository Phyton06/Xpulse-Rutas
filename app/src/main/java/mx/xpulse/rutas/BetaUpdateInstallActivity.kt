package mx.xpulse.rutas

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.Executors

@Suppress("DEPRECATION") // Activity results and the retained flow use the platform Activity APIs.
internal class BetaUpdateInstallActivity : Activity() {
    private var flow: InstallFlow? = null
    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent?.action) {
            ACTION_INSTALL_RESULT -> handleInstallResult(intent)
            ACTION_INSTALL -> {
                val offeredPath = intent.data?.takeIf { it.scheme == "xpulse-update" && it.host == "install" }?.path
                if (offeredPath == null) {
                    finish()
                    return
                }
                flow = lastNonConfigurationInstance as? InstallFlow ?: InstallFlow(
                    applicationContext,
                    offeredPath,
                    savedInstanceState?.getString(STEP_KEY),
                )
            }
            else -> finish()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isFinishing) flow?.let {
            it.onChange = ::render
            render(it)
        }
    }

    override fun onPause() {
        flow?.onChange = null
        dismissDialog()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        flow?.let { outState.putString(STEP_KEY, it.step.name) }
    }

    override fun onRetainNonConfigurationInstance(): Any? = flow

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_INSTALL_RESULT) {
            flow?.onChange = null
            flow = null
            dismissDialog()
            setIntent(intent)
            handleInstallResult(intent)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val current = flow ?: return
        if (requestCode != INSTALL_PERMISSION_REQUEST || current.step != Step.SETTINGS) return
        if (packageManager.canRequestPackageInstalls()) {
            current.stage()
        } else {
            notifyAndFinish("No se autorizó la instalación de esta fuente.")
        }
    }

    private fun render(current: InstallFlow) {
        if (isFinishing) return
        dismissDialog()
        when (current.step) {
            Step.CONFIRM -> {
                val versionName = current.verifiedVersionName ?: return
                dialog = AlertDialog.Builder(this)
                    .setTitle("Actualización de XPulse Rutas")
                    .setMessage("La versión $versionName se verificó. Android te pedirá confirmar la instalación.")
                    .setNegativeButton("Ahora no") { _, _ -> finish() }
                    .setPositiveButton("Continuar") { _, _ -> requestPermissionOrStage(current) }
                    .setOnCancelListener { finish() }
                    .show()
            }
            Step.UNAVAILABLE -> {
                dialog = AlertDialog.Builder(this)
                    .setTitle("Actualización no disponible")
                    .setMessage("El APK ya no está disponible o no superó las verificaciones de seguridad. No se instalará.")
                    .setPositiveButton("Cerrar") { _, _ -> finish() }
                    .setOnCancelListener { finish() }
                    .show()
            }
            Step.FAILED -> notifyAndFinish("No se pudo iniciar el instalador de Android.")
            Step.COMMITTED -> finish()
            Step.CHECKING, Step.SETTINGS, Step.STAGING -> Unit
        }
    }

    private fun requestPermissionOrStage(current: InstallFlow) {
        if (current.step != Step.CONFIRM) return
        if (packageManager.canRequestPackageInstalls()) {
            current.stage()
        } else {
            current.waitForSettings()
            try {
                startActivityForResult(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")),
                    INSTALL_PERMISSION_REQUEST,
                )
            } catch (_: Exception) {
                notifyAndFinish("Abre la configuración de XPulse Rutas para permitir instalaciones.")
            }
        }
    }

    private fun handleInstallResult(result: Intent) {
        when (result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation = result.getParcelableExtra(Intent.EXTRA_INTENT) as? Intent
                if (confirmation == null || runCatching { startActivity(confirmation) }.isFailure) {
                    notifyAndFinish("Android no pudo abrir la confirmación de instalación.")
                    return
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                val context = applicationContext
                val installedPath = result.data?.path?.removePrefix("/")?.dropWhile { it != '/' }
                worker.execute {
                    runCatching {
                        val pending = BetaUpdateStorage.pending(context)
                        if (pending != null && installedPath == pending.identityPath) {
                            BetaUpdateStorage.clear(context, pending)
                        }
                    }
                }
                notifyAndFinish("XPulse Rutas se actualizó correctamente.")
                return
            }
            else -> {
                notifyAndFinish("La actualización no se instaló.")
                return
            }
        }
        finish()
    }

    private fun notifyAndFinish(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun dismissDialog() {
        dialog?.dismiss()
        dialog = null
    }

    private enum class Step { CHECKING, CONFIRM, SETTINGS, STAGING, UNAVAILABLE, FAILED, COMMITTED }

    // Retained only across configuration changes. The worker uses app context, never the Activity.
    private class InstallFlow(private val context: Context, private val offeredPath: String, savedStep: String?) {
        var onChange: ((InstallFlow) -> Unit)? = null
        var verifiedVersionName: String? = null
            private set
        var step = when (savedStep) {
            Step.SETTINGS.name -> Step.SETTINGS
            Step.COMMITTED.name -> Step.COMMITTED
            // After process death, do not replay a potentially already committed session.
            Step.STAGING.name, Step.FAILED.name -> Step.FAILED
            Step.UNAVAILABLE.name -> Step.UNAVAILABLE
            else -> Step.CHECKING
        }
            private set

        init {
            if (step == Step.CHECKING) worker.execute {
                val verified = runCatching { verifiedOffer() }.getOrNull()
                main.post {
                    verifiedVersionName = verified?.versionName
                    moveTo(if (verified == null) Step.UNAVAILABLE else Step.CONFIRM)
                }
            }
        }

        fun waitForSettings() = moveTo(Step.SETTINGS)

        fun stage() {
            if (step != Step.CONFIRM && step != Step.SETTINGS) return
            moveTo(Step.STAGING)
            worker.execute {
                val result = try {
                    val pending = verifiedOffer()
                    if (pending == null) Step.UNAVAILABLE else {
                        commitSession(context, pending)
                        Step.COMMITTED
                    }
                } catch (_: Exception) {
                    Step.FAILED
                }
                main.post { moveTo(result) }
            }
        }

        private fun verifiedOffer(): PendingBetaUpdate? = BetaUpdateStorage.pending(context)?.takeIf {
            it.identityPath == offeredPath && BetaUpdateApkVerifier.verifyPending(context, it)
        }

        private fun moveTo(next: Step) {
            step = next
            onChange?.invoke(this)
        }
    }

    companion object {
        const val ACTION_INSTALL = "mx.xpulse.rutas.action.INSTALL_BETA_UPDATE"
        const val ACTION_INSTALL_RESULT = "mx.xpulse.rutas.action.BETA_INSTALL_RESULT"
        private const val STEP_KEY = "beta_install_step"
        private const val INSTALL_PERMISSION_REQUEST = 41_084
        private val main = Handler(Looper.getMainLooper())
        private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "xpulse-beta-install") }

        private fun commitSession(context: Context, verified: PendingBetaUpdate) {
            val installer = context.packageManager.packageInstaller
            val size = verified.file.length()
            if (size !in 1..GitHubBetaUpdater.MAX_APK_BYTES) throw IOException("APK size changed")
            val parameters = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(size)
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
            val sessionId = installer.createSession(parameters)
            var committed = false
            try {
                installer.openSession(sessionId).use { session ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    DigestInputStream(verified.file.inputStream(), digest).use { input ->
                        session.openWrite("xpulse-rutas.apk", 0L, size).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > size) throw IOException("APK size changed")
                                output.write(buffer, 0, count)
                            }
                            val expected = verified.sha256.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                            if (total != size || !MessageDigest.isEqual(digest.digest(), expected)) {
                                throw IOException("APK changed before staging")
                            }
                            session.fsync(output)
                        }
                    }
                    val resultIntent = Intent(context, BetaUpdateInstallActivity::class.java)
                        .setAction(ACTION_INSTALL_RESULT)
                        .setData(Uri.parse("xpulse-update://install-result/$sessionId${verified.identityPath}"))
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    val result = PendingIntent.getActivity(context, sessionId, resultIntent, PendingIntent.FLAG_MUTABLE)
                    session.commit(result.intentSender)
                    committed = true
                }
            } finally {
                if (!committed) runCatching { installer.abandonSession(sessionId) }
            }
        }
    }
}
