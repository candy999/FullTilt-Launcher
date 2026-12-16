package app.fulltilt.launcher

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT as WRAP
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** The kiosk screen: one full-screen web page, registered as the device's home app. */
class MainActivity : Activity(), BrowserEngine.Callback {

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { Prefs.of(this) }
    private lateinit var root: FrameLayout
    private lateinit var overlay: LinearLayout
    private lateinit var overlayText: TextView

    /** Taps in the top-left corner; five in a row open settings without needing the notification. */
    private var cornerTaps = 0
    private var cornerFirstTap = 0L
    private var engine: BrowserEngine? = null

    /** The settings the running engine was built with; a change means rebuild. */
    private var engineKind = ""
    private var engineDesktop = false
    /** The URL setting the page was last loaded for; null until the first load is requested. */
    private var loadedUrl: String? = null
    private val retry = Runnable { loadHome() }
    private lateinit var handle: EdgeHandle

    /** Size the current page was loaded at; 0 while nothing is loaded yet. */
    private var loadedWidth = 0
    private var loadedHeight = 0
    private var pendingLoad: Runnable? = null

    /** Many pages size themselves once at load, so a later size change needs a reload. */
    private val sizeReload = Runnable {
        val w = root.width
        val h = root.height
        if (loadedWidth == 0 || w == 0 || h == 0) return@Runnable
        // A big drop in height alone is the on-screen keyboard: leave the page be while typing.
        val keyboard = w == loadedWidth && h < loadedHeight * 0.85
        if (!keyboard && (w != loadedWidth || h != loadedHeight)) {
            loadedWidth = w
            loadedHeight = h
            if (prefs.getBoolean(Prefs.RELOAD_ON_RESIZE, true)) engine?.reload()
        }
    }

    /** Headphones or a Bluetooth speaker appearing is when the safety limit kicks in. */
    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            handler.postDelayed({ Volume.maxOut(this@MainActivity) }, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Orientation and full screen go first, so the page is never laid out for the wrong shape.
        requestedOrientation = Prefs.orientation(prefs)
        goImmersive()
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        overlayText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 20f
            gravity = Gravity.CENTER
        }
        // Every message screen carries its own way into settings: the notification can be
        // hidden (Do Not Disturb), and a bare black screen looks like a broken tablet.
        overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xF2000000.toInt())
            setPadding(48, 48, 48, 48)
            isClickable = true
            visibility = View.GONE
            addView(overlayText, MATCH_PARENT, WRAP)
            addView(Button(context).apply {
                text = "開啟設定"
                textSize = 20f
                isAllCaps = false
                setOnClickListener { openSettings() }
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = 48 })
        }
        setContentView(root)
        root.addView(overlay, MATCH_PARENT, MATCH_PARENT)
        handle = EdgeHandle(this) { startActivity(Intent(this, AppDrawerActivity::class.java)) }
        root.addView(handle, FrameLayout.LayoutParams(handle.widthPx, handle.heightPx))
        root.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (r - l != oldR - oldL || b - t != oldB - oldT) {
                handler.removeCallbacks(sizeReload)
                handler.postDelayed(sizeReload, 700)
            }
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        (getSystemService(Context.AUDIO_SERVICE) as AudioManager)
            .registerAudioDeviceCallback(deviceCallback, handler)
    }

    override fun onResume() {
        super.onResume()
        requestedOrientation = Prefs.orientation(prefs)
        if (prefs.getBoolean(Prefs.KEEP_ON, true)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        goImmersive()
        updateHandle()
        Notifier.show(this)
        Volume.maxOut(this)

        val kind = Prefs.engine(prefs)
        val desktop = prefs.getBoolean(Prefs.DESKTOP, false)
        if (engine != null && kind != engineKind) {
            // Swapping engines in a live process would keep the old one's memory; start clean.
            restartProcess()
            return
        }
        if (engine == null || desktop != engineDesktop) buildEngine(kind, desktop)
        engine?.onResume()

        val clear = prefs.getBoolean(Prefs.PENDING_CLEAR, false)
        val reload = prefs.getBoolean(Prefs.PENDING_RELOAD, false)
        prefs.edit().remove(Prefs.PENDING_CLEAR).remove(Prefs.PENDING_RELOAD).apply()
        when {
            clear -> engine?.clearData { loadHome() }
            reload || loadedUrl != Prefs.url(prefs) -> loadHome()
        }
    }

    override fun onPause() {
        super.onPause()
        engine?.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        (getSystemService(Context.AUDIO_SERVICE) as AudioManager)
            .unregisterAudioDeviceCallback(deviceCallback)
        engine?.destroy()
        engine = null
    }

    /** Pressing Home while already on the kiosk screen returns to the start page. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME) && hasWindowFocus()) loadHome()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) goImmersive()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // A home screen has nowhere to go back to: only navigate within the page history.
        engine?.goBack()
    }

    private fun buildEngine(kind: String, desktop: Boolean) {
        engine?.let {
            root.removeView(it.view)
            it.destroy()
        }
        val e = try {
            if (kind == Prefs.ENGINE_WEBVIEW) WebViewEngine(this, desktop, this)
            else GeckoEngine(this, desktop, this)
        } catch (t: Throwable) {
            engine = null
            showOverlay("引擎啟動失敗：${t.javaClass.simpleName}\n${t.message ?: ""}\n\n請到設定改用另一個引擎。")
            return
        }
        engine = e
        engineKind = kind
        engineDesktop = desktop
        loadedUrl = null
        root.addView(e.view, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun loadHome() {
        handler.removeCallbacks(retry)
        val url = Prefs.normalizeUrl(Prefs.url(prefs))
        loadedUrl = Prefs.url(prefs)
        if (url.isEmpty()) {
            // Nothing to show yet, so settings is the screen to be on.
            showOverlay("尚未設定啟動網址")
            openSettings()
            return
        }
        overlay.visibility = View.GONE
        loadWhenSizeSettled(url)
    }

    /**
     * Loads once the screen has finished rotating and hiding its bars: the view must report the
     * same size twice in a row, in the requested orientation. Gives up waiting after 3 seconds.
     */
    private fun loadWhenSizeSettled(url: String) {
        pendingLoad?.let { handler.removeCallbacks(it) }
        loadedWidth = 0
        var lastW = -1
        var lastH = -1
        var tries = 0
        val check = object : Runnable {
            override fun run() {
                val w = root.width
                val h = root.height
                val settled = w > 0 && w == lastW && h == lastH && shapeMatchesOrientation(w, h)
                if (settled || ++tries > 20) {
                    pendingLoad = null
                    loadedWidth = w
                    loadedHeight = h
                    engine?.load(url)
                } else {
                    lastW = w
                    lastH = h
                    handler.postDelayed(this, 150)
                }
            }
        }
        pendingLoad = check
        handler.post(check)
    }

    private fun shapeMatchesOrientation(w: Int, h: Int): Boolean = when (Prefs.orientation(prefs)) {
        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE -> w >= h
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT -> h >= w
        else -> true
    }

    private fun updateHandle() {
        val mode = prefs.getInt(Prefs.DRAWER, Prefs.DRAWER_OFF)
        val left = mode == Prefs.DRAWER_HANDLE_LEFT
        handle.visibility = if (left || mode == Prefs.DRAWER_HANDLE_RIGHT) View.VISIBLE else View.GONE
        handle.onLeft = left
        handle.layoutParams = (handle.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = (if (left) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL
        }
        handle.bringToFront()
    }

    private fun showOverlay(text: String) {
        overlayText.text = text
        overlay.visibility = View.VISIBLE
        overlay.bringToFront()
    }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    // Engines also report their own blank start page here, so this must not hide a message:
    // only loadHome() clears the overlay.
    override fun onPageStart() {}

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            val corner = 64 * resources.displayMetrics.density
            val now = ev.eventTime
            if (ev.x < corner && ev.y < corner) {
                if (cornerTaps == 0 || now - cornerFirstTap > 3000) {
                    cornerTaps = 0
                    cornerFirstTap = now
                }
                if (++cornerTaps >= 5) {
                    cornerTaps = 0
                    openSettings()
                }
            } else {
                cornerTaps = 0
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onLoadError(message: String) {
        handler.removeCallbacks(retry)
        if (prefs.getBoolean(Prefs.AUTO_RELOAD, true)) {
            showOverlay("$message\n\n10 秒後自動重試…")
            handler.postDelayed(retry, 10_000)
        } else {
            showOverlay("$message\n\n按 Home 鍵重新載入。")
        }
    }

    override fun onCrashed() {
        // GeckoView reopens its own session; a dead WebView has to be replaced.
        if (engineKind == Prefs.ENGINE_WEBVIEW) {
            handler.post {
                buildEngine(engineKind, engineDesktop)
                engine?.onResume()
                loadHome()
            }
        }
    }

    private fun restartProcess() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
        Process.killProcess(Process.myPid())
    }

    /** Hides status and navigation bars; a swipe from the edge brings them back briefly. */
    @Suppress("DEPRECATION")
    private fun goImmersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        }
    }
}
