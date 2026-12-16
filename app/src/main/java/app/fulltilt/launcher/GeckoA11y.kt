package app.fulltilt.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityManager

/**
 * GeckoView switches on its accessibility engine whenever any accessibility service is enabled
 * on the device, including our own [SafeVolumeService], which never looks at web content. The
 * engine then mirrors every DOM change, which on a slow tablet is enough to delay timers and
 * audio events on a busy page.
 *
 * This turns the engine back off unless a screen reader (touch exploration) is really in use.
 * GeckoView has no public switch for it, so it reaches into its settings class; if a future
 * version renames things this quietly does nothing.
 */
object GeckoA11y {
    private const val TAG = "FullTilt"
    private val handler = Handler(Looper.getMainLooper())
    private var listening = false

    /** Whether the last attempt managed to switch the engine off. */
    var suppressed = false
        private set

    fun suppress(ctx: Context) {
        val am = ctx.applicationContext.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        if (!listening) {
            listening = true
            // GeckoView re-enables itself on every change; ours is posted so it runs afterwards.
            am.addAccessibilityStateChangeListener { handler.post { apply(am) } }
            am.addTouchExplorationStateChangeListener { handler.post { apply(am) } }
        }
        apply(am)
    }

    private fun apply(am: AccessibilityManager) {
        suppressed = false
        try {
            val settings = Class.forName("org.mozilla.geckoview.SessionAccessibility\$Settings")
            if (am.isTouchExplorationEnabled) {
                // A real screen reader user: let GeckoView work out its own state again.
                settings.getDeclaredMethod("updateAccessibilitySettings").invoke(null)
                return
            }
            for (name in arrayOf("sEnabled", "sTouchExplorationEnabled")) {
                settings.getDeclaredField(name).apply { isAccessible = true }.setBoolean(null, false)
            }
            settings.getDeclaredMethod("dispatch").apply { isAccessible = true }.invoke(null)
            suppressed = true
        } catch (t: Throwable) {
            Log.w(TAG, "Could not switch off GeckoView accessibility", t)
        }
    }
}
