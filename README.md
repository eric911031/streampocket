# 拾流 StreamPocket

繁體中文 Android 本機影音下載器，目前版本 **0.1.9**。使用 Kotlin、Jetpack Compose Material 3、yt-dlp、FFmpeg／FFprobe 與 QuickJS。解析與下載都在手機上執行，沒有中繼伺服器、自建帳號系統或遙測。

**這是可安裝的開發驗證版，尚未完成所有平台與裝置的驗收。** 請只下載你擁有或獲授權的內容。

## 平台狀態

下表只反映實際測試過的樣本，不代表該平台的所有影片都能下載。

| 平台 | 目前結果 |
|---|---|
| YouTube | 公開樣本下載通過 |
| Bilibili | 公開影片通過，未登入的樣本最高為 480p；登入後實際下載過 1080p。會員畫質未測試 |
| Facebook | 登入後，兩支 Reel 與一支社團影片下載通過 |
| Instagram | 一支公開的無聲 Reel 通過；指定的限時動態由來源回報不可用，未通過 |
| X、TikTok | 公開樣本通過；TikTok 曾發生連線失敗，可能不穩定 |
| Threads | 尚未通過完整下載測試 |

早期樣本見 [測試報告](docs/TEST-REPORT.md)，其餘條件見 [限制與維護](docs/LIMITATIONS.md)。

## 最近更新

- **0.1.9：Bilibili 登入與較高畫質。** 設定的「平台登入」新增 Bilibili，登入後可選擇該帳號本身能播放的畫質。登入資料只送到 `bilibili.com`，不會送到短網址或影音主機。[詳細紀錄](docs/FIX-0.1.9.md)
- **0.1.8：修正部分 Bilibili 影片無法下載。** 部分影音主機會拒絕本程式的名稱，因此只有下載影音檔時改用一般 Chrome 的 User-Agent；其他查詢仍使用 StreamPocket 名稱。[詳細紀錄](docs/FIX-0.1.8.md)
- **0.1.7：修正 Facebook Reel 解析、Bilibili 下載 403 與通知圖示。** 解析 Reel 時改用正確的頁面版本，Bilibili 改為分段下載，通知列不再顯示白色方塊。[詳細紀錄](docs/FIX-0.1.7.md)

較早版本：[0.1.6](docs/STATUS-0.1.6.md)、[0.1.5](docs/FIX-0.1.5.md)、[0.1.4](docs/LOGIN-0.1.4.md)、[0.1.3](docs/FIX-0.1.3.md)、[0.1.2](docs/FIX-0.1.2.md)、[空間優化](docs/SPACE-OPTIMIZATION.md)。文件中的個人測試連結與帳號名稱已換成範例文字。

## 平台登入

設定 → 平台登入可開啟 Facebook、Instagram 或 Bilibili 的官方網站，由你自行登入。登入狀態以 Android Keystore 金鑰加密保存在手機上，各平台分開存放。

- 結束 App、清理暫存或解析失敗不會自動登出；確認登出後才會刪除該平台的登入資料。
- 網站仍可能使登入失效，屆時需要重新登入。
- App 不讀取密碼欄位，不代為完成驗證，也不取得帳號無權觀看的內容。

## 安裝與操作

Android 10（API 29）以上。這個儲存庫只有原始碼，不含 APK，請依下方「建置」步驟自行產生。APK 依 arm64-v8a、armeabi-v7a、x86_64 分別建置，每個都可獨立安裝：近期手機通常使用 ARM64 版（約 60.8 MB），x86_64 供模擬器測試。

建置出的 APK 使用建置電腦上的 debug 簽章，並非正式發行版。更新時簽章必須與已安裝的版本相同，否則無法直接覆蓋；解除安裝會清除 App 內的設定、任務與登入資料。首次啟動需要額外空間展開引擎，影片暫存也需另外預留。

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

`PlatformTest` 為另行執行的公開網路測試；會真實下載檔案、解碼及播放，可能耗費流量。網站限制會讓測試失敗，不會偽裝成成功。可以指定單一方法，例如 `-e class tw.eric.streampocket.PlatformTest#youtube`，或指定 `-e videoHeight 1080`。Threads 測試需傳入 `-e threadsUrl 公開影片網址`；`facebookReportedShare` 與 `instagramReportedStory` 的預設網址只是範例，需分別傳入 `-e facebookShareUrl 網址`、`-e instagramStoryUrl 網址`。報告在 App 私有 `files/test-results/`；不會寫入 Cookie、密碼或簽名串流網址。

首次安裝回歸必須使用空白測試資料，不能只覆蓋已有引擎的模擬器。建置 release 與 AndroidTest 後，可執行 `scripts/test_fresh_install.ps1`，傳入 `-Adb`、`-Serial`、`-Apk`、`-TestApk`。腳本只允許專用模擬器，會清除該模擬器中本 App 的測試資料，拒絕實體手機。

`ShareFlowTest` 驗證分享／貼上與解析錯誤畫面；即使網站拒絕存取時 UI 測試通過，也不代表下載成功。`PlatformTest#bilibiliReportedShare` 另外驗證使用者回報的真實網址，失敗會如實記錄。

## 原始碼導覽

- `Media.kt`：網址處理、格式模型、選擇策略、精確／預估大小、錯誤分類。
- `Engine.kt`：本機引擎介面、受控原生程序、取消、格式命令、FFprobe 補齊與成品檢查。
- `DownloadService.kt`：前景下載服務、並行限制、網路政策、有限次重試、逾時處理。
- `Store.kt`：原子化任務持久化與中斷恢復、設定、去識別化診斷。
- `Storage.kt`：私有暫存、空間檢查、MediaStore／SAF、複製失敗清理。
- `MainActivity.kt`：繁體中文 Compose 操作介面與 Android 分享入口。
- `BrowserMedia.kt`、`browser_media.js`：Facebook／Instagram 登入網頁的備援影片來源。
- `Sessions.kt`、`LoginActivity.kt`：分平台登入保存、官方網站登入畫面及明確登出。
- `app/src/main/assets/session_runner.py`：透過原生程序標準輸入接收登入狀態，限定 Cookie 網域，隔離登入更新訊息與一般診斷輸出。
- `plugins/`：Bilibili 公開 API 解析模組。

已知限制、更新流程與研究依據分別見 [限制與維護](docs/LIMITATIONS.md)、[架構與研究](docs/RESEARCH.md)。第三方聲明見 [THIRD-PARTY-NOTICES](THIRD-PARTY-NOTICES.md)。
