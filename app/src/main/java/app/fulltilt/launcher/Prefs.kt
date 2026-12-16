package app.fulltilt.launcher

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ActivityInfo

object Prefs {
    const val ENGINE_GECKO = "gecko"
    const val ENGINE_WEBVIEW = "webview"

    const val URL = "url"
    const val ENGINE = "engine"
    const val ORIENTATION = "orientation"
    const val DESKTOP = "desktop"
    const val MAX_VOLUME = "max_volume"
    const val KEEP_ON = "keep_screen_on"
    const val AUTO_RELOAD = "auto_reload"
    const val PIN = "pin"
    const val RELOAD_ON_RESIZE = "reload_on_resize"
    const val DRAWER = "drawer"
    /** Page console to logcat and remote debugging over ADB; off unless someone is tuning. */
    const val DEBUG = "debug"
    /** Log time stamp of the last "clear" in the console screen; older lines stay hidden. */
    const val CONSOLE_CLEARED = "console_cleared"

    /** Ways to reach the app drawer, index stored in [DRAWER]. */
    const val DRAWER_OFF = 0
    const val DRAWER_NOTIFICATION = 1
    const val DRAWER_HANDLE_LEFT = 2
    const val DRAWER_HANDLE_RIGHT = 3
    val DRAWER_MODES = listOf(
        "關閉",
        "只從通知列開啟（不會誤觸）",
        "通知列＋左側把手（按住往內滑）",
        "通知列＋右側把手（按住往內滑）",
    )

    /** One-shot requests from the settings screen to the kiosk screen. */
    const val PENDING_RELOAD = "pending_reload"
    const val PENDING_CLEAR = "pending_clear"
    const val PENDING_DIAG = "pending_diag"

    /** Labels and the matching ActivityInfo value, index stored in [ORIENTATION]. */
    val ORIENTATIONS = listOf(
        "跟隨系統" to ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
        "橫式" to ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
        "直式" to ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
        "橫式（反向）" to ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
        "直式（反向）" to ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
        "橫式（依感應器翻轉 180°）" to ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
        "直式（依感應器翻轉 180°）" to ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
    )

    fun of(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("fulltilt", Context.MODE_PRIVATE)

    fun url(p: SharedPreferences): String = p.getString(URL, "")!!.trim()
    fun engine(p: SharedPreferences): String = p.getString(ENGINE, ENGINE_GECKO)!!
    fun orientation(p: SharedPreferences): Int =
        ORIENTATIONS.getOrElse(p.getInt(ORIENTATION, 0)) { ORIENTATIONS[0] }.second

    /** Adds https:// when the user typed a bare host. */
    fun normalizeUrl(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty() || s.contains("://") || s.startsWith("about:") || s.startsWith("data:")) return s
        return "https://$s"
    }
}
