# 0.1.7：Facebook Reel 解析、Bilibili 下載 403、通知小圖示

日期：2026-12-03（台灣）。0.1.7（versionCode 8）沿用原簽章，在使用者的 Samsung SM-S9480 上以 `adb install -r` 覆蓋安裝。原有資料、Cookie 與已保存的登入都沒有清除（firstInstallTime 仍是 2026-10-27 13:31）。

## 重現與原因

### Facebook Reel（例如 `share/v/EXAMPLE2`）

0.1.6 解析時會先開啟登入網頁，75 秒後顯示 BROWSER_SOURCE_UNAVAILABLE；影片本身在網頁中可以正常播放。分享連結會導向 `/reel/<id>`。這個問題有三層原因：

1. **主要原因：yt-dlp 收到手機版頁面。** App 會用已保存的 Facebook Cookie 執行 yt-dlp（`session_runner.py`），同時傳入 WebView 的手機版 User-Agent。Facebook 因此回傳手機版頁面，但 yt-dlp 的 Facebook extractor 只能解析桌機版頁面，結果一律是「Cannot parse data」。這會影響所有 Reel。我用公開的 NASA Reel 在桌機對照：使用預設 UA 時，可以列出 DASH 1080p 和音訊；改用 WebView 的手機 UA 時，得到同樣的「Cannot parse data」。
2. **網頁備援無法辨識 Reels 檢視器。** `browser_media.js` 要求整頁剛好只有 1 個 `<video>`，而且來源必須是 https。Reels 檢視器會預先載入前後幾支 reel，所以頁面上有多個 video；播放方式也可能是 MSE（`blob:`）。實機的無障礙樹中可以看到 4 組播放器，其中 3 組在畫面外。
3. **0.1.7 開發期間的回歸（已在發佈前修正）。** 第一次建置把 `const TARGET_ID` 放在 script 最上層，而 WebView 每 750ms 會在同一頁重新執行一次 script，所以從第二次起都會發生「Identifier 'TARGET_ID' has already been declared」錯誤。現在改成把 TARGET_ID 當作函式參數傳入；fixture 測試也改用 `<script>` 在同一頁連續執行 3 次，舊寫法在這個測試中可以重現該錯誤。

### Bilibili 下載顯示「網站拒絕存取」

可以正常解析，但下載時出現 403。B站 CDN 現在對沒有 Range 標頭、或 `Range: bytes=0-` 這類不限範圍的 GET 一律回 403；有上下限的範圍（例如 `bytes=0-1048575`）則正常回 206。App 的 UA 和瀏覽器 UA 結果相同。（2026-12-07 更正：這只適用於當時測試的 Akamai 網址；`mirrorcosov` 主機會拒絕 App 的 UA，見 [0.1.8 報告](FIX-0.1.8.md)。）另外，plugin 原本用「片長 < 97%」判斷是否為試看片段，對 22 秒這類短片會誤判，這項已在 0.1.7 一併修正（見下方）。

### 通知小圖示顯示成白色方塊

`setSmallIcon` 使用的是啟動器圖示 `ic_app`，它有整片不透明的底色，而狀態列只依 alpha 繪製，所以顯示成白色方塊。

## 修改

- Facebook 執行 yt-dlp 時仍然使用已保存的 Cookie，但不再覆寫 yt-dlp 的 User-Agent（`sessionUserAgentArguments`）。Instagram 維持原本的做法。
- `browser_media.js` 重寫，作為第二道路徑：
  - 只選與畫面交集 ≥ 50% 的 video，優先選正在播放的；
  - 依網址中的影片 id（/reel/、/videos/、v=）判斷目標，Reels 捲到鄰近影片時不採用；
  - 只從頁面 JSON 中屬於目標 id 的資料收集來源：`browser_native_*`、`playable_url*`、`progressive_urls`、DASH `manifest_xml`；
  - DASH 會拆成 video-only + audio-only，交由既有的 yt-dlp／ffmpeg 合併，之後照常經過原有的音軌與片長檢查；
  - 等待時會回報原因。
- `LoginActivity`：目標 id 由 `BrowserMedia.scriptCall` 以參數傳入，只接受 id 相符的結果；頁面提供的格式一律經過 `sanitizeFormats` 重建（只保留白名單欄位，https 加 fbcdn／cdninstagram／fbsbx 主機，不帶任何 header 或 Cookie）。`blob:` 狀態持續 15 秒就回報 `BROWSER_SOURCE_MSE_ONLY`；逾時代碼會附上原因。WebView debugging 只在 debug 版開啟。
- 新增錯誤代碼：`BROWSER_SOURCE_MSE_ONLY`、`BROWSER_LOGIN_REQUIRED`（停在登入或驗證頁）、`BROWSER_SOURCE_MOVED`（已捲動到其他 Reel）。遇到登入或驗證頁時不會立即失敗，讓使用者有時間自行完成驗證；本程式不會代為驗證。
- Bilibili：
  - 加上 yt-dlp 的 `--http-chunk-size 10M`，改用有範圍的分段下載，跟網站自己的播放器做法相同；
  - `/zh-Hans/` 這類語系路徑會先轉成標準網址（`Links.normalize` 與 plugin 的 `BilibiliLocaleLinkIE`）；
  - 試看判斷改成「片長 < 預期 − max(2 秒, 3%)」，`is_preview` 標記仍會優先判定為試看。
- 通知小圖示改用新的 `res/drawable/ic_stat_download.xml`：只有白色下載箭頭，背景透明，並以 `setColor(#00786C)` 設定強調色。啟動器圖示沒有改動。
- `gradle/verification-metadata.xml`：Gradle 快取在 2026-12-03 重建後，classpath 需要 4 個原本沒有列入的 BOM／parent metadata 檔。這 4 個檔的 SHA-1 都已和 Maven Central 公布的 .sha1 比對一致後才加入；驗證機制本身沒有放寬。

## 真實手機結果（第三次建置，2026-12-03 10:31）

全部操作都在 App 介面完成：分享連結 → 解析影片 → 選擇格式 → 開始下載 → 出現在下載紀錄。檔案拉回電腦後用 ffmpeg 檢查。

| 連結 | 解析結果 | 選擇的格式 | 成品大小（bytes） | 長度 | 影像 | 音訊 |
| --- | --- | --- | --- | --- | --- | --- |
| FB Reel `share/v/EXAMPLE2` | 1280p 直接來源 2.6 MB，以及多個 1280p DASH 合併格式和較低畫質 | 1280p／30 FPS／MP4（預設） | 2,706,144 | 11.86 秒 | H.264 720×1280 | HE-AAC 立體聲，mean −17.7 dB |
| FB 公開 Reel（NASA Solar System `reel/1092934737126205`） | 解析 13 秒，DASH 1080p 等 | 1080p／MP4（預設，DASH 合併） | 3,294,710 | 54.55 秒 | VP9 1920×1080 | HE-AAC 立體聲，mean −17.2 dB |
| FB 非 Reel `share/v/EXAMPLE` | 360p／30 FPS，來源大小 1.5 MB | 360p（預設） | 1,526,638 | 23.64 秒 | H.264 564×360 | HE-AAC 立體聲，mean −17.5 dB |
| Bilibili `/zh-Hans/video/BV1KHymzzEVz/` | 852p ×3、640p，都需合併音訊 | 852p／30 FPS／MP4（預設） | 2,209,762 | 21.08 秒 | H.264 480×852 | AAC-LC 立體聲，mean −13.1 dB |
| YouTube Big Buck Bunny（第二次建置；這條路徑在第三次建置沒有變動） | 2160p60 至 360p | 360p／30 FPS／MP4 | 25,786,914 | 10:34.62 | AV1 640×360 | AAC-LC 立體聲，mean −24.7 dB |

- 通知：下載完成的通知使用 `drawable/ic_stat_download`（0x7f07005e），color 為 0xff00786c；狀態列顯示白色下載箭頭，不再是白色方塊。
- FB 非 Reel 第一次重測時是從 App 的一小時加密來源快取取得（2 秒）。為了避開快取，我改用不含結尾斜線的同一個連結（`share/v/EXAMPLE`）從零開始解析，13 秒完成，下載同樣得到 360p、1.5 MB。整個過程沒有清除任何快取或資料。
- 只用了一支私人社團 Reel 和一支公開 Reel，不能宣稱所有 Reel 都已支援。

## 測試

- `gradlew :app:assembleRelease :app:testDebugUnitTest :app:lintRelease`：BUILD SUCCESSFUL；單元測試 37/37 通過（新增 BrowserMediaTest 8 項，ShareTextTest 已更新）；Lint 0 errors／16 warnings。
- `python scripts/test_browser_media.py`（新增）：10/10。在 headless Chrome 中用 127.0.0.1 的假頁面測試，涵蓋 Reels 預載鄰居、blob、DASH、progressive、社團 permalink、login／checkpoint，並在同一頁重複執行 script。
- `python scripts/test_bilibili_plugin.py`：16/16。

## 限制

- 如果頁面只提供 segment template 型 DASH 或 HLS，網頁備援仍然無法處理，會回報 `BROWSER_SOURCE_MSE_ONLY`。
- Facebook 的 yt-dlp 請求改用 yt-dlp 自己的桌機 UA，搭配手機 WebView 的 Cookie。本次實測登入沒有失效，但不保證 Facebook 日後不會要求重新驗證。
- Bilibili 匿名可取得的畫質由網站決定；需要登入或會員的畫質不會顯示。
