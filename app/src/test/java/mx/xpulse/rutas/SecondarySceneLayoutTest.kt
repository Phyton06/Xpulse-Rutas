package mx.xpulse.rutas

import android.app.Activity
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.graphics.Bitmap
import android.graphics.Canvas
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w390dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SecondarySceneLayoutTest {
    private fun labels(v:View):List<String> = if(v.visibility!=View.VISIBLE) emptyList() else when(v) {
        is TextView -> listOf(v.text.toString()); is ViewGroup -> (0 until v.childCount).flatMap { labels(v.getChildAt(it)) }; else -> emptyList()
    }
    private fun scrollContainers(v:View):List<android.widget.ScrollView> =
        (if(v is android.widget.ScrollView) listOf(v) else emptyList()) +
            (if(v is ViewGroup) (0 until v.childCount).flatMap { scrollContainers(v.getChildAt(it)) } else emptyList())
    private fun capture(v:View, name:String, height:Int=720) {
        val w=390;v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));v.layout(0,0,w,height)
        val bitmap=Bitmap.createBitmap(w,height,Bitmap.Config.ARGB_8888);v.draw(Canvas(bitmap));val dir=java.io.File("build/reports/puesto-de-mando");dir.mkdirs();dir.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
    }
    @Test fun motorcycleShowsTheSceneForActualRegistrationAndRecording() {
        val v=MotorcycleScreen(RuntimeEnvironment.getApplication(),{},{},{},{},{},{})
        v.bind(motorcyclePresentation(null,"Desconectado",false,false));assertTrue(labels(v).contains("Registrar moto"));capture(v,"garage")
        v.bind(motorcyclePresentation("XPulse de prueba","Conectada",true,false));assertTrue(labels(v).contains("Configuración"));capture(v,"linked")
        v.bind(motorcyclePresentation("XPulse de prueba","Conectada",true,true));assertTrue(labels(v).contains("Registro automático"));capture(v,"recording")
    }
    @Test fun accountAndRationaleRetainTheBottomSheetContext() {
        val a=Robolectric.buildActivity(Activity::class.java).setup().get();showGarageAccount(a,null,{},{false});val d=ShadowDialog.getLatestDialog();assertTrue(labels(d.window!!.decorView).contains("Mi cuenta"));assertTrue(scrollContainers(d.window!!.decorView).isNotEmpty());capture(d.window!!.decorView,"account");d.dismiss()
        val rationale=PermissionRationaleDialog.show(a,PermissionReason.BACKGROUND_LOCATION,{});assertEquals(android.view.Gravity.BOTTOM,rationale.window!!.attributes.gravity and android.view.Gravity.VERTICAL_GRAVITY_MASK)
        assertTrue(scrollContainers(rationale.window!!.decorView).isNotEmpty())
        assertNotNull(rationale.getButton(android.app.AlertDialog.BUTTON_POSITIVE));assertNotNull(rationale.getButton(android.app.AlertDialog.BUTTON_NEGATIVE))
        capture(rationale.window!!.decorView,"permission");rationale.dismiss();a.finish()
    }
    @Test fun librarySwitchesHeadingsBetweenPlansAndRecordedTrips() {
        val app=RuntimeEnvironment.getApplication();app.getSharedPreferences(SupabaseAccount.PREFS,Context.MODE_PRIVATE).edit().putString("user_id","library-scenes").commit();val a=Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val type=a.javaClass.declaredClasses.single { it.simpleName=="Page" };val select=a.javaClass.getDeclaredMethod("selectPage",type).apply {isAccessible=true};val root=a.javaClass.getDeclaredField("appFrame").apply {isAccessible=true}.get(a) as ViewGroup
        for ((scene,heading) in listOf("SAVED" to "Mis rutas","HISTORY" to "Tu bitácora")) {select.invoke(a,type.enumConstants.single { (it as Enum<*>).name==scene });assertTrue(labels(root).contains(heading));capture(root,scene.lowercase())};a.finish()
    }
}
