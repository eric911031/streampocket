# 0.1.1 空間優化

**後續更正：0.1.1 的首次引擎解壓存在閃退，先前測試重用了已解壓的資料，未涵蓋全新安裝。請使用 0.1.2；修復證據與新的全新安裝測試見 [0.1.2 修復紀錄](FIX-0.1.2.md)。以下保留歷史測試結果。**

日期：2026-10-27。此更新保留既有本機下載、影音合併及音訊轉檔流程；平台支援範圍與限制沒有因為打包縮減而擴大。

## 安裝包實測

| 安裝包 | 檔案位元組 | 十進位 MB | 相較原版 |
|---|---:|---:|---:|
| 0.1.0 通用開發版 | 221,557,454 | 221.6 | 基準 |
| 0.1.1 ARM64 手機版 | 60,700,273 | 60.7 | 減少 72.60% |
| 0.1.1 ARMv7 手機版 | 54,047,139 | 54.0 | 減少 75.61% |
| 0.1.1 x86_64 測試版 | 63,692,272 | 63.7 | 減少 71.25% |

使用者提供的截圖顯示 Samsung SM-S9480、Android 17、One UI 9。本次提供 ARM64 版本供該手機安裝；沒有連接該實體手機，因此不宣稱已在其 Android 17 系統驗收。每個 APK 是可獨立安裝的完整套件，不是需要組合安裝的 split APK。

上述數字僅指 APK 檔案大小，不是 Android「應用程式儲存空間」的總用量。Python／FFmpeg 會在手機展開執行環境，另有系統原生庫、最佳化程式碼、縮圖與下載暫存。舊版與新版使用相同原生引擎；舊測試模擬器的已展開引擎約 150 MiB，仍屬必要用量。ARM64 實際用量需在手機查看。

## 變更

- 改為依處理器架構分開產生 APK；手機不必攜帶其他架構的 Python／FFmpeg。
- Release 啟用 R8 與資源縮減，移除未用到的圖示、程式碼及偵錯工具。保留應用程式與裝置回歸測試需要的共用執行 API，以直接測試最終精簡 APK。
- 將固定版本 yt-dlp 移到 `res/raw/ytdlp`，覆寫 wrapper 同名資源。原本「wrapper 舊引擎＋asset 新引擎」兩份改為一份；SHA-256 驗證及隨 APK 更新的方式維持。
- 空間統計跳過原生庫的符號連結，避免重複計算，也不追蹤目錄連結迴圈；下載清理同時進行時，容許檔案在統計期間消失。
- 縮圖磁碟快取明訂上限 16 MiB，設定頁新增空間用量及清除縮圖快取按鈕。
- 修正取消已暫停／失敗任務時，沒有正在執行的服務而遺留暫存的情況。啟動時也補清理已完成／取消任務的殘留資料。
- 暫停、失敗及進行中的任務保留續傳檔案；未知目錄不自動刪除；公共下載資料夾的成品不在清理範圍內。

## 更新方法

直接開啟 0.1.1 ARM64 APK 並選擇更新，不要先解除安裝。versionCode 從 1 提升為 2，沿用原交付版本簽章。模擬器已成功使用 `adb install --no-streaming -r` 從舊版覆蓋安裝。開發簽章的 SHA-256 為 `a60c3131d7ed235988b3f555ae252497f6b6300822d6830be39c7984005ddb70`；不應當作公開正式發布金鑰。

更新後可在「設定 → 空間管理」查看引擎、暫存與縮圖用量。要釋放某個暫停／失敗任務的續傳資料，在「下載」頁取消該任務。清除縮圖不會清除下載紀錄、設定或影片。

## 驗證範圍

建置與測試使用 Android 16（API 36／36.1 系統映像）x86_64 專用模擬器；ARM64 原生庫逐檔與原版比對相同。Release APK 不啟用 debuggable。測試結果與精確大小、SHA-256 記錄於 `optimization-results/`。

最終版本結果：

| 項目 | 結果 |
|---|---|
| Release 建置／Android Lint | 通過 |
| MediaTest 單元測試 | 12 項通過 |
| 裝置測試合計 | 14 項通過，耗時 123.435 秒 |
| PipelineTest | 6 項通過：DASH 合併、完整解碼／播放、MP3 轉檔、Range 續傳、中斷恢復、空間不足等 |
| ServiceTest | 1 項通過：多任務、Wi-Fi 等待、並行限制、暫停／繼續 |
| StorageTest | 4 項通過：完成／取消清理、保留其他任務、縮圖上限與清除、符號連結不重複計數或循環 |
| YouTube 公開樣本 | 1 項通過：144p、160+140-drc、影音合併／驗證／完整解碼／播放／MediaStore；實際 14,877,816 bytes，包含影音軌 |
| ScreenTest | 2 項通過：首頁、設定、捲動到空間管理並實際按清除縮圖、確認成功訊息 |
| APK 簽章／zipalign | 通過，與原版簽章相同 |
| ARM64／ARMv7／x86_64 原生元件 | 與舊版逐檔位元組比對一致；每個 APK 只含一份固定 yt-dlp |

最初的精簡測試遇到 AndroidX Test 共用執行 API 被移除、測試截圖匯出目錄及 Compose 無障礙文字搜尋的測試工具問題；均已修正。`Final-device-tests.txt` 是最終 APK 的全套通過紀錄，初次失敗紀錄保留供追溯。此輪 YouTube 為 144p 樣本；0.1.0 的 1080p60 結果仍屬歷史驗證，不冒稱本輪重測。

尚未在實體 ARM64 手機與 Android 17 執行測試；原平台限制仍請參閱 `TEST-REPORT.md` 與 `LIMITATIONS.md`。

## 建置與維護

一般建置：`gradlew :app:assembleRelease :app:testDebugUnitTest :app:lintRelease`。

測試最終精簡 APK：`gradlew :app:assembleRelease :app:assembleReleaseAndroidTest -PtestBuildType=release`。將 x86_64 release APK 和 release AndroidTest APK 安裝至專用模擬器，執行 PipelineTest、ServiceTest、StorageTest、ScreenTest。PlatformTest 另行執行，會使用網路流量。ScreenTest 將報告與截圖匯出至測試裝置的 `/sdcard/Android/data/tw.eric.streampocket/files/`；此匯出只存在測試程式中。

預設不生成通用包；需要時加 `-PuniversalApk=true`。不要刪除 FFmpeg 的動態庫或影音格式解析器來縮減檔案；下一步若要顯著減少必要引擎用量，需自行重建並驗證精簡原生套件，不能只移除檔案。

參考：[Android 依 ABI 建置 APK](https://developer.android.com/build/configure-apk-splits)、[Coil 2 磁碟快取](https://coil-kt.github.io/coil/upgrading_to_coil2/)。
