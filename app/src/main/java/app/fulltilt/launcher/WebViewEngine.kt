package app.fulltilt.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.accessibility.AccessibilityManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout

@SuppressLint("SetJavaScriptEnabled")
class WebViewEngine(
    activity: Activity,
    desktop: Boolean,
    private val callback: BrowserEngine.Callback,
) : BrowserEngine {

    private val container = FrameLayout(activity)
    private val webView = WebView(activity)
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    override val view: View get() = container

    init {
        container.setBackgroundColor(Color.BLACK)
        container.addView(webView, MATCH_PARENT, MATCH_PARENT)
        webView.setBackgroundColor(Color.BLACK)
        // Same reason as GeckoA11y: our own accessibility service must not make the engine
        // build an accessibility tree for the page. A real screen reader still gets one.
        val am = activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        if (!am.isTouchExplorationEnabled) {
            webView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false // autoplay with sound
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportMultipleWindows(false) // target=_blank opens in place
            if (desktop) {
                userAgentString = userAgentString
                    .replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)")
                    .replace(" Mobile", "")
                    .replace("; wv", "")
            }
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme?.lowercase()
                // Swallow intent:, market:, tel: … — nothing to hand them to in a kiosk.
                return scheme !in setOf("http", "https", "about", "data", "blob", "file", "javascript")
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                callback.onPageStart()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    callback.onLoadError("載入失敗（${error.description}）\n${request.url}")
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // This WebView is unusable now; the screen rebuilds the engine.
                callback.onCrashed()
                return true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View, cb: CustomViewCallback) {
                hideCustomView()
                customView = view
                customViewCallback = cb
                container.addView(view, MATCH_PARENT, MATCH_PARENT)
            }

            override fun onHideCustomView() = hideCustomView()

            override fun onPermissionRequest(request: PermissionRequest) {
                val drm = request.resources.filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
                if (drm.isNotEmpty()) request.grant(drm.toTypedArray()) else request.deny()
            }
        }
    }

    private fun hideCustomView() {
        customView?.let { container.removeView(it) }
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
    }

    override fun load(url: String) = webView.loadUrl(url)

    override fun reload() = webView.reload()

    override fun goBack(): Boolean {
        if (customView != null) {
            hideCustomView()
            return true
        }
        if (!webView.canGoBack()) return false
        webView.goBack()
        return true
    }

    override fun onResume() {
        // chrome://inspect over ADB; the page console already goes to logcat (tag chromium).
        WebView.setWebContentsDebuggingEnabled(
            Prefs.of(webView.context).getBoolean(Prefs.DEBUG, false)
        )
        webView.onResume()
    }

    override fun onPause() = webView.onPause()

    override fun clearData(done: () -> Unit) {
        webView.clearCache(true)
        webView.clearHistory()
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies { done() }
    }

    override fun destroy() {
        hideCustomView()
        container.removeView(webView)
        webView.destroy()
    }

    companion object {
        /** Package and version of whatever the system currently uses as the WebView provider. */
        fun providerInfo(): String {
            val pkg = WebView.getCurrentWebViewPackage() ?: return "找不到 WebView 供應者"
            return "${pkg.packageName} ${pkg.versionName}"
        }
    }
}
