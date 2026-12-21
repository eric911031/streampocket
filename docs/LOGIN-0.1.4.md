# 0.1.4 登入功能與驗證紀錄

後續更正：0.1.4 的登入畫面測試沒有確認網頁像素，遺漏了已載入但未繪製的空白問題。請使用 0.1.5；重現、修正前後截圖與新增測試見 [0.1.5 報告](FIX-0.1.5.md)。下列內容保留為 0.1.4 當時紀錄。

更新日期：2026-10-28。狀態：登入實作與受控回歸通過，使用者帳號登入後的真實平台驗收待完成。

## 使用方式

1. 到「設定 → 平台登入」，選擇 Facebook 或 Instagram。
2. 在官方網站登入並完成網站要求的驗證；密碼與驗證碼只輸入網站，不提供給開發者。
3. 按「完成並返回」。設定顯示「已保存登入狀態」代表裝置已保存必要資料，不代表平台已確認該影片可下載。
4. 回首頁貼上影片網址解析，選擇來源實際提供的格式，再下載。

目前使用一般 WebView 的原始識別開啟官方網站，沒有修改識別以規避網站限制。若平台拒絕內嵌瀏覽器登入，需要另行評估平台允許的流程；不能宣稱已解決。沒有加入遠端服務或代管帳號。（這裡指登入網頁，目前仍然如此。0.1.8 起下載 Bilibili 影音檔另有例外，見 [限制說明](LIMITATIONS.md) 第 4 項。）

## 保存與隱私

- Facebook 和 Instagram 分開保存，以 Android Keystore 的 AES-GCM 金鑰加密，存於不參與備份的 App 私有目錄。
- 網頁本身的 Cookie 由 Android WebView 管理於 App 私有資料；下載引擎使用的保存副本另以 Keystore 加密。不能將 WebView 內部 Cookie 資料庫誤稱為使用相同應用層加密。
- 不讀取網頁密碼欄位、不加入 JavaScript 橋接、不記錄密碼、Cookie 或驗證碼；登入畫面禁止截圖。
- 傳給原生解析引擎的登入資料走程序內管線，不放入命令列或明文 Cookie 暫存檔。只允許指定平台的 Cookie 名稱與網域，不傳給影片 CDN 或其他平台。
- 引擎回傳的 Cookie 更新先從一般輸出中分離，不寫入下載進度或錯誤紀錄。驗證失敗、取消、快取清理及 App 結束都不會刪除保存狀態。
- 更新的登入會使舊下載工作失去回寫資格，避免舊工作覆蓋新登入；明確登出後，進行中的舊工作不能重新建立已刪除的登入。
- 只有使用者在設定確認登出，才刪除該平台的保存資料與網站狀態。其他平台不受影響。
- 網站撤銷登入、使用者改密碼、要求重新驗證、清除 App 資料或解除安裝，仍可能需要重新登入。不能保證永久有效。

## 已完成的測試

| 項目 | 結果與證據 |
| --- | --- |
| 建置與靜態檢查 | Release 建置成功；28 項 JVM 單元測試通過；Lint 0 errors、16 warnings |
| 加密與保存 | SessionStorageTest 5 項通過：加密保存／重建讀取、拒絕損壞資料且保留原檔、分平台登出、拒絕不合法或過期回寫、同帳號新登入不被舊工作覆蓋 |
| 瀏覽器還原與平台隔離 | BrowserSessionPersistenceTest 1 項通過；只在專用模擬器使用虛構 Cookie，不碰使用者登入 |
| 真實 Android 原生程序管線 | NativeSessionBridgeTest 1 項通過：實際 bundled Python／yt-dlp 與本機 HTTP 來源，登入訊息與媒體資訊隔離，測試來源未收到 Cookie |
| 登入畫面保護 | LoginScreenTest 1 項通過，兩平台登入 Activity 啟用禁止截圖；未代替使用者登入 |
| Python 隔離測試 | 2 項通過：平台網域範圍及受控回傳訊息 |
| 一般下載回歸 | PipelineTest 6 項、ServiceTest 1 項、StorageTest 4 項通過，涵蓋真實合成影音下載、合併、解碼、播放、續傳及儲存 |
| 分享文字與介面 | ShareFlowTest 3 項通過；分享標題自動排除、剪貼簿與可讀錯誤畫面 |

原始結果位於 [login-validation](login-validation)。首次合併回歸時模擬器 SystemUI 無回應遮住 App，導致 2 項按鈕操作找不到；解除系統對話框並調整介面等待後，完整重跑 ShareFlowTest，3 項通過。保留中間失敗紀錄，不將其當成平台下載成功。

## 使用者指定影片：尚待登入後驗證

| 平台 | 指定網址 | 目前能證實的狀態 |
| --- | --- | --- |
| Facebook | https://www.facebook.com/share/v/EXAMPLE/ | 0.1.3 匿名測試導向社團貼文，未取得影音資料；手機版請求導向登入頁。0.1.4 等待使用者完成登入後再測，尚無下載成功證據 |
| Instagram | https://www.instagram.com/stories/example_user/3000000000000000003/ | 已加入該精確限時動態的測試入口；指定 story ID 時不展開整個帳號的限時動態清單。等待使用者登入後測試；若已過期或不可存取，應如實失敗，不下載其他貼文替代 |

不得從受控 Cookie 測試或 yt-dlp 的解析器清單推論上述兩支影片已成功。使用者手機上的 0.1.4 登入版本已覆蓋安裝；目前不重啟或更新手機上的 App，以免中斷使用者登入。最後兩項小幅修正（精確 story 選取、同帳號舊工作保護）已包含在目前建置，但手機仍待完成登入後覆蓋更新與持久性驗證。

## 後續實機驗收步驟

使用 LiveSessionTest 僅讀取「已保存／可解密／必要資料存在」布林值；保存隨機版本識別後重啟與覆蓋更新，再比對登入是否保留。接著執行 PlatformTest#facebookReportedShare 與 PlatformTest#instagramReportedStory，逐項確認真實格式、下載、音軌／影軌、完整解碼與播放。登入後原始錯誤不輸出至報告，避免洩漏帳號或憑證資料。

測試指令範例（必須先完成登入，不要在使用者輸入密碼時執行）：

```powershell
adb -s PHONE_SERIAL shell am instrument -w -e class tw.eric.streampocket.LiveSessionTest#inspectSavedState tw.eric.streampocket.test/androidx.test.runner.AndroidJUnitRunner
adb -s PHONE_SERIAL shell am instrument -w -e class tw.eric.streampocket.PlatformTest#facebookReportedShare tw.eric.streampocket.test/androidx.test.runner.AndroidJUnitRunner
adb -s PHONE_SERIAL shell am instrument -w -e class tw.eric.streampocket.PlatformTest#instagramReportedStory tw.eric.streampocket.test/androidx.test.runner.AndroidJUnitRunner
```

BrowserSessionPersistenceTest 會清理虛構登入，只允許專用空白模擬器；不要將所有測試不加區分地套用到實體手機。

## 依據

- [Android Keystore](https://developer.android.com/privacy-and-security/keystore)：裝置內金鑰保護。
- [CookieManager](https://developer.android.com/reference/android/webkit/CookieManager)：WebView Cookie 讀寫與 flush。
- [WebView 檔案存取風險](https://developer.android.com/privacy-and-security/risks/webview-unsafe-file-inclusion)：關閉檔案／內容存取，不暴露 JavaScript 橋接。
- [yt-dlp FAQ](https://github.com/yt-dlp/yt-dlp/wiki/FAQ)：網站認證及 Cookie 使用限制。
