package mx.xpulse.rutas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.ViewTreeObserver
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import mx.xpulse.rutas.navigation.Point
import org.json.JSONArray

/** Display only visible previews; share the full map's real tile cache, not a fictional street grid. */
internal class RouteMapThumbnail(context: Context, points: List<Point>, recorded: Boolean,
    private val online: () -> Boolean) : FrameLayout(context), ViewTreeObserver.OnScrollChangedListener {
    private val coordinates = JSONArray(points.map { JSONArray(listOf(it.latitude, it.longitude)) })
    private val draw = "thumbnail($coordinates,$recorded)"
    private val bounds = Rect()
    private var map: WebView? = null
    private val update = Runnable { updateViewport() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow(); viewTreeObserver.addOnScrollChangedListener(this); post(update)
    }
    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnScrollChangedListener(this); removeCallbacks(update); release(); super.onDetachedFromWindow()
    }
    override fun onVisibilityAggregated(visible: Boolean) {
        super.onVisibilityAggregated(visible)
        if (visible) post(update) else release()
    }
    override fun onScrollChanged() { removeCallbacks(update); postDelayed(update, 120) }
    private fun release() {
        map?.let { removeView(it); it.stopLoading(); it.destroy() }; map = null
    }
    @SuppressLint("SetJavaScriptEnabled")
    private fun updateViewport() {
        if (!isAttachedToWindow || !isShown || !getGlobalVisibleRect(bounds)) { release(); return }
        if (map != null) return
        val host = "appassets.androidplatform.net"
        val preview = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false; settings.allowContentAccess = false
            settings.userAgentString = "XPulse-Rutas/1.0 (Android route preview)"
            isFocusable = false; isClickable = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setBackgroundColor(0xff262629.toInt())
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val uri = request.url
                    if (uri.scheme == "https" && uri.host == "tile.openstreetmap.org") return null
                    val file = uri.lastPathSegment
                    val mime = when (file) { "map.html" -> "text/html"; "leaflet.js" -> "text/javascript"; "leaflet.css" -> "text/css"; else -> null }
                    return if (uri.host == host && mime != null) WebResourceResponse(mime,"utf-8",context.assets.open(file!!))
                        else WebResourceResponse("text/plain","utf-8",null)
                }
                override fun onPageFinished(view: WebView, url: String) {
                    if (view === map) view.evaluateJavascript("setOnline(${online()});$draw", null)
                }
            }
        }
        map = preview; addView(preview); preview.loadUrl("https://$host/map.html?preview")
    }
    // A thumbnail never consumes the surrounding library's scroll gestures.
    override fun onInterceptTouchEvent(event: android.view.MotionEvent?) = true
}
