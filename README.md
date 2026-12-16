# FullTilt Launcher

把 Android 平板變成單一網頁的全螢幕 kiosk 桌面。可在設定裡切換瀏覽引擎，方便在低階裝置上實測哪個最順。

## 功能

- 註冊為桌面（HOME）app，開機後自動進入並全螢幕顯示啟動網址
- 兩種引擎可切換：內建 **GeckoView**（Firefox 核心）或 **系統 WebView**（Chromium，版本由系統的「WebView 實作」決定）
- 強制橫式／直式（含反向、依感應器翻轉）
- 啟動時把媒體音量調到最大；啟用無障礙服務後，會自動按掉「高音量可能損害聽力」警告再調到最大
- 網頁可自動播放有聲影音
- 進入設定：下拉系統列點通知「FullTilt 執行中」，或在主畫面左上角連點 5 下（通知被零打擾模式隱藏時用）；沒有設定網址時會直接進設定頁
- 等螢幕轉向與全螢幕完成、尺寸穩定後才載入頁面；之後尺寸再變會自動重新載入
- 應用程式抽屜（可關閉）：從通知列，或螢幕側邊把手「按住往內滑」開啟，方便切到計算機等其他 app
- 載入失敗自動重試、內容行程被系統回收後自動復原、螢幕恆亮、桌面版網頁、設定頁 PIN

## 安裝

到 `app/build/outputs/apk/release/` 取對應 ABI 的 APK（先用 `adb shell getprop ro.product.cpu.abi` 確認）：

```
adb install -r app-armeabi-v7a-release.apk   # 32 位元（TB-8505F 多半是這個）
adb install -r app-arm64-v8a-release.apk     # 64 位元
```

第一次啟動：

1. 開啟 FullTilt，在設定頁填入啟動網址並儲存
2. 按 Home 鍵，把 FullTilt 選為預設桌面（或在設定頁按「選擇預設桌面」）
3. 需要自動按掉高音量警告時：設定頁 →「開啟無障礙設定」→ 啟用「FullTilt 自動確認高音量警告」

之後要回到原本的桌面：設定頁 →「選擇預設桌面」。

## 建置

需要 JDK 17 以上與 Android SDK（platform `android-37.2`、build-tools 37）。

```
./gradlew assembleRelease
```

換 GeckoView 版本（版本清單見 <https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview/>）：

```
./gradlew assembleRelease -PgeckoviewVersion=162.0.20261214154921
```

GeckoView 的 API 會隨版本變動，換到差距很大的舊版時 `GeckoEngine.kt` 可能需要調整；舊版也可能需要較舊的 AGP／Kotlin。

## 簽章

`keystore/fulltilt.jks`（密碼 `fulltilt`）刻意放在 repo 裡，讓每次建置的 APK 都能直接覆蓋安裝、保留設定。這把金鑰只適合自用側載，不要用來公開發佈。

## 結構

| 檔案 | 用途 |
|---|---|
| `MainActivity.kt` | kiosk 畫面：全螢幕、方向、音量、引擎生命週期、錯誤重試 |
| `BrowserEngine.kt` | 引擎介面 |
| `GeckoEngine.kt` / `WebViewEngine.kt` | 兩個引擎實作 |
| `SettingsActivity.kt` | 設定頁 |
| `AppDrawerActivity.kt` / `EdgeHandle.kt` | 應用程式抽屜與側邊把手 |
| `SafeVolumeService.kt` | 無障礙服務：自動確認高音量警告 |
| `Volume.kt` / `Notifier.kt` / `Prefs.kt` | 音量、常駐通知、設定儲存 |
