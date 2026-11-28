package mx.xpulse.rutas

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt

/** Controls only the app-owned sync presentation; Google account selection remains system-owned. */
internal class AccountSheetController(
    private val message: TextView,
    private val syncButton: TextView,
) {
    var state: AccountSyncState = AccountSyncState.READY
        private set

    fun setState(next: AccountSyncState) {
        state = next
        val content = accountSyncContent(next)
        message.text = content.message
        syncButton.text = content.actionLabel
        syncButton.isEnabled = content.canRetry
        syncButton.alpha = if (content.canRetry) 1f else .62f
    }

    fun requestSync(start: (AccountSheetController) -> Unit) {
        if (!accountSyncContent(state).canRetry) return
        setState(AccountSyncState.SYNCING)
        start(this)
    }
}

/** App-owned account actions. The actual Google account selector remains system-owned. */
internal fun showGarageAccount(
    activity: Activity,
    email: String?,
    sync: (AccountSheetController) -> Unit,
    signOut: () -> Boolean,
    initialState: AccountSyncState = AccountSyncState.READY,
): AccountSheetController {
    val dialog = Dialog(activity)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    fun dp(value: Int) = (activity.resources.displayMetrics.density * value).roundToInt()
    fun pill(fill: Int, radius: Int) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(radius).toFloat() }
    val white = Color.WHITE
    val silver = 0xffc7c7c9.toInt()
    val red = 0xffd3a5a0.toInt()
    fun copy(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(activity).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    val panel = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(20), dp(24), dp(18))
        background = pill(0xff2b2a2d.toInt(), 32)
    }
    val handle = View(activity).apply { background = pill(0xff56565a.toInt(), 4) }
    panel.addView(handle, LinearLayout.LayoutParams(dp(36),dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin=dp(20) })
    panel.addView(copy("CUENTA Y RESPALDO", 11, red, true).apply { letterSpacing = .12f })
    panel.addView(copy("Mi cuenta", 29, white, true))
    email?.takeIf { it.isNotBlank() }?.let { panel.addView(copy(it, 16, white).apply { setPadding(0, dp(8), 0, 0) }) }
    panel.addView(copy("Tus rutas se guardan en el teléfono y se respaldan cuando hay Internet.", 14, silver).apply { setPadding(0,dp(6),0,0) })
    val syncMessage = copy("", 14, silver).apply {
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = pill(0xff343236.toInt(), 16)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    panel.addView(syncMessage, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
    fun action(title: String, fill: Int, foreground: Int, closeDialog: Boolean = true, callback: () -> Unit) = copy(title, 15, foreground, true).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); isFocusable = true
        background = RippleDrawable(ColorStateList.valueOf(0x33000000), pill(fill, 28), null)
        setOnClickListener { if (closeDialog) dialog.dismiss(); callback() }
    }
    val syncButton = action("Sincronizar", 0xffe1ddda.toInt(), 0xff252326.toInt(), closeDialog = false) {}
    panel.addView(syncButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
    val secondary = LinearLayout(activity)
    secondary.addView(action("Volver", Color.TRANSPARENT, silver, callback = {}), LinearLayout.LayoutParams(0,-2,1f))
    val signOutButton = action("Cerrar sesión", Color.TRANSPARENT, red, closeDialog = false) {}
    signOutButton.setOnClickListener { if (signOut()) dialog.dismiss() }
    secondary.addView(signOutButton, LinearLayout.LayoutParams(0,-2,1f))
    panel.addView(secondary,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(6) })
    dialog.setContentView(ScrollView(activity).apply { addView(panel) })
    dialog.setCanceledOnTouchOutside(true)
    val controller = AccountSheetController(syncMessage, syncButton)
    controller.setState(initialState)
    syncButton.setOnClickListener { controller.requestSync(sync) }
    dialog.setOnShowListener {
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); setGravity(Gravity.BOTTOM)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            setDimAmount(.42f); navigationBarColor = Color.BLACK
            if (android.os.Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(true)
        }
    }
    dialog.show()
    return controller
}
