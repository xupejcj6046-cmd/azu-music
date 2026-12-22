# 阿梓音樂（Azu Music）

阿梓系列：[阿梓相簿](https://github.com/xupejcj6046-cmd/azu-gallery)・阿梓音樂・[阿梓看圖](https://github.com/xupejcj6046-cmd/oculante)・[梓喵圖床](https://azu-cat.com/)・[全部作品](https://azu-cat.com/apps)

**給動漫迷的 Android 本機音樂播放器：OP／ED 依作品分類、聲優自動拆開、同步歌詞、日文五十音排序，也能串流自己的 Navidrome。**

改自開源播放器 [Gramophone](https://github.com/FoedusProgramme/Gramophone)，免費、沒有廣告、不收集資料。介面是繁體中文（也有英文）。
**這是 Gramophone 的改版（fork），不是 Gramophone 官方版本。** 使用上的問題請回報到這裡，不要回報給 Gramophone 原作者。

*An Android music player for anime fans, forked from [Gramophone](https://github.com/FoedusProgramme/Gramophone). Groups OP/ED songs by series, splits voice-actor credits, sorts Japanese titles in gojūon order, and streams from Navidrome/Subsonic. UI in Traditional Chinese and English. Not affiliated with or endorsed by the Gramophone developers. The original Gramophone README is in [readme_gramophone.md](./readme_gramophone.md).*

| 首頁 | 作品（OP／ED 分類） | 同步歌詞 | 內建等化器 |
|:---:|:---:|:---:|:---:|
| <img src="docs/screenshots/01_home.png" width="200" alt="首頁：最近播放、最常播、最近加進手機"> | <img src="docs/screenshots/02_work.png" width="200" alt="作品頁：OP、ED、角色歌"> | <img src="docs/screenshots/03_lyrics.png" width="200" alt="同步歌詞"> | <img src="docs/screenshots/04_eq.png" width="200" alt="內建等化器"> |

<img src="docs/screenshots/05_widget.png" width="400" alt="桌面播放小工具">

*截圖用的歌名、歌手、歌詞都是虛構的測試資料；沒有封面的歌會顯示「歌名第一個字＋底色」的字母封面。*

## 功能一覽

### 播放
- 無損音樂：FLAC、ALAC、WAV、AIFF 都能播，24bit／96kHz、192kHz 照原取樣率輸出；也能播 MP3、AAC／M4A、OGG、Opus、MKA
- **內建 5 段等化器**：手機沒有等化器也能用；8 組預設（平直、重低音、高音加強、人聲、流行、搖滾、古典、爵士）＋自訂；調高頻段時自動降音量，不會爆音；手機有系統等化器的話也能從這裡打開
- 左右聲道平衡、單聲道（只戴一邊耳機也聽得到整首歌）
- ReplayGain 2.0 音量平衡
- 定時停止、播放速度
- **桌面播放小工具**：封面、歌名歌手、上一首／播放暫停／下一首；另有歌詞小工具

### 曲庫
- 讀取手機裡的歌（系統媒體庫），可依資料夾瀏覽、搜尋；右上「⋮ → 重新掃描歌曲」可以重新整理
- 歌名、專輯、演出者照**日文五十音**排序（假名在前、漢字接著、英文最後）
- **日文亂碼自動修正**：舊 MP3 標籤被誤讀成亂碼的日文歌名、歌手會還原
- **首頁**：最近播放、最常播、最近加進手機、隨機一部作品
- 播放清單；可以**匯入／匯出 M3U、M3U8**，跟電腦或其他播放器互通
- **CUE 分軌**：「一個大檔＋.cue」的原聲帶、同人 CD 拆成一首一首；.cue 是 Shift-JIS、GBK、Big5、UTF-8 都認得。到 設定 → 行為 → 「CUE 分軌資料夾」選一次放音樂的資料夾就好（只讀）

### 動漫
- **「作品」分頁**：從歌名、專輯、檔名認出作品名和 OP、ED、插入曲、角色歌，依作品分類
- **歌手／聲優拆分**：「角色名(CV:聲優)」、feat.、、 分隔的多位歌手會拆開，在「演出者」分頁各自出現（例如角色和聲優分成兩個）
- **同步歌詞**：LRC、TTML、SRT，支援逐字（卡拉 OK）歌詞
- **自動上網抓歌詞**（LRCLIB）：預設關閉，第一次會先說明會送出哪些資料、問過才開

### 串流
- 連自己的 **Navidrome／Subsonic** 伺服器，「伺服器」分頁依專輯列出歌曲，點了直接串流
- App 不存密碼，只存 Subsonic 標準的登入代碼；登入資料不會跟著 Android 備份走

### 介面
- Material 3 設計，跟著手機深淺色和桌布配色
- 繁體中文介面，可以在 App 裡換語言（不用改手機語言）
- 沒封面的歌用「歌名第一個字＋固定底色」的字母封面，一眼分得出來
- 少點幾下：迷你播放列左右滑切歌；歌曲往右滑＝下一首播放、往左滑＝加到最後；長按多選
- 打開 App 時自動查 GitHub 有沒有新版（一天最多一次，可關）
- 「回報問題」和閃退紀錄：資料只在你按了送出才會離開手機，預設不傳
- 第一次打開有一頁說明（權限、作品分頁、自動抓歌詞、CUE）；之後在 設定 → 「使用說明」再看

## 已知問題與限制

> 這段每次發新版都會更新。內容來自開發紀錄和實機測試結果。

**不能播的格式**
- WMA、APE、DSD（DSF／DFF）播不了；DSD 檔案連曲庫都不會出現
- AIFF 在歌曲列表可能看不到長度（手機的媒體庫沒算），播放正常
- 少數「單聲道＋24bit 或 96kHz 以上」的 WAV 播不了
- 有些格式要看手機和 Android 版本：32 bit 整數的 FLAC 要 Android 14 以上，xHE-AAC 要 Android 9 以上，杜比（AC-3／E-AC-3／AC-4）要手機本身有授權的解碼器

**CUE 分軌**
- 要先在 設定 → 行為 → 「CUE 分軌資料夾」選資料夾才會拆；新放進去的專輯要等下次打開 App（距上次找超過 30 分鐘）才自動出現，或按「重新掃描歌曲」
- 分軌的歌可以加進播放清單、最愛，但不能刪除、改名、分享、設成鈴聲（這些會動到整張大檔）
- 播放清單裡的分軌歌記成「大檔路徑＋第幾軌」：別的播放器打開同一份清單，會播整張大檔；清單存成 .m3u 以外的格式（.xspf、.wpl、.pls）時，會變回整張大檔
- 移除了 CUE 分軌資料夾、或 .cue 裡刪了某一軌時，清單和最愛裡的那一首會改播整張大檔
- 分軌的歌不讀大檔的內嵌歌詞和 .lrc（那是整張的），也還不支援每一首各自的 .lrc
- 分軌接分軌時，有的手機可能聽到很短的空檔或「喀」一聲；MP3、AAC 大檔的分軌起點可能差幾十毫秒
- 改了 .cue 裡的時間後，已經在播放佇列裡的那幾首要重開 App 才換成新的時間；專輯最後一軌在開始播之前，顯示的長度可能還是舊的（播放紀錄、最愛、清單都對得回來）

**等化器、平衡、單聲道**
- 調高頻段時整體會變小聲，這是為了不爆音，不是故障
- 播放中打開或關掉等化器時，聲音是直接切換，可能聽到很輕的一下
- 8 bit、大端序、3 聲道以上的音檔不會套用等化器、平衡和單聲道
- 內建等化器和手機的系統等化器可以同時開，效果會疊在一起
- 等化器和左右平衡目前只用測試程式和數據確認過，還沒有大量實際試聽

**桌面小工具**
- App 被強制停止或被系統清掉時，小工具可能還顯示「暫停」鍵；按一下會變回「播放」鍵，再按一下才接著播
- 換 App 語言後，小工具上的字要等下一次換歌或播放／暫停才會換
- 第一次把小工具放上桌面時，如果音樂沒在播，會先顯示「阿梓音樂／按播放鍵繼續聽」，按一下播放（或在 App 裡播歌）後才顯示歌名和封面

**語言**
- 阿梓音樂新加的文字只有繁體中文和英文，選其他語言時這些字會是英文
- Android 12 以下換 App 語言後，通知列等播放服務的文字要重開 App 才換

**播放清單**
- 匯出的 .m3u8，或手機上本來就有的 .m3u，系統會自動當成一個播放清單：匯出完「播放清單」裡會多一份同名的，再匯入同一個檔會看到兩個
- 刪掉上面那份「系統自動多出來的」清單，等於刪掉匯出的那個檔（刪除前手機會再問一次「允許阿梓音樂刪除這個項目嗎？」）

**串流**
- 伺服器的歌只在「伺服器」分頁，不會混進「歌曲／專輯／演出者」；選單只有「下一首播放」「加入佇列」
- 還不會顯示伺服器上的封面，不能離線下載，不會同步伺服器上的播放清單
- 從家裡以外的地方連線，網址請用 https://（登入代碼外流等於這台伺服器的密碼外流）

**測試範圍**
- 目前只在一支 realme 手機（RMX3943）和 Android 14 模擬器上實測過，其他品牌、其他 Android 版本可能有沒發現的問題
- Android 6～7 的舊式桌面圖示沒有在實機上看過

**還沒做的功能**
- 標籤編輯（把修好的亂碼、OP／ED 資訊寫回音樂檔）
- 上網抓封面
- 可以拉高的大版本桌面小工具、小工具上的播放進度條

## 下載安裝

1. 到 [GitHub Releases 最新版](https://github.com/xupejcj6046-cmd/azu-music/releases/latest) 下載 `.apk`
2. 在手機上打開下載的檔案安裝。需要 **Android 6.0 以上**
3. 第一次打開時允許讀取音樂的權限，App 才讀得到手機裡的歌

阿梓音樂的套件名稱是 `com.azucat.music`，跟原版 Gramophone 不同，兩個可以同時裝。之後有新版，App 會自動提醒（設定 → 關於 → 立即檢查 也可以手動查）。

GitHub 下載的 APK 簽章憑證 SHA-256：`34c4a5149903b4a584b159bb81d33198ec4fb75f22ec82be01fc671c0a623247`

## 常見問題

**安裝時被擋下來怎麼辦？**
從瀏覽器或檔案管理員安裝不在 Google Play 上的 App，手機會先要你允許「安裝不明應用程式」：照畫面到設定裡把那個 App 打開就好。Google Play 安全防護或手機廠商（例如 realme／OPPO 的安全安裝畫面）可能再跳一次提醒，確認來源是上面的 GitHub 頁面後，選「繼續安裝」。

**手機裡的歌沒有出現？**
- 太短的歌會被藏起來：預設 5 秒以下不顯示，可以在 設定 → 行為 →「歌曲最短長度篩選（秒）」改成 0
- 確認那個資料夾沒有被加進 設定 → 行為 →「黑名單資料夾」
- 按右上「⋮ → 重新掃描歌曲」；還是沒有的話，可能是手機系統不收錄這種檔案（例如 Android 10 以前的 .opus，改副檔名成 .ogg 通常就會出現），或是上面「不能播的格式」

**有歌但播不出聲音？**
先看上面「不能播的格式」。阿梓音樂主要靠手機內建的解碼器，所以同一個檔案在不同手機上結果可能不同（ALAC 例外：App 自己帶了解碼器）。

**會不會收集我的資料？**
不會主動傳任何東西。只有這幾種情況會連網：你打開「自動上網抓歌詞」、你設定了自己的串流伺服器、App 到 GitHub 查新版（可以關），以及你自己按下「回報問題」或傳送閃退紀錄。詳細見下面的「隱私：App 會連到哪裡」。

**怎麼回報問題？**
- App 裡：設定 →「回報問題」，會自動帶上 App 版本、Android 版本和手機型號，送出前都能修改
- 或到 GitHub 開 [Issue](https://github.com/xupejcj6046-cmd/azu-music/issues)

## 隱私：App 會連到哪裡

- 原版 Gramophone 完全不連網。阿梓音樂加了「上網」權限，只用在下面三件事：
  - **自動抓歌詞**（預設關）：開了之後，沒歌詞的歌會把「歌名、歌手、專輯、長度」送到 lrclib.net 查歌詞；歌詞頁的「上網找一次」按鈕也一樣，按了才送。
  - **串流**：只連你自己填的伺服器。在家裡以外的地方連，網址請用 `https://`，不然同一個網路上的人可能看到登入代碼。
  - **檢查更新**（預設開，設定 → 關於 可以關）：每天最多一次到 GitHub 公開 API（api.github.com）查這個倉庫有沒有新版，不登入，只帶 App 版本號（GitHub 跟開網頁一樣會看到你的 IP），不送歌單或任何個人資料；有新版只跳提示，下載交給瀏覽器。
- 聽歌紀錄、檔名、曲庫清單只存在手機裡，不會傳出去；沒有廣告、沒有統計、沒有 Firebase。
- 「回報問題」和閃退回報：你看過內容、按了才用瀏覽器或分享送出。

## 跟原版 Gramophone 的關係

以 Gramophone `beta` 分支的 commit `ab0099ff`（1.1.2 之後）為基礎，2026 年 12 月開始修改。自己加的程式大多在 `app/src/main/java/org/akanework/gramophone/azu/`；每一版改了什麼、為什麼這樣做，寫在 [決策紀錄.md](./決策紀錄.md)。要看跟原版的完整差異：

```
git diff ab0099ff HEAD
```

## 自己編譯

```
git clone --recursive https://github.com/xupejcj6046-cmd/azu-music.git
```

需要 JDK 21 和 Android SDK。Windows 可以用 `azu-build.ps1`（`-Debug` 出測試版）；其他系統用 `./gradlew :app:assembleDebug`。正式版要自備簽章金鑰（不在這個倉庫裡）。

## 贊助

覺得好用的話，可以到 [Ko-fi 請我喝杯咖啡](https://ko-fi.com/azucatcom)。不贊助也能使用全部功能。

## 授權

- 本專案與原版 Gramophone 一樣採用 **GNU General Public License v3.0**，全文見 [LICENSE](./LICENSE)。
- 原始程式的著作權屬於 Gramophone 的作者與貢獻者（見 [Gramophone](https://github.com/FoedusProgramme/Gramophone) 與本倉庫的 git 歷史）；本改版新增與修改的部分同樣以 GPL-3.0 釋出。感謝原作者和所有貢獻者。
- 原版的說明文件保留在 [readme_gramophone.md](./readme_gramophone.md)（[日本語](./readme_ja.md)）。
- 使用的子模組：[nift4/media](https://github.com/nift4/media)（Media3 改版）、[libusb-cmake](https://github.com/libusb/libusb-cmake)、[farbot](https://github.com/hogliux/farbot)，各自依其授權。
