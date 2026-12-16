package app.fulltilt.launcher

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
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
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView

/** The kiosk screen: one full-screen web page, registered as the device's home app. */
class MainActivity : Activity(), BrowserEngine.Callback {

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { Prefs.of(this) }
    private lateinit var root: FrameLayout
    private lateinit var overlay: TextView
    private var engine: BrowserEngine? = null

    /** The settings the running engine was built with; a change means rebuild. */
    private var engineKind = ""
    private var engineDesktop = false
    private var loadedUrl = ""
    private val retry = Runnable { loadHome() }

    /** Headphones or a Bluetooth speaker appearing is when the safety limit kicks in. */
    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            handler.postDelayed({ Volume.maxOut(this@MainActivity) }, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        overlay = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(0xE6000000.toInt())
            textSize = 20f
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            visibility = View.GONE
        }
        setContentView(root)
        root.addView(overlay, MATCH_PARENT, MATCH_PARENT)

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
            showOverlay("引擎啟動失敗：${t.javaClass.simpleName}\n${t.message ?: ""}\n\n請下拉通知列進入設定，改用另一個引擎。")
            return
        }
        engine = e
        engineKind = kind
        engineDesktop = desktop
        loadedUrl = ""
        root.addView(e.view, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun loadHome() {
        handler.removeCallbacks(retry)
        val url = Prefs.normalizeUrl(Prefs.url(prefs))
        loadedUrl = Prefs.url(prefs)
        if (url.isEmpty()) {
            showOverlay("尚未設定啟動網址\n\n從螢幕上緣下拉，點通知列的「FullTilt 執行中」進入設定。")
            if (!prefs.getBoolean("first_run_done", false)) {
                prefs.edit().putBoolean("first_run_done", true).apply()
                startActivity(Intent(this, SettingsActivity::class.java))
            }
            return
        }
        overlay.visibility = View.GONE
        engine?.load(url)
    }

    private fun showOverlay(text: String) {
        overlay.text = text
        overlay.visibility = View.VISIBLE
    }

    override fun onPageStart() {
        overlay.visibility = View.GONE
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
