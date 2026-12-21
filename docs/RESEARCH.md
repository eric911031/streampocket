# 技術確認與架構

研究與建置日期：2026-10-27（Asia/Taipei）。

## 選型

| 元件 | 固定版本 | 選用原因與邊界 |
|---|---|---|
| Android Gradle Plugin | 9.0.0 | 與本機 SDK 36、Gradle 9.3、JDK 21 實際建置通過；採用 built-in Kotlin |
| Kotlin／Compose compiler | 2.3.0 | 與本機工具鏈相容，編譯與裝置執行已驗證 |
| Compose BOM | 2025.12.01 | Material 3 介面；明確固定經測版本，並非宣稱最新 |
| youtubedl-android | 0.18.1 | Maven Central 實際可取得；提供 Android 原生 Python、FFmpeg、FFprobe、QuickJS |
| yt-dlp | 2026.10.26 | 研究當時官方 latest；以發布資產及官方 SHA-256 比對後隨 APK 包含 |
| FFmpeg | 7.1.1 | 裝置執行 `-version` 確認，含 GPL/version3；來自上述 wrapper 的原生套件 |
| aria2c | 未使用 | 原生 HTTP／DASH／HLS 下載已可續傳；避免增加原生依賴與另一套暫停語意 |

不需要外部解析服務。手機直接連接原影片網站與媒體 CDN。網站仍可能依網路、地區、帳號或使用政策拒絕存取。

## 解析與下載契約

`MediaEngine` 與 UI 分離。解析後的 `DownloadPlan` 保存精確格式 selector（例如 `137+140`）、輸出容器、預期音軌與大小，再把相同 selector 傳給 `-f`。沒有在下載時偷換為 `best`。若格式消失，要求使用者重新解析。

影片來源沒有音軌、但其他格式含音訊時，不提供會丟掉音訊的高畫質選項。分離影音挑選相容音軌；MP4 + M4A、WebM + WebM 原樣合併，不相容的組合使用 MKV。來源確實無音軌時明示。來源未知編碼時由 FFprobe 實際探測，最多補齊八個未指定格式，避免無界請求。

同畫質優先一般 HTTP 與相容 H.264；音軌優先一般 HTTP、雙聲道，再比較位元率。仍列出來源實際回傳的其他格式，使用者可查看編碼與格式編號。這不保證所有來源格式都能在每台手機內建播放器播放。

大小計算：精確 `filesize` → `filesize_approx` → 時長 × kbit/s × 1000 ÷ 8。影音分離則相加並標為預估，任何一側不明即為無法預估。MP3／M4A 轉檔依 192 kbit/s 估計並告知可能差異。下載中顯示目前串流實際資料量，不把串流 100% 當成整項任務成功。

## 下載、儲存與恢復

- 原生程序使用 argv 參數，不把使用者網址拼成 shell 指令。固定 shell bootstrap 只輸出 PID 並 `exec "$@"`。
- 每個任務有獨立 ID、目錄與程序；取消會終止目前程序及可取得的子程序。取消程序時輸出串流關閉不會讓 App 崩潰。
- atomic file 保存佇列；程序死亡後活躍任務恢復為「已暫停」，由使用者繼續。保留 `.part`，是否實際續傳取決於 HTTP Range／片段協定。不是任意協定的無損暫停承諾。
- `dataSync` 前景服務從前景操作啟動，提供通知並持有有時限的 wake lock；Android 15+ 背景時間到時暫停並停止服務。沒有 boot receiver 偷啟服務。
- 網路中斷使用有限重試，Wi-Fi 限定不符合時停止網路傳輸並等待。來源拒絕、登入、DRM、TLS 等問題不無限重試。
- 私有資料夾保存暫存；只有引擎成功、檔案存在且非 `.part`、FFprobe 確認預期軌道／解析度／長度後，才複製到公開位置。
- MediaStore 使用 IS_PENDING；複製完成才公開。SAF 完整複製前可能在提供者顯示部分文件，失敗會刪除。名稱過濾並附任務 ID，避免覆寫。
- 成品通常檢查容器資訊；完整逐幀解碼是驗收測試的一部分，日常下載不會再次完整解碼數小時的影片。

## Bilibili 擴充

官方 yt-dlp 對部分頁面無法取得 initial state。獨立模組改以網站公開 metadata／playback API 讀取資料及實際串流；不自製 Cookie、不使用帳號、不要求付費預覽。遇到 API 拒絕、付費、登入或受限預覽會停止。

2026-10-28 實機確認：引擎預設桌面瀏覽器識別收到 HTTP 412，改以真實 `StreamPocket/<version> (Android)` 識別後，公開 API 回應 code 0 與串流資料。此參數僅對 Bilibili 生效。短網址及手機網址以獨立 extractor 導向 canonical BV／AV 網址，保留分 P；不交由 Generic extractor 將播放器 HTML 當影片。逐個串流以單一 byte Range 檢查資料，主要 CDN 無法讀取時只嘗試同一成功 API 回應提供的完整備援網址，保持原始簽名及查詢參數。影音任一側無法取得時不提供假成功的無聲影片。Android 17 ARM64 的真實下載結果見 [0.1.3 報告](FIX-0.1.3.md)。

Facebook 本次分享連結在匿名請求下沒有影音串流，手機版回應導向登入頁。未導入瀏覽器 Cookie、第三方解析服務或驗證規避；將 upstream `Cannot parse data` 分類為有明確限制說明的 `FACEBOOK_UNAVAILABLE`。上游亦有 [近期相同錯誤回報](https://github.com/yt-dlp/yt-dlp/issues/17906)，但不以其他人的錯誤替代本次裝置測試。

## 更新與來源完整性

yt-dlp SHA-256：`e51e69e89489f199530f13d32a4342da3ddb2cf34842f364603a066db05afbf3`。

更新時：從官方 release 取得指定版 zipapp與 checksum → 驗證 → 修改程式內 VERSION／SHA256 → 建置 → 執行核心與各平台測試 → 使用相同正式簽章重新發布 APK。APK 的簽章是信任邊界；資產雜湊是損壞／版本錯配檢查，不能取代簽章信任。不採用 wrapper 的未自行驗證線上更新流程。

## 一手資料

- [AGP 9.0 相容性與內建 Kotlin](https://developer.android.com/build/releases/agp-9-0-0-release-notes)
- [youtubedl-android 0.18.1 原始碼](https://github.com/yausername/youtubedl-android/tree/0.18.1)
- [Maven Central 固定版本](https://repo.maven.apache.org/maven2/io/github/junkfood02/youtubedl-android/library/0.18.1/)
- [yt-dlp 2026.10.26 release](https://github.com/yt-dlp/yt-dlp/releases/tag/2026.10.26)
- [yt-dlp 文件、格式選擇與外部 JavaScript runtime](https://github.com/yt-dlp/yt-dlp)
- [Bilibili initial-state 回報 #17894](https://github.com/yt-dlp/yt-dlp/issues/17894)
- [Android 前景服務時限](https://developer.android.com/develop/background-work/services/fgs/timeout)
- [Android 共用媒體儲存](https://developer.android.com/training/data-storage/shared/media)
- [Android SAF](https://developer.android.com/training/data-storage/shared/documents-files)
- [FFmpeg 授權說明](https://ffmpeg.org/legal.html)
