# 阿梓音樂（Azu Music）

Android 音樂播放器，針對動漫歌曲加了幾個功能。
**這是 [Gramophone](https://github.com/FoedusProgramme/Gramophone) 的改版（fork），不是 Gramophone 官方版本。** 使用上的問題請回報到這裡，不要回報給 Gramophone 原作者。

> An unofficial modified version of [Gramophone](https://github.com/FoedusProgramme/Gramophone) (GPL-3.0) with a Traditional Chinese UI and anime-music features. Not affiliated with or endorsed by the Gramophone developers.

## 下載安裝

1. 用手機開 [Releases 最新版](https://github.com/xupejcj6046-cmd/azu-music/releases/latest)，下載 `.apk` 檔。
2. 點下載好的檔案安裝；手機如果問「是否允許安裝不明來源的應用程式」，對你用的瀏覽器或檔案管理員按允許。
3. 需要 Android 6.0 以上。套件名是 `com.azucat.music`，可以跟原版 Gramophone 同時裝。

## 跟原版 Gramophone 不一樣的地方

以 Gramophone `beta` 分支的 commit `ab0099ff`（1.1.2 之後）為基礎，2026 年 12 月修改：

- **介面**：繁體中文；新增「首頁」分頁（最近播放、最常播、最近加入、隨機作品）；預設分頁精簡；排序選單改白話；沒封面的歌用歌名第一個字當封面；沒權限、沒歌時顯示說明而不是直接關掉 App。
- **動漫功能**：「作品」分頁（OP／ED 依作品分類）、歌手／聲優拆分（例如「角色(CV:聲優)」）、日文亂碼歌名修正、日文五十音排序、從 [LRCLIB](https://lrclib.net/) 自動抓同步歌詞（預設關，第一次在歌詞頁問你要不要開）。
- **串流**：可連自架的 Navidrome／Subsonic 伺服器（密碼不存在手機上，只存登入代碼，登入代碼也不會跟著 Android 備份走）。
- **操作**：迷你播放列左右滑切歌、歌曲往右滑＝下一首播放／往左滑＝加到最後、長按多選、播放畫面「定時」「速度」加文字。
- **回報問題**：設定裡的「回報問題」和閃退回報都要你自己按才會送出，沒有自動上傳、沒有第三方追蹤；原版「寄信給原作者」的當機回報已拿掉。
- 換了名稱和所有圖示（桌面、啟動畫面、通知小圖示）。

自己加的程式大多在 `app/src/main/java/org/akanework/gramophone/azu/`；每一版改了什麼、為什麼這樣做，寫在 [決策紀錄.md](./決策紀錄.md)。要看跟原版的完整差異：

```
git diff ab0099ff HEAD
```

## 隱私：App 會連到哪裡

- 原版 Gramophone 完全不連網。阿梓音樂加了「上網」權限，只用在下面三件事：
  - **自動抓歌詞**（預設關）：開了之後，沒歌詞的歌會把「歌名、歌手、專輯、長度」送到 lrclib.net 查歌詞；歌詞頁的「上網找一次」按鈕也一樣，按了才送。
  - **串流**：只連你自己填的伺服器。在家裡以外的地方連，網址請用 `https://`，不然同一個網路上的人可能看到登入代碼。
  - **檢查更新**（預設開，設定 → 關於 可以關）：每天最多一次到 GitHub 公開 API（api.github.com）查這個倉庫有沒有新版，不登入，只帶 App 版本號（GitHub 跟開網頁一樣會看到你的 IP），不送歌單或任何個人資料；有新版只跳提示，下載交給瀏覽器。
- 聽歌紀錄、檔名、曲庫清單只存在手機裡，不會傳出去；沒有廣告、沒有統計、沒有 Firebase。
- 「回報問題」和閃退回報：你看過內容、按了才用瀏覽器或分享送出。

## 自己編譯

```
git clone --recursive https://github.com/xupejcj6046-cmd/azu-music.git
```

需要 JDK 21 和 Android SDK。Windows 可以用 `azu-build.ps1`（`-Debug` 出測試版）；其他系統用 `./gradlew :app:assembleDebug`。正式版要自備簽章金鑰（不在這個倉庫裡）。

## 授權

- 本專案與原版 Gramophone 一樣採用 **GNU General Public License v3.0**，全文見 [LICENSE](./LICENSE)。
- 原始程式的著作權屬於 Gramophone 的作者與貢獻者（見 [Gramophone](https://github.com/FoedusProgramme/Gramophone) 與本倉庫的 git 歷史）；本改版新增與修改的部分同樣以 GPL-3.0 釋出。
- 原版的說明文件保留在 [readme_gramophone.md](./readme_gramophone.md)（[日本語](./readme_ja.md)）。
- 使用的子模組：[nift4/media](https://github.com/nift4/media)（Media3 改版）、[libusb-cmake](https://github.com/libusb/libusb-cmake)、[farbot](https://github.com/hogliux/farbot)，各自依其授權。
