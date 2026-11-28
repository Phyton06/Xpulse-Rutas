package mx.xpulse.rutas

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "mdpi")
class MotorcycleScreenTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
        }
    }

    @Test fun garageRendersStoredLinkAndAutomaticRecordingStatesTruthfully() {
        val screen = MotorcycleScreen(context, {}, {}, {}, {}, {}, {})
        screen.bind(motorcyclePresentation("Mi XPulse", "Buscando la XPulse registrada…", false, false))
        var labels = screen.descendants().filterIsInstance<TextView>().map { it.text.toString() }.toList()
        assertTrue(labels.contains("Mi XPulse"))
        assertTrue(labels.contains("Buscando la XPulse registrada…"))
        assertFalse(labels.contains("Vínculo confirmado"))
        assertFalse(labels.any { it.contains("Iniciar conducción") })

        screen.bind(motorcyclePresentation("Mi XPulse", "Conectada", true, false))
        labels = screen.descendants().filterIsInstance<TextView>().map { it.text.toString() }.toList()
        assertTrue(labels.contains("Vínculo confirmado"))

        screen.bind(motorcyclePresentation("Mi XPulse", "Conectada", true, true))
        labels = screen.descendants().filterIsInstance<TextView>().map { it.text.toString() }.toList()
        assertTrue(labels.contains("Registrando en el teléfono"))
        assertFalse(labels.any { it.contains("Iniciar conducción") })
    }

    @Test fun garageKeepsSearchRegistrationAndHistoryActionsReachable() {
        val calls = mutableListOf<String>()
        val screen = MotorcycleScreen(context, { calls += "back" }, { calls += "search" },
            { calls += "rename" }, { calls += "android" }, { calls += "replace" }, { calls += "history" })
        val labels = listOf("Volver" to "back", "Buscar moto" to "search", "Cambiar nombre" to "rename",
            "Vincular con Android" to "android", "Cambiar moto" to "replace", "Abrir Historial" to "history")
        labels.forEach { (label, _) ->
            screen.descendants().filterIsInstance<TextView>().first { it.text.toString() == label }.performClick()
        }
        assertEquals(labels.map { it.second }, calls)
    }
}
