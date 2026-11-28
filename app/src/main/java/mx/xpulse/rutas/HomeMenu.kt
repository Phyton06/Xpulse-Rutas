package mx.xpulse.rutas

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout

internal class HomeMenu(context: Context, plan: () -> Unit, saved: () -> Unit, frequent: () -> Unit,
    history: () -> Unit, settings: () -> Unit, account: () -> Unit) : GarageViews(context) {
    private val name = text("Mi XPulse",36,ink,true)
    private val link = text("Vincular moto ›",14,accent,true)
    private val launch = text("¿A dónde vamos?",21,canvasColor,true)
    private val eyebrow = text("PLANEAR RUTA",10,consoleColor,true)
    private var registered = false
    private var address = "Tu ubicación actual"
    init {
        val header=horizontal().apply { pad(20,12); addView(wordmark(),LinearLayout.LayoutParams(dp(148),dp(32))); addView(View(context),spacerWeight()); addView(text("Mi cuenta",13,ink,true).apply{gravity=Gravity.CENTER; pad(12,0); press(consoleColor,28,account)}) }; stack.addView(header)
        val vehicle=vertical().apply { pad(22,8); press(canvasColor,18,settings); addView(text("MI GARAJE",11,accent,true).apply{letterSpacing=.13f}); addView(name); addView(link) };stack.addView(vehicle)
        val bike = motorcycleStage()
        stack.addView(bike,LinearLayout.LayoutParams(-1,dp(250)))
        stretchStageToViewport(bike,150)
        val console=vertical().apply{pad(16,18);background=box(consoleColor,32)}
        val destination=horizontal().apply {
            pad(11,8);press(ink,32,plan)
            addView(ImageView(context).apply{setImageResource(R.drawable.ic_route);setColorFilter(ink);pad(9,9);background=box(raised,28);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO},LinearLayout.LayoutParams(dp(42),dp(42)))
            addView(vertical().apply{pad(9,3);addView(eyebrow);addView(launch)},weighted());addView(text("↗",23,canvasColor))
        };console.addView(destination);val dock=horizontal().apply{setPadding(0,dp(14),0,0)}
        listOf(Triple("Guardadas",R.drawable.ic_saved,saved), Triple("Frecuentes",R.drawable.ic_favorite,frequent), Triple("Historial",R.drawable.ic_history,history)).forEach{(label,icon,action)->
            dock.addView(vertical().apply{gravity=Gravity.CENTER;press(consoleColor,24,action);contentDescription=label
                addView(ImageView(context).apply{setImageResource(icon);setColorFilter(ink);background=box(accent,26);pad(11,11);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO},LinearLayout.LayoutParams(dp(46),dp(46)))
                addView(text(label,14,ink,true).apply{gravity=Gravity.CENTER;setPadding(0,dp(5),0,0)})}, weighted())
        };console.addView(dock);stack.addView(console,LinearLayout.LayoutParams(-1,-2).apply{setMargins(dp(8),dp(8),dp(8),dp(18))})
    }
    fun showLocation(place:String,address:String){this.address=address.ifBlank{place}}
    fun locationAddress()=address
    fun motorcycleRegistered()=registered
    fun setMotorcycleState(value:String,registered:Boolean,connected:Boolean){this.registered=registered;name.text=if(registered)value else "Mi XPulse";link.text=when{!registered->"Vincular moto ›";connected->"Moto conectada ›";else->"Moto desconectada ›"}}
    fun setMotorcycleStatus(label:String,ready:Boolean){link.text=if(ready)label else "Moto desconectada ›"}
    fun showActiveTrip(active:Boolean){eyebrow.text=if(active)"RECORRIDO EN CURSO" else "PLANEAR RUTA";launch.text=if(active)"Volver al recorrido" else "¿A dónde vamos?"}
}
