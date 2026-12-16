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

    /** One-shot requests from the settings screen to the kiosk screen. */
    const val PENDING_RELOAD = "pending_reload"
    const val PENDING_CLEAR = "pending_clear"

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
