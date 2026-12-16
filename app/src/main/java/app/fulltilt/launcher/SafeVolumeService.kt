package app.fulltilt.launcher

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.res.Resources
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Confirms SystemUI's "listening at high volume may damage your hearing" dialog and then
 * raises media volume to the maximum. Only receives events from com.android.systemui.
 */
class SafeVolumeService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())

    /** The platform's own warning text in the device language, used to recognise the dialog. */
    private val warningText: String? by lazy {
        val res = Resources.getSystem()
        val id = res.getIdentifier("safe_media_volume_warning", "string", "android")
        if (id != 0) res.getString(id) else null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName?.toString() != "com.android.systemui") return
        if (!Prefs.of(this).getBoolean(Prefs.MAX_VOLUME, true)) return

        val byClass = event.className?.toString()?.contains("SafetyWarning") == true
        val roots = buildList {
            rootInActiveWindow?.let { add(it) }
            windows?.forEach { w -> w.root?.let { add(it) } }
        }
        for (root in roots) {
            if (root.packageName?.toString() != "com.android.systemui") continue
            val ok = root.findAccessibilityNodeInfosByViewId("android:id/button1").firstOrNull() ?: continue
            if (!byClass && !hasWarningText(root)) continue
            if (ok.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                // Confirming lifts the limit; give AudioService a moment, then go to max.
                handler.postDelayed({ Volume.maxOut(this) }, 400)
                handler.postDelayed({ Volume.maxOut(this) }, 1500)
                return
            }
        }
    }

    private fun hasWarningText(root: AccessibilityNodeInfo): Boolean {
        val text = warningText ?: return false
        // Match on the leading part: the dialog may wrap or trim the full sentence.
        val probe = text.take(12)
        return root.findAccessibilityNodeInfosByText(probe).isNotEmpty()
    }

    override fun onInterrupt() {}

    companion object {
        fun isEnabled(ctx: Context): Boolean {
            val me = ComponentName(ctx, SafeVolumeService::class.java)
            val enabled = Settings.Secure.getString(
                ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
