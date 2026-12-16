package app.fulltilt.launcher

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Shows what the page wrote to its console, taken from this app's own logcat. An app may read
 * only the log lines of its own UID, so nothing is opened up and no permission is needed; the
 * summary on top says which processes the lines came from, because an engine process running
 * under another UID (an isolated one) would be missing here.
 */
class ConsoleActivity : Activity() {

    private val prefs by lazy { Prefs.of(this) }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var summary: TextView
    private lateinit var output: TextView
    private lateinit var scroll: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = Prefs.orientation(prefs)
        title = "頁面 console"
        val pad = (12 * resources.displayMetrics.density).toInt()

        fun button(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { onClick() }
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(button("重新整理") { refresh() })
            addView(button("清除") {
                // Hiding what is older than now needs no log permission and cannot fail.
                prefs.edit().putString(Prefs.CONSOLE_CLEARED, STAMP.format(Date())).apply()
                refresh()
            })
            addView(button("返回") { finish() })
        }
        summary = TextView(this).apply {
            textSize = 12f
            setPadding(pad, pad / 2, pad, pad / 2)
            setBackgroundColor(0xFFEEEEEE.toInt())
        }
        output = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextIsSelectable(true)
            setPadding(pad, pad, pad, pad)
        }
        scroll = ScrollView(this).apply { addView(output, MATCH_PARENT, WRAP_CONTENT) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, MATCH_PARENT, WRAP_CONTENT)
            addView(summary, MATCH_PARENT, WRAP_CONTENT)
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
    }

    private fun refresh() {
        summary.text = "讀取中…"
        val cleared = prefs.getString(Prefs.CONSOLE_CLEARED, "")!!
        val debug = prefs.getBoolean(Prefs.DEBUG, false)
        thread {
            val result = try {
                read(cleared, debug)
            } catch (e: Exception) {
                "讀取 logcat 失敗：${e.javaClass.simpleName} ${e.message ?: ""}" to ""
            }
            handler.post {
                if (isDestroyed) return@post
                summary.text = result.first
                output.text = result.second
                scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
            }
        }
    }

    /** @return the summary and the console lines. */
    private fun read(cleared: String, debug: Boolean): Pair<String, String> {
        // threadtime: "MM-DD HH:MM:SS.mmm  PID  TID L TAG: message"
        val all = ProcessBuilder("logcat", "-d", "-v", "threadtime", "-t", READ_LINES.toString())
            .redirectErrorStream(true).start()
            .inputStream.bufferedReader().use { it.readLines() }

        val names = (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
            .runningAppProcesses.orEmpty().associate { it.pid to it.processName.removePrefix(packageName) }
        val perPid = sortedMapOf<Int, Int>()
        val consolePids = sortedSetOf<Int>()
        val shown = ArrayList<String>()
        var lastWasConsole = false
        for (line in all) {
            val m = LINE.matchEntire(line)
            if (m == null) {
                // Not a log header: logcat's own "beginning of main" markers.
                lastWasConsole = false
                continue
            }
            val (stamp, pidText, level, tag, message) = m.destructured
            val pid = pidText.toInt()
            perPid[pid] = (perPid[pid] ?: 0) + 1
            val console = when (tag.trim()) {
                "GeckoConsole" -> true
                // WebView prints: [INFO:CONSOLE(12)] "text", source: https://… (12)
                "chromium" -> message.contains(":CONSOLE(") || lastWasConsole && !message.startsWith("[")
                else -> false
            }
            lastWasConsole = console
            if (!console) continue
            consolePids += pid
            if (stamp > cleared) shown += "${stamp.substring(6)} $level ${message.trimEnd()}"
        }

        fun label(pid: Int) = when {
            pid == Process.myPid() -> "主行程"
            names[pid] != null -> names[pid]!!.ifEmpty { "主行程" }
            else -> "已結束或未知"
        }
        val text = StringBuilder()
        if (!debug) text.append("除錯模式未開啟，頁面不會把 console 寫進 log。請回設定頁開啟並儲存。\n")
        text.append("讀到這個 app 的 log ${perPid.values.sum()} 行，來自 ${perPid.size} 個行程：")
        text.append(perPid.entries.joinToString("、") { "${label(it.key)} ${it.key}（${it.value} 行）" })
        text.append("\n頁面 console ${shown.size} 行")
        if (consolePids.isNotEmpty()) {
            text.append("，由 ").append(consolePids.joinToString("、") { "${label(it)} $it" }).append(" 寫入")
        }
        if (cleared.isNotEmpty()) text.append("；只顯示 ${cleared.substring(6)} 之後的")
        text.append("。")
        return text.toString() to shown.takeLast(SHOW_LINES).joinToString("\n")
    }

    private companion object {
        const val READ_LINES = 5000
        const val SHOW_LINES = 500
        val LINE = Regex("""^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}) +(\d+) +\d+ ([VDIWEFA]) (.*?): (.*)$""")
        /** Same shape as logcat's time stamps, so the two compare as text. */
        val STAMP = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    }
}
