package mx.xpulse.rutas

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.content.Context
import kotlin.math.roundToInt

/** Native, scrollable garage scene driven only by stored motorcycle identity and live service state. */
internal class MotorcycleScreen(
    context: Context,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onRename: () -> Unit,
    onAndroidAssociation: () -> Unit,
    onReplace: () -> Unit,
    onHistory: () -> Unit,
) : ScrollView(context) {
    private val white = Color.WHITE
    private val muted = 0xffc7c7c9.toInt()
    private val accent = 0xffd3a5a0.toInt()
    private val surface = 0xff2b2a2d.toInt()
    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
    private fun cardBackground() = GradientDrawable().apply {
        setColor(surface); cornerRadius = dp(24).toFloat(); setStroke(dp(1), 0xff303033.toInt())
    }
    private fun label(value: String, size: Int, color: Int = white, bold: Boolean = false) = TextView(context).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private fun primaryAction(value: String, callback: () -> Unit) = label(value, 15, 0xff252326.toInt(), true).apply {
        gravity = Gravity.CENTER; minHeight = dp(50); isFocusable = true
        background = RippleDrawable(ColorStateList.valueOf(0x33ffffff),
            GradientDrawable().apply { setColor(0xffe1ddda.toInt()); cornerRadius = dp(25).toFloat() }, null)
        setOnClickListener { callback() }
    }
    private fun secondaryAction(value: String, callback: () -> Unit) = label(value, 14, muted, true).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); isFocusable = true
        background = RippleDrawable(ColorStateList.valueOf(0x33ffffff),
            GradientDrawable().apply { setColor(0xff414043.toInt()); cornerRadius = dp(24).toFloat() }, null)
        setOnClickListener { callback() }
    }
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(22), dp(18), dp(22), dp(26))
    }
    private val bikeName = label("Sin moto registrada", 24, white, true)
    private val linkStatus = label("Sin moto registrada", 16, muted, true)
    private val recordingStatus = label("Conducción libre", 20, white, true)
    private val recordingDetail = label("", 14, muted)
    private val feedback = label("", 14, white)
    private val associationButton = secondaryAction("Vincular con Android", onAndroidAssociation)
    private val renameButton = secondaryAction("Cambiar nombre", onRename)
    private val replaceButton = secondaryAction("Cambiar moto", onReplace)

    private val title = label("Mi moto", 16, white, true)
    private val stateTitle = label("Mi XPulse", 30, white, true)
    private val registration = panel()
    private val ride = panel()
    private val register = primaryAction("Registrar moto", onSearch)
    private val scanning = secondaryAction("Buscar moto", onSearch)
    private val historyAction = secondaryAction("Abrir Historial", onHistory)

    private fun panel() = LinearLayout(context).apply {
        orientation=LinearLayout.VERTICAL; setPadding(dp(18),dp(14),dp(18),dp(14));background=cardBackground()
    }
    private fun pair(parent:LinearLayout, name:String, value:TextView) {
        val row=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(48) }
        row.addView(label(name,14,muted),LinearLayout.LayoutParams(0,-2,1f));row.addView(value);parent.addView(row)
    }
    init {
        setBackgroundColor(0xff1a1a1c.toInt());isFillViewport=true
        content.setPadding(dp(15),dp(6),dp(15),dp(18));val bar=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL }
        bar.addView(ImageView(context).apply {setImageResource(R.drawable.xpulse_icon_final);contentDescription="Volver";isFocusable=true;setPadding(dp(8),dp(8),dp(8),dp(8));setOnClickListener{onBack()}},LinearLayout.LayoutParams(dp(42),dp(44)))
        bar.addView(title,LinearLayout.LayoutParams(0,-2,1f));bar.addView(label("XPulse Rutas",11,muted,true));content.addView(bar)
        content.addView(stateTitle.apply {setPadding(dp(3),dp(18),0,dp(12))})
        registration.addView(label("CONEXIÓN Y REGISTRO LOCAL",10,accent,true));pair(registration,"Moto",bikeName.apply{textSize=16f});pair(registration,"Conexión",linkStatus.apply {textSize=14f;accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE})
        registration.addView(register);content.addView(registration)
        ride.addView(label("REGISTRO AUTOMÁTICO",10,accent,true));ride.addView(recordingStatus);ride.addView(recordingDetail.apply{setPadding(0,dp(7),0,dp(10))});content.addView(ride,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(12)})
        listOf(renameButton,associationButton,replaceButton,scanning,historyAction).forEach { content.addView(it,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(7)}) }
        feedback.apply {setPadding(dp(14),dp(10),dp(14),dp(10));visibility=View.GONE;background=cardBackground();accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE};content.addView(feedback)
        content.addView(secondaryAction("Volver",onBack));addView(content)
    }

    fun bind(presentation: MotorcyclePresentation) {
        title.text=when {presentation.recording -> "Registro automático";presentation.registered -> "Configuración";else -> "Mi moto"}
        stateTitle.text=when {presentation.recording -> "Conducción libre";presentation.registered -> "Mi moto";else -> "Mi XPulse"}
        register.visibility=if(!presentation.registered) View.VISIBLE else View.GONE
        ride.visibility=if(presentation.registered) View.VISIBLE else View.GONE
        scanning.visibility=if(presentation.registered) View.VISIBLE else View.GONE
        bikeName.text = presentation.registeredName ?: "Sin moto registrada"
        linkStatus.text = presentation.linkState
        linkStatus.setTextColor(if (presentation.linkReady) accent else muted)
        recordingStatus.text = presentation.recordingState
        recordingDetail.text = when {
            presentation.recording -> "Origen de los datos · GPS del teléfono\nModo · Automático\nAl terminar, el recorrido aparece en Historial solo si alcanza 100 m y dos muestras GPS."
            presentation.registered -> "Sin inicio manual. La conducción libre se activa cuando el vínculo y la ubicación están disponibles."
            else -> "Al registrar una moto, la conducción libre dependerá del vínculo y del permiso de ubicación reales."
        }
        associationButton.visibility = if (presentation.registered) View.VISIBLE else View.GONE
        renameButton.visibility = if (presentation.registered) View.VISIBLE else View.GONE
        replaceButton.visibility = if (presentation.registered) View.VISIBLE else View.GONE
    }

    fun showFeedback(message: String) {
        feedback.text = message
        feedback.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
    }
}
