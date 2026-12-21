# 0.1.6 階段成果（依使用者要求於此停止）

日期：2026-10-28。0.1.6（versionCode 7）已覆蓋安裝於使用者 Samsung SM-S9480／Android 17，沒有清除登入資料。

## 已完成

- Facebook 舊解析路徑失敗時，開啟可見的官方登入網頁，讀取該頁實際播放來源及與其相符的影音資訊，再交給原生下載引擎。不讀取密碼、不操作驗證碼、不加入 JavaScript 登入橋接。
- 來源網址以 Android Keystore 加密保存於 App 私有目錄，有效期一小時，綁定登入版本；到期或登入版本改變後需要重新解析。來源 metadata 透過 stdin 傳給 yt-dlp，不寫入明文 metadata 暫存檔，不把 Cookie 傳給 CDN。
- Instagram 指定限時動態不可用時顯示 STORY_UNAVAILABLE，避免將來源不可用誤報為需要再次登入。
- APK 建置、既有單元測試及 Lint 通過。新增網頁備援／加密來源快取的專門回歸測試尚未補齊。

## 真實手機結果

Facebook 使用者原連結 `https://www.facebook.com/share/v/EXAMPLE/` 已通過原生解析／下載／完整解碼／MediaPlayer 播放／MediaStore 寫入與回讀測試：

| 項目 | 實際結果 |
| --- | --- |
| 本次可取得畫質 | 360p，30 FPS（網頁目前播放來源，不能宣稱已取得網站全部畫質） |
| 檔案 | MP4，H.264 564×360，AAC 音訊 |
| 長度 | 23.637007 秒 |
| 來源精確大小 | 1,526,638 bytes |
| 下載成品大小 | 1,526,638 bytes |
| 是否需影音合併 | 否，本次來源已包含影音 |
| 保留位置 | 手機「下載／拾流」，標題 Facebook |

證據：[Facebook-result.json](browser-media-validation/Facebook-result.json)、[Facebook-run.txt](browser-media-validation/Facebook-run.txt)。此結果經過 LocalEngine 真實流程，但「首頁按鈕 → 下載佇列 → 前景服務 → 歷史紀錄」的新備援路徑尚未完成額外實機驗收，不能將引擎測試擴稱為整條 UI 流程已驗收。

IG 舊網址 `https://www.instagram.com/stories/example_user/3000000000000000003/` 仍由來源回報不可用；0.1.6 實測正確顯示 STORY_UNAVAILABLE，未產生影片，也未改抓同帳號其他限時動態。[實測結果](browser-media-validation/Instagram-result.json)。新的可觀看 IG 影片樣本尚未提供，因此登入後 IG 成功下載仍未驗收。

0.1.5 → 0.1.6 覆蓋更新後，兩平台登入資料均保留且可解密，登入版本比對通過。[更新保留證據](browser-media-validation/Login-upgrade.json)。此前已驗證關閉程序、重新開啟及解析失敗後仍保留登入，見 [先前實機報告](AUTHENTICATED-TEST-2026-10-28.md)。本次不宣稱網站登入永久有效。

## 下階段待辦

1. 完成網頁備援來源的取消、加密快取到期／登入變更、指定格式與重新啟動後下載的專門回歸測試。
2. 驗證首頁實際按鈕、下載佇列、前景服務與下載紀錄的新備援路徑。
3. 使用新的、目前可觀看且獲授權的 IG 影片做端對端下載驗收。
4. 擴充 Facebook 其他真實畫質與貼文樣本。現在僅處理取得的 HTTPS 直接影音來源；blob／僅 DASH 或複數影片頁面可能無法完成備援。未宣稱全部 Facebook 格式已支援。

依使用者「這個階段先結束」要求停止，沒有繼續測試或變更登入。
