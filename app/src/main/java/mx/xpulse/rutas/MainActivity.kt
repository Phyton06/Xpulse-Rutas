package mx.xpulse.rutas

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.CredentialManagerCallback
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import java.security.MessageDigest
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Intent
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.math.roundToInt
import mx.xpulse.rutas.navigation.Guidance
import mx.xpulse.rutas.navigation.Maneuver
import mx.xpulse.rutas.navigation.Point
import mx.xpulse.rutas.navigation.RouteProgress
import mx.xpulse.rutas.navigation.RouteService
import org.json.JSONArray

/** Convert an Android overlay's physical bounds to Leaflet viewport (CSS) pixels. */
internal fun mapInsetTopCss(noticeBottomPx: Int, density: Float): Int =
    maxOf(24, (noticeBottomPx / density.coerceAtLeast(0.01f)).roundToInt() + 46)

@SuppressLint("MissingPermission")
class MainActivity : Activity() {
    private enum class Page(val title: String) { HOME("Inicio"), MAP("Planear ruta"), SAVED("Guardadas"), FAVORITES("Frecuentes"), HISTORY("Historial") }
    private data class PlannerDraft(
        val route: SavedRoute?,
        val routeChoices: List<PlannerRouteChoice>,
        val routeUsesDirt: Boolean,
        val routeNeedsRecalculation: Boolean,
        val pendingCurrentOriginReplan: Boolean,
        val mapSheetExpanded: Boolean,
        val originPoint: Point?,
        val originChosen: Boolean,
        val destinationPoint: Point?,
        val intermediatePoints: List<Point>,
        val stopNames: List<String>,
        val destinationText: String,
        val originLabel: String,
        val originAddress: String,
    )

    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var library: RouteLibrary
    private lateinit var account: SupabaseAccount
    private var dashboardService: DashboardService? = null
    private var dashboardBound = false
    private var dashboardConnected = false
    private var dashboardStatusLabel = "Desconectada"
    private var motorcycleDialog: android.app.Dialog? = null
    private var motorcycleScreen: MotorcycleScreen? = null
    private val accountSyncTracker = AccountSyncTracker()
    private var accountSyncController: AccountSheetController? = null
    private val dashboardStatusListener: (String, Boolean) -> Unit = { label, ready ->
        handleDashboardStatus(label, ready)
    }
    private lateinit var locations: LocationManager
    private lateinit var map: WebView
    private lateinit var mapPage: FrameLayout
    private enum class PlannerPanel { OVERVIEW, STOPS, OPTIONS }
    private var plannerPanel = PlannerPanel.OVERVIEW
    private val graphite = Color.rgb(43, 42, 45)
    private val canvasColor = Color.rgb(26, 26, 28)
    private val cream = Color.rgb(225, 221, 218)
    private lateinit var searchIntro: LinearLayout
    private lateinit var searchResults: LinearLayout
    private lateinit var searchResultsScroll: ScrollView
    private lateinit var mapTopScroll: ScrollView
    private var searchImeVisible = false
    private var mapAvailableHeightPx = 0
    private lateinit var pickMapRow: TextView
    private lateinit var nearbyFooter: LinearLayout
    private lateinit var endpointSummary: TextView
    private lateinit var compareButton: Button
    private lateinit var startActions: LinearLayout
    private lateinit var planActions: LinearLayout
    private lateinit var navArrow: TextView
    private lateinit var editHeading: LinearLayout
    private lateinit var mapViewport: FrameLayout
    private lateinit var maneuverIcon: TextView
    private lateinit var maneuverCard: LinearLayout
    private lateinit var mapTopControls: LinearLayout
    private lateinit var mapOriginCard: LinearLayout
    private lateinit var routeSearchLine: LinearLayout
    private lateinit var mapInfoSheet: ScrollView
    private lateinit var mapSheetPeek: Button
    private lateinit var mapSheetFold: View
    private lateinit var mapPageTitle: TextView
    private lateinit var mapStatusLabel: TextView
    private lateinit var libraryPage: ScrollView
    private lateinit var home: HomeMenu
    private lateinit var menuLocation: MenuLocation
    private lateinit var originLabel: TextView
    private lateinit var originAddress: TextView
    private lateinit var heading: TextView
    private lateinit var brandLogo: android.widget.ImageView
    private lateinit var back: android.widget.ImageButton
    private var mapRequested = false
    private var menuFix: Point? = null
    private var started = false
    private lateinit var appFrame: FrameLayout
    private var notice: TextView? = null
    private lateinit var destination: EditText
    private lateinit var search: Button
    private lateinit var nearby: LinearLayout
    private lateinit var stopsPanel: LinearLayout
    private lateinit var guidanceTitle: TextView
    private lateinit var guidanceDetail: TextView
    private lateinit var mapPlanEyebrow: TextView
    private lateinit var centerMap: TextView
    private lateinit var mapZoom: LinearLayout
    private lateinit var turnInstruction: TextView
    private lateinit var mapStatusMessage: TextView
    private lateinit var mapNetworkNotice: TextView
    private lateinit var plannerDetails: LinearLayout
    private var plannerDetailsExpanded = false
    private lateinit var turnCue: TextView
    private lateinit var rideDock: LinearLayout
    private lateinit var pausedActions: LinearLayout
    private lateinit var rideVoice: Button
    private lateinit var ridePause: Button
    private lateinit var mapMetrics: LinearLayout
    private lateinit var routeChoicesPanel: LinearLayout
    private lateinit var historyDetailsButton: Button
    private lateinit var save: Button
    private lateinit var favorite: Button
    private lateinit var navigate: Button
    private lateinit var voiceControl: Button
    private lateinit var finishTripButton: Button
    private lateinit var toggleMap: Button
    private var mapReady = false
    private var onlineTiles = false
    private var mapNetworkCallbackRegistered = false
    private val mapNetworkCallback = object : ConnectivityManager.NetworkCallback() {
        private fun refresh(validatedInternet: Boolean = false) {
            runOnUiThread {
                if (started && !leavingSession && account.userId != null && !isFinishing && !isDestroyed) {
                    if (validatedInternet) queueSync()
                    if (page == Page.MAP) updateMapNetwork()
                }
            }
        }
        override fun onAvailable(network: Network) = refresh()
        override fun onLost(network: Network) = refresh()
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) =
            refresh(networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
    }
    private var page = Page.HOME
    private var plannerDraftBeforeHistory: PlannerDraft? = null
    private var route: SavedRoute? = null
    private var routeChoices = emptyList<PlannerRouteChoice>()
    private var routeUsesDirt = false
    private var routeNeedsRecalculation = false
    private var pendingCurrentOriginReplan = false
    private var currentOriginReplanInFlight = false
    private var dispatchingCurrentOriginReplan = false
    private var pendingSearchStops = emptyList<Point>()
    private var pendingSearchStopNames = emptyList<String>()
    private var mapSheetExpanded = true
    private var originPoint: Point? = null
    private var originChosen = false
    private var selectingOrigin = false
    private var selectingDestination = false
    private var addingStop = false
    private var pendingTripStart: SavedRoute? = null
    private var destinationPoint: Point? = null
    private val intermediatePoints = mutableListOf<Point>()
    private val stopNames = mutableListOf<String>()
    private var nearbyPlaces = emptyList<RouteService.Place>()
    private var paused = false
    private var freeRide = false
    private var freeRideStart = 0L
    private val freeRidePoints = mutableListOf<TrackSample>()
    private var resumeNeedsCheck = false
    private var progress: RouteProgress? = null
    private var searchQuery: String? = null
    private var searching = false
    private var requestId = 0
    private var plannerEditGeneration = 0L
    private var nearbyRequestGeneration = 0L
    private var confirmedStartAt: Point? = null
    private var pendingSearchGeneration = 0L
    private var lastFix: Point? = null
    private var waitingForRoad = false
    private var entryAnnounced = false
    private var tripStart = 0L
    private var tripMeters = 0.0
    private var tripPoint: Point? = null
    private val tripTrack = mutableListOf<TrackSample>()
    private var historyTrip: Trip? = null
    private val historyTrack: List<Point>? get() = historyTrip?.track?.takeIf { it.size >= 2 }
    private var offRouteFixes = 0
    private var nextStopIndex = 0
    private var rerouting = false
    private var lastRerouteAt = 0L
    private var routeGeneration = 0
    private var lastAnnouncement: Pair<Int, Int>? = null
    private var voice: TextToSpeech? = null
    private var voiceReady = false
    private var voiceEnabled = true
    private var scanner: BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    private var scanTimeout: Runnable? = null
    private val scanSession = ScanSession()
    private var scanDialog: AlertDialog? = null
    private val found = linkedMapOf<String, BluetoothDevice>()
    private val scanLabels = mutableListOf<String>()
    private var permissionAction: (() -> Unit)? = null
    private var pendingTrip: SavedRoute? = null
    private val preferences by lazy { getPreferences(MODE_PRIVATE) }

    private data class PlannerRouteChoice(val route: SavedRoute, val unpaved: Boolean)

    private val dashboardConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val service = (binder as? DashboardService.LocalBinder)?.service ?: return
            dashboardService = service
            service.addStatusListener(dashboardStatusListener)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            dashboardService?.removeStatusListener(dashboardStatusListener)
            dashboardService = null
            dashboardConnected = false
            dashboardStatusLabel = "Desconectada"
            refreshMotorcycleScreen()
        }
    }

    private val fixListener = LocationListener(::handleFix)
    private val fixTimeout = Runnable {
        stopFixes()
        searchQuery = null
        describe("Sin ubicación precisa", "Activa el GPS e intenta otra vez desde un lugar despejado.")
        refreshActions()
    }
    private val staleFix = Runnable {
        routeGeneration++ // An outstanding reroute cannot establish a new valid GPS fix.
        rerouting = false
        sendDashboard(null)
        if (progress != null && !paused) describe(
            "Señal GPS interrumpida",
            "Esperando una ubicación precisa. La guía oculta el último giro hasta confirmar una nueva maniobra."
        )
    }
    private fun scanTimeout(generation: Int) = Runnable {
        if (!scanSession.isCurrent(generation)) return@Runnable
        stopScan()
        if (found.isEmpty()) {
            scanDialog?.setTitle("Sin resultados · acerca y enciende la moto")
            showNotice(motorcycleScanMessage(MotorcycleScanFailure.NO_RESULTS))
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = PAPER
        window.navigationBarColor = PAPER
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 0
        locations = getSystemService(LocationManager::class.java)
        account = SupabaseAccount(this)
        val owner = account.userId
        if (owner == null) { showLoginGate(); return }
        getSharedPreferences(SupabaseAccount.PREFS, MODE_PRIVATE).registerOnSharedPreferenceChangeListener(sessionChanges)
        library = RouteLibrary(this, owner)
        voiceEnabled = getPreferences(MODE_PRIVATE).getBoolean("voice", true)
        drawScreen()

        voice = TextToSpeech(applicationContext) { status ->
            handler.post {
                if (isDestroyed || status != TextToSpeech.SUCCESS) return@post
                val engine = voice ?: return@post
                val localSpanish = engine.voices.orEmpty().filter {
                    it.locale.language == "es" && !it.isNetworkConnectionRequired &&
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
                }.maxByOrNull { if (it.locale.country == "MX") 1 else 0 }
                voiceReady = localSpanish != null && engine.setVoice(localSpanish) == TextToSpeech.SUCCESS
                updateVoiceButton()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun drawScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(PAPER)
            setOnApplyWindowInsetsListener { v, insets ->
                val system = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(android.view.WindowInsets.Type.ime())
                val imeVisible = ime.bottom > 0
                val availableHeight = (v.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels) -
                    system.top - maxOf(system.bottom, ime.bottom)
                if (mapAvailableHeightPx != availableHeight) {
                    mapAvailableHeightPx = availableHeight
                    if (::mapTopScroll.isInitialized) mapTopScroll.requestLayout()
                }
                if (searchImeVisible != imeVisible) {
                    searchImeVisible = imeVisible
                    if (::searchResultsScroll.isInitialized) searchResultsScroll.requestLayout()
                    if (::searchIntro.isInitialized && page == Page.MAP) {
                        searchIntro.visibility = if (route == null && !imeVisible) View.VISIBLE else View.GONE
                    }
                }
                v.setPadding(system.left, system.top, system.right, maxOf(system.bottom, ime.bottom))
                insets
            }
        }
        val hero = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(canvasColor)
            setPadding(dp(12), dp(4), dp(12), dp(8))
        }
        back = android.widget.ImageButton(this).apply {
            contentDescription = "Volver al inicio"
            setImageResource(R.drawable.ic_back)
            background = RippleDrawable(ColorStateList.valueOf(WARM), shape(SURFACE, 12), null)
            setOnClickListener { returnFromPage() }
        }
        hero.addView(back, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(4) })
        brandLogo = android.widget.ImageView(this).apply {
            setImageResource(R.drawable.xpulse_icon_final)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            contentDescription = "Logo XPulse Rutas"
        }
        hero.addView(brandLogo, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd=dp(8) })
        heading = label("Biblioteca", 16, WHITE, true)
        heading.visibility = View.GONE
        hero.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        hero.addView(label("XPulse Rutas", 11, MUTED, true))
        root.addView(hero)
        hero.visibility = View.GONE
        home = HomeMenu(this, ::openPlanner, { selectPage(Page.SAVED) },
            { selectPage(Page.FAVORITES) }, { selectPage(Page.HISTORY) }, ::showSettings, ::showAccount)
        home.setMotorcycleState(
            preferences.getString("motorcycle_name", "Mi XPulse") ?: "Mi XPulse",
            preferences.getString("motorcycle_address", null) != null,
            false,
        )
        home.setBackgroundColor(PAPER)
        root.addView(home, LinearLayout.LayoutParams(-1, 0, 1f))
        originLabel = label("Mi ubicación", 15, WHITE)
        originAddress = label("Tu ubicación actual", 13, MUTED)
        mapOriginCard = row().apply {
            gravity = Gravity.CENTER_VERTICAL; background = shape(graphite, 26)
            setPadding(dp(14), 0, dp(14), 0); minimumHeight = dp(46)
            isFocusable = true; contentDescription = "Punto de partida; toca para cambiarlo"
            setOnClickListener { chooseOrigin() }
            addView(label("○  Origen", 13, MUTED)); addView(originLabel.apply { setSingleLine(true) },
                LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=dp(12) })
            addView(label("›",20,MUTED))
        }
        menuLocation = MenuLocation(this, { place, address ->
            home.showLocation(place, address)
            if (!originChosen) {
                originLabel.text = place
                originAddress.text = address
            }
        }) { location ->
            val fix = Point(location.latitude, location.longitude)
            menuFix = fix
            lastFix = fix
            if (!originChosen) originPoint = fix
            if (page == Page.MAP && progress == null) showPosition(fix)
            if (pendingCurrentOriginReplan && !currentOriginReplanInFlight && page == Page.MAP && progress == null && historyTrip == null) {
                pendingCurrentOriginReplan = false
                val currentRoute = route
                val end = destinationPoint ?: currentRoute?.points?.lastOrNull()
                if (currentRoute != null && end != null) {
                    dispatchingCurrentOriginReplan = true
                    try { routeTo(end, currentRoute.title, intermediatePoints.toList(), stopNames.toList()) }
                    finally { dispatchingCurrentOriginReplan = false }
                } else if (currentRoute != null) {
                    handlePlannerRecalculationFailure()
                }
            }
        }
        mapPage = FrameLayout(this).apply { setBackgroundColor(PAPER) }
        root.addView(mapPage, LinearLayout.LayoutParams(-1, 0, 1f))
        val searchLine = row().apply {
            gravity=Gravity.CENTER_VERTICAL; background=shape(graphite,26); setPadding(dp(14),0,dp(4),0)
            addView(label("●  Destino",13,MUTED))
        }
        destination = android.widget.AutoCompleteTextView(this).apply {
            hint = "Lugar o dirección"
            setSingleLine()
            setTextColor(INK)
            setHintTextColor(MUTED)
            textSize = 15f
            setPadding(dp(14), 0, dp(10), 0)
            setBackgroundColor(Color.TRANSPARENT)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, id, _ ->
                if (id == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                    requestSearch()
                    true
                } else false
            }
        }
        val field = destination as android.widget.AutoCompleteTextView
        var pending: Runnable? = null
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(value: android.text.Editable?) {
                pending?.let(handler::removeCallbacks)
                val query = value.toString().trim()
                if (::searchResults.isInitialized) {
                    searchResults.removeAllViews()
                    setSearchResultsVisible(false)
                }
                if (field.isPerformingCompletion || query.length < 3) return
                pending = Runnable {
                    val center = lastFix ?: menuFix ?: originPoint ?: return@Runnable
                    worker.execute {
                        val result = runCatching { RouteService.suggestions(query, center) }
                        handler.post {
                            if (field.text.toString().trim() == query && field.hasFocus() && started && !isDestroyed &&
                                !searching && searchQuery == null) {
                                val places = result.getOrDefault(emptyList())
                                field.dismissDropDown()
                                when {
                                    result.isFailure -> describe("No se pudo consultar", "Intenta la búsqueda de nuevo.")
                                    places.isEmpty() -> describe("Sin resultados", "Prueba otra dirección o elige un punto en el mapa.")
                                    else -> {
                                        renderSearchResults(places)
                                        if (!searching && searchQuery == null) mapStatusMessage.visibility = View.GONE
                                    }
                                }
                            }
                        }
                    }
                }.also { handler.postDelayed(it, 550) }
            }
        })
        searchLine.addView(destination, LinearLayout.LayoutParams(0, dp(48), 1f))
        search = action("Buscar", false, ::requestSearch).apply { setTextColor(cream); background=shape(graphite,24) }
        searchLine.addView(search, LinearLayout.LayoutParams(-2, dp(48)).apply { marginStart = dp(8) })
        nearby = row().apply {
            gravity = Gravity.CENTER
            listOf(
                Triple("Gasolina", "Gasolineras", R.drawable.ic_poi_fuel),
                Triple("Comida", "Restaurantes", R.drawable.ic_poi_food),
                Triple("Salud", "Farmacias", R.drawable.ic_poi_pharmacy),
                Triple("Cajero", "Cajeros", R.drawable.ic_poi_atm),
            ).forEach { (caption, category, icon) ->
                addView(column().apply {
                    gravity = Gravity.CENTER
                    isFocusable = true; isClickable = true; contentDescription = category
                    addView(android.widget.ImageView(this@MainActivity).apply {
                        setImageResource(icon)
                        imageTintList = ColorStateList.valueOf(cream)
                        tag = icon
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(dp(17), dp(17)))
                    addView(label(caption, 11, WHITE).apply { gravity = Gravity.CENTER },
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                    setOnClickListener { searchNearby(category) }
                }, LinearLayout.LayoutParams(0, dp(48), 1f))
            }
        }
        routeSearchLine = searchLine
        map = WebView(this).apply {
            setBackgroundColor(PAPER)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.userAgentString = "XPulse-Rutas/1.0 (Android personal navigation)"
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    if (request.url.host != ASSET_HOST) return super.shouldInterceptRequest(view, request)
                    val mime = when (request.url.lastPathSegment) {
                        "map.html" -> "text/html"
                        "leaflet.js" -> "text/javascript"
                        "leaflet.css" -> "text/css"
                        else -> return WebResourceResponse("text/plain", "utf-8", null)
                    }
                    return WebResourceResponse(mime, "utf-8", assets.open(request.url.lastPathSegment!!))
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (request.url.scheme == "https" && request.url.host == "www.openstreetmap.org") {
                        startActivity(Intent(Intent.ACTION_VIEW, request.url))
                    }
                    return true
                }

                override fun onPageFinished(view: WebView, url: String) {
                    mapReady = true
                    updateMapNetwork()
                    updateMapInsets()
                    showRoute()
                    (if (this@MainActivity.progress != null) lastFix else menuFix ?: lastFix)?.let(::showPosition)
                    if (this@MainActivity.progress != null) js("startFollowing()")
                }
            }
        }
        map.addJavascriptInterface(MapEvents(), "XPulseMap")
        val stack = column().apply { setBackgroundColor(canvasColor) }
        mapPage.addView(stack, FrameLayout.LayoutParams(-1,-1))
        mapTopControls = column().apply { setPadding(dp(14),0,dp(14),dp(6)) }
        val mapHeader = row().apply { gravity=Gravity.CENTER_VERTICAL; minimumHeight=dp(48) }
        val mark=android.widget.ImageButton(this).apply {
            contentDescription="Volver"; setImageResource(R.drawable.xpulse_icon_final)
            scaleType=android.widget.ImageView.ScaleType.FIT_CENTER; setPadding(dp(8),dp(8),dp(8),dp(8))
            setBackgroundColor(Color.TRANSPARENT); setOnClickListener { returnFromPage() }
        }
        mapHeader.addView(mark,LinearLayout.LayoutParams(dp(42),dp(44)))
        mapPageTitle=label("Origen y destino",16,WHITE,true)
        mapHeader.addView(mapPageTitle,LinearLayout.LayoutParams(0,-2,1f));mapHeader.addView(label("XPulse Rutas",11,MUTED,true))
        mapTopControls.addView(mapHeader)
        mapStatusLabel=label("",11,MUTED).apply { visibility=View.GONE }
        mapTopControls.addView(mapStatusLabel)
        mapNetworkNotice = label("", 12, WHITE, true).apply {
            visibility = View.GONE
            maxLines = 4
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                setColor(graphite)
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.rgb(211, 165, 160))
            }
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        // Keep connectivity feedback on the map; it must not displace search or the maneuver HUD.
        turnCue = label("", 28, WHITE, true).apply {
            visibility = View.GONE; setPadding(dp(4),dp(7),dp(4),0)
        }
        turnInstruction = label("",14,WHITE).apply { visibility=View.GONE }
        maneuverIcon=label("↑",29,cream,true).apply { gravity=Gravity.CENTER; background=shape(Color.rgb(65,64,67),32) }
        maneuverCard=row().apply {
            gravity=Gravity.CENTER_VERTICAL; background=shape(graphite,24);setPadding(dp(12),dp(8),dp(12),dp(8))
            addView(maneuverIcon,LinearLayout.LayoutParams(dp(48),dp(48)));addView(column().apply {
                addView(turnCue);addView(turnInstruction)
            },LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=dp(12) })
        }
        mapTopControls.addView(maneuverCard)
        searchIntro=column().apply {
            setPadding(dp(3),dp(8),dp(3),dp(10));addView(label("¿A dónde vas?",28,WHITE,true));addView(label("Elige el punto de partida o usa tu ubicación actual.",13,MUTED))
        }
        mapTopControls.addView(searchIntro);mapTopControls.addView(mapOriginCard)
        pickMapRow=label("",14,MUTED).apply {
            val hint = android.text.SpannableString("Busca tu destino o elige en el mapa")
            val linkStart = hint.indexOf("elige en el mapa")
            hint.setSpan(android.text.style.ForegroundColorSpan(cream),linkStart,hint.length,0)
            hint.setSpan(android.text.style.StyleSpan(Typeface.BOLD),linkStart,hint.length,0)
            hint.setSpan(android.text.style.UnderlineSpan(),linkStart,hint.length,0)
            text=hint
            gravity=Gravity.START or Gravity.CENTER_VERTICAL
            minHeight=dp(44)
            setPadding(dp(8),0,0,0)
            isFocusable=true;isClickable=true
            contentDescription="Elegir destino en el mapa"
            setOnClickListener {
                selectingDestination=true;selectingOrigin=false;addingStop=false
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(destination.windowToken,0)
                map.requestFocus();showPlannerMapPrompt("Colocar un pin", "Toca dos veces el destino en el mapa.")
            }
        }
        mapTopControls.addView(pickMapRow,LinearLayout.LayoutParams(-1,dp(44)).apply { topMargin=dp(3) })
        mapTopControls.addView(routeSearchLine,LinearLayout.LayoutParams(-1,dp(46)).apply { topMargin=dp(5) })
        searchResults=column().apply { visibility=View.GONE }
        searchResultsScroll=object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                // Fit the actual first three cards, including wrapped addresses and margins.
                // More results remain in this scroll view rather than being clipped by the map.
                searchResults.measure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                val firstThreeHeight = (0 until minOf(3, searchResults.childCount)).sumOf { index ->
                    val child = searchResults.getChildAt(index)
                    child.measuredHeight + (child.layoutParams as LinearLayout.LayoutParams).topMargin
                }
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(firstThreeHeight, View.MeasureSpec.AT_MOST))
            }
        }.apply {
            visibility=View.GONE
            isFillViewport=false
            isNestedScrollingEnabled=true
            isVerticalScrollBarEnabled=true
            overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(searchResults)
        }
        mapTopControls.addView(searchResultsScroll, LinearLayout.LayoutParams(-1,-2))
        endpointSummary=label("",15,WHITE).apply {gravity=Gravity.CENTER_VERTICAL;setPadding(dp(16),0,dp(12),0);background=shape(graphite,24);isFocusable=true;setOnClickListener { openPlannerPanel(PlannerPanel.STOPS) }}
        mapTopControls.addView(endpointSummary,LinearLayout.LayoutParams(-1,dp(44)).apply { topMargin=dp(5) })
        mapStatusMessage = label("Escribe un destino o marca un punto en el mapa.",14,MUTED).apply {
            visibility=View.GONE; setPadding(dp(14),dp(10),dp(14),dp(10)); maxLines=3
            background=shape(graphite,14)
            accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        mapTopControls.addView(mapStatusMessage)
        val attribution = label("© OpenStreetMap", 10, WHITE).apply {
            gravity = Gravity.END; setPadding(dp(8),dp(4),dp(8),dp(4)); background=shape(Color.rgb(8,8,9),20)
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.openstreetmap.org/copyright"))) }
        }
        mapTopScroll = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val available = mapAvailableHeightPx.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
                val cap = if (searchResultsScroll.visibility == View.VISIBLE) {
                    View.MeasureSpec.getSize(heightMeasureSpec)
                } else minOf(dp(420), maxOf(dp(120), available - dp(40)))
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST))
            }
        }.apply {
            isFillViewport=false
            isVerticalScrollBarEnabled=false
            overScrollMode=View.OVER_SCROLL_NEVER
            addView(mapTopControls)
        }
        stack.addView(mapTopScroll, LinearLayout.LayoutParams(-1,-2))
        mapViewport=FrameLayout(this).apply { background=shape(graphite,20);clipToOutline=true }
        stack.addView(mapViewport,LinearLayout.LayoutParams(-1,0,1f).apply { marginStart=dp(8);marginEnd=dp(8) })
        mapViewport.addView(map,FrameLayout.LayoutParams(-1,-1))
        mapViewport.addView(mapNetworkNotice,FrameLayout.LayoutParams(-1,-2,Gravity.TOP).apply {
            leftMargin=dp(8);rightMargin=dp(8);topMargin=dp(8)
        })
        mapViewport.addView(attribution,FrameLayout.LayoutParams(-2,-2,Gravity.START or Gravity.BOTTOM).apply {leftMargin=dp(8);bottomMargin=dp(5)})
        nearbyFooter=row().apply { gravity=Gravity.CENTER_VERTICAL;setPadding(dp(14),0,dp(6),0);background=shape(graphite,18);addView(label("Cerca de mí",13,WHITE,true));addView(nearby,LinearLayout.LayoutParams(0,dp(48),1f)) }
        stack.addView(nearbyFooter)
        mapZoom = column().apply {
            background = shape(SURFACE, 18)
            elevation = dp(5).toFloat()
            addView(TextView(this@MainActivity).apply {
                text = "+"; gravity = Gravity.CENTER; textSize = 24f; setTextColor(RUST)
                contentDescription = "Acercar mapa"
                isFocusable = true
                setOnClickListener { js("zoomMap(1)") }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(View(this@MainActivity).apply { setBackgroundColor(LIGHT) }, LinearLayout.LayoutParams(dp(32), dp(1)))
            addView(TextView(this@MainActivity).apply {
                text = "−"; gravity = Gravity.CENTER; textSize = 24f; setTextColor(RUST)
                contentDescription = "Alejar mapa"
                isFocusable = true
                setOnClickListener { js("zoomMap(-1)") }
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
        }
        mapViewport.addView(mapZoom, FrameLayout.LayoutParams(dp(48), -2, Gravity.START or Gravity.CENTER_VERTICAL).apply {
            leftMargin = dp(12)
        })
        centerMap = TextView(this).apply {
            text = "Centrar"; gravity = Gravity.CENTER; textSize = 13f; setTextColor(RUST)
            background = RippleDrawable(ColorStateList.valueOf(WARM), shape(SURFACE, 20), null)
            elevation = dp(5).toFloat()
            contentDescription = "Centrar mapa en mi ubicación"
            isFocusable = true
            minHeight = dp(48)
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { js("startFollowing()") }
        }
        mapViewport.addView(centerMap, FrameLayout.LayoutParams(-2, dp(48), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            rightMargin = dp(12)
        })
        val card = column().apply {
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        mapSheetFold = FrameLayout(this).apply {
            minimumHeight = dp(48)
            contentDescription = "Plegar ficha de ruta"
            isClickable = true
            isFocusable = true
            setOnClickListener { setRouteSheetExpanded(false) }
            addView(View(this@MainActivity).apply { background = shape(LIGHT, 50) },
                FrameLayout.LayoutParams(dp(36), dp(4), Gravity.CENTER))
        }
        card.addView(mapSheetFold, LinearLayout.LayoutParams(-1, dp(48)).apply {
            bottomMargin = dp(4)
        })
        mapPlanEyebrow = label("ESTIMADOS DEL PLAN", 10, RUST, true).apply {
            letterSpacing = .08f
            visibility = View.GONE
        }
        card.addView(mapPlanEyebrow)
        editHeading=column().apply { addView(label("ORDEN DEL VIAJE",10,MUTED,true));addView(label("Parada intermedia",25,WHITE,true));addView(label("Toca dos veces el mapa para elegir un origen, un destino o una parada.",13,MUTED)) };card.addView(editHeading)
        guidanceTitle = label("", 22, WHITE, true)
        guidanceDetail = label("", 14, MUTED)
        card.addView(guidanceTitle)
        card.addView(guidanceDetail)
        mapMetrics = row().apply { visibility = View.GONE }
        card.addView(mapMetrics, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(7)
            bottomMargin = dp(3)
        })
        routeChoicesPanel = column().apply { visibility = View.GONE }
        card.addView(routeChoicesPanel, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(5)
            bottomMargin = dp(5)
        })
        // Comparisons put choices before the resulting estimates, never behind the CTA.
        card.removeView(mapMetrics)
        card.addView(mapMetrics, LinearLayout.LayoutParams(-1, -2).apply { topMargin=dp(7);bottomMargin=dp(3) })
        historyDetailsButton = action("Cómo se calculó", false) {
            historyTrip?.let { showHistoryDataSheet(historyPresentation(it, route)) }
        }.apply {
            visibility = View.GONE
            contentDescription = "Ver datos del recorrido registrado"
        }
        card.addView(historyDetailsButton, LinearLayout.LayoutParams(-1, -2))
        plannerDetails = column().apply { visibility = View.GONE }
        stopsPanel = column().apply { setPadding(0, dp(4), 0, dp(4)) }
        plannerDetails.addView(stopsPanel)
        val controls = row()
        save = action("Guardar ruta", false, ::saveSelected)
        favorite = action("☆ Frecuente", false, ::favoriteSelected)
        toggleMap = action("Editar recorrido", false) { openPlannerPanel(if(plannerPanel==PlannerPanel.STOPS) PlannerPanel.OVERVIEW else PlannerPanel.STOPS) }.apply {
            background=shape(Color.rgb(65,64,67),22).apply { setStroke(dp(1),Color.rgb(115,110,112)) }
            setTextColor(cream);textSize=15f;minHeight=dp(48)
        }
        controls.addView(save, LinearLayout.LayoutParams(0,dp(48),1f))
        controls.addView(favorite,LinearLayout.LayoutParams(0,dp(48),1f).apply { marginStart=dp(8) })
        planActions=controls
        card.addView(plannerDetails,LinearLayout.LayoutParams(-1,-2))
        navigate = action("Iniciar ruta", true) {
            if (progress != null && !paused) pauseTrip()
            else if (paused) resumeTrip()
            else askToStart()
        }.apply {
            background = RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), shape(PRIMARY, 18), null)
            setTextColor(WHITE)
            minHeight = dp(48)
        }
        styleConsoleButton(navigate,true);styleConsoleButton(save,true);styleConsoleButton(favorite,false)
        compareButton=action("Alternativas",false) { openPlannerPanel(PlannerPanel.OPTIONS) }.also { styleConsoleButton(it,false) }
        val navigationControl=FrameLayout(this).apply {
            addView(navigate,FrameLayout.LayoutParams(-1,-1))
            navArrow=label("➜",20,canvasColor,true).apply {
                gravity=Gravity.CENTER
                visibility=View.GONE
                isClickable=false;isFocusable=false
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            addView(navArrow,FrameLayout.LayoutParams(dp(28),-1,Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd=dp(12) })
        }
        startActions=row().apply {
            addView(navigationControl,LinearLayout.LayoutParams(0,dp(48),1f))
            addView(compareButton,LinearLayout.LayoutParams(0,dp(48),1f).apply { marginStart=dp(8) })
        }
        card.addView(startActions)
        card.addView(planActions,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) })
        card.addView(toggleMap,LinearLayout.LayoutParams(-1,dp(48)).apply { topMargin=dp(10) })
        voiceControl = action("Narración activada", false, ::toggleVoice)
        plannerDetails.addView(voiceControl, LinearLayout.LayoutParams(-1,-2))
        val finishTrip = action("Finalizar recorrido", false) { endTrip(false, "Recorrido finalizado.", savePerformed = true) }
        finishTripButton = finishTrip
        finishTrip.visibility = View.GONE
        card.addView(finishTrip, LinearLayout.LayoutParams(-1, -2))
        rideDock = row().apply { gravity = Gravity.CENTER }
        fun rideControl(symbol: String, caption: String, invoke: () -> Unit): Button {
            val button = action(symbol, false, invoke).apply {
                textSize = 20f; contentDescription = caption; setPadding(0,0,0,0)
                background = RippleDrawable(ColorStateList.valueOf(WARM), shape(LIGHT, 32), null)
            }
            rideDock.addView(column().apply {
                gravity = Gravity.CENTER
                addView(button, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(label(caption, 12, MUTED).apply { gravity = Gravity.CENTER })
            }, LinearLayout.LayoutParams(0,-2,1f))
            return button
        }
        rideVoice = rideControl("♪", "Voz", ::toggleVoice)
        rideControl("◎", "Centrar") { js("startFollowing()") }
        ridePause = rideControl("Ⅱ", "Pausa") { if (paused) resumeTrip() else pauseTrip() }
        rideControl("■", "Finalizar") {
            showPlannerActionSheet("¿Finalizar el recorrido?", "XPulse guardará los datos GPS disponibles cuando el recorrido tenga suficiente distancia.", listOf(
                "Continuar el recorrido" to {},
                "Finalizar recorrido" to { endTrip(false, "Recorrido finalizado.", savePerformed = true) },
            ))
        }
        card.addView(rideDock)
        pausedActions = row().apply {
            visibility=View.GONE; gravity=Gravity.CENTER_VERTICAL
            addView(action("Reanudar", false, ::resumeTrip).also { styleConsoleButton(it,true) },
                LinearLayout.LayoutParams(0,dp(48),1f))
            addView(action("Finalizar", false) {
                showPlannerActionSheet("¿Finalizar el recorrido?", "XPulse guardará los datos GPS disponibles cuando el recorrido tenga suficiente distancia.", listOf(
                    "Continuar el recorrido" to {},
                    "Finalizar recorrido" to { endTrip(false, "Recorrido finalizado.", savePerformed = true) },
                ))
            }.also { styleConsoleButton(it,false) },LinearLayout.LayoutParams(0,dp(48),1f).apply { marginStart=dp(8) })
        }
        card.addView(pausedActions)
        val sheet = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val expandedPanel = plannerPanel != PlannerPanel.OVERVIEW && progress == null && historyTrip == null
                val maxSheetHeight = if (expandedPanel) {
                    minOf((resources.displayMetrics.heightPixels * .55f).roundToInt(), dp(450))
                } else minOf((resources.displayMetrics.heightPixels * .42f).roundToInt(), dp(350))
                val available = View.MeasureSpec.getSize(heightMeasureSpec)
                val limit = if (available > 0) minOf(available, maxSheetHeight) else maxSheetHeight
                val bounded = View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, bounded)
            }
        }.apply {
            isFillViewport = false
            clipToOutline = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            background = shape(graphite, 24)
            elevation = 0f
            addView(card, FrameLayout.LayoutParams(-1, -2))
        }
        mapInfoSheet = sheet
        stack.addView(sheet, LinearLayout.LayoutParams(-1,-2))
        mapSheetPeek = action("Ver ruta", true) {
            setRouteSheetExpanded(true)
        }.apply {
            minHeight = dp(48)
            contentDescription = "Mostrar ficha de ruta"
            background = RippleDrawable(ColorStateList.valueOf(WARM), shape(SURFACE, 20), null)
            setTextColor(RUST)
        }
        mapPage.addView(mapSheetPeek, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(16); bottomMargin = dp(16)
        })
        mapSheetPeek.visibility = View.GONE
        mapTopControls.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateMapInsets() }
        mapInfoSheet.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateMapInsets() }
        mapSheetPeek.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateMapInsets() }
        mapNetworkNotice.addOnLayoutChangeListener { _, _, _, bottom, _, _, _, oldBottom, _ ->
            if (bottom != oldBottom) updateMapInsets()
        }
        libraryPage = ScrollView(this).apply { isFillViewport = true; setBackgroundColor(PAPER) }
        root.addView(libraryPage, LinearLayout.LayoutParams(-1, 0, 1f))
        appFrame = FrameLayout(this).apply {
            setBackgroundColor(PAPER)
            addView(root, FrameLayout.LayoutParams(-1, -1))
        }
        setContentView(appFrame)
        selectPage(Page.HOME)
        refreshActions()
    }

    private fun chooseOrigin() {
        showPlannerActionSheet(
            "Origen y destino", "Elige cómo iniciar este recorrido.", listOf(
                "Usar mi ubicación actual" to {
                    applyCurrentLocationOrigin(lastFix ?: menuFix, ::routeTo)
                },
                "Elegir punto en el mapa" to { beginOriginMapPick() },
                "Buscar dirección" to ::searchOriginAddress,
            )
        )
    }

    private fun beginOriginMapPick() {
        beginPlannerEdit()
        selectingOrigin = true
        showPlannerMapPrompt("Elige el inicio en el mapa", "Toca dos veces el punto donde comenzará la ruta.")
        js("clearPin()")
    }

    private fun applyCurrentLocationOrigin(
        point: Point?,
        replan: (Point, String, List<Point>, List<String>) -> Unit,
    ) {
        beginPlannerEdit()
        selectingOrigin = false
        pendingCurrentOriginReplan = false
        originChosen = false
        originPoint = point
        originLabel.text = "Tu ubicación"
        originAddress.text = home.locationAddress()
        val currentRoute = route
        if (currentRoute != null && progress == null && historyTrip == null) {
            routeNeedsRecalculation = true
            val end = destinationPoint ?: currentRoute.points.lastOrNull()
            if (point != null && end != null) {
                currentOriginReplanInFlight = true
                dispatchingCurrentOriginReplan = true
                try { replan(end, currentRoute.title, intermediatePoints.toList(), stopNames.toList()) }
                finally { dispatchingCurrentOriginReplan = false }
            } else {
                pendingCurrentOriginReplan = true
                describe("Ubicando el origen", "El plan anterior no coincide con tu ubicación. Espera una posición GPS para recalcularlo.")
                showRoute()
                updateMapNetwork()
                refreshActions()
                locateMenu()
            }
        } else {
            if (point != null) showRoute()
            locateMenu()
        }
    }

    private fun showPlannerActionSheet(title: String, detail: String, choices: List<Pair<String, () -> Unit>>) {
        val dialog = android.app.Dialog(this)
        val sheet = column().apply {
            background = shape(graphite, 30)
            setPadding(dp(20), dp(16), dp(20), dp(18))
            addView(View(this@MainActivity).apply { background = shape(Color.rgb(137,132,136), 50) },
                LinearLayout.LayoutParams(dp(36), dp(4)).apply { gravity = Gravity.CENTER; bottomMargin = dp(12) })
            addView(label(title, 19, WHITE, true))
            addView(label(detail, 13, MUTED).apply { setPadding(0, dp(5), 0, dp(10)) })
            choices.forEachIndexed { index, (caption, invoke) ->
                addView(action(caption, false) { dialog.dismiss(); invoke() }.also { styleConsoleButton(it, index == 0) },
                    LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
            }
        }
        dialog.setContentView(sheet)
        dialog.setOnShowListener {
            dialog.window?.apply {
                setBackgroundDrawableResource(android.R.color.transparent)
                setLayout(-1, -2)
                setGravity(Gravity.BOTTOM)
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                attributes = attributes.apply { dimAmount = .42f }
            }
        }
        dialog.show()
        dialog.window?.setLayout(-1, -2)
    }

    private fun searchOriginAddress() {
        val input = EditText(this).apply { hint = "Calle, número o lugar" }
        AlertDialog.Builder(this).setTitle("Buscar punto de partida")
            .setView(input)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Buscar") { _, _ ->
                val query = input.text.toString().trim()
                if (query.isNotBlank()) {
                    val reference = lastFix ?: menuFix ?: return@setPositiveButton
                    val generation = beginPlannerEdit()
                    searching = true
                    worker.execute {
                        val result = runCatching { RouteService.search(query, reference) }
                        handler.post {
                            if (!isCurrentPlannerEdit(generation) || page != Page.MAP || isDestroyed) return@post
                            searching = false
                            result.onSuccess { place -> applySearchedOrigin(place, ::routeTo) }
                                .onFailure { describe("No se encontró esa dirección", "Prueba con calle y número.") }
                        }
                    }
                }
            }.show()
    }

    private fun applySearchedOrigin(
        place: RouteService.Place,
        replan: (Point, String, List<Point>, List<String>) -> Unit,
    ) {
        if (progress != null || historyTrip != null) {
            showNotice("No puedes cambiar el origen durante una guía o un recorrido registrado.")
            return
        }
        beginPlannerEdit()
        selectingOrigin = false
        originPoint = place.point
        originChosen = true
        originLabel.text = place.label
        originAddress.text = "Origen elegido para guardar la ruta"
        js("setPin(${place.point.latitude},${place.point.longitude})")
        val currentRoute = route
        if (currentRoute != null) {
            val end = destinationPoint ?: currentRoute.points.lastOrNull()
            if (end != null) replan(end, currentRoute.title, intermediatePoints.toList(), stopNames.toList())
            else describe("Elige un destino", "El origen cambió. Marca un destino para calcular un nuevo recorrido.")
        } else {
            showRoute()
            describe("Origen elegido", "Busca un destino o marca uno en el mapa.")
        }
    }

    private fun locateMenu() {
        if (!locations.isLocationEnabled) startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        else if (menuLocation.allowed()) menuLocation.refresh()
        else requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION), MENU_LOCATION)
    }

    private fun selectPage(next: Page) {
        page = next
        if (next == Page.MAP && ::map.isInitialized) map.visibility = View.VISIBLE
        val inLibrary = next == Page.SAVED || next == Page.FAVORITES || next == Page.HISTORY
        if (next != Page.MAP) {
            val preservePendingOriginReplan = pendingCurrentOriginReplan || currentOriginReplanInFlight
            beginPlannerEdit()
            pendingCurrentOriginReplan = preservePendingOriginReplan
            currentOriginReplanInFlight = false
            cancelPendingStart()
            selectingOrigin = false
        }
        if (inLibrary) {
            val draft = plannerDraftBeforeHistory
            plannerDraftBeforeHistory = null
            historyTrip = null
            if (draft != null) {
                restorePlannerDraft(draft)
                showRoute()
                renderStops()
                if (progress == null) {
                    draft.route?.let { describe(it.title, mapPlanDescription(it)) }
                        ?: describe("Elige un destino", "Puedes guardar el recorrido antes de salir.")
                }
            }
        }
        updateSystemBars()
        back.visibility = if (next == Page.HOME) View.GONE else View.VISIBLE
        brandLogo.visibility = if (inLibrary) View.VISIBLE else View.GONE
        heading.visibility = if (next == Page.HOME) View.GONE else View.VISIBLE
        heading.text = when (next) {
            Page.MAP -> "Ruta"
            Page.SAVED, Page.FAVORITES -> "Biblioteca"
            Page.HISTORY -> "Historial"
            else -> next.title
        }
        (back.parent as? View)?.visibility =
            if (next == Page.MAP || next == Page.HOME) View.GONE else View.VISIBLE
        home.visibility = if (next == Page.HOME) View.VISIBLE else View.GONE
        mapPage.visibility = if (next == Page.MAP) View.VISIBLE else View.GONE
        libraryPage.visibility = if (next == Page.HOME || next == Page.MAP) View.GONE else View.VISIBLE
        if (next == Page.MAP) updateMapNetwork()
        if (next == Page.MAP) {
            if (progress == null) {
                map.visibility = View.VISIBLE
                mapInfoSheet.visibility = if (route != null || historyTrip != null) View.VISIBLE else View.GONE
                mapSheetPeek.visibility = View.GONE
            }
            if (!mapRequested) {
                mapRequested = true
                map.loadUrl("https://$ASSET_HOST/map.html")
            } else map.post { js("map.invalidateSize()") }
            if (progress == null && historyTrip == null && started) menuLocation.refresh()
        } else if (next == Page.HOME) {
            home.showActiveTrip(progress != null)
            if (started) menuLocation.refresh()
        } else {
            menuLocation.cancel()
            renderLibrary()
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) updateBackCallback(next != Page.HOME)
    }

    @android.annotation.TargetApi(33)
    private class MenuBack(action: () -> Unit) {
        val callback = android.window.OnBackInvokedCallback(action)
    }

    private var menuBack: MenuBack? = null

    @android.annotation.TargetApi(33)
    private fun updateBackCallback(enabled: Boolean) {
        if (enabled && menuBack == null) {
            val back = MenuBack { returnFromPage() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, back.callback)
            menuBack = back
        } else if (!enabled) {
            menuBack?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it.callback) }
            menuBack = null
        }
    }

    // Android 13+ dispatches gestures through MenuBack. Android 12 calls this method.
    @SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION")
    @Deprecated("Compatibilidad con Android 12")
    override fun onBackPressed() {
        if (page != Page.HOME) returnFromPage() else super.onBackPressed()
    }

    private fun returnFromPage() {
        if(page==Page.MAP && progress==null && historyTrip==null && route!=null && plannerPanel!=PlannerPanel.OVERVIEW) {
            openPlannerPanel(PlannerPanel.OVERVIEW);return
        }
        selectPage(if (page == Page.MAP && historyTrip != null) Page.HISTORY else Page.HOME)
    }

    private fun rememberPlannerDraftBeforeHistory() {
        if (plannerDraftBeforeHistory != null) return
        plannerDraftBeforeHistory = PlannerDraft(
            route = route,
            routeChoices = routeChoices.toList(),
            routeUsesDirt = routeUsesDirt,
            routeNeedsRecalculation = routeNeedsRecalculation,
            pendingCurrentOriginReplan = pendingCurrentOriginReplan || currentOriginReplanInFlight,
            mapSheetExpanded = mapSheetExpanded,
            originPoint = originPoint,
            originChosen = originChosen,
            destinationPoint = destinationPoint,
            intermediatePoints = intermediatePoints.toList(),
            stopNames = stopNames.toList(),
            destinationText = destination.text.toString(),
            originLabel = originLabel.text.toString(),
            originAddress = originAddress.text.toString(),
        )
    }

    private fun restorePlannerDraft(draft: PlannerDraft) {
        route = draft.route
        routeChoices = draft.routeChoices.toList()
        routeUsesDirt = draft.routeUsesDirt
        routeNeedsRecalculation = draft.routeNeedsRecalculation
        pendingCurrentOriginReplan = draft.pendingCurrentOriginReplan
        currentOriginReplanInFlight = false
        dispatchingCurrentOriginReplan = false
        mapSheetExpanded = draft.mapSheetExpanded
        originPoint = draft.originPoint
        originChosen = draft.originChosen
        destinationPoint = draft.destinationPoint
        intermediatePoints.clear()
        intermediatePoints.addAll(draft.intermediatePoints)
        stopNames.clear()
        stopNames.addAll(draft.stopNames)
        destination.setText(draft.destinationText)
        originLabel.text = draft.originLabel
        originAddress.text = draft.originAddress
        selectingDestination = false
        addingStop = false
    }

    private fun openPlanner() {
        val draft = plannerDraftBeforeHistory
        val leavingHistory = historyTrip != null || draft != null
        plannerDraftBeforeHistory = null
        historyTrip = null
        draft?.let(::restorePlannerDraft)
        selectPage(Page.MAP)
        if (leavingHistory) {
            showRoute()
            renderStops()
            if (progress == null) {
                route?.let { describe(it.title, mapPlanDescription(it)) }
                    ?: describe("Elige un destino", "Puedes guardar el recorrido antes de salir.")
            }
        } else if (route == null && progress == null) {
            describe("Elige un destino", "Busca una dirección o elige un punto en el mapa.")
            // This is already conveyed by the actionable hint between origin and destination.
            // Retain the shared status view for real search, GPS and network feedback.
            mapStatusMessage.visibility = View.GONE
        }
        refreshActions()
    }

    private fun updateSystemBars() {
        window.decorView.windowInsetsController?.setSystemBarsAppearance(0,
            android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }

    private fun renderLibrary() {
        library.reload()
        val list = column().apply { setPadding(dp(14), dp(12), dp(14), dp(20)); setBackgroundColor(canvasColor) }
        val intro = row().apply { gravity = Gravity.CENTER_VERTICAL }
        intro.addView(label(if (page == Page.HISTORY) "Tu bitácora" else "Mis rutas", 24, WHITE, true),
            LinearLayout.LayoutParams(0, -2, 1f))
        list.addView(intro, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        val tabs = row().apply { gravity = Gravity.CENTER_VERTICAL }
        listOf(
            Page.SAVED to "Guardadas",
            Page.FAVORITES to "Frecuentes",
            Page.HISTORY to "Historial",
        ).forEach { (target, title) ->
            val selected = page == target
            tabs.addView(TextView(this).apply {
                text = title
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                minHeight = dp(44)
                setTextColor(if (selected) cream else MUTED)
                if (selected) paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
                isFocusable = true
                contentDescription = if (selected) "$title, seleccionado" else title
                setOnClickListener { selectPage(target) }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        list.addView(tabs)
        if (page == Page.HISTORY) {
            val dateFormat = java.text.SimpleDateFormat("d MMM yyyy", Locale.getDefault())
            val timeFormat = java.text.SimpleDateFormat("h:mm a", Locale.getDefault())
            val history = library.history()
            val entries = history.map { trip -> trip to library.route(trip.routeId) }
                .sortedByDescending { (trip, _) -> trip.startedAt }
            if (entries.isEmpty()) {
                addLibraryEmptyState(
                    list, "El Historial comienza con un recorrido",
                    "Aquí aparecen los viajes registrados por GPS. Guardar un plan no lo agrega al Historial.",
                    "Planear un recorrido", ::openPlanner,
                )
            }
            entries.groupBy { (trip, _) -> dateFormat.format(java.util.Date(trip.startedAt)) }
                .forEach { (date, records) ->
                    val dateHeading = row().apply { gravity = Gravity.CENTER_VERTICAL }
                    dateHeading.addView(label(date, 14, WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
                    dateHeading.addView(label(
                        "${records.size} ${if (records.size == 1) "recorrido" else "recorridos"}", 10, MUTED,
                    ))
                    list.addView(dateHeading, LinearLayout.LayoutParams(-1, -2).apply {
                        topMargin = dp(18)
                        bottomMargin = dp(9)
                    })
                    records.forEachIndexed { index, (trip, item) ->
                        val presentation = historyPresentation(trip, item)
                        val distance = String.format(Locale.getDefault(), "%.1f km registrados", presentation.distanceMeters / 1000.0)
                        val subtitle = "$distance · ${elapsedText(presentation.durationMillis)} · ${presentation.outcome}"
                        val time = timeFormat.format(java.util.Date(trip.startedAt))
                        if (item != null) {
                            addHistoryEntry(list, trip, item, presentation, time, index == records.lastIndex)
                        } else {
                            addOrphanHistoryCard(list, trip, presentation, time, index == records.lastIndex)
                        }
                    }
                }
        } else {
            val items = if (page == Page.FAVORITES) library.favorites() else library.saved()
            if (items.isEmpty()) {
                if (page == Page.FAVORITES) {
                    addLibraryEmptyState(
                        list, "Todavía no hay rutas frecuentes",
                        "Abre Guardadas y marca con ☆ una ruta para encontrarla aquí.",
                        "Ver guardadas", { selectPage(Page.SAVED) },
                    )
                } else {
                    addLibraryEmptyState(
                        list, "Aún no hay planes guardados",
                        "Guarda un recorrido para retomarlo. El mapa necesita Internet para cargar calles.",
                        "Planear una ruta", ::openPlanner,
                    )
                }
            }
            items.forEach { item -> addRouteCard(list, item, summary(item)) }
            if (page == Page.SAVED && items.isNotEmpty()) {
                list.addView(action("Frecuentes  ›", false) { selectPage(Page.FAVORITES) }.apply {
                    contentDescription = "Ver rutas frecuentes"
                }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(14) })
            }
        }
        libraryPage.removeAllViews()
        libraryPage.addView(list)
    }

    private fun addLibraryEmptyState(
        list: LinearLayout, title: String, detail: String, actionLabel: String, onAction: () -> Unit,
    ) {
        val card = column().apply {
            background = shape(SURFACE, 20)
            setPadding(dp(16), dp(16), dp(16), dp(14))
            addView(label(title, 18, WHITE, true))
            addView(label(detail, 14, MUTED).apply { setPadding(0, dp(6), 0, dp(12)) })
            addView(action(actionLabel, true, onAction), LinearLayout.LayoutParams(-1, dp(48)))
        }
        list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
    }

    private fun addOrphanHistoryCard(
        list: LinearLayout, trip: Trip, presentation: HistoryPresentation, time: String, lastInGroup: Boolean,
    ) = addHistoryEntry(list, trip, null, presentation, time, lastInGroup)

    private fun addHistoryEntry(
        list: LinearLayout, trip: Trip, item: SavedRoute?, presentation: HistoryPresentation,
        time: String, lastInGroup: Boolean,
    ) {
        val entry = column().apply { setPadding(0, dp(7), 0, dp(12)) }
        entry.addView(label(presentation.provenance, 10, if (presentation.hasRecordedTrace) RUST else MUTED, true).apply {
            letterSpacing = .06f
            contentDescription = presentation.provenance
        })
        when {
            presentation.hasRecordedTrace -> addRouteSchematic(entry, trip.track, true, "TRAZA GPS REAL", 96)
            presentation.hasPlannedGeometry && item != null ->
                addRouteSchematic(entry, item.points, false, "PLAN · SIN TRAZA GPS", 96)
            else -> entry.addView(label("Sin mapa disponible para este registro", 12, MUTED).apply {
                setPadding(0, dp(12), 0, dp(12))
            })
        }
        val heading = row().apply { gravity = Gravity.CENTER_VERTICAL }
        heading.addView(label(presentation.title, 16, WHITE, true).apply {
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            contentDescription = presentation.title
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val link = when {
            presentation.hasRecordedTrace -> "Ver recorrido ›"
            presentation.hasPlannedGeometry -> "Ver plan ›"
            else -> "Ver detalle ›"
        }
        heading.addView(action(link, false) { showHistoryDetail(trip, item) }.apply {
            contentDescription = if (presentation.hasRecordedTrace) "Ver recorrido registrado" else link
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            setTextColor(cream)
            textSize = 12f
            minHeight = dp(44)
        }, LinearLayout.LayoutParams(-2, dp(44)).apply { marginStart = dp(8) })
        entry.addView(heading)
        entry.addView(label("$time · ${historyListSubtitle(presentation)}", 12, MUTED))
        if (!lastInGroup) entry.addView(View(this).apply { setBackgroundColor(LIGHT) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(6) })
        list.addView(entry, LinearLayout.LayoutParams(-1, -2))
    }

    private fun historyListSubtitle(presentation: HistoryPresentation) =
        "${distanceText(presentation.distanceMeters)} registrados · ${elapsedText(presentation.durationMillis)} · ${presentation.outcome}"

    private fun showHistoryDataSheet(presentation: HistoryPresentation) {
        val speedLabel = if (presentation.hasSampleTimes) "en movimiento" else "en tiempo total"
        val stops = if (presentation.hasSampleTimes) "Paradas detectadas: ${presentation.stopCount}."
            else "No hay tiempos de muestra para detectar paradas."
        val detail = buildString {
            append("Distancia GPS: ${distanceText(presentation.distanceMeters)}.\n")
            append("Duración total: ${elapsedText(presentation.durationMillis)}.\n")
            append("Velocidad promedio $speedLabel: ${String.format(Locale.getDefault(), "%.1f", presentation.averageKmh)} km/h.\n")
            append("Combustible: ${String.format(Locale.getDefault(), "%.2f", presentation.estimatedFuelLiters)} L estimados; referencia de 40 km/L.\n")
            append(stops)
            append("\nResultado: ${presentation.outcome}.")
        }
        showPlannerActionSheet("Datos del recorrido", "${presentation.provenance}\n\n$detail", listOf("Entendido" to {}))
    }

    private fun showHistoryDetail(trip: Trip, route: SavedRoute?) {
        if (progress != null || searching || searchQuery != null) {
            showNotice("Finaliza la ruta o la búsqueda actual.")
            return
        }
        rememberPlannerDraftBeforeHistory()
        selectPage(Page.MAP)
        historyTrip = trip
        routeUsesDirt = false
        routeNeedsRecalculation = false
        pendingCurrentOriginReplan = false
        mapSheetExpanded = true
        this.route = route
        routeChoices = route?.let { listOf(PlannerRouteChoice(it, false)) }.orEmpty()
        originPoint = null
        destinationPoint = route?.points?.lastOrNull()
        originChosen = false
        intermediatePoints.clear()
        stopNames.clear()
        val presentation = historyPresentation(trip, route)
        map.visibility = if (presentation.hasRecordedTrace || presentation.hasPlannedGeometry) View.VISIBLE else View.GONE
        showRoute()
        updateMapNetwork()
        describe(presentation.title, historyListSubtitle(presentation))
        refreshActions()
    }

    private fun addRouteCard(list: LinearLayout, item: SavedRoute, subtitle: String) {
        val card = column().apply { setPadding(dp(2), dp(8), dp(2), dp(10)) }
        val hasPlannedGeometry = item.steps.any { step -> step.geometry.size >= 2 }
        if (hasPlannedGeometry) addRouteSchematic(card, item.points, false, "PLAN · RUTA ESTIMADA", 160)
        else card.addView(label("Sin mapa disponible para este plan", 12, MUTED))
        val displayTitle = item.title.takeIf { it.isNotBlank() } ?: "Plan guardado"
        card.addView(label(displayTitle, 24, WHITE, true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            contentDescription = displayTitle
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        val estimate = subtitle.substringBefore(" · Llegada aprox.")
        card.addView(label("${if (item.favorite) "Plan guardado · Frecuente" else "Plan guardado"} · $estimate estimados", 13, MUTED),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        card.addView(label("Plan disponible sin conexión; el mapa requiere Internet", 11, MUTED))
        val actions = row().apply { gravity = Gravity.CENTER_VERTICAL }
        actions.addView(action("Ver plan", true) {
            if (progress != null || searching || searchQuery != null) showNotice("Finaliza la ruta o la búsqueda actual.")
            else {
                selectPage(Page.MAP)
                historyTrip = null
                intermediatePoints.clear()
                stopNames.clear()
                preview(listOf(PlannerRouteChoice(item, false)))
            }
        }.also { styleConsoleButton(it, true) }, LinearLayout.LayoutParams(0, dp(48), 1f))
        actions.addView(action("Planear", false, ::openPlanner),
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(8) })
        card.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(11) })
        list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }

    private fun elapsedText(startedAt: Long, endedAt: Long): String =
        elapsedText((endedAt - startedAt).coerceAtLeast(0L))

    private fun elapsedText(durationMillis: Long): String {
        val minutes = (durationMillis.coerceAtLeast(0L) / 60_000L).toInt()
        return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
    }

    private fun addRouteSchematic(card: LinearLayout, points: List<Point>, recorded: Boolean, caption: String, heightDp: Int = 116) {
        if (points.size < 2) return
        val stride = maxOf(1, (points.size - 1) / 300)
        val displayPoints = points.filterIndexed { index, _ -> index % stride == 0 || index == points.lastIndex }
        val routeColor = if (recorded) RUST else MUTED
        val schematic = RouteMapThumbnail(this, displayPoints, recorded, ::hasInternet)
        val preview = FrameLayout(this).apply {
            background = shape(LIGHT, 12)
            clipToOutline = true
            contentDescription = if (recorded) "Esquema de la traza GPS registrada"
                else "Esquema del plan; no representa una traza GPS"
            isFocusable = true
            addView(schematic, FrameLayout.LayoutParams(-1, -1))
            val badge = label("$caption   ·   © OpenStreetMap", 9, routeColor, true).apply {
                background = shape(SURFACE, 8)
                setPadding(dp(7), dp(4), dp(7), dp(4))
            }
            addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(7)
                bottomMargin = dp(7)
            })
        }
        card.addView(preview, LinearLayout.LayoutParams(-1, dp(heightDp)).apply {
            topMargin = dp(8)
            bottomMargin = dp(4)
        })
    }

    private fun plannerStopsSnapshot(): Pair<List<Point>, List<String>> =
        intermediatePoints.toList() to stopNames.toList()

    private fun beginPlannerEdit(): Long {
        plannerEditGeneration += 1L
        nearbyRequestGeneration += 1L
        confirmedStartAt = null
        requestId += 1
        if (searchQuery != null) stopFixes()
        searching = false
        searchQuery = null
        pendingCurrentOriginReplan = false
        currentOriginReplanInFlight = false
        dispatchingCurrentOriginReplan = false
        pendingSearchGeneration = 0L
        pendingSearchStops = emptyList()
        pendingSearchStopNames = emptyList()
        return plannerEditGeneration
    }

    private fun isCurrentPlannerEdit(generation: Long) = generation == plannerEditGeneration

    private fun requestSearch() {
        if (historyTrip != null || progress != null) {
            showNotice("Un recorrido registrado es de solo lectura. Vuelve al inicio para planear otra ruta.")
            return
        }
        if (progress != null || searching || searchQuery != null) return
        cancelPendingStart()
        val query = destination.text.toString().trim()
        if (query.isEmpty()) {
            describe("Escribe un destino", "Puedes usar una dirección o coordenadas latitud, longitud.")
            return
        }
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(destination.windowToken, 0)
        val generation = beginPlannerEdit()
        pendingSearchGeneration = generation
        val (stops, names) = plannerStopsSnapshot()
        pendingSearchStops = stops
        pendingSearchStopNames = names
        if (route != null) {
            routeNeedsRecalculation = true
            mapSheetExpanded = true
            showRoute()
            updateMapNetwork()
        }
        refreshActions()
        if (!hasInternet()) {
            if (routeNeedsRecalculation) handlePlannerRecalculationFailure()
            else describe("Sin Internet", "Abre una ruta en Guardadas, Frecuentes o Historial.")
            return
        }
        if (originChosen && originPoint != null) {
            resolveAndPreview(query, originPoint!!, stops, names, generation)
        } else withLocation {
            searchQuery = query
            describe("Buscando ubicación", "Esperando una posición GPS precisa.")
            if (startFixes()) {
                handler.removeCallbacks(fixTimeout)
                handler.postDelayed(fixTimeout, 25_000)
            } else searchQuery = null
            refreshActions()
        }
    }

    private fun handleFix(location: Location) {
        if (!location.hasAccuracy() || location.accuracy > 40f ||
            SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos > 8_000_000_000L
        ) return
        val fix = Point(location.latitude, location.longitude)
        lastFix = fix
        showPosition(fix)
        updateMapNetwork()
        pendingTripStart?.let { selected ->
            pendingTripStart = null
            stopFixes()
            prepareActualStart(selected, fix)
            return
        }
        searchQuery?.let { query ->
            searchQuery = null
            handler.removeCallbacks(fixTimeout)
            stopFixes()
            val stops = pendingSearchStops
            val names = pendingSearchStopNames
            val plannerGeneration = pendingSearchGeneration
            pendingSearchStops = emptyList()
            pendingSearchStopNames = emptyList()
            pendingSearchGeneration = 0L
            if (originChosen) {
                stopFixes()
                resolveAndPreview(query, originPoint ?: fix, stops, names, plannerGeneration)
            } else {
                originPoint = fix
                resolveAndPreview(query, fix, stops, names, plannerGeneration)
            }
            return
        }
        if (freeRide) {
            recordFreeRidePoint(fix)
            return
        }
        val tracking = progress ?: return
        if (paused) return
        if (nextStopIndex < intermediatePoints.size) {
            val (x, y) = intermediatePoints[nextStopIndex].offsetFrom(fix)
            if (hypot(x, y) <= 50.0) nextStopIndex++
        }
        if (resumeNeedsCheck) {
            resumeNeedsCheck = false
            if (tracking.update(fix, location.accuracy) == null && tracking.rejoin(fix, location.accuracy) == null) {
                rebuildRouteFrom(fix)
            }
        }
        val previous = tripPoint
        if (previous != null) {
            val (x, y) = fix.offsetFrom(previous)
            val meters = hypot(x, y)
            if (meters in 8.0..180.0) {
                tripMeters += meters
                tripPoint = fix
                tripTrack += TrackSample(fix, location.time)
            } else if (meters > 180) {
                tripPoint = fix
                tripTrack += TrackSample(fix, location.time)
            }
        } else {
            tripPoint = fix
            tripTrack += TrackSample(fix, location.time)
        }
        handler.removeCallbacks(staleFix)
        handler.postDelayed(staleFix, 8_000L)
        val guidance = tracking.update(fix, location.accuracy) ?: tracking.rejoin(fix, location.accuracy)
        if (guidance == null) {
            offRouteFixes++
            val entrance = route?.steps?.firstOrNull()?.geometry?.firstOrNull()
            if (waitingForRoad && entrance != null) {
                val (east, north) = entrance.offsetFrom(fix)
                val metersToStart = hypot(east, north).roundToInt()
                val distance = distanceText(metersToStart)
                sendDashboard(null) // No matched maneuver exists yet.
                val bearing = Math.toDegrees(kotlin.math.atan2(east, north))
                val compass = listOf("norte", "noreste", "este", "sureste", "sur", "suroeste", "oeste", "noroeste")
                val direction = compass[((bearing + 360) / 45).roundToInt() % 8]
                describe("Acércate al punto de partida", "El inicio está a $distance al $direction en línea recta. Al entrar al trazado aparecerá el siguiente giro.")
                if (!entryAnnounced) {
                    speak("Acércate al punto de partida en el mapa.")
                    entryAnnounced = true
                }
                return
            }
            val nearest = route?.points?.minOfOrNull { point ->
                val (x, y) = point.offsetFrom(fix)
                hypot(x, y)
            }?.roundToInt() ?: 0
            sendDashboard(null)
            describe("Recalculando recorrido", "Estás a ${distanceText(nearest)} del trazado. Buscando una ruta desde donde estás.")
            if (offRouteFixes >= 2) rebuildRouteFrom(fix)
        } else if (guidance.arrived) {
            offRouteFixes = 0
            routeGeneration++
            speak("Llegaste a tu destino.")
            endTrip(true, "Llegaste al destino.", stopVoice = false)
        } else {
            if (offRouteFixes > 0) {
                routeGeneration++ // Rejoining the original route invalidates any pending reroute.
                rerouting = false
            }
            offRouteFixes = 0
            waitingForRoad = false
            val eta = LocalTime.now().plusSeconds(guidance.remainingSeconds)
            val street = guidance.street.takeIf { it.isNotBlank() && it !in guidance.instruction }?.let { " · $it" }.orEmpty()
            val arrival = eta.format(DateTimeFormatter.ofPattern("HH:mm"))
            val arrow = when (guidance.maneuver) {
                Maneuver.LEFT, Maneuver.SHARP_LEFT -> "↰"; Maneuver.SLIGHT_LEFT -> "↖"
                Maneuver.RIGHT, Maneuver.SHARP_RIGHT -> "↱"; Maneuver.SLIGHT_RIGHT -> "↗"
                Maneuver.STRAIGHT -> "↑"; null -> ""
            }
            maneuverIcon.text = arrow
            describe(distanceText(guidance.meters), "${guidance.instruction}$street")
            turnInstruction.text = "${guidance.instruction}$street"; turnInstruction.visibility = View.VISIBLE
            guidanceTitle.visibility = View.GONE; guidanceDetail.visibility = View.GONE
            mapMetrics.removeAllViews()
            listOf("LLEGADA" to arrival, "RESTANTES" to "${(guidance.remainingSeconds + 59) / 60} min",
                "DISTANCIA" to distanceText(guidance.remainingMeters)).forEach { (caption,value) ->
                mapMetrics.addView(column().apply { addView(label(value,19,INK,true)); addView(label(caption,10,MUTED)) },LinearLayout.LayoutParams(0,-2,1f))
            }; mapMetrics.visibility = View.VISIBLE
            sendDashboard(guidance.frame(eta))
            announce(guidance)
        }
    }

    private fun resolveAndPreview(
        query: String, origin: Point, stops: List<Point>, names: List<String>, plannerGeneration: Long,
    ) {
        if (!isCurrentPlannerEdit(plannerGeneration)) return
        val id = ++requestId
        if (route != null) routeNeedsRecalculation = true
        searching = true
        refreshActions()
        describe("Buscando destino…", query)
        worker.execute {
            val result = runCatching {
                val target = RouteService.search(query, origin)
                val points = listOf(origin) + stops + target.point
                plannedRoutes(RouteService.routeOptions(points), target.label)
            }
            handler.post {
                if (id != requestId || !isCurrentPlannerEdit(plannerGeneration) || page != Page.MAP || isDestroyed) return@post
                searching = false
                result.onSuccess { plans ->
                    destinationPoint = plans.first().route.points.lastOrNull()
                    intermediatePoints.clear()
                    intermediatePoints.addAll(stops)
                    stopNames.clear()
                    stopNames.addAll(names)
                    previewEditedRoutes(plans)
                }.onFailure {
                    if (routeNeedsRecalculation) handlePlannerRecalculationFailure()
                    else {
                        describe("No se encontró el lugar", "Prueba con calle y número o busca el nombre del comercio.")
                        refreshActions()
                    }
                }
            }
        }
    }

    private fun renderSearchResults(places: List<RouteService.Place>) {
        searchResults.removeAllViews()
        places.forEach { place ->
            val card = column().apply {
                minimumHeight = dp(64)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                background = shape(graphite, 18).apply { setStroke(dp(1), Color.rgb(79, 77, 80)) }
                foreground = RippleDrawable(ColorStateList.valueOf(WARM), null, shape(WHITE, 18))
                isClickable = true
                isFocusable = true
                contentDescription = "Elegir destino: ${place.label}"
                setOnClickListener {
                    destination.clearFocus()
                    setSearchResultsVisible(false)
                    choosePoint(place.point, place.label)
                }
                addView(label(place.displayName, 18, WHITE, true))
                place.displayAddress?.let { address ->
                    addView(label(address, 13, MUTED), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
                }
            }
            searchResults.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
        }
        setSearchResultsVisible(places.isNotEmpty())
    }

    private fun setSearchResultsVisible(visible: Boolean) {
        val visibility = if (visible) View.VISIBLE else View.GONE
        searchResults.visibility = visibility
        searchResultsScroll.visibility = visibility
        if (::nearbyFooter.isInitialized && page == Page.MAP && route == null && progress == null && historyTrip == null) {
            nearbyFooter.visibility = if (visible) View.GONE else View.VISIBLE
        }
        if (::mapTopScroll.isInitialized) mapTopScroll.requestLayout()
    }

    private fun searchNearby(category: String) {
        if (!hasInternet()) { showNotice("Necesitas internet para buscar lugares."); return }
        if (searching) { showNotice("Hay una búsqueda en curso."); return }
        val origin = lastFix ?: menuFix
        if (origin == null) {
            locateMenu()
            showNotice("Primero ubica tu posición.")
            return
        }
        describe(category, "Buscando lugares cercanos…")
        val requestGeneration = ++nearbyRequestGeneration
        val editGeneration = plannerEditGeneration
        searching = true
        worker.execute {
            val local = assets.open("denue_nayarit.tsv").bufferedReader().useLines { lines ->
                lines.filter { it.startsWith(category + "\t") }.map { line ->
                    val fields = line.split('\t')
                    RouteService.Place(fields[1], Point(fields[2].toDouble(), fields[3].toDouble()))
                }.map { val (x,y) = it.point.offsetFrom(origin); hypot(x,y) to it }
                .filter { it.first <= 20000 }.sortedBy { it.first }.take(80).map { it.second }.toList()
            }
            val results = runCatching { local.ifEmpty { RouteService.searchNearby(category, origin) } }
                .let { primary ->
                    if (!primary.getOrNull().isNullOrEmpty()) primary else runCatching {
                        val term = mapOf("Gasolineras" to "gasolinera", "Farmacias" to "farmacia", "Restaurantes" to "restaurante", "Cajeros" to "cajero")[category] ?: category
                        Geocoder(this, Locale.getDefault()).getFromLocationName(term, 40, origin.latitude-.18, origin.longitude-.20, origin.latitude+.18, origin.longitude+.20).orEmpty()
                            .filter { it.hasLatitude() && it.hasLongitude() }.map { RouteService.Place(it.featureName ?: term, Point(it.latitude,it.longitude)) }
                            .filter { val (x,y) = it.point.offsetFrom(origin); hypot(x,y) < 20000 }
                    }
                }
            handler.post {
                if (requestGeneration != nearbyRequestGeneration || !isCurrentPlannerEdit(editGeneration) ||
                    page != Page.MAP || historyTrip != null || progress != null || isDestroyed) return@post
                searching = false
                nearbyPlaces = results.getOrDefault(emptyList())
                val points = JSONArray(nearbyPlaces.map {
                    org.json.JSONObject().put("point", JSONArray(listOf(it.point.latitude, it.point.longitude)))
                        .put("label", it.label).put("category", category)
                })
                js("showPlaces($points)")
                describe(category, if (results.isFailure) "El servicio no respondió. Vuelve a intentar." else if (nearbyPlaces.isEmpty()) "Sin lugares registrados en 20 km." else
                    "${nearbyPlaces.size} resultados en el mapa. Toca uno para agregarlo.")
            }
        }
    }

    private fun choosePoint(point: Point, name: String) {
        if (historyTrip != null || progress != null) {
            showNotice("Un recorrido registrado es de solo lectura.")
            return
        }
        if (selectingOrigin) {
            beginPlannerEdit()
            selectingOrigin = false
            originPoint = point
            originChosen = true
            originLabel.text = name
            originAddress.text = "Origen elegido para este recorrido"
            val currentRoute = route
            if (currentRoute != null && progress == null) {
                val end = destinationPoint ?: currentRoute.points.lastOrNull() ?: return
                routeTo(end, currentRoute.title, intermediatePoints.toList(), stopNames.toList())
            } else {
                showRoute()
                describe("Origen elegido", "Busca un destino o marca uno en el mapa.")
            }
            return
        }
        (destination as? android.widget.AutoCompleteTextView)?.dismissDropDown()
        setSearchResultsVisible(false)
        js("setPin(${point.latitude},${point.longitude})")
        if (route != null && progress == null && selectingDestination) {
            selectingDestination = false
            routeTo(point, name, intermediatePoints.toList(), stopNames.toList())
            return
        }
        if (route != null && progress == null && addingStop) {
            addingStop = false
            val end = destinationPoint ?: return
            routeTo(end, route?.title ?: "Destino", intermediatePoints + point, stopNames + name)
            return
        }
        if (route != null && progress == null) {
            val currentRoute = route ?: return
            showPlannerActionSheet(name, "Añade este punto al plan o cambia su destino.", listOf(
                "Cambiar destino final" to { routeTo(point, name, intermediatePoints.toList(), stopNames.toList()) },
                "Agregar como parada" to {
                    val end = destinationPoint
                    if (end == null) showNotice("No se encontró el destino actual.")
                    else routeTo(end, currentRoute.title, intermediatePoints + point, stopNames + name)
                },
                "Quitar marcador" to { js("clearPin()") },
            ))
        } else {
            showPlannerActionSheet("Punto del mapa", name, listOf(
                "Usar como destino" to { routeTo(point, name, emptyList()) },
                "Usar como inicio" to {
                    beginPlannerEdit()
                    originPoint = point
                    originChosen = true
                    originLabel.text = name
                    originAddress.text = "Origen elegido para guardar la ruta"
                    showRoute()
                },
                "Quitar marcador" to { js("clearPin()") },
            ))
        }
    }

    private fun routeTo(point: Point, title: String, stops: List<Point>, names: List<String> = stopNames) {
        val isCurrentOriginReplan = dispatchingCurrentOriginReplan
        val plannerGeneration = beginPlannerEdit()
        currentOriginReplanInFlight = isCurrentOriginReplan
        if (route != null) routeNeedsRecalculation = true
        val origin = resolvePlannerOrigin(originChosen, originPoint, lastFix, menuFix)
        if (origin == null) {
            if (routeNeedsRecalculation) handlePlannerRecalculationFailure()
            else showNotice("Ubica el punto de partida antes de calcular la ruta.")
            return
        }
        cancelPendingStart()
        originPoint = origin
        destinationPoint = point
        intermediatePoints.clear()
        intermediatePoints.addAll(stops)
        stopNames.clear()
        stopNames.addAll(names)
        searching = true
        if (routeNeedsRecalculation) {
            mapSheetExpanded = true
            describe("Actualizando el recorrido", "El plan anterior no coincide con los cambios.")
            showRoute()
            updateMapNetwork()
        }
        refreshActions()
        worker.execute {
            val result = runCatching {
                plannedRoutes(RouteService.routeOptions(listOf(origin) + stops + point), title)
            }
            handler.post {
                if (!isCurrentPlannerEdit(plannerGeneration) || page != Page.MAP || isDestroyed) return@post
                searching = false
                result.onSuccess { plans ->
                    destinationPoint = point
                    intermediatePoints.clear()
                    intermediatePoints.addAll(stops)
                    stopNames.clear()
                    stopNames.addAll(names)
                    previewEditedRoutes(plans)
                }.onFailure { handlePlannerRecalculationFailure() }
            }
        }
    }

    private fun handlePlannerRecalculationFailure() {
        searching = false
        pendingCurrentOriginReplan = false
        currentOriginReplanInFlight = false
        if (route != null) {
            routeNeedsRecalculation = true
            pendingCurrentOriginReplan = false
            mapSheetExpanded = true
            describe("Plan pendiente de recalcular", "El trazado anterior no coincide con los cambios. Reintenta antes de guardar o iniciar.")
            showRoute()
            updateMapNetwork()
        } else {
            describe("No se pudo calcular el recorrido", "Comprueba la conexión o revisa el destino e inténtalo de nuevo.")
        }
        refreshActions()
    }

    private fun previewEditedRoutes(choices: List<PlannerRouteChoice>) {
        val preferUnpaved = route != null && routeUsesDirt
        preview(choices, preferredRouteChoice(choices, preferUnpaved), preservePlannerSelection = true)
    }

    private inner class MapEvents {
        @android.webkit.JavascriptInterface
        fun selectPoint(latitude: Double, longitude: Double) {
            handler.post {
                val label = when {
                    selectingOrigin -> "Inicio elegido en el mapa"
                    selectingDestination -> "Destino elegido en el mapa"
                    else -> "Punto del mapa ${intermediatePoints.size + 1}"
                }
                choosePoint(Point(latitude, longitude), label)
            }
        }
        @android.webkit.JavascriptInterface
        fun selectPlace(latitude: Double, longitude: Double, name: String) {
            handler.post { choosePoint(Point(latitude, longitude), name) }
        }
    }

    private fun plannedRoutes(options: List<RouteService.RouteOption>, title: String): List<PlannerRouteChoice> =
        options.map { option ->
            PlannerRouteChoice(
                SavedRoute(UUID.randomUUID().toString(), title, option.steps),
                option.unpaved,
            )
        }

    private fun preferredRouteChoice(choices: List<PlannerRouteChoice>, preferUnpaved: Boolean = false): PlannerRouteChoice {
        require(choices.isNotEmpty()) { "The route provider returned no candidates." }
        if (preferUnpaved) choices.firstOrNull { it.unpaved }?.let { return it }
        return choices.firstOrNull { !it.unpaved } ?: choices.first()
    }

    private fun preview(
        choices: List<PlannerRouteChoice>,
        selected: PlannerRouteChoice = preferredRouteChoice(choices),
        preservePlannerSelection: Boolean = false,
    ) {
        val keepAddingStopSelection = preservePlannerSelection && addingStop
        val keepSelectingDestination = preservePlannerSelection && selectingDestination
        val item = selected.route
        routeChoices = choices.toList()
        routeNeedsRecalculation = false
        pendingCurrentOriginReplan = false
        currentOriginReplanInFlight = false
        mapSheetExpanded = true
        if (!originChosen) originPoint = item.points.firstOrNull() ?: originPoint
        destinationPoint = item.points.lastOrNull() ?: destinationPoint
        routeUsesDirt = selected.unpaved
        route = item
        selectingDestination = keepSelectingDestination
        addingStop = keepAddingStopSelection
        js("clearPin()")
        paused = false
        describe(item.title, mapPlanDescription(item), forceReadySummary = true)
        when {
            keepAddingStopSelection -> showPlannerMapPrompt(
                "Elige dónde parar", "El plan se actualizó. Toca dos veces el nuevo punto en el mapa.",
            )
            keepSelectingDestination -> showPlannerMapPrompt(
                "Elige el destino final", "El plan se actualizó. Toca dos veces el nuevo destino en el mapa.",
            )
        }
        updateMapNetwork()
        showRoute()
        renderStops()
        refreshActions()
    }

    private fun showPlannerMapPrompt(title: String, detail: String) {
        if (!::mapStatusMessage.isInitialized || page != Page.MAP || progress != null || historyTrip != null) return
        mapStatusMessage.text = title
        mapStatusMessage.contentDescription = "$title. $detail"
        mapStatusMessage.visibility = View.VISIBLE
        mapTopControls.post(::updateMapInsets)
    }

    private fun renderStops() {
        stopsPanel.removeAllViews()
        historyTrip?.takeIf { historyTrack != null }?.let { trip ->
            val count = trip.stopMarkers.size
            val description = if (!trip.hasSampleTimes) "Sin tiempos GPS para detectar paradas" else if (count == 1) "1 parada registrada por GPS" else "$count paradas registradas por GPS"
            stopsPanel.addView(label(description, 13, MUTED, true).apply {
                setPadding(0, dp(8), 0, dp(8))
            })
            return
        }
        if (destinationPoint == null && intermediatePoints.isEmpty()) return
        val section = row().apply { gravity = Gravity.CENTER_VERTICAL }
        section.addView(label("Paradas del recorrido", 15, INK, true),
            LinearLayout.LayoutParams(0, dp(36), 1f))
        section.addView(action("+ Añadir", false) {
            addingStop = true
            selectingDestination = false
            showPlannerMapPrompt("Elige dónde parar", "Toca dos veces el nuevo punto en el mapa.")
        })
        stopsPanel.addView(action("A · Origen",false,::chooseOrigin).apply { gravity=Gravity.START or Gravity.CENTER_VERTICAL;contentDescription="Cambiar el origen" })
        stopsPanel.addView(section)
        intermediatePoints.forEachIndexed { index, point ->
            val item = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                background = shape(LIGHT, 14)
                setPadding(dp(8), dp(6), dp(6), dp(6))
            }
            item.addView(waypointBadge("${index + 1}", stopColor(index)))
            val name = stopNames.getOrNull(index)?.takeIf { it.isNotBlank() } ?: "Punto del mapa"
            val copy = column().apply {
                addView(label("Parada ${index + 1}", 13, MUTED, true))
                addView(label(name, 14, INK, true).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
            }
            item.addView(copy, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
            item.addView(action("↑", false) { moveStop(index, -1) }.apply {
                contentDescription = "Mover parada ${index + 1} hacia arriba"
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            item.addView(action("↓", false) { moveStop(index, 1) }.apply {
                contentDescription = "Mover parada ${index + 1} hacia abajo"
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            item.addView(action("×", false) { removeStop(index) }.apply {
                contentDescription = "Quitar parada ${index + 1}"
                textSize = 20f
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            stopsPanel.addView(item, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
        }
        val destination = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            background = shape(LIGHT, 14)
            setPadding(dp(8), dp(6), dp(6), dp(6))
        }
        destination.addView(waypointBadge("B", PRIMARY))
        val destinationCopy = column().apply {
            addView(label("Destino final", 13, MUTED, true))
            addView(label(route?.title ?: "Destino", 14, INK, true).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
        }
        destination.addView(destinationCopy, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        destination.addView(action("Cambiar", false) {
            selectingDestination = true
            addingStop = false
            showPlannerMapPrompt("Elige el destino final", "Toca dos veces el nuevo punto en el mapa.")
        })
        stopsPanel.addView(destination, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
    }

    private fun waypointBadge(value: String, color: Int) = TextView(this).apply {
        text = value
        textSize = if (value == "FIN") 9f else 14f
        typeface = Typeface.create("sans-serif-bold", Typeface.BOLD)
        gravity = Gravity.CENTER
        setTextColor(WHITE)
        background = shape(color, 50)
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        contentDescription = if (value == "FIN") "Destino final" else "Parada $value"
    }

    private fun stopColor(index: Int) = STOP_COLORS[index % STOP_COLORS.size]

    private fun moveStop(index: Int, direction: Int) {
        val target = index + direction
        if (target !in intermediatePoints.indices) return
        val selected = destinationPoint ?: return
        java.util.Collections.swap(intermediatePoints, index, target)
        if (target in stopNames.indices && index in stopNames.indices) java.util.Collections.swap(stopNames, index, target)
        routeTo(selected, route?.title ?: "Destino", intermediatePoints.toList(), stopNames.toList())
    }

    private fun removeStop(index: Int) {
        val selected = destinationPoint ?: return
        intermediatePoints.removeAt(index)
        if (index in stopNames.indices) stopNames.removeAt(index)
        routeTo(selected, route?.title ?: "Destino", intermediatePoints.toList(), stopNames.toList())
    }

    private fun summary(item: SavedRoute): String {
        val meters = item.steps.sumOf { step -> step.geometry.zipWithNext().sumOf { (a, b) ->
            val (x, y) = a.offsetFrom(b)
            hypot(x, y)
        } }.roundToInt()
        val minutes = (item.steps.sumOf { it.durationSeconds } / 60).roundToInt().coerceAtLeast(1)
        val arrival = java.text.SimpleDateFormat("h:mm a", Locale.getDefault()).format(java.util.Date(System.currentTimeMillis() + minutes * 60_000L))
        val fuel = meters / 1000.0 / 40.0
        return "${distanceText(meters)} · $minutes min · Llegada aprox. $arrival · ${String.format(Locale.getDefault(), "%.2f L", fuel)} estimados" +
            if (item.saved) " · Plan guardado para usar sin conexión; el mapa requiere Internet" else ""
    }

    private fun saveSelected() {
        if (routeNeedsRecalculation) {
            showNotice("Recalcula el plan antes de guardarlo.")
            return
        }
        val selected = route ?: return
        runCatching { library.save(selected) }.onSuccess {
            route = it
            replacePlannerRouteChoice(it)
            describe(it.title, "Ruta y maniobras guardadas en el teléfono.")
            refreshActions()
            queueSync()
        }.onFailure { describe("No se pudo guardar la ruta", "Comprueba el espacio disponible.") }
    }

    private fun replacePlannerRouteChoice(updated: SavedRoute) {
        routeChoices = routeChoices.map { choice ->
            if (choice.route.id == updated.id) choice.copy(route = updated) else choice
        }
    }

    private fun favoriteSelected() {
        if (routeNeedsRecalculation) {
            showNotice("Recalcula el plan antes de marcarlo como frecuente.")
            return
        }
        val selected = route ?: return
        runCatching { library.toggleFavorite(selected) }.onSuccess {
            route = it
            replacePlannerRouteChoice(it)
            describe(it.title, if (it.favorite) "Añadida a Frecuentes y Guardadas." else "Quitada de Frecuentes.")
            refreshActions()
            queueSync()
        }.onFailure { describe("No se pudo actualizar la ruta", "Comprueba el espacio disponible.") }
    }

    private var startGeneration = 0L

    private fun cancelPendingStart() {
        startGeneration++
        pendingTrip = null
        if (pendingTripStart != null) {
            pendingTripStart = null
            if (progress == null) stopFixes()
        }
    }

    private fun canStart(selected: SavedRoute) = !leavingSession && !isDestroyed && !routeNeedsRecalculation &&
        progress == null && historyTrip == null && page == Page.MAP && !searching && searchQuery == null &&
        selected.matchesItinerary(route)

    private fun askToStart() {
        if (routeNeedsRecalculation) {
            showNotice("Recalcula el plan antes de iniciar el recorrido.")
            return
        }
        val selected = route ?: return
        cancelPendingStart()
        val ticket = startGeneration
        withLocation {
            if (ticket != startGeneration || !canStart(selected)) return@withLocation
            if (destinationPoint == null || !hasInternet()) {
                if (dashboardConnected && home.motorcycleRegistered()) beginTrip(selected)
                else connectBeforeTrip(selected)
            } else {
                pendingTripStart = selected
                if (!startFixes()) pendingTripStart = null
                else describe("Buscando tu ubicación actual", "Ajustaremos el inicio de esta navegación a tu posición.")
            }
        }
    }

    private fun prepareActualStart(selected: SavedRoute, current: Point) {
        val destination = destinationPoint ?: selected.points.lastOrNull() ?: run {
            connectBeforeTrip(selected)
            return
        }
        val ticket = startGeneration
        val confirmed = confirmedStartAt?.let { prior ->
            val (north, east) = current.offsetFrom(prior)
            hypot(north, east) < 50.0 && selected.matchesItinerary(route)
        } == true
        if (confirmed) {
            confirmedStartAt = null
            if (dashboardConnected && home.motorcycleRegistered()) beginTrip(selected)
            else connectBeforeTrip(selected)
            return
        }
        describe("Ajustando el recorrido", "La navegación comenzará desde donde estás ahora.")
        worker.execute {
            val result = runCatching {
                plannedRoutes(RouteService.routeOptions(listOf(current) + intermediatePoints + destination), selected.title)
            }
            handler.post {
                if (ticket != startGeneration || !canStart(selected)) return@post
                result.onSuccess { plans ->
                    routeChoices = plans.toList()
                    val activeChoice = preferredRouteChoice(plans, preferUnpaved = routeUsesDirt)
                    val activeRoute = activeChoice.route
                    routeUsesDirt = activeChoice.unpaved
                    route = activeRoute
                    originPoint = current
                    originChosen = false
                    originLabel.text = "Tu ubicación actual"
                    originAddress.text = home.locationAddress()
                    showRoute()
                    renderStops()
                    if (plans.size > 1) {
                        confirmedStartAt = current
                        describe("Confirma la ruta ajustada", "El punto de partida cambió. Elige una alternativa antes de iniciar.")
                        openPlannerPanel(PlannerPanel.OPTIONS)
                    } else if (dashboardConnected && home.motorcycleRegistered()) beginTrip(activeRoute)
                    else connectBeforeTrip(activeRoute)
                }.onFailure {
                    describe("No se pudo ajustar el inicio", "Comprueba la conexión y vuelve a intentarlo.")
                    refreshActions()
                }
            }
        }
    }

    private fun connectBeforeTrip(selected: SavedRoute) {
        pendingTrip = selected
        val address = preferences.getString("motorcycle_address", null)
        if (address != null) startDashboardLink(address)
        else {
            describe("Vincula tu moto", "Abre Mi moto para buscarla antes de iniciar la guía.")
            showSettings()
        }
    }

    private fun handleDashboardStatus(label: String, ready: Boolean) {
        dashboardStatusLabel = label
        val registered = preferences.getString("motorcycle_address", null) != null
        if (!registered) {
            dashboardConnected = false
            if (::home.isInitialized) home.setMotorcycleState("", false, false)
            refreshMotorcycleScreen()
            return
        }
        dashboardConnected = ready
        if (::home.isInitialized) home.setMotorcycleState(
            preferences.getString("motorcycle_name", "Mi XPulse") ?: "Mi XPulse", true, ready,
        )
        if (ready && dashboardService?.isRecordingFreeRide() == true) {
            home.setMotorcycleStatus("Moto conectada · Registrando conducción libre", true)
        }
        refreshMotorcycleScreen()
        if (ready) {
            pendingTrip?.also {
                pendingTrip = null
                beginTrip(it)
            }
        }
    }

    private fun startDashboardLink(address: String) {
        preferences.edit().putString("motorcycle_address", address).apply()
        dashboardStatusLabel = "Conectando con la moto…"
        val name = preferences.getString("motorcycle_name", "Mi XPulse") ?: "Mi XPulse"
        home.setMotorcycleState(name, true, false)
        dashboardService?.addStatusListener(dashboardStatusListener, notifyCurrent = false)
        refreshMotorcycleScreen()
        requestConnectionNotificationPermission()
        DashboardService.start(this, DashboardService.ACTION_CONNECT, address)
        if (!dashboardBound) {
            dashboardBound = bindService(Intent(this, DashboardService::class.java), dashboardConnection, BIND_AUTO_CREATE)
        }
    }

    private fun sendDashboard(frame: mx.xpulse.rutas.protocol.FrameFields?) {
        dashboardService?.send(frame)
    }

    private fun disconnectDashboard() {
        dashboardConnected = false
        dashboardStatusLabel = "Sin moto registrada"
        preferences.edit().remove("motorcycle_address").remove("motorcycle_name").apply()
        refreshMotorcycleScreen()
        dashboardService?.removeStatusListener(dashboardStatusListener)
        DashboardService.stop(this)
        home.setMotorcycleState("", false, false)
    }

    private fun beginTrip(selected: SavedRoute) {
        if (!canStart(selected)) return
        plannerDraftBeforeHistory = null
        historyTrip = null
        if (!startFixes()) return
        DashboardService.guided(this, true)
        menuLocation.cancel()
        progress = RouteProgress(selected.steps)
        waitingForRoad = true
        entryAnnounced = false
        tripStart = System.currentTimeMillis()
        tripMeters = 0.0
        tripPoint = null
        tripTrack.clear()
        offRouteFixes = 0
        nextStopIndex = 0
        routeGeneration++
        lastAnnouncement = null
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        js("startFollowing()")
        describe("Recorrido iniciado", "Buscando tu posición sobre el trazado.")
        handler.postDelayed(staleFix, 8_000L)
        speak("Recorrido iniciado.")
        refreshActions()
    }

    private fun startFreeRide() {
        if (!started || progress != null || freeRide) return
        withLocation {
            if (startFixes()) {
                freeRide = true
                freeRideStart = System.currentTimeMillis()
                freeRidePoints.clear()
                lastFix?.let(::recordFreeRidePoint)
                describe("Conducción libre activa", "Guardando tu recorrido en el teléfono, sin necesitar Internet.")
                home.setMotorcycleStatus("Conducción libre · recorrido guardándose en este teléfono", true)
            }
        }
    }

    private fun recordFreeRidePoint(point: Point) {
        val previous = freeRidePoints.lastOrNull()?.point
        if (previous == null) {
            freeRidePoints += TrackSample(point, System.currentTimeMillis())
            return
        }
        val (x, y) = point.offsetFrom(previous)
        val meters = hypot(x, y)
        if (meters in 8.0..180.0) freeRidePoints += TrackSample(point, System.currentTimeMillis())
        else if (meters > 180) freeRidePoints += TrackSample(point, System.currentTimeMillis())
    }

    private fun finishFreeRide() {
        if (!freeRide) return
        freeRide = false
        stopFixes()
        val samples = freeRidePoints.toList()
        val points = samples.map { it.point }
        val meters = points.zipWithNext().sumOf { (a, b) ->
            val (x, y) = b.offsetFrom(a)
            hypot(x, y)
        }.roundToInt()
        if (meters >= 100 && points.size >= 2) {
            val selected = SavedRoute(UUID.randomUUID().toString(), "Conducción libre", listOf(
                mx.xpulse.rutas.navigation.LegStep(points, 0.0, null, "Recorrido libre", "Conducción libre")
            ))
            val entry = Trip(selected.id, freeRideStart, System.currentTimeMillis(), meters, true, samples)
            runCatching { library.record(selected, entry) }
            if (page == Page.HISTORY) renderLibrary()
            queueSync()
            describe("Recorrido libre guardado", "Se registró localmente en el historial.")
        }
        freeRidePoints.clear()
        home.setMotorcycleStatus("Moto vinculada", false)
    }

    private fun pauseTrip() {
        paused = true
        routeGeneration++ // Replies started before pausing cannot overwrite the resumed guidance state.
        rerouting = false
        handler.removeCallbacks(staleFix)
        stopFixes()
        sendDashboard(null)
        voice?.stop()
        describe("Ruta en pausa", "Cuando estés listo, reanuda para continuar desde el siguiente tramo.")
        refreshActions()
    }

    private fun resumeTrip() {
        paused = false
        if (startFixes()) {
            resumeNeedsCheck = true
            handler.removeCallbacks(staleFix)
            handler.postDelayed(staleFix, 8_000L)
            describe("Reanudando ruta…", "Buscando tu posición actual.")
            lastAnnouncement = null
            refreshActions()
        } else paused = true
    }

    private fun rebuildRouteFrom(origin: Point) {
        if (rerouting || progress == null || paused) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastRerouteAt < 12_000L) return
        val selected = route ?: return
        val destination = destinationPoint ?: selected.points.lastOrNull() ?: return
        lastRerouteAt = now
        rerouting = true
        val generation = ++routeGeneration
        val remainingStops = intermediatePoints.drop(nextStopIndex)
        val remainingNames = stopNames.drop(nextStopIndex)
        describe("Recalculando recorrido", "Buscando una ruta desde tu ubicación actual.")
        worker.execute {
            val result = runCatching {
                plannedRoutes(RouteService.routeOptions(listOf(origin) + remainingStops + destination), selected.title)
            }
            handler.post {
                if (generation != routeGeneration || progress == null || paused || isDestroyed) return@post
                rerouting = false
                result.onSuccess { plans ->
                    routeChoices = plans.toList()
                    val selectedChoice = preferredRouteChoice(plans, preferUnpaved = routeUsesDirt)
                    val updated = selectedChoice.route
                    routeUsesDirt = selectedChoice.unpaved
                    route = updated
                    originPoint = origin
                    intermediatePoints.clear()
                    intermediatePoints.addAll(remainingStops)
                    stopNames.clear()
                    stopNames.addAll(remainingNames)
                    progress = RouteProgress(updated.steps)
                    waitingForRoad = true
                    entryAnnounced = false
                    offRouteFixes = 0
                    nextStopIndex = 0
                    lastAnnouncement = null
                    showRoute()
                    describe("Ruta actualizada", "Indicaciones calculadas desde tu ubicación actual.")
                    refreshActions()
                }.onFailure {
                    describe("Sin recálculo", "Consulta el trazado cuando sea seguro. La guía se reanudará al recuperar la ruta.")
                }
            }
        }
    }

    private fun endTrip(arrived: Boolean, message: String, stopVoice: Boolean = true, savePerformed: Boolean = false) {
        val selected = route
        if (progress == null || selected == null) return
        progress = null
        routeGeneration++
        rerouting = false
        paused = false
        stopFixes()
        handler.removeCallbacks(staleFix)
        if (stopVoice) voice?.stop()
        sendDashboard(null)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val performed = arrived || (savePerformed && tripMeters >= 100)
        val entry = Trip(selected.id, tripStart, System.currentTimeMillis(), tripMeters.roundToInt(), arrived, tripTrack.toList())
        val stored = performed && runCatching { library.record(selected, entry) }.isSuccess
        if (stored) queueSync()
        DashboardService.guided(this, false)
        releaseDashboardIfIdle()
        describe(message, tripEndMessage(arrived = arrived, performed = performed, stored = stored))
        if (page == Page.HISTORY) renderLibrary()
        refreshActions()
    }

    private fun announce(guidance: Guidance) {
        val maneuver = guidance.instruction
        val threshold = when {
            guidance.meters <= 35 -> 35
            guidance.meters <= 120 -> 120
            guidance.meters <= 350 -> 350
            else -> 1_000
        }
        val key = guidance.stepIndex to threshold
        if (key == lastAnnouncement) return
        lastAnnouncement = key
        speak("En ${guidance.meters} metros, ${maneuver.lowercase()}.")
    }

    private fun speak(text: String) {
        if (voiceEnabled && voiceReady) {
            voice?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "xpulse-${SystemClock.elapsedRealtime()}")
        }
    }

    private fun toggleVoice() {
        if (!voiceReady) {
            showPlannerActionSheet(
                "Voz en español sin conexión",
                "Descarga una voz en español en los ajustes de texto a voz de Android y vuelve a abrir XPulse Rutas.",
                listOf("Entendido" to {})
            )
            return
        }
        voiceEnabled = !voiceEnabled
        getPreferences(MODE_PRIVATE).edit().putBoolean("voice", voiceEnabled).apply()
        updateVoiceButton()
        if (!voiceEnabled) voice?.stop()
    }

    private fun updateVoiceButton() {
        if (::rideVoice.isInitialized) {
            rideVoice.alpha = if (voiceReady) 1f else .65f
            rideVoice.contentDescription = when {
                !voiceReady -> "Narración no disponible: instala una voz en español"
                voiceEnabled -> "Desactivar la narración"
                else -> "Activar la narración"
            }
        }
        if (!::voiceControl.isInitialized) return
        voiceControl.text = when {
            !voiceReady -> "Voz en español no disponible"
            voiceEnabled -> "Narración activada · tocar para pausar"
            else -> "Narración pausada · tocar para activar"
        }
        voiceControl.isEnabled = voiceReady
    }

    private fun withLocation(action: () -> Unit) {
        requirePermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            Manifest.permission.ACCESS_FINE_LOCATION, action)
    }

    private fun requirePermissions(permissions: Array<String>, required: String, action: () -> Unit) {
        if (checkSelfPermission(required) == PackageManager.PERMISSION_GRANTED &&
            permissions.filterNot { it == Manifest.permission.ACCESS_COARSE_LOCATION }.all {
                checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
            }
        ) action()
        else {
            val reason = if (required == Manifest.permission.BLUETOOTH_CONNECT) {
                PermissionReason.NEARBY_DEVICES
            } else PermissionReason.PRECISE_LOCATION
            PermissionRationaleDialog.show(this, reason, onPrimary = {
                permissionAction = action
                requestPermissions(permissions, PERMISSIONS)
            })
        }
    }

    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (!::home.isInitialized || leavingSession || account.userId == null) return
        if (code == NOTIFICATION_PERMISSION) { maybePromptBackgroundLocation(); return }
        if (code == MENU_LOCATION) {
            menuLocation.refresh()
            if (!menuLocation.allowed()) showNotice("Puedes habilitar la ubicación en los permisos de XPulse Rutas.")
            return
        }
        if (code != PERMISSIONS) return
        val action = permissionAction
        permissionAction = null
        if (results.isNotEmpty() && results.all { it == PackageManager.PERMISSION_GRANTED }) action?.invoke()
        else {
            val denied = permissions.indices.filter { results.getOrNull(it) != PackageManager.PERMISSION_GRANTED }
                .mapNotNull { index -> permissions.getOrNull(index) }
            if (denied.any { it == Manifest.permission.BLUETOOTH_SCAN || it == Manifest.permission.BLUETOOTH_CONNECT }) {
                showNotice(motorcycleScanMessage(MotorcycleScanFailure.PERMISSION_DENIED))
            } else showNotice("Permiso de ubicación pendiente. Autoriza el acceso para continuar con la guía.")
        }
    }

    private fun startFixes(): Boolean {
        if (!locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            describe("Activa el GPS", "La posición del teléfono permite seguir las indicaciones.")
            return false
        }
        return try {
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, fixListener, Looper.getMainLooper())
            true
        } catch (_: SecurityException) {
            describe("GPS sin permiso", "Autoriza el acceso a ubicación precisa.")
            false
        }
    }

    private fun stopFixes() = locations.removeUpdates(fixListener)

    @Suppress("DEPRECATION")
    private fun enablePresence(address: String) {
        val manager = getSystemService(android.companion.CompanionDeviceManager::class.java)
        if (manager == null) { showNotice("Este teléfono no admite la vinculación automática."); return }
        if (manager.associations.any { it.equals(address, true) }) {
            manager.startObservingDevicePresence(address)
            showNotice("Conexión automática activada.")
            return
        }
        val filter = android.bluetooth.le.ScanFilter.Builder().setDeviceAddress(address).build()
        val request = android.companion.AssociationRequest.Builder().setSingleDevice(true)
            .addDeviceFilter(android.companion.BluetoothLeDeviceFilter.Builder().setScanFilter(filter).build()).build()
        manager.associate(request, object : android.companion.CompanionDeviceManager.Callback() {
            override fun onDeviceFound(sender: android.content.IntentSender) {
                startIntentSenderForResult(sender, 901, null, 0, 0, 0)
            }
            override fun onFailure(error: CharSequence?) { showNotice("Enciende la moto y vuelve a vincularla.") }
        }, handler)
    }

    @Deprecated("Compatibilidad con Android 12")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 901 && resultCode == RESULT_OK) {
            preferences.getString("motorcycle_address", null)?.let {
                getSystemService(android.companion.CompanionDeviceManager::class.java).startObservingDevicePresence(it)
                showNotice("Conexión automática activada.")
            }
        }
    }

    private fun queueSync() {
        val owner = account.userId ?: return
        val routeLibrary = RouteLibrary(this, owner)
        routeLibrary.pendingSyncRevision()?.let { RouteSyncScheduler.enqueue(this, owner, it) }
        if (!hasInternet()) return
        worker.execute {
            val outcome = runCatching { account.sync(routeLibrary, pullOnly = true) }
            handler.post {
                if (isDestroyed || leavingSession || account.userId != owner) return@post
                if (outcome.isSuccess && (page == Page.HISTORY || page == Page.SAVED || page == Page.FAVORITES)) {
                    renderLibrary()
                }
            }
        }
    }

    private var signingIn = false
    private val loginCancel = android.os.CancellationSignal()
    private var leavingSession = false
    private val sessionChanges = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        if (::library.isInitialized && !leavingSession && account.userId != library.userId && !isDestroyed) {
            leavingSession = true
            RouteSyncScheduler.cancel(this)
            unregisterMapNetworkCallback()
            stopFixes()
            stopService(Intent(this, DashboardService::class.java))
            setContentView(View(this).apply { setBackgroundColor(PAPER) })
            recreate()
        }
    }

    private fun showLoginGate() {
        lateinit var screen: LoginScreen
        screen = LoginScreen(this) {
            if (!signingIn && !isDestroyed && !isFinishing) {
                signingIn = true
                screen.setLoginState(true)
                startGoogleSignIn(onSuccess = {
                    if (!isDestroyed && !isFinishing) recreate()
                }, onFailure = { message ->
                    if (!isDestroyed && !isFinishing) {
                        signingIn = false
                        screen.setLoginState(false, message)
                    }
                })
            }
        }
        screen.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
            view.setPadding(bars.left,bars.top,bars.right,bars.bottom); insets
        }
        setContentView(screen)
    }

    private fun startGoogleSignIn(onSuccess: () -> Unit, onFailure: (String) -> Unit) {
        val nonce = UUID.randomUUID().toString()
        val hash = MessageDigest.getInstance("SHA-256").digest(nonce.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val option = GetSignInWithGoogleOption.Builder("554367145748-11uicjnil5k3k4jijkrbic9m5pikigf7.apps.googleusercontent.com")
            .setNonce(hash)
            .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        CredentialManager.create(this).getCredentialAsync(this, request, loginCancel, mainExecutor,
            object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                override fun onResult(result: GetCredentialResponse) {
                    if (isDestroyed || isFinishing) return
                    val token = runCatching { GoogleIdTokenCredential.createFrom(result.credential.data).idToken }
                        .getOrElse { onFailure(googleSignInFailureMessage(GoogleSignInFailure.TOKEN)); return }
                    worker.execute {
                        val auth = runCatching { account.exchangeGoogle(token, nonce) }
                        handler.post {
                            if (!isFinishing && !isDestroyed && !loginCancel.isCanceled) {
                                auth.mapCatching { account.acceptGoogle(it) }.onSuccess { onSuccess() }
                                    .onFailure { onFailure(googleSignInFailureMessage(GoogleSignInFailure.EXCHANGE)) }
                            }
                        }
                    }
                }
                override fun onError(e: GetCredentialException) {
                    onFailure(googleSignInFailureMessage(
                        if (e is androidx.credentials.exceptions.GetCredentialCancellationException) GoogleSignInFailure.CANCELLED
                        else GoogleSignInFailure.PROVIDER,
                    ))
                }
            })
    }

    private fun showAccount() {
        val savedMotorcycle = preferences.getString("motorcycle_address", null) != null ||
            DashboardService.hasSavedMotorcycle(this)
        val stateKnown = !savedMotorcycle || dashboardService != null
        if (!accountSignOutAllowed(stateKnown, dashboardService?.isRecordingFreeRide() == true,
                guidedActive = progress != null, activityRecording = freeRide)) {
            if (!stateKnown) {
                if (!dashboardBound) dashboardBound = bindService(Intent(this, DashboardService::class.java), dashboardConnection, BIND_AUTO_CREATE)
                showNotice("Comprobando el registro de la moto. Espera un momento y vuelve a abrir Cuenta.")
            } else showNotice("Finaliza el recorrido antes de cambiar de cuenta.")
            return
        }
        val owner = account.userId ?: return
        accountSyncController = showGarageAccount(this, account.email, sync = { controller ->
            if (!accountSyncTracker.tryBegin(owner)) {
                controller.setState(accountSyncTracker.stateFor(owner))
                return@showGarageAccount
            }
            accountSyncController = controller
            if (!hasInternet()) {
                accountSyncTracker.finish(owner, AccountSyncState.OFFLINE)
                accountSyncController?.setState(AccountSyncState.OFFLINE)
                return@showGarageAccount
            }
            worker.execute {
                val result = runCatching { account.sync(RouteLibrary(this, owner), forceUpload = true) }
                handler.post {
                    if (!isDestroyed && !leavingSession && account.userId == owner) {
                        val outcome = if (result.isSuccess) AccountSyncState.SUCCEEDED else AccountSyncState.FAILED
                        if (result.isSuccess) library.reload()
                        accountSyncTracker.finish(owner, outcome)
                        accountSyncController?.setState(outcome)
                    }
                }
            }
        }, signOut = {
            val saved = preferences.getString("motorcycle_address", null) != null ||
                DashboardService.hasSavedMotorcycle(this)
            val known = !saved || dashboardService != null
            if (!accountSignOutAllowed(known, dashboardService?.isRecordingFreeRide() == true,
                    guidedActive = progress != null, activityRecording = freeRide)) {
                if (!known) {
                    if (!dashboardBound) dashboardBound = bindService(Intent(this, DashboardService::class.java), dashboardConnection, BIND_AUTO_CREATE)
                    showNotice("Comprobando el registro de la moto. Espera un momento para cerrar sesión.")
                } else showNotice("Finaliza el recorrido antes de cerrar sesión.")
                false
            } else {
                leavingSession = true
                unregisterMapNetworkCallback()
                account.signOut()
                RouteSyncScheduler.cancel(this)
                stopService(Intent(this, DashboardService::class.java))
                setContentView(View(this).apply { setBackgroundColor(Color.BLACK) })
                recreate()
                true
            }
        }, initialState = accountSyncTracker.stateFor(owner))
    }

    private fun currentMotorcyclePresentation(): MotorcyclePresentation {
        val registered = preferences.getString("motorcycle_address", null) != null
        val name = if (registered) preferences.getString("motorcycle_name", "Mi XPulse") ?: "Mi XPulse" else null
        return motorcyclePresentation(name, dashboardStatusLabel, dashboardConnected,
            dashboardService?.isRecordingFreeRide() == true)
    }

    private fun refreshMotorcycleScreen() {
        val screen = motorcycleScreen ?: return
        screen.bind(currentMotorcyclePresentation())
        screen.showFeedback(dashboardService?.rideStorageWarning().orEmpty())
    }

    private fun showSettings() {
        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val screen = MotorcycleScreen(
            this,
            onBack = { dialog.dismiss() },
            onSearch = ::showDashboardPicker,
            onRename = { if (preferences.getString("motorcycle_address", null) != null) renameMotorcycle() else showDashboardPicker() },
            onAndroidAssociation = {
                preferences.getString("motorcycle_address", null)?.let(::enablePresence)
            },
            onReplace = {
                val name = preferences.getString("motorcycle_name", "Mi XPulse") ?: "Mi XPulse"
                AlertDialog.Builder(this).setTitle("Cambiar moto")
                    .setMessage("Se quitará $name y podrás buscar otra moto.")
                    .setPositiveButton("Continuar") { _, _ -> disconnectDashboard(); showDashboardPicker() }
                    .setNegativeButton("Cancelar", null).show()
            },
            onHistory = { dialog.dismiss(); selectPage(Page.HISTORY) },
        )
        motorcycleDialog = dialog
        motorcycleScreen = screen
        dialog.setContentView(screen)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnDismissListener {
            if (motorcycleDialog === dialog) {
                motorcycleDialog = null
                motorcycleScreen = null
            }
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))
            setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT)
            navigationBarColor = Color.BLACK
            if (android.os.Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(true)
        }
        refreshMotorcycleScreen()
    }

    private fun renameMotorcycle() {
        val input = EditText(this).apply {
            hint = "Nombre de la moto"
            setSingleLine()
            setText(preferences.getString("motorcycle_name", "Mi XPulse"))
            setSelection(text.length)
        }
        AlertDialog.Builder(this).setTitle("Nombre de la moto")
            .setView(input)
            .setPositiveButton("Guardar") { _, _ ->
                val name = input.text.toString().trim().ifBlank { "Mi XPulse" }
                preferences.edit().putString("motorcycle_name", name).apply()
                home.setMotorcycleState(name, true, dashboardConnected)
                refreshMotorcycleScreen()
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun showDashboardPicker() {
        requirePermissions(arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT),
            Manifest.permission.BLUETOOTH_CONNECT, ::scanDashboard)
    }

    private fun scanDashboard() {
        val adapter = getSystemService(BluetoothManager::class.java).adapter
        val ble = adapter?.bluetoothLeScanner
        if (ble == null) {
            showNotice(motorcycleScanMessage(MotorcycleScanFailure.BLUETOOTH_OFF))
            return
        }
        found.clear()
        scanLabels.clear()
        val generation = scanSession.begin()
        val callback = createScanCallback(generation)
        scanCallback = callback
        val choices = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, scanLabels)
        scanDialog = AlertDialog.Builder(this).setTitle("Buscando moto…")
            .setAdapter(choices) { _, index ->
                found.values.elementAtOrNull(index)?.let { device ->
                    nameAndRegisterMotorcycle(device)
                }
            }
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Buscar otra vez") { _, _ -> handler.post { showDashboardPicker() } }
            .create().also { dialog ->
                dialog.setOnDismissListener { stopScan(); scanDialog = null }
                dialog.show()
            }
        scanner = ble
        val timeout = scanTimeout(generation)
        scanTimeout = timeout
        try {
            ble.startScan(callback)
            handler.postDelayed(timeout, 10_000)
        } catch (_: SecurityException) {
            scanDialog?.setTitle("Sin permiso Bluetooth")
            showNotice(motorcycleScanMessage(MotorcycleScanFailure.PERMISSION_DENIED))
            stopScan()
        }
    }

    private fun nameAndRegisterMotorcycle(device: BluetoothDevice) {
        val input = EditText(this).apply {
            hint = "Ej. Mi XPulse"
            setSingleLine()
            setText("Mi XPulse")
            setSelection(text.length)
        }
        AlertDialog.Builder(this).setTitle("Nombra tu moto")
            .setMessage("Así aparecerá en XPulse Rutas.")
            .setView(input)
            .setPositiveButton("Vincular moto") { _, _ ->
                val name = input.text.toString().trim().ifBlank { "Mi XPulse" }
                preferences.edit().putString("motorcycle_name", name).apply()
                home.setMotorcycleState(name, true, false)
                startDashboardLink(device.address)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun createScanCallback(generation: Int) = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handler.post {
                if (!scanSession.isCurrent(generation) || scanner == null) return@post
                val device = result.device
                val name = result.scanRecord?.deviceName ?: runCatching { device.name }.getOrNull() ?: return@post
                if (!name.contains("HERO", true) && !name.contains("XPULSE", true)) return@post
                if (found.putIfAbsent(device.address, device) == null) {
                    val dialog = scanDialog ?: return@post
                    @Suppress("UNCHECKED_CAST")
                    val adapter = dialog.listView.adapter as? android.widget.ArrayAdapter<String>
                    adapter?.add(name)
                    dialog.setTitle("Selecciona la moto")
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post {
                if (!scanSession.isCurrent(generation)) return@post
                scanDialog?.setTitle("Falló la búsqueda Bluetooth")
                showNotice(motorcycleScanMessage(MotorcycleScanFailure.SCAN_FAILED))
                stopScan()
            }
        }
    }

    private fun stopScan() {
        scanSession.stop()
        scanTimeout?.let(handler::removeCallbacks)
        scanTimeout = null
        val activeScanner = scanner
        val activeCallback = scanCallback
        scanner = null
        scanCallback = null
        if (activeScanner != null && activeCallback != null) {
            runCatching { activeScanner.stopScan(activeCallback) }
        }
    }

    private fun registerMapNetworkCallback() {
        if (mapNetworkCallbackRegistered) return
        runCatching {
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(mapNetworkCallback)
            mapNetworkCallbackRegistered = true
        }
    }

    private fun unregisterMapNetworkCallback() {
        if (!mapNetworkCallbackRegistered) return
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(mapNetworkCallback) }
        mapNetworkCallbackRegistered = false
    }

    private fun mapNetworkPresentationForCurrentMap(validatedInternet: Boolean) = mapNetworkPresentation(
        validatedInternet = validatedInternet,
        routeVisible = routePointsForDisplay().isNotEmpty() || progress != null,
    )

    private fun updateMapNetwork() {
        onlineTiles = hasInternet()
        val presentation = mapNetworkPresentationForCurrentMap(onlineTiles)
        if (::mapStatusLabel.isInitialized) {
            mapStatusLabel.text = presentation.title
            mapStatusLabel.contentDescription = "${presentation.title}. ${presentation.detail}"
            mapStatusLabel.setTextColor(if (onlineTiles) WHITE else Color.rgb(255, 113, 89))
        }
        if (::mapNetworkNotice.isInitialized) {
            val showOfflineNotice = page == Page.MAP && !onlineTiles
            val changed = (mapNetworkNotice.visibility == View.VISIBLE) != showOfflineNotice
            mapNetworkNotice.visibility = if (showOfflineNotice) View.VISIBLE else View.GONE
            if (showOfflineNotice) mapNetworkNotice.text = "${presentation.title}\n${presentation.detail}"
            if (changed) mapNetworkNotice.post(::updateMapInsets)
        }
        js("setOnline($onlineTiles)")
    }

    private fun hasInternet(): Boolean {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        return connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    private fun showRoute() {
        js("setGuidanceMode(${progress != null})")
        js("setHistoryReadOnly(${historyTrip != null || progress != null})")
        val points = routePointsForDisplay()
        val coordinates = JSONArray(points.map { JSONArray(listOf(it.latitude, it.longitude)) })
        if (historyTrack != null) {
            val start = points.firstOrNull()
            val end = points.lastOrNull()
            val marks = JSONArray(listOfNotNull(
                start?.let { org.json.JSONObject().put("lat", it.latitude).put("lon", it.longitude)
                    .put("role", "start").put("label", "Inicio real") },
                end?.let { org.json.JSONObject().put("lat", it.latitude).put("lon", it.longitude)
                    .put("role", "finish").put("label", "Fin real") },
            ))
            val stops = JSONArray(historyTrip?.stopMarkers?.map { (point, duration) ->
                org.json.JSONObject().put("lat", point.latitude).put("lon", point.longitude)
                    .put("role", "pause").put("label", "Parada · ${duration / 60_000} min")
            } ?: emptyList<org.json.JSONObject>())
            js("showRoute($coordinates,$marks,false,$stops,false)")
            return
        }
        val waypoints = plannerWaypoints()
        val historicalPlan = historyTrip != null && route != null
        js("showRoute($coordinates,${JSONArray(waypoints)},$routeUsesDirt,[],${progress != null},$historicalPlan)")
    }

    private fun routePointsForDisplay(): List<Point> =
        historyTrack ?: if (routeNeedsRecalculation) emptyList() else route?.points.orEmpty()

    private fun plannerWaypoints(): List<org.json.JSONObject> {
        val routePoints = if (routeNeedsRecalculation) emptyList() else route?.points.orEmpty()
        return buildList {
            (routePoints.firstOrNull() ?: originPoint)?.let { add(org.json.JSONObject().put("lat", it.latitude).put("lon", it.longitude)
                .put("role", "start").put("label", "Inicio")) }
            intermediatePoints.forEachIndexed { index, point ->
                add(org.json.JSONObject().put("lat", point.latitude).put("lon", point.longitude)
                    .put("role", "stop").put("number", index + 1)
                    .put("label", stopNames.getOrNull(index) ?: "Parada ${index + 1}"))
            }
            destinationPoint?.let { add(org.json.JSONObject().put("lat", it.latitude).put("lon", it.longitude)
                .put("role", "finish").put("label", route?.title ?: "Destino final")) }
        }
    }

    private fun showPosition(fix: Point) = js("showPosition(${fix.latitude},${fix.longitude})")

    private fun js(script: String) {
        if (mapReady) map.evaluateJavascript(script, null)
    }

    private fun describe(title: String, detail: String, forceReadySummary: Boolean = false) {
        val riding = progress != null
        val transientResult = isTransientMapFeedback(title, busy = searching || searchQuery != null)
        val keepReadySummary = !routeNeedsRecalculation && shouldKeepRouteSummary(
            hasRoute = route != null, guided = riding, history = historyTrip != null, transient = transientResult
        )
        if (::mapStatusMessage.isInitialized) {
            val showInline = page == Page.MAP && !riding && historyTrip == null &&
                (route == null || transientResult || routeNeedsRecalculation) && title.isNotBlank()
            mapStatusMessage.visibility = if (showInline) View.VISIBLE else View.GONE
            if (showInline) {
                val inProgress = searching || searchQuery != null
                mapStatusMessage.text = if (title == "Elige un destino") detail else "$title · $detail"
                mapStatusMessage.contentDescription = "$title. $detail"
                mapStatusMessage.setTextColor(if (inProgress) cream else MUTED)
                mapStatusMessage.setTypeface(null, if (inProgress) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        turnInstruction.visibility = View.GONE
        val guidanceNotice = riding && (isGuidanceNotice(title) || paused)
        guidanceTitle.visibility = if (riding || guidanceNotice) View.GONE else View.VISIBLE
        guidanceDetail.visibility = if (riding) View.GONE else View.VISIBLE
        if (riding) {
            turnInstruction.text = if (guidanceNotice) detail else turnInstruction.text
            turnInstruction.visibility = if (guidanceNotice) View.VISIBLE else View.GONE
        }
        if (riding) mapMetrics.visibility = View.GONE
        turnCue.apply {
            text = if (riding) title else ""
            maneuverIcon.text = if (paused) "Ⅱ" else if (guidanceNotice) "!" else maneuverIcon.text
            textSize = if (guidanceNotice) 18f else 28f
            setTextColor(if (guidanceNotice) RUST else WHITE)
            background = if (guidanceNotice) shape(WARM, 14) else null
            setPadding(if (guidanceNotice) dp(14) else dp(4), if (guidanceNotice) dp(12) else dp(7),
                if (guidanceNotice) dp(14) else dp(4), if (guidanceNotice) dp(12) else 0)
            accessibilityLiveRegion = if (guidanceNotice) View.ACCESSIBILITY_LIVE_REGION_POLITE
                else View.ACCESSIBILITY_LIVE_REGION_NONE
        }
        if (!keepReadySummary || forceReadySummary) {
            guidanceTitle.text = if (riding) "En marcha" else title
            guidanceDetail.text = detail
        }
    }

    private fun mapPlanDescription(item: SavedRoute): String {
        val minutes = (item.steps.sumOf { it.durationSeconds } / 60).roundToInt().coerceAtLeast(1)
        val arrival = java.text.SimpleDateFormat("h:mm a", Locale.getDefault())
            .format(java.util.Date(System.currentTimeMillis() + minutes * 60_000L))
        val estimate = "Llegada aprox. $arrival."
        return if (item.saved) {
            "Plan guardado para usar sin conexión; el mapa requiere Internet. $estimate"
        } else {
            "Ajusta las paradas y revisa los estimados antes de iniciar. $estimate"
        }
    }

    private fun renderMapMetrics() {
        if (!::mapMetrics.isInitialized || !::mapPlanEyebrow.isInitialized) return
        mapMetrics.removeAllViews()
        historyTrip?.let { trip ->
            val presentation = historyPresentation(trip, route)
            mapMetrics.orientation = LinearLayout.VERTICAL
            mapPlanEyebrow.text = presentation.provenance
            val values = listOf(
                "Distancia registrada" to distanceText(presentation.distanceMeters),
                "Tiempo total" to elapsedText(presentation.durationMillis),
                "Combustible estimado" to String.format(Locale.getDefault(), "%.2f L", presentation.estimatedFuelLiters),
            )
            values.forEach { (caption, value) ->
                val line = row().apply { gravity = Gravity.CENTER_VERTICAL }
                line.addView(label(caption, 13, MUTED), LinearLayout.LayoutParams(0, -2, 1f))
                line.addView(label(value, 13, WHITE, true))
                mapMetrics.addView(line, LinearLayout.LayoutParams(-1, dp(36)))
            }
            mapPlanEyebrow.visibility = View.VISIBLE
            mapMetrics.visibility = View.VISIBLE
            return
        }
        mapMetrics.orientation = LinearLayout.HORIZONTAL
        val item = route
        if (routeNeedsRecalculation) {
            mapPlanEyebrow.text = "PLAN PENDIENTE DE RECALCULAR"
            mapPlanEyebrow.visibility = View.VISIBLE
            mapMetrics.visibility = View.GONE
            return
        }
        if (item == null || progress != null) {
            mapPlanEyebrow.visibility = View.GONE
            mapMetrics.visibility = View.GONE
            return
        }
        val meters = item.steps.sumOf { step ->
            step.geometry.zipWithNext().sumOf { (a, b) ->
                val (x, y) = a.offsetFrom(b)
                hypot(x, y)
            }
        }.roundToInt()
        if (meters <= 0) {
            mapPlanEyebrow.visibility = View.GONE
            mapMetrics.visibility = View.GONE
            return
        }
        mapPlanEyebrow.text = "VISTA GENERAL"
        val minutes = (item.steps.sumOf { it.durationSeconds } / 60).roundToInt().coerceAtLeast(1)
        val duration = if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
        val fuel = String.format(Locale.getDefault(), "%.2f L", meters / 1000.0 / 40.0)
        val values = listOf(
            "DISTANCIA" to distanceText(meters),
            "DURACIÓN" to duration,
            "COMBUSTIBLE" to fuel,
        )
        values.forEachIndexed { index, (caption, value) ->
            if (index > 0) mapMetrics.addView(View(this).apply { setBackgroundColor(LIGHT) },
                LinearLayout.LayoutParams(dp(1), dp(34)).apply {
                    marginStart = dp(7)
                    marginEnd = dp(7)
                })
            val metric = column().apply {
                addView(label(value, 18, WHITE, true))
                addView(label(caption.lowercase(), 11, MUTED))
            }
            mapMetrics.addView(metric, LinearLayout.LayoutParams(0, -2, 1f))
        }
        mapPlanEyebrow.visibility = View.VISIBLE
        mapMetrics.visibility = View.VISIBLE
    }

    private fun renderRouteChoices() {
        if (!::routeChoicesPanel.isInitialized) return
        routeChoicesPanel.removeAllViews()
        val selected = route
        if (routeNeedsRecalculation || !shouldShowRouteChoices(selected != null, progress != null, historyTrip != null)) {
            routeChoicesPanel.visibility = View.GONE
            return
        }
        val currentSelection = selected ?: run {
            routeChoicesPanel.visibility = View.GONE
            return
        }
        val options = routeChoices.ifEmpty { listOf(PlannerRouteChoice(currentSelection, routeUsesDirt)) }
        routeChoicesPanel.addView(label("Elige un recorrido", 15, WHITE, true))
        if (confirmedStartAt != null) routeChoicesPanel.addView(label(
            "El inicio cambió a tu ubicación. Confirma una alternativa antes de navegar.", 12, cream, true
        )) else routeChoicesPanel.addView(label("Se muestran solo las alternativas que devuelve el proveedor.", 12, MUTED))
        options.forEachIndexed { index, option ->
            val candidate = option.route
            val unpaved = option.unpaved
            val isSelected = currentSelection.id == candidate.id
            val title = (if (index == 0) "Ruta principal" else "Alternativa ${index}") + if (unpaved) " · sin pavimentar" else ""
            val choice = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                isClickable = true
                isFocusable = true
                background = shape(graphite, 14)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                addView(column().apply {
                    addView(label(title, 13, if (unpaved) DIRT else WHITE, true))
                    addView(label(summary(candidate), 12, MUTED))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (isSelected) addView(label("ACTUAL", 9, cream, true))
                setOnClickListener { selectRouteChoice(candidate, unpaved) }
                contentDescription = "$title, ${summary(candidate)}${if (isSelected) ", seleccionada" else ", seleccionar"}"
            }
            routeChoicesPanel.addView(choice, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = if (index == 0) dp(7) else dp(5)
            })
        }
        routeChoicesPanel.visibility = View.VISIBLE
    }

    private fun selectRouteChoice(candidate: SavedRoute, unpaved: Boolean) {
        if (routeNeedsRecalculation) return
        if (route?.id == candidate.id) return
        cancelPendingStart()
        route = candidate
        routeUsesDirt = unpaved
        describe(candidate.title, mapPlanDescription(candidate))
        showRoute()
        refreshActions()
    }

    private fun setRouteSheetExpanded(expanded: Boolean) {
        mapSheetExpanded = expanded
        refreshActions()
        if (expanded) mapSheetFold.post { mapSheetFold.requestFocus() }
        else mapSheetPeek.requestFocus()
    }

    private fun updateMapInsets() {
        if (!mapReady || !::map.isInitialized || !::mapTopControls.isInitialized || !::mapInfoSheet.isInitialized) return
        val noticeBottom = if (mapNetworkNotice.visibility == View.VISIBLE) {
            maxOf(mapNetworkNotice.bottom, dp(8) + mapNetworkNotice.measuredHeight)
        } else 0
        // Leaflet's fitBounds padding is in CSS px; Android view bounds are physical px.
        val topCss = mapInsetTopCss(noticeBottom, resources.displayMetrics.density)
        js("setMapInsets($topCss,70,${progress==null && page==Page.MAP})")
    }

    private fun styleConsoleButton(button: Button, primary:Boolean) {
        button.background=RippleDrawable(ColorStateList.valueOf(WARM),shape(if(primary) cream else Color.rgb(65,64,67),28),null)
        button.setTextColor(if(primary) canvasColor else WHITE)
    }

    private fun openPlannerPanel(panel:PlannerPanel) {
        plannerPanel=panel;mapSheetExpanded=true;refreshActions()
    }

    private fun refreshActions() {
        val active = progress != null
        if (::stopsPanel.isInitialized) renderStops()
        val readOnlyHistory = historyTrip != null
        val hasHistoryMapGeometry = (historyTrack?.size ?: 0) >= 2 || route?.steps?.any { step ->
            step.geometry.size >= 2
        } == true
        centerMap.visibility = if (active || readOnlyHistory) View.GONE else View.VISIBLE
        mapZoom.visibility = if (active || (readOnlyHistory && !hasHistoryMapGeometry)) View.GONE else View.VISIBLE
        turnCue.visibility = if (active) View.VISIBLE else View.GONE
        rideDock.visibility = if (active && !paused) View.VISIBLE else View.GONE
        pausedActions.visibility = if (active && paused) View.VISIBLE else View.GONE
        stopsPanel.visibility = if (active || (readOnlyHistory && historyTrack == null)) View.GONE else View.VISIBLE
        ridePause.text = if (paused) "▷" else "Ⅱ"
        ridePause.contentDescription = if (paused) "Reanudar" else "Pausar"
        ((ridePause.parent as LinearLayout).getChildAt(1) as TextView).text = ridePause.contentDescription
        if (active || readOnlyHistory) mapSheetExpanded = true
        val sheetAvailable = shouldShowRouteSheet(page == Page.MAP, route != null, active, readOnlyHistory)
        mapInfoSheet.visibility = if (sheetAvailable && mapSheetExpanded) View.VISIBLE else View.GONE
        mapSheetPeek.visibility = if (sheetAvailable && !mapSheetExpanded && !active && !readOnlyHistory) View.VISIBLE else View.GONE
        mapSheetFold.visibility = if (sheetAvailable && route != null && !active && !readOnlyHistory) View.VISIBLE else View.GONE
        if (active || readOnlyHistory) mapStatusMessage.visibility = View.GONE
        if(route==null || active || readOnlyHistory) plannerPanel=PlannerPanel.OVERVIEW
        val preparing=!active && !readOnlyHistory
        val idle=preparing && route==null
        val ready=preparing && route!=null
        val overview=ready && plannerPanel==PlannerPanel.OVERVIEW
        val editing=ready && plannerPanel==PlannerPanel.STOPS
        val comparing=ready && plannerPanel==PlannerPanel.OPTIONS
        plannerDetailsExpanded=editing
        fun View.show(on:Boolean) { visibility=if(on) View.VISIBLE else View.GONE }
        js("setGuidanceMode($active)");js("setHistoryReadOnly(${readOnlyHistory || active})")
        mapPageTitle.text=when {active -> "Navegación";readOnlyHistory -> "Recorrido registrado";editing -> "Editar recorrido";comparing -> "Opciones de ruta";idle -> "Origen y destino";else -> "Planear"}
        searchIntro.show(idle && !searchImeVisible);pickMapRow.show(idle);routeSearchLine.show(idle)
        if (!idle) { searchResults.visibility=View.GONE;searchResultsScroll.visibility=View.GONE }
        nearbyFooter.show(idle && searchResultsScroll.visibility != View.VISIBLE);nearby.show(idle)
        guidanceTitle.show(overview || readOnlyHistory); guidanceDetail.show(overview || readOnlyHistory)
        guidanceDetail.maxLines = if (readOnlyHistory) 2 else Int.MAX_VALUE
        if (readOnlyHistory) {
            val presentation = historyPresentation(historyTrip!!, route)
            guidanceTitle.text = if (presentation.hasRecordedTrace) "Recorrido registrado" else "Detalle del historial"
            guidanceDetail.text = route?.title?.takeIf { it.isNotBlank() } ?: when {
                presentation.hasRecordedTrace -> "Traza guardada de este recorrido GPS."
                presentation.hasPlannedGeometry -> "Sin traza GPS; se muestra el plan asociado."
                else -> "No hay traza GPS ni mapa disponible para este registro."
            }
            guidanceDetail.ellipsize = android.text.TextUtils.TruncateAt.END
            guidanceDetail.contentDescription = guidanceDetail.text
        } else {
            guidanceDetail.ellipsize = null
            guidanceDetail.contentDescription = null
        }
        mapOriginCard.show(idle || overview); endpointSummary.show(overview);endpointSummary.text="●  Hasta     ${route?.title.orEmpty()}  ›"
        mapViewport.show(!readOnlyHistory || hasHistoryMapGeometry);mapZoom.show(readOnlyHistory && hasHistoryMapGeometry);centerMap.show(false)
        maneuverCard.show(active);editHeading.show(editing)
        home.showActiveTrip(active)
        originLabel.visibility = if (active) View.GONE else View.VISIBLE
        val busy = searching || searchQuery != null
        val item = route
        renderMapMetrics()
        renderRouteChoices()
        planActions.show(comparing);save.show(comparing);favorite.show(comparing);historyDetailsButton.show(readOnlyHistory)
        toggleMap.show(overview || editing);toggleMap.text=if(editing) "Volver al resumen" else "Editar recorrido"
        plannerDetails.show(editing || (readOnlyHistory && historyTrack!=null));voiceControl.show(editing)
        startActions.show(overview || comparing);navigate.show(overview || comparing);compareButton.show(overview)
        routeChoicesPanel.show(comparing && !routeNeedsRecalculation)
        if(editing || comparing) { guidanceTitle.show(false);guidanceDetail.show(false);mapPlanEyebrow.show(false) }
        if(overview && !routeNeedsRecalculation) {mapPlanEyebrow.text="VISTA GENERAL";guidanceTitle.text=item?.title;guidanceDetail.text="Perfil de enrutamiento: automóvil"}
        if(editing) mapMetrics.show(false)
        search.isEnabled = !active && !busy && !readOnlyHistory
        destination.isEnabled = search.isEnabled
        save.isEnabled = item != null && !item.saved && !routeNeedsRecalculation
        save.text = if (item?.saved == true) "Ruta guardada" else "Guardar plan"
        favorite.isEnabled = item != null && !routeNeedsRecalculation
        favorite.text = if (item?.favorite == true) "★ Frecuente" else "☆ Frecuente"
        navigate.isEnabled = (item != null || active) && !busy && !routeNeedsRecalculation
        finishTripButton.visibility = View.GONE
        navigate.text = when {
            active && paused -> "Reanudar ruta"
            active -> "Pausar ruta"
            comparing -> "Iniciar navegación"
            else -> "Iniciar"
        }
        navArrow.show(comparing)
        updateVoiceButton()
        if (active || readOnlyHistory) mapStatusMessage.visibility = View.GONE
        mapTopControls.post(::updateMapInsets)
    }

    override fun onStart() {
        super.onStart()
        started = true
        BetaUpdateScheduler.scheduleIfNeeded(applicationContext)
        BetaUpdateNotifications.showPending(applicationContext)
        if (!::home.isInitialized || leavingSession) return
        if (account.userId == null) { recreate(); return }
        registerMapNetworkCallback()
        val savedAddress = preferences.getString("motorcycle_address", null)
        if (savedAddress != null) {
            home.setMotorcycleState(preferences.getString("motorcycle_name", "Mi XPulse") ?: "Mi XPulse", true, false)
            requestConnectionNotificationPermission()
            if (!dashboardBound) {
                dashboardBound = bindService(Intent(this, DashboardService::class.java), dashboardConnection, BIND_AUTO_CREATE)
            }
            DashboardService.start(this, DashboardService.ACTION_ENSURE, savedAddress)
        } else {
            home.setMotorcycleState("", false, false)
            val servicePrefs = getSharedPreferences(DashboardService.PREFS, MODE_PRIVATE)
            if (servicePrefs.contains(DashboardService.KEY_ADDRESS)) DashboardService.stop(this)
        }
        library.reload()
        library.pendingSyncRevision()?.let { RouteSyncScheduler.enqueue(this, library.userId ?: return, it) }
        if (page == Page.HISTORY) renderLibrary()
        queueSync()
        if (page == Page.HOME || page == Page.MAP) menuLocation.refresh()
        if (page == Page.MAP) updateMapNetwork()
    }

    private fun requestConnectionNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !preferences.getBoolean(CONNECTION_NOTIFICATION_PROMPTED_KEY, false)
        ) {
            showConnectionNotificationRationale(this, preferences,
                onContinue = {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_PERMISSION)
                },
                onSkip = ::maybePromptBackgroundLocation)
        } else maybePromptBackgroundLocation()
    }

    private fun maybePromptBackgroundLocation() {
        if (android.os.Build.VERSION.SDK_INT < 29 ||
            checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            preferences.getInt("background_location_prompt_version", 0) >= 1
        ) return
        PermissionRationaleDialog.show(this, PermissionReason.BACKGROUND_LOCATION, onPrimary = {
            preferences.edit().putInt("background_location_prompt_version", 1).apply()
            val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", packageName, null))
            startActivity(intent)
        }, onSecondary = {
            preferences.edit().putInt("background_location_prompt_version", 1).apply()
        })
    }

    private fun releaseDashboardIfIdle() {
        if (started || progress != null || !dashboardBound) return
        dashboardService?.removeStatusListener(dashboardStatusListener)
        runCatching { unbindService(dashboardConnection) }
        dashboardBound = false
        dashboardService = null
    }

    override fun onStop() {
        started = false
        unregisterMapNetworkCallback()
        if (!::home.isInitialized) { super.onStop(); return }
        menuLocation.cancel()
        if (progress == null && !freeRide) stopFixes()
        handler.removeCallbacks(fixTimeout)
        if (searchQuery != null) {
            searchQuery = null
            describe("Búsqueda en pausa", "Vuelve a pulsar Buscar para obtener el recorrido.")
            refreshActions()
        }
        stopScan()
        scanDialog?.dismiss()
        // Keep the bridge bound while a guided route is active. Location callbacks still arrive
        // with the screen off, and need the binder to forward each new direction to the dashboard.
        if (progress == null) releaseDashboardIfIdle()
        super.onStop()
    }

    override fun onDestroy() {
        getSharedPreferences(SupabaseAccount.PREFS, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(sessionChanges)
        if (::home.isInitialized) {
            if (progress != null && account.userId == library.userId) endTrip(false, "Recorrido interrumpido.", savePerformed = true)
            stopFixes()
        }
        loginCancel.cancel()
        if (::menuLocation.isInitialized) menuLocation.close()
        requestId++
        handler.removeCallbacksAndMessages(null)
        worker.shutdownNow()
        voice?.shutdown()
        if (dashboardBound) runCatching { unbindService(dashboardConnection) }
        dashboardBound = false
        dashboardService?.removeStatusListener(dashboardStatusListener)
        dashboardService = null
        if (::map.isInitialized) map.destroy()
        super.onDestroy()
    }

    private fun distanceText(meters: Int) =
        if (meters < 1_000) "$meters m" else String.format(Locale.getDefault(), "%.1f km", meters / 1_000.0)

    private fun label(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun action(value: String, primary: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = value
        textSize = 12f
        isAllCaps = false
        minimumWidth = 0
        minWidth = 0
        setPadding(dp(10), 0, dp(10), 0)
        minHeight = dp(if (primary) 48 else 44)
        stateListAnimator = null
        elevation = 0f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        styleButton(this, primary)
        setOnClickListener { onClick() }
    }

    private fun styleButton(button: Button, primary: Boolean) {
        button.background = RippleDrawable(
            ColorStateList.valueOf(if (primary) 0x22FFFFFF else 0x22000000),
            shape(if (primary) PRIMARY else LIGHT, 26), null,
        )
        button.setTextColor(if (primary) WHITE else INK)
    }

    private fun showNotice(message: String) {
        if (motorcycleDialog?.isShowing == true) motorcycleScreen?.showFeedback(message)
        if (!::appFrame.isInitialized || isFinishing || isDestroyed) return
        notice?.let(appFrame::removeView)
        val banner = TextView(this).apply {
            text = message
            textSize = 14f
            setTextColor(WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 3
            setPadding(dp(18), dp(13), dp(18), dp(13))
            background = GradientDrawable().apply {
                setColor(Color.rgb(24, 26, 31))
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.rgb(239, 58, 49))
            }
            contentDescription = "Aviso de XPulse: $message"
            elevation = dp(8).toFloat()
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        notice = banner
        val params = FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
            setMargins(dp(18), dp(12), dp(18), 0)
        }
        appFrame.addView(banner, params)
        positionNoticeWithoutCoveringActions(banner)
        banner.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                view: View, left: Int, top: Int, right: Int, bottom: Int,
                oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int,
            ) {
                banner.removeOnLayoutChangeListener(this)
                if (banner.parent === appFrame) positionNoticeWithoutCoveringActions(banner)
            }
        })
        handler.postDelayed({
            if (notice === banner) {
                appFrame.removeView(banner)
                notice = null
            }
        }, 3_000L)
    }

    private fun positionNoticeWithoutCoveringActions(banner: TextView) {
        if (!::appFrame.isInitialized) return
        val margin = dp(18)
        val width = appFrame.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val height = appFrame.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val availableWidth = (width - 2 * margin).coerceAtLeast(dp(240))
        banner.measure(
            View.MeasureSpec.makeMeasureSpec(availableWidth, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST),
        )
        val bannerHeight = banner.measuredHeight.coerceAtLeast(dp(44))
        val frameLocation = IntArray(2)
        appFrame.getLocationOnScreen(frameLocation)
        val activePage = when (page) {
            Page.HOME -> home
            Page.MAP -> mapPage
            else -> libraryPage
        }
        val actionBounds = mutableListOf<Rect>()
        fun collectActions(view: View) {
            if (!view.isShown || view.visibility != View.VISIBLE || view is WebView || view === banner) return
            if (view !== activePage && (view.isClickable || view.isFocusable)) {
                val bounds = Rect()
                if (view.getGlobalVisibleRect(bounds)) {
                    bounds.offset(-frameLocation[0], -frameLocation[1])
                    bounds.inset(-dp(4), -dp(4))
                    actionBounds += bounds
                }
            }
            if (view is ViewGroup) for (index in 0 until view.childCount) collectActions(view.getChildAt(index))
        }
        collectActions(activePage)

        val safeTop = dp(12)
        val safeBottom = dp(16)
        val maximumTop = (height - bannerHeight - safeBottom).coerceAtLeast(safeTop)
        val step = dp(4).coerceAtLeast(1)
        var top = safeTop
        var found = false
        var candidate = maximumTop
        while (candidate >= safeTop) {
            val proposed = Rect(margin, candidate, width - margin, candidate + bannerHeight)
            if (actionBounds.none { Rect.intersects(proposed, it) }) {
                top = candidate
                found = true
                break
            }
            candidate -= step
        }
        if (!found) {
            val firstAction = actionBounds.minOfOrNull { it.top }
            if (firstAction != null) top = (firstAction - bannerHeight - dp(12)).coerceIn(safeTop, maximumTop)
        }
        banner.layoutParams = FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
            setMargins(margin, top, margin, 0)
        }
    }

    private fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun row() = LinearLayout(this)
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    companion object {
        private const val ASSET_HOST = "appassets.androidplatform.net"
        private const val MENU_LOCATION = 2
        private const val PERMISSIONS = 1
        private const val NOTIFICATION_PERMISSION = 3
        private val PRIMARY = Color.rgb(198, 44, 42)
        private val SURFACE = Color.rgb(17, 17, 18)
        private val RUST = Color.rgb(255, 85, 78)
        private val LIGHT = Color.rgb(38, 38, 41)
        private val WARM = Color.rgb(57, 28, 29)
        private val DIRT = Color.rgb(220, 174, 125)
        private val DIRT_TINT = Color.rgb(61, 51, 46)
        private val STOP_COLORS = listOf(
            Color.rgb(36, 112, 183), Color.rgb(212, 137, 20), Color.rgb(119, 84, 171),
            Color.rgb(103, 97, 122), Color.rgb(196, 73, 94),
        )
        private val PAPER = Color.BLACK
        private val WHITE = Color.WHITE
        private val INK = Color.rgb(244, 241, 239)
        private val MUTED = Color.rgb(216, 216, 220)
    }
}
