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
import android.net.Uri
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
        val diag = prefs.getBoolean(Prefs.PENDING_DIAG, false)
        prefs.edit().remove(Prefs.PENDING_CLEAR).remove(Prefs.PENDING_RELOAD).remove(Prefs.PENDING_DIAG).apply()
        when {
            diag -> {
                // Shown until Home is pressed; the start page is not reloaded underneath it.
                handler.removeCallbacks(retry)
                loadedUrl = Prefs.url(prefs)
                overlay.visibility = View.GONE
                loadWhenSizeSettled(null)
            }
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
     * Loads once the screen has stopped changing: this window has focus (no transition from
     * another screen still running), the keyboard is gone, and the view has reported the same
     * size three times in a row in the requested orientation. Gives up waiting after 4 seconds.
     * A null [url] loads the size diagnostics page.
     */
    private fun loadWhenSizeSettled(url: String?) {
        pendingLoad?.let { handler.removeCallbacks(it) }
        loadedWidth = 0
        var lastW = -1
        var lastH = -1
        var tries = 0
        var stable = 0
        val check = object : Runnable {
            override fun run() {
                val w = root.width
                val h = root.height
                val calm = w > 0 && w == lastW && h == lastH && shapeMatchesOrientation(w, h) &&
                    hasWindowFocus() && !keyboardVisible()
                stable = if (calm) stable + 1 else 0
                if (stable >= 2 || ++tries > 27) {
                    pendingLoad = null
                    loadedWidth = w
                    loadedHeight = h
                    engine?.load(url ?: diagnosticsUrl(w, h))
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

    @Suppress("DEPRECATION")
    private fun keyboardVisible(): Boolean {
        val insets = root.rootWindowInsets ?: return false
        if (Build.VERSION.SDK_INT >= 30) return insets.isVisible(WindowInsets.Type.ime())
        // Before Android 11 there is only a bottom inset to go by. It is also non-zero while the
        // navigation bar is still on its way out, which is just as bad a moment to load.
        return insets.systemWindowInsetBottom > 0
    }

    /** A built-in page that prints what size the engine tells the page it has. */
    private fun diagnosticsUrl(w: Int, h: Int): String {
        val engineName = if (engineKind == Prefs.ENGINE_WEBVIEW) "WebView ${WebViewEngine.providerInfo()}"
        else "GeckoView ${GeckoEngine.version}"
        val density = resources.displayMetrics.density
        val a11y = (getSystemService(Context.ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager).isEnabled
        val a11yNote = "accessibility service on device: " + (if (a11y) "yes" else "no") +
            (if (engineKind != Prefs.ENGINE_WEBVIEW) ", engine accessibility switched off: " +
                (if (GeckoA11y.suppressed) "yes" else "NO") else "")
        val html = """
            <!doctype html><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>html,body{margin:0;height:100%;background:#111;color:#eee;font:18px/1.5 monospace}
            pre{margin:0;padding:16px;white-space:pre-wrap}b{color:#ffb300}
            i{position:fixed;left:0;right:0;height:6px;background:#e53935}
            button{font:18px monospace;padding:10px 18px;margin:0 16px}</style>
            <i style="top:0"></i><i style="bottom:0"></i><pre id="o"></pre>
            <button onclick="gapTest()">Audio gap test</button><pre id="a"></pre>
            <script>
            function snap(){var v=window.visualViewport;return 'inner '+innerWidth+' x '+innerHeight+
              '\nclient '+document.documentElement.clientWidth+' x '+document.documentElement.clientHeight+
              '\nvisualViewport '+(v?Math.round(v.width)+' x '+Math.round(v.height)+' scale '+v.scale:'n/a')+
              '\nscreen '+screen.width+' x '+screen.height+' avail '+screen.availWidth+' x '+screen.availHeight+
              '\ndevicePixelRatio '+devicePixelRatio;}
            function gapTest(){var AC=window.AudioContext||window.webkitAudioContext,c;
              try{c=new AC({sampleRate:24000,latencyHint:'playback'})}catch(e){c=new AC()}
              var k=0,g=[],dur=0.25,lead=0.03;a.textContent='playing 12 clips...';
              function one(){var b=c.createBuffer(1,Math.round(c.sampleRate*dur),c.sampleRate),d=b.getChannelData(0);
                for(var i=0;i<d.length;i++)d[i]=Math.sin(i*2*Math.PI*660/c.sampleRate)*0.2*Math.min(1,i/200,(d.length-i)/200);
                var s=c.createBufferSource();s.buffer=b;s.connect(c.destination);var t0=performance.now();
                s.onended=function(){g.push(Math.round(performance.now()-t0-(lead+dur)*1000));
                  if(++k<12)one();else{var sum=0,max=0;g.forEach(function(x){sum+=x;if(x>max)max=x});
                    a.innerHTML='<b>audio gap test</b>: silence added after each clip, ms\n'+g.join('  ')+
                    '\navg '+Math.round(sum/g.length)+'  max '+max+'   (under 100 sounds continuous)'+
                    '\nbaseLatency '+(c.baseLatency||0).toFixed(3)+'  outputLatency '+(c.outputLatency||0).toFixed(3);c.close();}};
                s.start(c.currentTime+lead);}
              c.resume().then(one);}
            var first=snap(),n=0;
            function show(){o.innerHTML='<b>FullTilt size diagnostics</b>  (Home = back to start page)\n'+
              'engine: $engineName, Android ${Build.VERSION.RELEASE}\n$a11yNote\nnative view: $w x $h px, density $density'+
              ' -> expected inner about ${(w / density).toInt()} x ${(h / density).toInt()}\n\n'+
              '<b>at load</b>\n'+first+'\n\n<b>now</b> (resize events: '+n+')\n'+snap()+
              '\n\n'+(Math.abs(innerHeight-(window.visualViewport?visualViewport.height:innerHeight))<2?
              '<b>OK</b>: inner height matches the visible height.':
              '<b>MISMATCH</b>: inner height differs from the visible height.')+
              '\nBoth red bars (top and bottom edge) should be visible without scrolling.';}
            addEventListener('resize',function(){n++;show()});setInterval(show,1000);show();
            </script>
        """.trimIndent()
        return "data:text/html;charset=utf-8," + Uri.encode(html)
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
            // No LAYOUT_STABLE here: it makes the system keep reporting the hidden navigation
            // bar as a bottom inset, and GeckoView on Android 9 and older takes any bottom inset
            // for the keyboard, leaving pages a navigation bar taller than the screen.
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        }
    }
}
