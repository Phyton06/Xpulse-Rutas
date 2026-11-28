package mx.xpulse.rutas

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import mx.xpulse.rutas.navigation.LegStep
import mx.xpulse.rutas.navigation.Point
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35], qualifiers="w390dp-h780dp-mdpi")
class PlannerSceneLayoutTest {
    @Test fun plannerSeparatesSearchOverviewEditingComparisonAndGuidance() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences(SupabaseAccount.PREFS, Context.MODE_PRIVATE).edit().putString("user_id", "scenes").commit()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        fun call(name:String) = a.javaClass.getDeclaredMethod(name).apply { isAccessible=true }.invoke(a)
        fun field(name:String) = a.javaClass.getDeclaredField(name).apply { isAccessible=true }
        val screen = field("mapPage").get(a) as ViewGroup
        fun visible(v:View):List<View> = if(v.visibility!=View.VISIBLE) emptyList() else listOf(v) + if(v is ViewGroup) (0 until v.childCount).flatMap { visible(v.getChildAt(it)) } else emptyList()
        fun text(s:String) = visible(screen).filterIsInstance<TextView>().firstOrNull { it.text.toString()==s }
        fun capture(name:String) {
            val w=390; val h=720
            screen.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));screen.layout(0,0,w,h)
            val bitmap=android.graphics.Bitmap.createBitmap(w,h,android.graphics.Bitmap.Config.ARGB_8888)
            screen.draw(android.graphics.Canvas(bitmap))
            val file=java.io.File("build/reports/puesto-de-mando/$name.png");file.parentFile.mkdirs();file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
        }
        fun expect(s:String) = assertNotNull("missing visible $s",text(s))
        call("openPlanner"); expect("¿A dónde vas?"); expect("Busca tu destino o elige en el mapa"); expect("Cerca de mí");capture("search")
        val points=listOf(Point(19.4,-99.1),Point(19.42,-99.12))
        val route=SavedRoute("fixture", "Destino de prueba", listOf(LegStep(points,300.0,null,"Calle","Tramo"),LegStep(listOf(points.last()),0.0,null,"","")))
        field("route").set(a,route);field("destinationPoint").set(a,points.last());call("refreshActions")
        expect("VISTA GENERAL");capture("overview"); text("Alternativas")!!.performClick(); expect("Opciones de ruta"); expect("Iniciar navegación"); expect("Guardar plan");capture("options")
        val choiceType=a.javaClass.declaredClasses.single { it.simpleName=="PlannerRouteChoice" }
        val constructor=choiceType.getDeclaredConstructor(SavedRoute::class.java,Boolean::class.javaPrimitiveType).apply {isAccessible=true}
        field("routeChoices").set(a,listOf(constructor.newInstance(route,false),constructor.newInstance(route.copy(id="alternate"),false)))
        field("mapSheetExpanded").set(a,false);call("refreshActions")
        assertEquals(View.GONE,(field("mapInfoSheet").get(a) as View).visibility)
        field("confirmedStartAt").set(a,points.first())
        val panelType=a.javaClass.declaredClasses.single { it.simpleName=="PlannerPanel" }
        a.javaClass.getDeclaredMethod("openPlannerPanel",panelType).apply {isAccessible=true}
            .invoke(a,panelType.enumConstants.single { (it as Enum<*>).name=="OPTIONS" })
        assertEquals(View.VISIBLE,(field("mapInfoSheet").get(a) as View).visibility)
        expect("El inicio cambió a tu ubicación. Confirma una alternativa antes de navegar.")
        field("confirmedStartAt").set(a,null)
        call("returnFromPage"); expect("VISTA GENERAL")
        val summaryTitle=field("guidanceTitle").get(a) as TextView
        val summaryDetail=field("guidanceDetail").get(a) as TextView
        assertEquals(View.VISIBLE,summaryTitle.visibility);assertEquals(View.VISIBLE,summaryDetail.visibility)
        text("Editar recorrido")!!.performClick(); expect("Parada intermedia"); expect("A · Origen");capture("edit")
        call("returnFromPage");assertEquals(View.VISIBLE,summaryTitle.visibility);assertEquals(View.VISIBLE,summaryDetail.visibility)
        field("progress").set(a,mx.xpulse.rutas.navigation.RouteProgress(route.steps));call("refreshActions")
        expect("Navegación");expect("Voz");expect("Centrar");expect("Pausar");expect("Finalizar");assertNull(text("Alternativas"));capture("navigation")
        a.finish()
    }
}
