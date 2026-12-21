# Facebook／Instagram 登入後實機測試

日期：2026-10-28（台灣）。裝置：Samsung SM-S9480，Android 17，ARM64。App：0.1.5（versionCode 6）；解析引擎：yt-dlp 2026.10.26。

## 結果

| 項目 | 結果 | 實際證據 |
| --- | --- | --- |
| Facebook 登入保存 | 通過 | 必要登入資料已保存且可解密；關閉程序、重新開啟後仍保留 |
| Instagram 登入保存 | 通過 | 必要登入資料已保存且可解密；關閉程序、重新開啟後仍保留 |
| 解析失敗後保留登入 | 通過 | 兩站解析失敗後再次讀取與重啟，兩站資料仍存在且可解密 |
| Facebook 指定影片：登入網頁觀看 | 通過可播放狀態檢查 | 正常載入指定分享網址後導向社團貼文；網頁有 1 個 video，readyState ≥ 2，具有 HTTPS 播放來源。此項不是下載成功 |
| Facebook 指定影片：App 下載 | 未通過 | 原始分享網址在解析階段得到 UNSUPPORTED；正常開啟網頁後重測仍失敗，沒有產生下載檔案 |
| Instagram 指定限時動態：App 下載 | 未通過 | 引擎解析回報 AUTH_REQUIRED；進一步正常登入請求顯示來源轉向 `show_story_unavailable`，不能視為登入資料遺失，也不能判定一定是過期或刪除 |

本次沒有任何一支影片進入可驗證的下載、合併、完整解碼或成品播放階段，未留下新影片於「下載／拾流」。不能把診斷測試的 `OK` 當作平台下載通過。

## 登入持久性驗證

1. 使用者完成兩站登入後，只讀取「已保存／可解密／必要資料存在」布林值，兩站皆為 true。
2. 在手機私有目錄記錄不含帳號資訊的隨機 session generation；關閉 App 程序並重新開啟 MainActivity。
3. 比對 generation 與可解密狀態，兩站均保留。
4. 完成來源測試後，再做一次讀取、關閉及重開驗證，兩站仍保留。未要求重新輸入密碼。

證據：[重啟前](authenticated-validation/Login-before-restart.json)、[第一次重啟](authenticated-validation/Login-Restart.json)、[測試後](authenticated-validation/Login-after-tests.json)、[最後一次重啟](authenticated-validation/Login-final-restart.json)。隨機 generation 比對值只保留在手機內，完成比對即刪除測試檢查點；Cookie、密碼、驗證碼與加密檔案未匯出。

## Facebook 指定連結

輸入：https://www.facebook.com/share/v/EXAMPLE/

使用已保存登入的原生引擎解析兩次均失敗；第二次是在正常登入網頁已能播放之後。原生 HTTP 請求的分享與社團 permalink 都取得 HTTP 200，但未取得解析器認得的影音欄位。正常 WebView 則能執行頁面並導向社團 posts 頁，取得可播放影片。

這組對照確認：該帳號在正常登入網頁能取得影片，現有原生解析路徑仍不能處理這次頁面回應；不是因 App 重開而失去登入。需另外實作／驗收登入網頁提供的影音資料與下載引擎之間的整合，並保留實際畫質與來源核對，不能僅把網頁播放成功當成下載功能已完成。

證據：[下載失敗結果](authenticated-validation/Facebook-result.json)、[HTTP 診斷](authenticated-validation/Facebook-diagnostic.json)、[正常網頁可播放狀態](authenticated-validation/Facebook-Browser-Availability.json)、[網頁開啟後再次測試](authenticated-validation/Facebook-after-browser-run.txt)。診斷未記錄 HTML 內容、簽名影音網址或 Cookie。

## Instagram 指定連結

輸入：https://www.instagram.com/stories/example_user/3000000000000000003/

引擎回報需要登入，但正常帶登入的來源請求實際轉向該帳號頁面，帶有 `show_story_unavailable` 參數，原指定 story ID 不在回應中。因此目前能確認的是「來源回報這則限時動態不可用」；無法從此證據區分過期、刪除或觀看權限變更。未改抓同帳號其他限時動態。

額外的一次 profile API 診斷得到 HTTP 429，沒有反覆重試，也未改用其他身分、代理或規避驗證。要驗收 IG 下載，需另有當下可觀看且有權下載的影片或限時動態樣本；目前指定樣本不能通過。

證據：[引擎失敗結果](authenticated-validation/Instagram-result.json)、[來源轉向診斷](authenticated-validation/Instagram-diagnostic.json)。引擎 AUTH_REQUIRED 訊息過於籠統，後續應將限時動態不可用與登入失效分開處理。

## 本次變更與限制

只新增／擴充實機測試與安全診斷程式，正式 App APK 仍為已安裝的 0.1.5，未更改使用者登入保存邏輯。新增測試可選擇保留成功影片於下載資料夾，但本次沒有成功成品。測試完成後已重新開啟拾流。

重啟持久性通過不代表網站工作階段永久有效；網站日後撤銷登入或要求安全驗證時仍可能需要重新登入。本次未測重新開機、解除安裝或跨裝置搬移登入，也不應以此報告宣稱全部 Facebook／Instagram 網址已支援。
