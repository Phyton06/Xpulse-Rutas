package mx.xpulse.rutas

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

internal enum class PermissionReason {
    PRECISE_LOCATION,
    NEARBY_DEVICES,
    CONNECTION_NOTIFICATIONS,
    BACKGROUND_LOCATION,
}

internal data class PermissionRationale(
    val title: String,
    val body: String,
    val primaryLabel: String,
    val secondaryLabel: String,
    val systemPromptLabel: String,
)

internal fun permissionRationale(reason: PermissionReason): PermissionRationale = when (reason) {
    PermissionReason.PRECISE_LOCATION -> PermissionRationale(
        title = "Tu ubicación para la ruta",
        body = "La ubicación precisa permite mostrar el origen y orientar las maniobras. Android solicitará el permiso; si no autorizas, XPulse no inventará tu posición.",
        primaryLabel = "Continuar",
        secondaryLabel = "Ahora no",
        systemPromptLabel = "A continuación, Android solicitará el permiso.",
    )
    PermissionReason.NEARBY_DEVICES -> PermissionRationale(
        title = "Encontrar tu moto",
        body = "El acceso a dispositivos cercanos permite buscar y vincular tu moto. Android muestra y controla la solicitud de Bluetooth.",
        primaryLabel = "Continuar",
        secondaryLabel = "Ahora no",
        systemPromptLabel = "A continuación, Android solicitará el permiso.",
    )
    PermissionReason.CONNECTION_NOTIFICATIONS -> PermissionRationale(
        title = "Conexión con la moto",
        body = "Android puede mostrar el enlace con tu moto en el panel de notificaciones. Esa notificación no confirma el GPS ni que el respaldo de rutas terminó.",
        primaryLabel = "Continuar",
        secondaryLabel = "Ahora no",
        systemPromptLabel = "A continuación, Android solicitará el permiso.",
    )
    PermissionReason.BACKGROUND_LOCATION -> PermissionRationale(
        title = "Registro automático",
        body = "Un registro iniciado desde XPulse puede continuar con la pantalla bloqueada si Android mantiene los permisos y el servicio. La ubicación todo el tiempo permite ciertos inicios desde segundo plano, como después de reiniciar; no garantiza que Android reanude siempre el registro.",
        primaryLabel = "Abrir ajustes",
        secondaryLabel = "Ahora no",
        systemPromptLabel = "Se abrirán los ajustes de Android.",
    )
}

internal const val CONNECTION_NOTIFICATION_PROMPTED_KEY = "connection_notification_prompted"

internal fun showConnectionNotificationRationale(
    activity: Activity,
    preferences: SharedPreferences,
    onContinue: () -> Unit,
    onSkip: () -> Unit,
): AlertDialog = PermissionRationaleDialog.show(
    activity,
    PermissionReason.CONNECTION_NOTIFICATIONS,
    onPrimary = {
        preferences.edit().putBoolean(CONNECTION_NOTIFICATION_PROMPTED_KEY, true).apply()
        onContinue()
    },
    onSecondary = {
        preferences.edit().putBoolean(CONNECTION_NOTIFICATION_PROMPTED_KEY, true).apply()
        onSkip()
    },
)

internal object PermissionRationaleDialog {
    private const val ACCENT = 0xFFD3A5A0.toInt()
    private const val SURFACE = 0xFF2B2A2D.toInt()
    private const val TEXT = 0xFFF5F5F5.toInt()
    private const val MUTED = 0xFFB8BBC2.toInt()

    fun show(
        activity: Activity,
        reason: PermissionReason,
        onPrimary: () -> Unit,
        onSecondary: () -> Unit = {},
    ): AlertDialog {
        val rationale = permissionRationale(reason)
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(24), activity.dp(12), activity.dp(24), activity.dp(8))
            background = GradientDrawable().apply {
                setColor(SURFACE)
                cornerRadius = activity.dp(24).toFloat()
                setStroke(activity.dp(1), 0xFF343840.toInt())
            }
        }
        content.addView(TextView(activity).apply {
            text = "PERMISO PENDIENTE"
            setTextColor(ACCENT)
            textSize = 12f
            letterSpacing = .12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, contentParams(bottom = 8))
        content.addView(TextView(activity).apply {
            text = rationale.title
            setTextColor(TEXT)
            textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, contentParams(bottom = 12))
        content.addView(TextView(activity).apply {
            text = rationale.body
            setTextColor(TEXT)
            textSize = 15f
            setLineSpacing(activity.dp(3).toFloat(), 1f)
            importantForAccessibility = TextView.IMPORTANT_FOR_ACCESSIBILITY_YES
        }, contentParams(bottom = 18))
        content.addView(TextView(activity).apply {
            text = rationale.systemPromptLabel
            setTextColor(MUTED)
            textSize = 13f
            setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
            background = GradientDrawable().apply {
                setColor(0xFF343236.toInt())
                cornerRadius = activity.dp(12).toFloat()
            }
        }, contentParams())

        // The system action buttons remain reachable when large text or a short viewport
        // makes the explanatory body taller than the available dialog area.
        val scrollableBody = android.widget.ScrollView(activity).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            addView(content)
        }
        val dialog = AlertDialog.Builder(activity)
            .setView(scrollableBody)
            .setPositiveButton(rationale.primaryLabel) { _, _ -> onPrimary() }
            .setNegativeButton(rationale.secondaryLabel) { _, _ -> onSecondary() }
            .create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            dialog.window?.setGravity(android.view.Gravity.BOTTOM)
            dialog.window?.setDimAmount(.42f)
            dialog.window?.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            dialog.window?.attributes = dialog.window!!.attributes.apply { gravity = android.view.Gravity.BOTTOM }
            val actions=dialog.getButton(AlertDialog.BUTTON_POSITIVE).parent as? android.view.View
            actions?.setBackgroundColor(SURFACE)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
                setTextColor(0xff252326.toInt());isAllCaps=false
                background=GradientDrawable().apply {setColor(0xffe1ddda.toInt());cornerRadius=activity.dp(24).toFloat()}
            }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(MUTED)
        }
        dialog.show()
        dialog.window?.setGravity(android.view.Gravity.BOTTOM)
        dialog.setCanceledOnTouchOutside(true)
        return dialog
    }

    private fun contentParams(bottom: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply {
        bottomMargin = 0.coerceAtLeast(bottom)
    }

    private fun Activity.dp(value: Int): Int = (value * resources.displayMetrics.density + .5f).toInt()
}
