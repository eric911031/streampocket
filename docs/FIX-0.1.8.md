# 0.1.8：Bilibili 部分影片無法下載（媒體主機拒絕本程式的識別名稱）

日期：2026-12-07（台灣）。版本 0.1.8，versionCode 9。已在使用者的 Samsung SM-S9480 上以 `adb install -r` 覆蓋安裝，簽章與 0.1.7 相同，沒有解除安裝或清除資料。

## 重現與原因

使用者回報 `https://b23.tv/9qazEQP` 無法下載。分享文字擷取正確，短網址導向一般公開影片 `BV1z6NPzgEsj`。影片資料可以取得，但所有音訊網址都回 403，解析以 `Public audio endpoints unavailable` 結束。

- 未登入的一般瀏覽器可以播放這支影片，有聲音。
- 同一個 `upos-sz-mirrorcosov.bilivideo.com` 音訊網址：`StreamPocket/0.1.7 (Android)` 得到 403；Chrome 的 User-Agent 加上 Bilibili Referer 得到 206。
- 改用 `Mozilla/5.0 (compatible; StreamPocket/0.1.8; Android)` 仍是 403。
- `upos-hz-mirrorakam.akamaized.net` 只有部分檔案可用，所以有些影片能下載、有些不能。推測與快取有關，未證實。

0.1.7 報告寫「App 的 UA 和瀏覽器 UA 結果相同」，只適用於當時測試的 Akamai 網址，已加註更正。

## 修改

- **下載 Bilibili 影音檔時使用一般 Chrome 的 User-Agent（使用者於 2026-12-07 決定）。** 只套用於公開播放 API 回傳的影音網址，包括可用性檢查與實際下載。影片資料、API、短網址查詢仍使用 `StreamPocket/<版本> (Android)`。不使用帳號，不取得會員或付費畫質。這是專案原本「不修改識別」原則的例外，已寫入 [限制說明](LIMITATIONS.md) 第 4 項。
- `b23.tv` 短網址導向番劇、課程、活動頁、直播等頁面時，若內建 yt-dlp 支援，就交給它處理，不再直接拒絕；同時移除分享追蹤參數。
- 新增使用者這段分享文字（巢狀【】與括號）的擷取測試。

## 桌機實測

使用 App 內建的 yt-dlp 2026.10.26、plugin 與相同的 Bilibili 參數。每支影片先用舊 plugin，緊接著用新 plugin 下載，並以 ffmpeg 完整解碼。

| 影片 | 舊 plugin | 新 plugin | 大小（bytes） | 長度 | 影像 | 平均音量 |
| --- | --- | --- | --- | --- | --- | --- |
| `b23.tv/9qazEQP`（BV1z6NPzgEsj） | 成功（見下方說明） | 成功 | 10,781,535 | 1:44.17 | H.264 852×480 | −16.0 dB |
| BV1B67c61E48 | 失敗 | 成功 | 26,461,699 | 3:26.40 | H.264 852×480 | −12.8 dB |
| BV1yRW1z1EUh | 失敗 | 成功 | 57,978,589 | 8:18.30 | H.264 852×480 | −15.1 dB |
| BV1gxj5zSED7 | 失敗 | 成功 | 4,673,194 | 1:34.78 | H.264 852×480 | −19.9 dB |
| BV1o5CrYdEPM | 失敗 | 成功 | 3,802,713 | 1:31.01 | H.264 852×480 | −20.7 dB |
| BV1HtfzYPEHE | 失敗 | 成功 | 3,628,717 | 1:31.52 | H.264 852×480 | −20.8 dB |

- 音訊均為 AAC-LC 48 kHz 立體聲。5 支失敗的訊息都是 `Public audio endpoints unavailable`。
- 使用者的連結在診斷期間用瀏覽器播放過之後，舊 plugin 也能下載，因此這支影片本身不能證明修正有效；其他 5 支才是對照。
- 檢查新 plugin 的實際請求：`api.bilibili.com`、`b23.tv`、`www`／`m.bilibili.com` 全部使用 StreamPocket 名稱；只有兩個媒體主機使用 Chrome 識別，而且沒有附帶 Cookie。

## 手機實測（2026-12-07，0.1.8 release）

全部在 App 介面完成：分享連結 → 解析影片 → 選擇格式 → 開始下載 → 出現在下載紀錄。檔案拉回電腦後用 ffmpeg 完整解碼，均無錯誤。

| 連結 | 選擇的格式 | 大小（bytes） | 長度 | 影像 | 音訊 |
| --- | --- | --- | --- | --- | --- |
| 使用者的完整分享文字 `b23.tv/9qazEQP` | 480p（預設） | 10,781,535 | 1:44.17 | H.264 852×480 | AAC-LC 立體聲，−16.0 dB |
| BV1gxj5zSED7（舊 plugin 在桌機失敗） | 480p（預設） | 4,673,186 | 1:34.78 | H.264 852×480 | AAC-LC 立體聲，−19.9 dB |
| BV1B67c61E48（舊 plugin 在桌機失敗） | 480p（預設） | 26,461,699 | 3:26.40 | H.264 852×480 | AAC-LC 立體聲，−12.8 dB |
| 回歸：`/zh-Hans/video/BV1KHymzzEVz/` | 852p（預設） | 2,209,762 | 0:21.08 | H.264 480×852 | AAC-LC 立體聲，−13.1 dB |
| 回歸：Facebook Reel `share/v/EXAMPLE2` | 1280p（預設） | 2,706,144 | 0:11.86 | H.264 720×1280 | HE-AAC 立體聲，−17.7 dB |
| 回歸：YouTube Big Buck Bunny | 360p | 28,864,337 | 10:34.62 | H.264 640×360 | AAC-LC 立體聲，−22.0 dB |

BV1B67c61E48 第一次執行時，測試程式在畫面上找不到「解析影片」按鈕而中止，尚未開始解析；當時使用者要求暫停。繼續後重測成功。

## 測試

- `python scripts/test_bilibili_plugin.py`：20/20（新增識別範圍與短網址目的地測試）。
- `gradlew testDebugUnitTest`：38/38。

## 限制

- 番劇、課程、活動頁、直播的短網址只用模擬導向測試過，沒有實際下載。交給內建 yt-dlp 處理的頁面不套用上述 Chrome 識別；直播與付費內容不保證可用。
- 未登入時，這些影片最高只取得 480p。
- Bilibili 日後可能再調整媒體主機的限制。
