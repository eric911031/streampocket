# 實際測試報告

本檔保留 0.1.0 原始平台測試結果。0.1.1 精簡版的回歸驗證另見 [空間優化報告](SPACE-OPTIMIZATION.md)。

**目前版本 0.1.3 的 Bilibili 實體手機成功紀錄與 Facebook 新樣本失敗紀錄，請見 [最新驗收報告](FIX-0.1.3.md)。以下「Bilibili 未通過／沒有實機測試」是 0.1.0 的歷史狀態，不是目前結果。**

日期：2026-10-27（台灣時間）。版本：拾流 0.1.0；yt-dlp 2026.10.26；Android wrapper 0.18.1。

**結論：可安裝的真實下載驗證版；未達到全部原始驗收要求。** YouTube、X、TikTok 有有聲樣本端對端通過；Instagram 有一支原本無音軌的 Reel 通過。Bilibili、Facebook、Threads 沒有下載通過證據。沒有實體手機測試。

## 建置與裝置

- Windows、JDK 21.0.8、Gradle 9.3.0、AGP 9.0.0、Kotlin 2.3.0、SDK／Build Tools 36。
- Android 16（API 36.1）x86_64 模擬器；最終使用專用 12 GB 資料分割區。
- `assembleDebug`：成功；APK 已實際安裝。
- JVM 單元測試：**12／12 通過**。
- 最終核心裝置測試：**8／8 通過**，75.536 秒。包含 6 項管線／原生元件測試、1 項下載服務整合測試及 1 項實際畫面截圖測試。
- Android Lint：**0 errors、16 warnings**。主要為較新套件版本、target SDK 建議、備份設定及儲存 API 建議；未以 baseline 隱藏錯誤。
- APK v2 簽章：驗證通過，使用 Android Debug 簽章。`zipalign -c -P 16 4`：通過。
- ARM64 主要 ELF 程式的 LOAD alignment 均至少 16 KB；**不等同已在 16 KB page-size 實體裝置驗證全部動態依賴**。

## 公開網站測試

「端對端通過」表示：解析真實格式 → 將選定格式編號傳入引擎 → 完整下載 → 必要影音合併 → FFprobe 驗證 → FFmpeg 完整解碼 → Android MediaPlayer 播放 → MediaStore 寫入與讀回大小一致。只代表下面的樣本與當次環境。

| 平台／樣本 | 結果 | 實際格式／大小 | 實際限制 |
|---|---|---|---|
| [YouTube：Blender Big Buck Bunny](https://www.youtube.com/watch?v=aqz-KE-bpKQ) | **144p、1080p60 均端對端通過** | 144p：`160+140-drc`，估 14,595,389 B，實際 14,877,816 B；1080p60：`299+140-drc`，估 267,891,149 B，實際 268,281,284 B；635 秒，H.264＋AAC、MP4 | 其他畫質、4K、Shorts、播放清單未逐項下載驗收 |
| [X：Top Heroes 公開影片](https://x.com/TopHeroes_/status/2001950365332455490) | **端對端通過** | `http-432`，320 高、30 FPS、MP4；來源大小與實際皆 853,677 B；30.278 秒，有音訊 | 只驗證此樣本；較早測試的舊推文／外部 Amplify 來源已失效 |
| [TikTok：公開短片](https://www.tiktok.com/@patroxofficial/video/6742501081818877190) | **最終端對端通過；曾有間歇失敗** | `download` 原始來源格式，MP4、有音訊、27 秒；大小事前未知，實際 2,027,898 B；保留來源浮水印 | 該格式未提供解析度及大小，介面不得假造；曾發生 TLS record-layer 錯誤，不宣稱穩定成功率 |
| [Instagram：官方無聲 Reel](https://www.instagram.com/reel/Chunk8-jurw/) | **無聲來源端對端通過** | 真實 DASH 影片格式；實際 63,867 B，原本沒有音軌，UI 標示「來源無音軌」 | 不列為有聲影片或所有 Reels 驗證；最初用「必須有音軌」測試造成不適合此樣本的失敗，後來明確分開驗證 |
| [Instagram：有聲影片樣本](https://www.instagram.com/tv/BkfuX9UB-eK/) | **未通過** | 未取得可下載媒體 | 引擎回報空媒體回應與可能需登入；分類 AUTH_REQUIRED，未匯入 Cookie 或繞過 |
| [Bilibili：BV13x41117TL](https://www.bilibili.com/video/BV13x41117TL) | **未通過** | Android 未完成解析／下載 | 上游 initial-state 解析失敗；新增公開 API 模組後，裝置收到 HTTP 412。主機能讀到公開 metadata 不算 Android 端對端通過 |
| [Facebook：公開影片樣本](https://www.facebook.com/radiokicksfm/videos/3676516585958356/) | **未通過** | 未取得可下載格式 | 引擎回報 Cannot parse data；另一舊樣本亦失敗，未假稱支援 |
| [Threads：NASA 貼文網址](https://www.threads.com/@nasa/post/DaDiBxclMT9) | **未通過** | 尚未取得貼文媒體資訊 | TLS record-layer failure；目前核心也沒有內建 Threads 專用 extractor，不採用繞登入頁的外掛；未能確認此測試網址當時可取回的影片內容 |

逐項機器可讀結果在 `test-results/*.json`。YouTube 144p 的歷史通過結果另存 `YouTube-144p-pass.json`；1080p 最終結果在 `YouTube.json`。公開測試不是批次全通過，不能將測試總數當成通過總數。

## 核心功能實測

| 功能 | 證據與範圍 |
|---|---|
| 大小來源、位元率估算、未知大小 | 單元測試通過；檢查精確／預估標示及未知音軌不相加假數值 |
| 真實選擇傳遞、分離影音 | 單元與真實 DASH 測試通過；YouTube 兩組真實 selector 均通過 |
| 影音合併階段顯示 | 真實本機 HTTP DASH 下載觸發合併狀態；不是計時動畫 |
| MP3 轉檔 | 真實來源檔案轉為 MP3，完整解碼與長度檢查通過 |
| 音軌、長度、解析度檢查 | FFprobe 與完整 FFmpeg 解碼通過；有聲樣本確認音軌存在 |
| 暫停／續傳 | 真正部分檔案保留，再以 HTTP Range 非零位移繼續，完整成品解碼通過 |
| 佇列、重複任務與並行限制 | 兩項任務、並行上限 1、重複拒絕、快速暫停繼續與兩項完成通過；2／3 並行未另外壓力測試 |
| Wi-Fi 限定 | 無 Wi-Fi 時任務等待，啟用 Wi-Fi 後開始；實際行動網路中途斷線與協定重試仍待進一步驗收 |
| 中斷恢復 | 持久化活躍任務重新載入後成為已暫停；未做所有廠商殺程序／重開機實機測試 |
| 空間不足 | 以超過容量的預期大小確認開始前拒絕；沒有刻意寫滿整個裝置 |
| MediaStore | 真的寫入檔案、讀回位元組數一致、重名不覆寫、測試成品可播放 |
| SAF、自訂資料夾 | 已實作，尚未完成文件提供者／撤權／拔除裝置的端對端驗收 |
| Material 3 繁體中文首頁 | 已在模擬器實際啟動並檢查截圖；見 `test-results/home.png`。未完成全套觸控流程自動化 |
| Android 分享、結果通知、深淺色設定 | 已實作；未逐項完成實機驗收 |
| 診斷隱私 | 單元／裝置測試確認不輸出測試網址 token；產品診斷不保存原始 stderr、Cookie 或完整網址 |

## 發現並修正的問題

- 通用直接媒體缺少 codec metadata：加入 FFprobe 補齊。
- `--print` 的安靜輸出隱藏合併階段：明確啟用進度／處理訊息。
- 取消原生程序造成輸出串流執行緒例外：捕捉並交由任務處理，避免 App 崩潰。
- 快速暫停／繼續的取消訊號競爭：舊程序結束後重新排隊，避免誤判失敗。
- 某個額外來源格式探測失敗：不再使已解析的其他格式全部失敗。
- 1080p 初次大檔測試使用 cache，被低空間模擬器清除：測試改用與正式下載一致的私有持久暫存，再於容量足夠的專用模擬器重測成功。
- 全新模擬器播放啟動較慢：測試改等待實際播放位置前進，而非假設固定 600 ms 已開始播放。

## 尚未驗收

實體 ARM 手機、Android 10–15／17、4K／超長影片、Shorts、多 P 與各種短網址、完整播放清單批次下載、Instagram 多媒體貼文、SAF 邊界、通知權限拒絕、真實斷網與滿碟處理、全部 codec／FPS 組合、受授權登入機制。不得據此報告宣稱這些項目已通過。
