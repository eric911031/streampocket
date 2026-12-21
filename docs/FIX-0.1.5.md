# 0.1.5：Facebook／Instagram 登入頁空白修復

日期：2026-10-28（台灣）。使用者回報登入頁空白，並已移除手機。本次只操作專用 Android 模擬器，不更動使用者手機或登入資料。

## 重現與原因

0.1.4 的兩個登入頁，在模擬器均出現「頂部操作列正常、整片網頁白色」。WebView 的寬高正常、可見、啟用硬體加速；頁面 JavaScript 回報密碼欄位存在且有尺寸，但實際螢幕截圖仍是白色。延後截圖並在載入前解除測試視窗的截圖限制，仍重現白色，排除只是截圖保護造成的誤判。

同一模擬器、WebView 版本、官方網址、預設 User-Agent 和網路環境下，只將 WebView 從 Compose AndroidView 容器移至原生 LinearLayout 的獨立子 View，即恢復兩站登入表單的繪製。證據支持問題位於本 App 的 Compose／WebView 繪製整合；沒有修改平台網頁、繞過驗證或偽裝瀏覽器。未宣稱已定位 Android／Chromium 上游的特定缺陷編號。

先前 0.1.4 LoginScreenTest 只驗證 Activity 能啟動與禁止截圖，未確認網站畫面真的顯示。此次補上公開登入頁的 DOM 布林檢查、網頁區域的實際螢幕像素檢查與截圖人工檢視，避免再次將「頁面載入完成」誤認為畫面可用。

## 修改

- WebView 使用原生 View 階層，Material 3 操作列放在獨立 ComposeView。
- 處理系統列、螢幕缺口與鍵盤留白，保留可用網頁區域。
- 新增「重新載入」；網路、HTTP、TLS 失敗及超過 45 秒仍載入中時顯示可讀提示。
- 網頁繪製程序停止時，移除失效 WebView 並提供重建操作，避免整個 App 閃退。
- 保留 FLAG_SECURE、官方 HTTPS 導向限制、原始 WebView 識別、Cookie 平台隔離和原有 Keystore 儲存；不清除 Cookie、快取或已保存登入。
- 版本 0.1.5、versionCode 6，沿用原簽章，可覆蓋安裝。

## 畫面證據

截圖均為專用模擬器上的公開、未登入頁，未輸入帳號密碼。測試程式只在確認模擬器且無已保存／瀏覽器登入憑證時，才暫時解除該測試視窗的截圖限制；正式 App 仍禁止登入頁截圖。

| 平台 | 修正前 | 修正後 |
| --- | --- | --- |
| Facebook | [空白畫面](login-blank-validation/Facebook-before.png) | [官方登入表單](login-blank-validation/Facebook-after.png) |
| Instagram | [空白畫面](login-blank-validation/Instagram-before.png) | [官方登入表單](login-blank-validation/Instagram-after.png) |

## 驗收範圍

本次 Release 建置成功，28 項單元測試通過，Lint 為 0 errors／16 warnings。10 項裝置測試最終均通過：登入容器尺寸、兩站公開登入表單與像素、網路失敗提示及繪製程序重啟、登入頁截圖保護、5 項加密保存測試，以及瀏覽器登入還原／分平台隔離。

第一次裝置測試有 9 項通過、1 項錯誤提示測試失敗；檢查截圖證實提示已顯示，測試使用的文字搜尋 API 沒有找到 Compose 的虛擬節點。改用遍歷無障礙節點後，該測試重跑通過，且實際終止 WebView renderer 後按「重新載入」成功建立新網頁容器。原始中間結果保留於 [Initial-suite.txt](login-blank-validation/Initial-suite.txt)，最終恢復測試見 [Recovery-final.txt](login-blank-validation/Recovery-final.txt)。測試的網路中斷由 WebView blockNetworkLoads 產生，不更動使用者網路設定。

畫面量化結果：[After-rendering.json](login-blank-validation/After-rendering.json)。Facebook、Instagram 網頁區域均具有可見表單及大量深淺像素，不再是整片白色。截圖亦經人工檢視。此檢查不讀取帳號或密碼欄位值。

本次確認的是兩平台的登入頁繪製與失敗恢復，不是使用者帳號登入成功。手機已移除，Samsung SM-S9480／Android 17 上的最終確認仍待後續；Facebook 指定社團分享影片與 Instagram 指定限時動態的登入後下載，也仍待使用者完成登入後驗收。0.1.4 及 0.1.3 的既有平台限制繼續適用。

## 參考

- [Android 官方 WebView／Compose 整合說明](https://developer.android.com/develop/ui/compose/migrate/interoperability-apis/wrap-webview-in-compose)
- [WebViewClient API：主頁錯誤與繪製程序停止處理](https://developer.android.com/reference/android/webkit/WebViewClient)
