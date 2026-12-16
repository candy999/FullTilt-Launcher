package app.fulltilt.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Reached from the kiosk notification (or its own app icon). Optionally PIN-protected. */
class SettingsActivity : Activity() {

    private val prefs by lazy { Prefs.of(this) }
    private lateinit var a11yStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = Prefs.orientation(prefs)
        val pin = prefs.getString(Prefs.PIN, "")!!
        if (pin.isEmpty()) buildUi() else askPin(pin)
    }

    private fun askPin(pin: String) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("輸入 PIN")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("確定") { _, _ ->
                if (input.text.toString() == pin) buildUi()
                else {
                    Toast.makeText(this, "PIN 錯誤", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
            .setNegativeButton("取消") { _, _ -> finish() }
            .show()
    }

    override fun onResume() {
        super.onResume()
        if (::a11yStatus.isInitialized) refreshA11yStatus()
    }

    private fun buildUi() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun add(v: View) = col.addView(v, MATCH_PARENT, WRAP_CONTENT)
        fun header(text: String) = add(TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(0xFF1565C0.toInt())
            setPadding(0, pad, 0, pad / 4)
        })
        fun note(text: String) = TextView(this).apply {
            this.text = text
            textSize = 13f
            setPadding(0, 0, 0, pad / 2)
        }.also { add(it) }
        fun switch(label: String, key: String, default: Boolean) = Switch(this).apply {
            text = label
            isChecked = prefs.getBoolean(key, default)
            setPadding(0, pad / 2, 0, pad / 2)
        }.also { add(it) }
        fun button(label: String, onClick: () -> Unit) = add(Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { onClick() }
        })

        note("進入這個設定頁的方式：下拉通知列點「FullTilt 執行中」，或在主畫面左上角連點 5 下（零打擾模式會隱藏通知，這時請用連點）。")

        header("啟動網址")
        val url = EditText(this).apply {
            setText(Prefs.url(prefs))
            hint = "https://example.com"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
        }
        add(url)

        header("瀏覽引擎")
        val gecko = RadioButton(this).apply {
            id = View.generateViewId()
            text = "GeckoView ${GeckoEngine.version}（內建，Firefox 核心）"
        }
        val webview = RadioButton(this).apply {
            id = View.generateViewId()
            text = "系統 WebView（${WebViewEngine.providerInfo()}）"
        }
        val engines = RadioGroup(this).apply {
            addView(gecko)
            addView(webview)
            check(if (Prefs.engine(prefs) == Prefs.ENGINE_WEBVIEW) webview.id else gecko.id)
        }
        add(engines)
        note("切換引擎會重新啟動 FullTilt。系統 WebView 用哪一個版本（Chrome、Android System WebView、Beta…）由系統決定，可在開發人員選項的「WebView 實作」更換。")
        button("開啟開發人員選項（更換 WebView 實作）") {
            open(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        }

        header("畫面")
        val orientation = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                Prefs.ORIENTATIONS.map { it.first }
            )
            setSelection(prefs.getInt(Prefs.ORIENTATION, 0).coerceIn(0, Prefs.ORIENTATIONS.size - 1))
        }
        add(orientation)
        val desktop = switch("使用桌面版網頁", Prefs.DESKTOP, false)
        val keepOn = switch("螢幕恆亮", Prefs.KEEP_ON, true)
        val autoReload = switch("載入失敗時每 10 秒自動重試", Prefs.AUTO_RELOAD, true)
        val reloadOnResize = switch("畫面尺寸改變時自動重新載入頁面", Prefs.RELOAD_ON_RESIZE, true)

        header("應用程式抽屜（開其他 app，例如計算機）")
        val drawer = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item, Prefs.DRAWER_MODES
            )
            setSelection(prefs.getInt(Prefs.DRAWER, Prefs.DRAWER_OFF).coerceIn(0, Prefs.DRAWER_MODES.size - 1))
        }
        add(drawer)
        note("把手是螢幕邊緣中央的一條細線，要按住往畫面內滑才會開，單純點到不會觸發。抽屜 15 秒沒操作會自動關閉。用完其他 app 按 Home 鍵回來。")

        header("音量")
        val maxVolume = switch("自動把媒體音量調到最大", Prefs.MAX_VOLUME, true)
        a11yStatus = note("")
        refreshA11yStatus()
        button("開啟無障礙設定（啟用自動確認高音量警告）") {
            open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        header("設定頁 PIN（留空表示不鎖）")
        val pin = EditText(this).apply {
            setText(prefs.getString(Prefs.PIN, ""))
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            isSingleLine = true
        }
        add(pin)

        header("除錯")
        val debug = switch("除錯模式（頁面 console 輸出到 logcat，並允許經 ADB 遠端除錯）", Prefs.DEBUG, false)
        note("平常請關閉。開啟並儲存後，頁面的 console 訊息會寫進系統 log，可在下面的畫面直接看，不需要接電腦；有 ADB 時也可用電腦版 Firefox 的 about:debugging、Chrome 的 chrome://inspect 連進頁面。")
        button("檢視頁面 console") { startActivity(Intent(this, ConsoleActivity::class.java)) }

        fun save(extra: String? = null) {
            prefs.edit()
                .putString(Prefs.URL, Prefs.normalizeUrl(url.text.toString()))
                .putString(
                    Prefs.ENGINE,
                    if (engines.checkedRadioButtonId == webview.id) Prefs.ENGINE_WEBVIEW else Prefs.ENGINE_GECKO
                )
                .putInt(Prefs.ORIENTATION, orientation.selectedItemPosition)
                .putBoolean(Prefs.DESKTOP, desktop.isChecked)
                .putBoolean(Prefs.KEEP_ON, keepOn.isChecked)
                .putBoolean(Prefs.AUTO_RELOAD, autoReload.isChecked)
                .putBoolean(Prefs.RELOAD_ON_RESIZE, reloadOnResize.isChecked)
                .putInt(Prefs.DRAWER, drawer.selectedItemPosition)
                .putBoolean(Prefs.MAX_VOLUME, maxVolume.isChecked)
                .putString(Prefs.PIN, pin.text.toString())
                .putBoolean(Prefs.DEBUG, debug.isChecked)
                .putBoolean(Prefs.PENDING_RELOAD, true)
                .apply { if (extra != null) putBoolean(extra, true) }
                .apply()
            // Put the keyboard away first: a page loaded while it is still sliding out is laid
            // out for the wrong height.
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(window.decorView.windowToken, 0)
            Handler(Looper.getMainLooper()).postDelayed({
                startActivity(
                    Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                finish()
            }, 300)
        }

        header("套用")
        button("儲存並回到畫面") { save() }
        button("儲存，並清除網站資料（Cookie、快取、登入狀態）") {
            AlertDialog.Builder(this)
                .setMessage("目前引擎的 Cookie、快取與登入狀態都會被清除，確定嗎？")
                .setPositiveButton("清除") { _, _ -> save(Prefs.PENDING_CLEAR) }
                .setNegativeButton("取消", null)
                .show()
        }

        button("儲存，並開啟診斷頁（畫面尺寸與聲音測試）") { save(Prefs.PENDING_DIAG) }

        header("系統")
        button("選擇預設桌面（主畫面應用程式）") { open(Intent(Settings.ACTION_HOME_SETTINGS)) }
        button("開啟系統設定") { open(Intent(Settings.ACTION_SETTINGS)) }
        note("版本 ${packageManager.getPackageInfo(packageName, 0).versionName}")

        setContentView(ScrollView(this).apply { addView(col) })
    }

    private fun refreshA11yStatus() {
        a11yStatus.text = if (SafeVolumeService.isEnabled(this)) {
            "自動確認「高音量可能損害聽力」警告：已啟用"
        } else {
            "自動確認「高音量可能損害聽力」警告：未啟用。接耳機或藍牙喇叭時系統會擋住最大音量，需到無障礙設定開啟「FullTilt 自動確認高音量警告」。"
        }
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            Toast.makeText(this, "這台裝置無法開啟這個設定頁", Toast.LENGTH_SHORT).show()
        }
    }
}
