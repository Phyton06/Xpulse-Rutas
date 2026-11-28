package mx.xpulse.rutas

import mx.xpulse.rutas.navigation.Point
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class RouteOriginPolicyTest {
    @Test fun explicitlyChosenOriginWinsOverNewerLiveFixDuringRouteEdits() {
        val selected = Point(20.0,-105.0)
        val currentGps = Point(21.0,-104.0)
        val cachedMenuGps = Point(22.0,-103.0)
        assertSame(selected,resolvePlannerOrigin(explicit=true,selected=selected,lastFix=currentGps,menuFix=cachedMenuGps))
    }
    @Test fun automaticOriginPrefersFreshFixThenMenuLocationAndNeverInventsOne() {
        val selected = Point(20.0,-105.0)
        val currentGps = Point(21.0,-104.0)
        val cachedMenuGps = Point(22.0,-103.0)
        assertSame(currentGps,resolvePlannerOrigin(explicit=false,selected=selected,lastFix=currentGps,menuFix=cachedMenuGps))
        assertSame(cachedMenuGps,resolvePlannerOrigin(explicit=false,selected=selected,lastFix=null,menuFix=cachedMenuGps))
        assertNull(resolvePlannerOrigin(explicit=false,selected=null,lastFix=null,menuFix=null))
    }
}
