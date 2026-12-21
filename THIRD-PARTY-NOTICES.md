# 第三方開源聲明

拾流自身程式碼採 GNU GPL version 3 or later，完整條文見 `LICENSE`。本檔不是將第三方元件改授權；各元件維持其原授權、作者與著作權聲明。

| 元件 | 授權／來源 |
|---|---|
| youtubedl-android library、ffmpeg、common 0.18.1 | GPL-3.0；[上游固定標籤](https://github.com/yausername/youtubedl-android/tree/0.18.1)，Java/Kotlin wrapper source jars 收錄在 `third-party-sources/` |
| yt-dlp 2026.10.26 | Unlicense；[固定版本原始碼](https://github.com/yt-dlp/yt-dlp/tree/2026.10.26)，zipapp 本身包含 Python 原始碼，條文見 `licenses/yt-dlp-Unlicense.txt` |
| FFmpeg 7.1.1 | 本次原生 build 開啟 `--enable-gpl --enable-version3`，依 GPLv3 處理；[來源版本](https://github.com/FFmpeg/FFmpeg/tree/n7.1.1)，參見 GPL／LGPL 條文與實際 native report |
| Python | PSF License；`licenses/Python-PSF.txt`；[CPython](https://github.com/python/cpython) |
| QuickJS | MIT；`licenses/QuickJS-MIT.txt`；[QuickJS](https://github.com/bellard/quickjs) |
| AndroidX、Compose、Material 3、Activity、Lifecycle、Core、DocumentFile、AppCompat | Apache-2.0；[AndroidX 來源](https://android.googlesource.com/platform/frameworks/support/) |
| Kotlin、kotlinx.coroutines | Apache-2.0；[Kotlin](https://github.com/JetBrains/kotlin)、[coroutines](https://github.com/Kotlin/kotlinx.coroutines) |
| Coil | Apache-2.0；[來源](https://github.com/coil-kt/coil) |
| Apache Commons Compress 1.12 | Apache-2.0；[上游來源](https://commons.apache.org/proper/commons-compress/)；wrapper 使用的 ZIP 解壓元件，反射建構子保留規則見 `app/proguard-rules.pro` |
| Jackson、Apache Commons IO | Apache-2.0；[Jackson](https://github.com/FasterXML/jackson)、[Commons IO](https://commons.apache.org/proper/commons-io/) |
| OkHttp、Okio（Coil 間接使用） | Apache-2.0；[OkHttp](https://github.com/square/okhttp)、[Okio](https://github.com/square/okio) |

完整解析後 JVM／Android 依賴版本與 artifact SHA-256 記錄在 `docs/DEPENDENCIES.tsv`，可用 `gradlew :app:dependencyInventory` 重建。第三方 artifact 內原有 LICENSE／NOTICE 維持打包；專案另附主要授權全文。

FFmpeg 的動態原生依賴包含 x264、x265、libmp3lame、GnuTLS、libaom、dav1d、libass、fontconfig、FreeType、FriBidi、HarfBuzz、libopus、rav1e、rubberband、soxr、SRT、libssh、SVT-AV1、Theora、Vorbis、VPX、WebP、XML2、Xvid、zimg、ZeroMQ 等。實際設定見 `docs/test-results/NativeComponents.json`。這些元件各自的 GPL、LGPL、BSD、MIT 等授權仍適用；不能因 wrapper 採 GPL 就刪除其個別義務。

上游 [FFmpeg Android 建置指引](https://github.com/yausername/youtubedl-android/blob/0.18.1/BUILD_FFMPEG.md) 與 [Python 建置指引](https://github.com/yausername/youtubedl-android/blob/0.18.1/BUILD_PYTHON.md) 使用 [Termux packages](https://github.com/termux/termux-packages)。本次沿用 Maven 已發布的原生套件，沒有修改原生庫。指引存在版本老舊內容；尚未取得可逐個對應所有 ABI 與動態依賴的完整原生 source archive，因此不能宣稱已完成對外再散布的完整 native source 稽核。公開散布前應向供應來源取得精確對應原始碼，或以固定來源自行重建。

測試影音：受控樣本由本專案在測試裝置產生。YouTube 公開樣本使用 Blender 官方 Big Buck Bunny，著作權屬 Blender Foundation；測試媒體不隨本專案散布。其他平台使用 yt-dlp 上游公開測試網址；網址與結果只用於驗證，不構成下載權利授予。
