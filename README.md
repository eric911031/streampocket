# 拾流 StreamPocket

**目前程式為 0.1.6 階段測試版。** Facebook 原連結已在使用者手機下載、解碼與播放通過；IG 原限時動態仍不可用。依使用者要求停止本階段，尚待完成項目與實測範圍見 [0.1.6 階段成果](docs/STATUS-0.1.6.md)。下列 0.1.5 描述保留為前版紀錄。

繁體中文 Android 本機影音下載器，版本 0.1.5。使用 Kotlin、Jetpack Compose Material 3、yt-dlp、FFmpeg／FFprobe 與 QuickJS。無中繼伺服器、無自建帳號系統、無遙測。

**交付定位：可安裝的開發驗證版，尚未達成所有平台與所有裝置的完整驗收。** 真實下載引擎已接上介面，並有裝置測試；不要把此版本視為「所有列名平台均支援」。各平台的樣本、結果與限制見 [測試報告](docs/TEST-REPORT.md)。

## 0.1.5：登入頁空白修復

已在模擬器重現 0.1.4 的 Facebook／Instagram 登入頁空白：網站內容及表單載入成功，但 Compose 中的 WebView 未繪製。將網頁容器改為原生 View 階層，保留 Material 3 操作列與登入保存方式；相同環境已能實際顯示兩個官方登入表單。新增「重新載入」、網路／HTTP／TLS 錯誤提示、載入逾時提示及網頁顯示程序停止後的恢復。詳見 [0.1.5 修復紀錄](docs/FIX-0.1.5.md)。手機已移除，尚未在使用者手機確認，也未完成帳號登入後的指定影片下載驗收。

## 保留 0.1.4：Facebook／Instagram 登入保存

設定 → 平台登入可開啟 Facebook 或 Instagram 官方網站，登入狀態以 Android Keystore 金鑰加密保存在本機。解析與下載共用同一份保存狀態；結束 App、清理下載暫存或解析失敗不會自動登出。只有使用者確認登出才刪除該平台的保存資料。網站本身仍可使登入失效，不能保證永遠不需要重新驗證。

登入保存、平台隔離、原生下載引擎接收登入資料及一般下載回歸已完成測試。2026-10-28 在使用者手機確認兩站登入於程序重開及解析失敗後仍保留；**指定 Facebook 影片仍無法解析，指定 IG 限時動態由來源回報不可用，兩站指定樣本均未通過下載。** 詳見 [登入後實機測試](docs/AUTHENTICATED-TEST-2026-10-28.md) 與 [0.1.4 登入實作紀錄](docs/LOGIN-0.1.4.md)。

## 保留 0.1.3：Bilibili 實機修復

在使用者 Samsung SM-S9480／Android 17 上完成 Bilibili 原始分享連結的真實下載、影音合併、完整解碼與播放驗證。修正引擎預設請求識別遭拒、短網址／手機網址落入通用解析器，以及主要影音節點失效時未使用來源提供的備援網址。只使用成功公開 API 回應內的完整串流網址，不改寫簽名、使用代理或偽造登入。

畫面只列出目前公開可下載的畫質，未登入時不宣稱具有 1080p／4K。詳細樣本、選擇的格式、預估與實際大小、裝置測試及限制見 [0.1.3 驗收報告](docs/FIX-0.1.3.md)。

## 保留 0.1.2 的閃退與分享文字修復

修正精簡版首次解壓下載引擎時的閃退（Commons Compress 反射建構子被 R8 移除）。0.1.1 在已有引擎資料的模擬器通過測試，但首次安裝有缺陷，請改用 0.1.2。新增全新安裝驗證及初始化錯誤處理。

Android 分享、剪貼簿「貼上」與輸入框貼上分享文字會自動取出影片網址，排除標題、換行、中文括號與標點；保留影片 ID、分 P、播放清單與必要參數。詳見 [修復與測試紀錄](docs/FIX-0.1.2.md)。

## 安裝與操作

Android 10（API 29）以上；APK 依 arm64-v8a、armeabi-v7a、x86_64 分別建置。一般近期 Android 手機請使用 ARM64 版（此次使用者手機型號代碼 SM-S9480）；x86_64 供模擬器測試。每個 APK 都可獨立安裝，不需要搭配其他 APK。將提供的 APK 傳到手機，從檔案管理器開啟並允許該來源安裝。此為開發簽章版本，尚非正式發行版。

0.1.3 ARM64 APK 約 60.7 MB，較原 0.1.0 通用版 221.6 MB 減少約 73%。保留本機 Python／FFmpeg；安裝與引擎展開需額外空間，影片暫存亦需另外預留。提供的新版沿用原簽章，可直接覆蓋更新，不必解除安裝。詳見 [空間優化與回歸驗證](docs/SPACE-OPTIMIZATION.md)。自行建置的 debug 簽章若不同，無法直接覆蓋此 APK；需使用一致簽章，或先匯出下載檔案再解除安裝（會清除 App 內設定與任務）。

1. 貼上網址／分享文字，或在其他 App 分享文字連結到「拾流」。
2. 按「解析影片」。播放清單／多 P 會先列出項目，選取項目後解析真實格式。
3. 選擇畫質與大小；點資訊圖示查看編碼及格式編號。影片／音訊分頁提供來源原生格式與 M4A／MP3 轉檔。
4. 按「開始下載」。下載頁可查看目前串流的百分比、資料量、速度、剩餘時間，或暫停、繼續、取消。
5. 合併／轉檔後檢查影音軌、解析度與長度，再寫入「下載／拾流」並標記完成。完成後可開啟檔案。

設定「空間管理」顯示引擎、下載暫存與縮圖快取的用量，縮圖磁碟快取上限 16 MiB，可手動清除。暫停／失敗任務保留續傳資料；要釋放其空間請在下載頁取消。清理不會刪除已存入下載資料夾的影片。

設定可選 SAF 授權資料夾、偏好畫質／格式、1–3 項並行、Wi-Fi 限定、結果通知、深淺色主題。資訊不足的檔案大小會顯示「無法預估」，轉檔大小僅為估計。

## 建置

實際建置環境：Windows、Android Studio JBR 21.0.8、Gradle 9.3.0、AGP 9.0.0、Kotlin 2.3.0、compile/target SDK 36、Build Tools 36.0.0。

1. 安裝 JDK 21、Android SDK Platform 36、Build Tools 36.0.0、Platform Tools。
2. 設定 `JAVA_HOME`、`ANDROID_HOME`，或在專案根目錄建立不提交的 `local.properties`：`sdk.dir=C\:/path/to/Android/Sdk`。macOS/Linux 可用一般絕對路徑。
3. Windows 執行：

```powershell
.\gradlew.bat :app:assembleRelease :app:testDebugUnitTest :app:lintRelease
```

macOS/Linux 使用 `chmod +x gradlew` 後執行 `./gradlew` 的相同任務。

手機版 APK 產生於 `app/build/outputs/apk/release/app-arm64-v8a-release.apk`，同時產生 ARMv7 與 x86_64 版本。需通用 APK 可加 `-PuniversalApk=true`，通常不必使用。Release 已開啟 R8 與資源縮減，關閉偵錯，但為了本次個人安裝版覆蓋更新，仍使用原 debug 簽章。Gradle Wrapper 的下載雜湊已固定。不要將本機的 debug keystore 當成正式發布金鑰；正式版本請自行建立並妥善備份長期簽章金鑰。

本專案已包含固定的 yt-dlp Python zipapp，首次啟動會驗證 SHA-256。固定引擎在 `app/src/main/res/raw/ytdlp`，覆寫 wrapper 原同名資源以避免重複打包。Bilibili 擴充程式由 Gradle 從 `plugins/` 封裝，不需要手動編輯二進位檔案。原生執行環境從 Maven Central 固定取得 youtubedl-android 0.18.1。

## 測試

```powershell
.\gradlew.bat :app:assembleRelease :app:assembleReleaseAndroidTest -PtestBuildType=release
adb install --no-streaming -r app/build/outputs/apk/release/app-x86_64-release.apk
adb install --no-streaming -r app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
adb shell am instrument -w -e class tw.eric.streampocket.PipelineTest,tw.eric.streampocket.ServiceTest,tw.eric.streampocket.StorageTest,tw.eric.streampocket.ScreenTest tw.eric.streampocket.test/androidx.test.runner.AndroidJUnitRunner
```

`PipelineTest` 會建立真正的 4 秒有聲影音檔案，透過測試用本機 HTTP 來源執行 DASH 解析／下載／合併／完整解碼、MP3 轉檔、Range 續傳、MediaStore 複製與播放。這些樣本不代表任何外部平台相容性。`ServiceTest` 會暫時關閉並恢復**測試裝置**的 Wi-Fi，請在專用模擬器執行，並先執行 PipelineTest。

`PlatformTest` 為另行執行的公開網路測試；會真實下載檔案、解碼及播放，可能耗費流量。網站限制會讓測試失敗，不會偽裝成成功。可以指定單一方法，例如 `-e class tw.eric.streampocket.PlatformTest#youtube`，或指定 `-e videoHeight 1080`。Threads 測試需傳入 `-e threadsUrl 公開影片網址`。報告在 App 私有 `files/test-results/`；不會寫入 Cookie、密碼或簽名串流網址。

首次安裝回歸必須使用空白測試資料，不能只覆蓋已有引擎的模擬器。建置 release 與 AndroidTest 後，可執行 `scripts/test_fresh_install.ps1`，傳入 `-Adb`、`-Serial`、`-Apk`、`-TestApk`。腳本只允許專用模擬器，會清除該模擬器中本 App 的測試資料，拒絕實體手機。

`ShareFlowTest` 驗證分享／貼上與解析錯誤畫面；即使網站拒絕存取時 UI 測試通過，也不代表下載成功。`PlatformTest#bilibiliReportedShare` 另外驗證使用者回報的真實網址，失敗會如實記錄。

## 原始碼導覽

- `Media.kt`：網址處理、格式模型、選擇策略、精確／預估大小、錯誤分類。
- `Engine.kt`：本機引擎介面、受控原生程序、取消、格式命令、FFprobe 補齊與成品檢查。
- `DownloadService.kt`：前景下載服務、並行限制、網路政策、有限次重試、逾時處理。
- `Store.kt`：原子化任務持久化與中斷恢復、設定、去識別化診斷。
- `Storage.kt`：私有暫存、空間檢查、MediaStore／SAF、複製失敗清理。
- `MainActivity.kt`：繁體中文 Compose 操作介面與 Android 分享入口。
- `Sessions.kt`、`LoginActivity.kt`：分平台登入保存、官方網站登入畫面及明確登出。
- `app/src/main/assets/session_runner.py`：透過原生程序標準輸入接收登入狀態，限定 Cookie 網域，隔離登入更新訊息與一般診斷輸出。
- `plugins/`：Bilibili 公開 API 解析模組。

已知限制、更新流程與研究依據分別見 [限制與維護](docs/LIMITATIONS.md)、[架構與研究](docs/RESEARCH.md)。第三方聲明見 [THIRD-PARTY-NOTICES](THIRD-PARTY-NOTICES.md)。
