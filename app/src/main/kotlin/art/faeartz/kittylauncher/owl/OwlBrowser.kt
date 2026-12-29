package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.MotionEvent
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import art.faeartz.kittylauncher.ui.Mono
import art.faeartz.kittylauncher.ui.Palette
import org.json.JSONObject

/** Wohin ein Link führen darf: https bleibt in der Kachel, Telefon und Mail öffnen ihre App, der Rest tut nichts. */
enum class LinkGoes {
    PAGE, OTHER_APP, NOWHERE;

    companion object {
        fun of(scheme: String?, tapped: Boolean, mainFrame: Boolean) = when (scheme?.lowercase()) {
            "https" -> PAGE
            "tel", "mailto", "sms", "geo" -> if (tapped && mainFrame) OTHER_APP else NOWHERE
            else -> NOWHERE
        }
    }
}

/**
 * Eine Webseite in der Kachel. Untätig, bis man sie antippt: so blättern Wischer weiter die Seiten, und langes
 * Drücken öffnet das Kachel-Menü. Skripte nur mit `js: true`, nie Zugriff auf Dateien, Standort oder die App.
 */
@Composable
fun OwlBrowser(n: OwlNode, ctx: OwlContext, modifier: Modifier) {
    val url = n.str("url").orEmpty()
    if (!ctx.net() || !url.startsWith("https://")) {
        Text(if (ctx.net()) "" else tr("permission revoked (network)"), modifier, color = Palette.dim, fontFamily = Mono, fontSize = 11.sp)
        return
    }
    val js = n.bool("js")
    val zoom = (n.num("zoom") ?: 1.0).coerceIn(0.5, 3.0)
    var active by remember { mutableStateOf(false) }
    val visible = ctx.visible.value
    LaunchedEffect(visible) { if (!visible) active = false }
    val node by rememberUpdatedState(n)
    val tell = { handler: String, v: Any -> node.handler(handler)?.let { ctx.fire(it, JSONObject().put("value", v)) }; Unit }
    // Stürzt die Seite ab, neu anfangen statt den Launcher mitzunehmen
    var life by remember { mutableIntStateOf(0) }
    Box(modifier) {
        key(js, zoom, life) {
            var view by remember { mutableStateOf<TileWebView?>(null) }
            AndroidView(
                factory = { c -> TileWebView(c, js, zoom, tell) { life++ }.also { view = it } },
                modifier = Modifier.fillMaxSize(),
                onRelease = { it.close() },
                update = { it.go(url); it.inert = !active },
            )
            LaunchedEffect(visible, view) { view?.seen(visible) }
            // Angetippt geht Zurück erst in der Webseite zurück, dann aus ihr heraus
            BackHandler(active) { if (view?.canGoBack() == true) view?.goBack() else active = false }
            LaunchedEffect(view) {
                ctx.web.collect { what ->
                    when (what) {
                        "back" -> view?.goBack()
                        "forward" -> view?.goForward()
                        "reload" -> view?.reload()
                        "stop" -> view?.stopLoading()
                    }
                }
            }
        }
        if (!active) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onLongPress = { ctx.menu() }) { active = true } })
        } else {
            Text("✕", color = Palette.background, fontFamily = Mono, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).background(Palette.pink, RoundedCornerShape(12.dp)).clickable { active = false }.padding(horizontal = 9.dp, vertical = 3.dp))
        }
    }
}

@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
internal class TileWebView(context: Context, js: Boolean, zoom: Double, private val tell: (String, Any) -> Unit, private val crashed: () -> Unit) : WebView(context) {
    var inert = true
    private var asked: String? = null
    private var visible = false

    init {
        setBackgroundColor(Palette.background.toArgb())
        settings.apply {
            javaScriptEnabled = js
            domStorageEnabled = js
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            setSupportMultipleWindows(false)
            mediaPlaybackRequiresUserGesture = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            textZoom = (zoom * 100).toInt()
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean {
                val to = LinkGoes.of(r.url.scheme, r.hasGesture(), r.isForMainFrame)
                if (to == LinkGoes.OTHER_APP) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, r.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                return to != LinkGoes.PAGE
            }
            /** Formulare und Weiterleitungen gehen nicht durch shouldOverrideUrlLoading. */
            override fun shouldInterceptRequest(view: WebView, r: WebResourceRequest): WebResourceResponse? =
                if (r.url.scheme.equals("http", true)) WebResourceResponse("text/plain", "utf-8", ByteArray(0).inputStream()) else null
            override fun onPageStarted(view: WebView, url: String?, icon: Bitmap?) { url?.let { tell("onNavigate", it) } }
            override fun onRenderProcessGone(view: WebView, d: RenderProcessGoneDetail): Boolean { crashed(); return true }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView, title: String?) { title?.takeIf { it.isNotBlank() }?.let { tell("onTitle", it) } }
            override fun onProgressChanged(view: WebView, p: Int) = tell("onProgress", p / 100.0)
        }
    }

    fun go(url: String) { if (url != asked) { asked = url; loadUrl(url) } }

    /** onPause hält Bilder und Ton an, Skripte erst pauseTimers, und das gilt für alle WebViews der App zusammen. */
    fun seen(on: Boolean) {
        if (on == visible) return
        visible = on
        shown += if (on) 1 else -1
        if (on) { onResume(); resumeTimers() } else { onPause(); if (shown == 0) pauseTimers() }
    }

    fun close() { seen(false); stopLoading(); destroy() }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (inert) return false
        // Angetippt gehören Wischer der Webseite, sonst blättert der Launcher oder zieht die App-Liste hoch
        if (e.actionMasked == MotionEvent.ACTION_DOWN) parent?.requestDisallowInterceptTouchEvent(true)
        return super.dispatchTouchEvent(e)
    }

    companion object { private var shown = 0 }
}
