# 0.1.2：首次啟動閃退與分享文字處理

日期：2026-10-27（台灣時間）。APK：ARM64、versionCode 3、沿用原簽章，可直接覆蓋 0.1.0／0.1.1，不需清除手機資料。

## 實際原因與修正

使用者提供的分享文字為：

> 【【游戏王ocg】2026.10.13~10.18环境速览，FTK杀不完啊杀不完-哔哩哔哩】 https://b23.tv/Wn2zqjO

已短暫連接 Samsung SM-S9480／Android 17，讀取本 App 0.1.1 的崩潰紀錄；使用者隨後移除手機，之後未在手機安裝新版、清除資料或執行測試。

手機的錯誤為 `NoClassDefFoundError: x5.e`，根因為 `RuntimeException: class x5.a is not a concrete class`。以該 APK 對應的 R8 mapping 確認：

| 混淆類別 | 實際元件 |
|---|---|
| x5.a | org.apache.commons.compress.archivers.zip.AsiExtraField |
| x5.e | org.apache.commons.compress.archivers.zip.ExtraFieldUtils |
| x5.i0 | org.apache.commons.compress.archivers.zip.ZipFile |

wrapper 使用 Commons Compress 1.12 解壓首次安裝的 Python／FFmpeg。該版本以 `Class.newInstance()` 註冊 ZIP extra-field 類別，建構子被 R8 誤當成未使用程式碼裁剪。舊模擬器已有解壓完成的引擎資料，跳過了解壓流程，因此原 0.1.1 回歸測試沒有暴露這個缺陷。這不是分享標題引起的例外，也不是特定 Bilibili 媒體編碼造成的崩潰。

修正內容：

- 精確保留 ZIP extra-field 類別及其公開無參數建構子，其他 APK 精簡維持啟用。
- 初始化邊界將 `LinkageError`（含 `ExceptionInInitializerError`／`NoClassDefFoundError`）轉為可顯示的 `ENGINE_INITIALIZATION` 例外，不再從解析協程逃逸而終止 App。沒有以吞掉錯誤或假裝初始化成功處理。
- 新增 `FreshInstallTest` 與只允許專用模擬器的 `scripts/test_fresh_install.ps1`，每次驗證先清空該模擬器內本 App 的測試資料。腳本拒絕實體手機，不會清除使用者手機資料。

## 分享文字

三個輸入途徑均會處理：Android 系統分享、App「貼上」按鈕、輸入框直接貼上包含標題的文字。上述內容在輸入框只顯示 `https://b23.tv/Wn2zqjO`。

新增處理中文括號／引號、換行、Unicode 空白與零寬分隔字元。排除已知追蹤參數，保留影片 ID、分 P／播放清單與其他功能參數；多個網址時優先選擇已辨識平台的網址，沒有則使用第一個有效 HTTP(S) 網址。一般手動編輯網址時不提前刪除正在輸入的 `?` 等字元。接受 Android `CharSequence` 分享內容（例如帶樣式文字）；更換輸入會清掉舊的解析結果及選擇，避免下載到前一個連結。

## 實測結果

| 測試 | 實際結果 |
|---|---|
| 0.1.1 在乾淨模擬器首次解壓 | **重現失敗**，與手機相同的 `AsiExtraField` 建構錯誤 |
| 0.1.2 乾淨模擬器首次解壓 | **通過 1 項**，確定事前沒有 packages 目錄，再解壓並執行 yt-dlp 與 FFmpeg |
| JVM 單元測試 | **20 項通過**：原 12 項＋8 項分享網址／初始化錯誤回歸 |
| 裝置回歸 | **17 項通過**，112.778 秒；DASH 合併、MP3、完整解碼／播放、續傳、佇列、儲存清理、分享／剪貼簿／直接貼上、設定畫面及 YouTube 真實樣本 |
| 使用者提供的 Bilibili 分享文字，經 UI 按解析 | **未閃退**；自動只保留網址，遇拒絕存取時顯示 `ACCESS_RESTRICTED`，畫面仍可操作 |
| 同一 Bilibili 網址的實際下載驗證 | **未通過**；解析階段收到 **HTTP 412**，無法取得畫質或開始下載。報告明確記為 FAIL，未以 UI 不閃退取代下載成功 |
| ARM64 APK 簽章與對齊 | 通過，簽章與原版一致 |
| 新版在使用者 Android 17 手機 | **尚未測試**：手機已移除，不能以模擬器通過代替實機驗收 |

以上裝置測試使用 Android 16 x86_64 專用模擬器。真實 YouTube 樣本仍為 Blender Big Buck Bunny，144p、`160+140-drc`、有聲 MP4，實際 14,877,816 bytes；本次未重測 1080p／4K 或其他社群平台。

18 項通過的裝置測試是「首次安裝 1 項＋回歸 17 項」。另外的 Bilibili 實際下載測試失敗，不能將所有網站測試宣稱為全數通過。

詳細原始證據在 `fix-0.1.2-results/`：手機崩潰紀錄已限縮為本 App 的程序；包含舊版全新安裝失敗、新版全新安裝成功、單元／回歸紀錄、Bilibili HTTP 412 報告與實際畫面。測試報告不輸出 Cookie、簽名 CDN 網址或原始引擎 stderr。

## 更新與後續驗證

請使用 `StreamPocket-0.1.2-arm64-v8a.apk`，大小 60,716,329 bytes（約 60.7 MB）。直接覆蓋安裝，保留設定、任務與下載成品。0.1.1 的初次解壓失敗不需要以清除手機資料處理；新版本會在原有版本記錄不完整時重新初始化引擎。

重新接上手機後，下一步是用此版本在該手機重試同一段分享內容，確認 Android 17 的初次初始化與網站回應。網站拒絕存取和本機閃退是不同問題；本版不繞過平台驗證或存取限制，也不保證此 Bilibili 短網址在所有網路能下載。
