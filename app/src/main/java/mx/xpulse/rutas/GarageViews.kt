package mx.xpulse.rutas

import android.content.Context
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
import kotlin.math.roundToInt

/** Shared native stage for the garage and its Google entrance. The artwork has a real alpha channel. */
internal open class GarageViews(context: Context) : ScrollView(context) {
    protected val canvasColor = Color.BLACK
    protected val consoleColor = Color.rgb(16,16,17)
    protected val raised = Color.rgb(35,35,37)
    protected val ink = Color.WHITE
    protected val muted = Color.rgb(211,211,215)
    protected val accent = Color.rgb(255,76,68)
    protected fun dp(n: Int) = (resources.displayMetrics.density * n).roundToInt()
    protected fun box(fill: Int, radius: Int) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(radius).toFloat() }
    protected fun text(value: String, size: Int, color: Int = ink, bold: Boolean = false) = TextView(context).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    protected fun vertical() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    protected fun horizontal() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    protected fun weighted() = LinearLayout.LayoutParams(0, -2, 1f)
    protected fun spacerWeight() = LinearLayout.LayoutParams(0, 0, 1f)
    protected fun View.pad(x: Int, y: Int) = setPadding(dp(x),dp(y),dp(x),dp(y))
    protected fun View.press(fill: Int, radius: Int, action: () -> Unit) {
        background = RippleDrawable(ColorStateList.valueOf(0x33888888), box(fill,radius), null)
        isFocusable = true; minimumHeight = dp(48); setOnClickListener { action() }
    }
    protected fun wordmark() = ImageView(context).apply {
        setImageResource(R.drawable.garage_wordmark); scaleType = ImageView.ScaleType.FIT_START
        contentDescription = "XPulse Rutas"
    }
    protected fun motorcycleStage() = FrameLayout(context).apply {
        val scene = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT; gradientRadius = dp(174).toFloat()
            colors = intArrayOf(Color.rgb(27,27,28),canvasColor)
        }; background = scene
        addView(text("200",99,Color.rgb(19,19,20),true).apply { gravity=Gravity.TOP or Gravity.CENTER_HORIZONTAL; importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO },FrameLayout.LayoutParams(-1,-1))
        addView(ImageView(context).apply { setImageResource(R.drawable.garage_bike); scaleType=ImageView.ScaleType.FIT_CENTER; pad(14,8); contentDescription="Motocicleta XPulse 200 4V" },FrameLayout.LayoutParams(-1,-1))
        addView(text("XPULSE  /  200 4V",10,muted,true).apply{pad(18,3)},FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.END))
    }
    protected val stack = vertical()
    private var stretchStage: View? = null
    private var minimumStageHeight = 0

    protected fun stretchStageToViewport(view: View, minimumHeightDp: Int) {
        stretchStage = view
        minimumStageHeight = dp(minimumHeightDp)
        (view.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.height = minimumStageHeight
            it.weight = 0f
            view.layoutParams = it
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val stage = stretchStage
        if (stage == null || MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val stageParams = stage.layoutParams as? LinearLayout.LayoutParams
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val viewportWidth = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val availableHeight = (MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom).coerceAtLeast(0)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // Spend only genuine spare viewport height on the bike artwork; on short screens it shrinks before the CTA scrolls.
        stack.measure(MeasureSpec.makeMeasureSpec(viewportWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val naturalStageHeight = stage.measuredHeight
        val fixedContentHeight = (stack.measuredHeight - naturalStageHeight).coerceAtLeast(0)
        stageParams?.let {
            it.height = maxOf(minimumStageHeight, availableHeight - fixedContentHeight)
            it.weight = 0f
            stage.layoutParams = it
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    init { setBackgroundColor(canvasColor); isFillViewport=true; isVerticalScrollBarEnabled=false; addView(stack) }
}

internal class LoginScreen(context: Context, onGoogle: () -> Unit) : GarageViews(context) {
    private val button = text("Continuar con Google",16,Color.rgb(32,33,35),true)
    private val feedback = text("",14,accent)
    init {
        stack.pad(24,18)
        stack.addView(wordmark(),LinearLayout.LayoutParams(dp(210),dp(44)))
        val bike = motorcycleStage()
        stack.addView(bike,LinearLayout.LayoutParams(-1,dp(190)))
        stretchStageToViewport(bike,170)
        stack.addView(text("ACCESO AL GARAJE",11,accent,true).apply{letterSpacing=.12f; setPadding(0,dp(18),0,0)})
        stack.addView(text("Tu moto.\nTu camino.",40,ink,true).apply{letterSpacing=-.045f})
        stack.addView(text("Inicia sesión con Google para planear tus rutas y guardar tus recorridos.",16,muted).apply{setPadding(0,dp(12),0,dp(24))})
        stack.addView(feedback.apply{visibility=View.GONE; accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE; setPadding(0,0,0,dp(12))})
        button.apply { gravity=Gravity.CENTER; pad(20,14); setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_google_signin,0,0,0); compoundDrawablePadding=dp(12); press(ink,32,onGoogle) }
        stack.addView(button,LinearLayout.LayoutParams(-1,-2))
    }
    fun setLoginState(busy: Boolean, error: String? = null) {
        button.isEnabled=!busy; button.text=if(busy) "Iniciando sesión…" else "Continuar con Google"
        feedback.text=error; feedback.visibility=if(error==null) View.GONE else View.VISIBLE
        feedback.background = if (error == null) null else box(Color.rgb(42,22,23),18)
        if (error != null) feedback.setPadding(dp(14),dp(10),dp(14),dp(10))
    }
}
