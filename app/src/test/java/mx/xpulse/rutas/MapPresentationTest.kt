package mx.xpulse.rutas

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapPresentationTest {
    @Test fun idlePlannerShowsNoEmptyBottomSheet() {
        assertFalse(shouldShowRouteSheet(mapVisible=true,hasRoute=false,guided=false,history=false))
        assertFalse(shouldShowRouteSheet(mapVisible=false,hasRoute=false,guided=false,history=false))
    }
    @Test fun realRoutesAndReadOnlyHistoryKeepTheirSheetWhileHomeDoesNot() {
        assertTrue(shouldShowRouteSheet(true,true,false,false))
        assertTrue(shouldShowRouteSheet(false,false,true,false))
        assertTrue(shouldShowRouteSheet(false,false,false,true))
        assertFalse(shouldShowRouteSheet(false,true,false,false))
    }
    @Test fun routeChoicesBelongOnlyToAnEditablePlannedRoute() {
        assertTrue(shouldShowRouteChoices(hasRoute=true,guided=false,history=false))
        assertFalse(shouldShowRouteChoices(hasRoute=false,guided=false,history=false))
        assertFalse(shouldShowRouteChoices(hasRoute=true,guided=true,history=false))
        assertFalse(shouldShowRouteChoices(hasRoute=true,guided=false,history=true))
    }
    @Test fun failedSearchAndNearbyFeedbackDoNotReplaceTheReadyRouteSummary() {
        val searchFailure = isTransientMapFeedback("No se encontró el lugar", busy=false)
        val nearbyResults = isTransientMapFeedback("Gasolineras", busy=false)
        assertTrue(searchFailure)
        assertTrue(nearbyResults)
        assertTrue(shouldKeepRouteSummary(hasRoute=true,guided=false,history=false,transient=true))
        assertFalse(shouldKeepRouteSummary(hasRoute=false,guided=false,history=false,transient=true))
        assertFalse(shouldKeepRouteSummary(hasRoute=true,guided=true,history=false,transient=true))
    }
    @Test fun recordedStopInformationIsVisibleInReadOnlyHistory() {
        assertTrue(shouldShowPlannerDetails(hasRoute=true,guided=false,history=true,expanded=false,hasRecordedTrack=true))
        assertFalse(shouldShowPlannerDetails(hasRoute=true,guided=false,history=true,expanded=false,hasRecordedTrack=false))
        assertFalse(shouldShowPlannerDetails(hasRoute=true,guided=true,history=false,expanded=true,hasRecordedTrack=false))
        assertFalse(shouldShowPlannerDetails(hasRoute=false,guided=false,history=false,expanded=true,hasRecordedTrack=false))
    }
}
