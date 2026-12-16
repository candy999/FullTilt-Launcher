package app.fulltilt.launcher

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoPreferenceController
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebRequestError

class GeckoEngine(
    activity: Activity,
    private val desktop: Boolean,
    private val callback: BrowserEngine.Callback,
) : BrowserEngine {

    companion object {
        // Gecko allows exactly one runtime per process.
        private var runtime: GeckoRuntime? = null

        fun runtime(ctx: Context): GeckoRuntime = runtime ?: run {
            val debug = Prefs.of(ctx).getBoolean(Prefs.DEBUG, false)
            GeckoRuntime.create(
                ctx.applicationContext,
                GeckoRuntimeSettings.Builder()
                    .aboutConfigEnabled(true) // lets about:config / about:support be used for tuning
                    .consoleOutput(debug) // page console goes to logcat, tag GeckoConsole
                    .remoteDebuggingEnabled(debug) // desktop Firefox about:debugging over ADB
                    .build()
            ).also {
                runtime = it
                allowWebAudioWithoutTap()
            }
        }

        /**
         * The permission delegate below is only asked about media elements. An AudioContext
         * that no element has asked for yet falls through to this global default, which is
         * "blocked" until someone taps the screen; a kiosk nobody touches would wait forever,
         * and pages then fall back to a slower way of playing. Stored in the profile, so from
         * the second start on it is in place before anything loads.
         */
        private fun allowWebAudioWithoutTap() {
            GeckoPreferenceController.setGeckoPref(
                "media.autoplay.default", 0 /* allowed */, GeckoPreferenceController.PREF_BRANCH_USER
            )
        }

        val version: String get() = org.mozilla.geckoview.BuildConfig.MOZILLA_VERSION
    }

    private val handler = Handler(Looper.getMainLooper())
    private val rt = runtime(activity)
    private val geckoView = GeckoView(activity)
    private var session = newSession()
    private var canGoBack = false
    private var lastUrl: String? = null
    private var destroyed = false

    override val view: View get() = geckoView

    init {
        geckoView.coverUntilFirstPaint(0xFF000000.toInt())
        geckoView.setSession(session)
        GeckoA11y.suppress(activity)
    }

    private fun newSession(): GeckoSession {
        val settings = GeckoSessionSettings.Builder()
            .suspendMediaWhenInactive(true)
            .userAgentMode(
                if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            )
            .viewportMode(
                if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
            )
            .build()
        val s = GeckoSession(settings)

        s.setPermissionDelegate(object : PermissionDelegate {
            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: ContentPermission,
            ): GeckoResult<Int> {
                val allow = when (perm.permission) {
                    // A kiosk page must be able to start sound without a tap.
                    PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE,
                    PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                    PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS,
                    PermissionDelegate.PERMISSION_PERSISTENT_STORAGE,
                    PermissionDelegate.PERMISSION_STORAGE_ACCESS -> true
                    else -> false
                }
                return GeckoResult.fromValue(
                    if (allow) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_DENY
                )
            }
        })

        s.setNavigationDelegate(object : GeckoSession.NavigationDelegate {
            override fun onCanGoBack(session: GeckoSession, can: Boolean) {
                canGoBack = can
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest,
            ): GeckoResult<AllowOrDeny>? {
                val scheme = request.uri.substringBefore(':').lowercase()
                // No other apps to hand intent:, market:, tel: … links to in a kiosk.
                val ok = scheme in setOf("http", "https", "about", "data", "blob", "file", "javascript", "resource")
                return GeckoResult.fromValue(if (ok) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
            }

            // target=_blank / window.open: there are no tabs, so open in place.
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                session.loadUri(uri)
                return null
            }

            override fun onLoadError(
                session: GeckoSession,
                uri: String?,
                error: WebRequestError,
            ): GeckoResult<String>? {
                callback.onLoadError("載入失敗（Gecko 錯誤 0x${Integer.toHexString(error.code)}）\n${uri ?: ""}")
                return null
            }
        })

        s.setProgressDelegate(object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                callback.onPageStart()
            }
        })

        s.setContentDelegate(object : GeckoSession.ContentDelegate {
            override fun onCrash(session: GeckoSession) = recover()
            override fun onKill(session: GeckoSession) = recover()
        })

        s.open(rt)
        // The only page there is: keep its content process at foreground priority.
        s.setPriorityHint(GeckoSession.PRIORITY_HIGH)
        return s
    }

    /** The content process is gone (crash or low-memory kill): start a fresh session. */
    private fun recover() {
        if (destroyed) return
        callback.onCrashed()
        handler.postDelayed({
            if (destroyed) return@postDelayed
            geckoView.releaseSession()?.close()
            session = newSession()
            canGoBack = false
            geckoView.setSession(session)
            lastUrl?.let { session.loadUri(it) }
        }, 1500)
    }

    override fun load(url: String) {
        lastUrl = url
        session.loadUri(url)
    }

    override fun reload() = session.reload()

    override fun goBack(): Boolean {
        if (!canGoBack) return false
        session.goBack()
        return true
    }

    override fun onResume() {
        // The debug switch may have been flipped in settings while this runtime was alive.
        val debug = Prefs.of(geckoView.context).getBoolean(Prefs.DEBUG, false)
        if (rt.settings.consoleOutputEnabled != debug) rt.settings.setConsoleOutputEnabled(debug)
        if (rt.settings.remoteDebuggingEnabled != debug) rt.settings.setRemoteDebuggingEnabled(debug)
        GeckoA11y.suppress(geckoView.context)
        session.setActive(true)
        session.setFocused(true)
    }

    override fun onPause() {
        session.setActive(false)
    }

    override fun clearData(done: () -> Unit) {
        rt.storageController.clearData(StorageController.ClearFlags.ALL)
            .accept({ handler.post(done) }, { handler.post(done) })
    }

    override fun destroy() {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        geckoView.releaseSession()
        session.close()
    }
}
