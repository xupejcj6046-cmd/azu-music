package org.akanework.gramophone

import android.content.Context
import org.akanework.gramophone.azu.AzuUpdateCheck
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** 阿梓音樂 azu8：到 GitHub 查新版 */
@RunWith(RobolectricTestRunner::class)
class AzuUpdateCheckTest {

    private val page = "https://github.com/xupejcj6046-cmd/azu-music/releases/tag/v1.1.2-azu9"
    private val apk = "https://github.com/xupejcj6046-cmd/azu-music/releases/download/v1.1.2-azu9/AzuMusic-1.1.2-azu9-release.apk"

    private fun json(
        tag: String = "v1.1.2-azu9",
        html: String = page,
        apkUrl: String = apk,
        draft: Boolean = false,
        pre: Boolean = false,
        body: String = "## 這版有什麼\\n\\n- **自動檢查更新**\\n- 修了一個問題\\n\\n## 怎麼安裝\\n\\n1. 下載",
    ) = """{"tag_name":"$tag","html_url":"$html","draft":$draft,"prerelease":$pre,"body":"$body",
        "assets":[{"name":"x.txt","browser_download_url":"https://example.com/x.txt"},
                  {"name":"a.apk","browser_download_url":"$apkUrl"}]}"""

    // ----- 版本比較 -----

    @Test
    fun parsesVersionCodeFromTag() {
        assertEquals(8, AzuUpdateCheck.parseVersionCode("v1.1.2-azu8"))
        assertEquals(10, AzuUpdateCheck.parseVersionCode("1.1.2-azu10"))
        assertEquals(12, AzuUpdateCheck.parseVersionCode("v2.0-azu12"))
        assertNull(AzuUpdateCheck.parseVersionCode("v1.1.2"))
        assertNull(AzuUpdateCheck.parseVersionCode("v1.1.2-azu8-beta"))
        assertNull(AzuUpdateCheck.parseVersionCode("azu8"))
        assertNull(AzuUpdateCheck.parseVersionCode(""))
        assertNull(AzuUpdateCheck.parseVersionCode(null))
    }

    @Test
    fun comparesNumbersNotStrings() {
        // 字串比的話 "azu10" < "azu9"，數字比才對
        assertTrue("azu10" < "azu9")
        val code = AzuUpdateCheck.parseVersionCode("v1.1.2-azu10")!!
        assertTrue(AzuUpdateCheck.shouldPrompt(code, currentCode = 9, skippedCode = 0))
        assertFalse(AzuUpdateCheck.shouldPrompt(8, currentCode = 8, skippedCode = 0)) // 一樣
        assertFalse(AzuUpdateCheck.shouldPrompt(7, currentCode = 8, skippedCode = 0)) // 比較舊
    }

    // ----- 略過這版 -----

    @Test
    fun skippedVersionIsNotPromptedButNewerOneIs() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        AzuUpdateCheck.skip(ctx, 9)
        val skipped = ctx.getSharedPreferences(AzuUpdateCheck.PREFS, Context.MODE_PRIVATE)
            .getInt(AzuUpdateCheck.KEY_SKIPPED_CODE, 0)
        assertEquals(9, skipped)
        assertFalse(AzuUpdateCheck.shouldPrompt(9, currentCode = 8, skippedCode = skipped))
        assertTrue(AzuUpdateCheck.shouldPrompt(10, currentCode = 8, skippedCode = skipped))
    }

    // ----- 一天一次 -----

    @Test
    fun checksAtMostOncePerDay() {
        val now = 1_800_000_000_000L
        val hour = 60L * 60 * 1000
        assertTrue(AzuUpdateCheck.isDue(0L, now)) // 從沒查過
        assertFalse(AzuUpdateCheck.isDue(now - hour, now))
        assertFalse(AzuUpdateCheck.isDue(now - 23 * hour, now))
        assertTrue(AzuUpdateCheck.isDue(now - 24 * hour, now))
        assertTrue(AzuUpdateCheck.isDue(now + hour, now)) // 手機時間被調回去：照查，不會卡住
    }

    // ----- 回應內容 -----

    @Test
    fun parsesGoodRelease() {
        val r = AzuUpdateCheck.parseRelease(json())!!
        assertEquals(9, r.versionCode)
        assertEquals("1.1.2-azu9", r.versionName)
        assertEquals(page, r.pageUrl)
        assertEquals(apk, r.apkUrl)
        assertEquals("・自動檢查更新\n・修了一個問題", r.notes)
    }

    @Test
    fun rejectsBadData() {
        assertNull(AzuUpdateCheck.parseRelease(""))
        assertNull(AzuUpdateCheck.parseRelease("{"))
        assertNull(AzuUpdateCheck.parseRelease("[]"))
        assertNull(AzuUpdateCheck.parseRelease("""{"message":"API rate limit exceeded"}"""))
        assertNull(AzuUpdateCheck.parseRelease("<html>502 Bad Gateway</html>"))
        assertNull(AzuUpdateCheck.parseRelease(json(tag = "nightly")))
        assertNull(AzuUpdateCheck.parseRelease(json(draft = true)))
        assertNull(AzuUpdateCheck.parseRelease(json(pre = true)))
        // 網址不是這個倉庫的：不採用，免得把人帶去別的地方
        assertNull(AzuUpdateCheck.parseRelease(json(html = "https://evil.example.com/releases/tag/v1.1.2-azu9")))
        val r = AzuUpdateCheck.parseRelease(json(apkUrl = "https://evil.example.com/a.apk"))!!
        assertNull(r.apkUrl) // APK 不是這個倉庫的：改開 Release 頁
        // 網址開頭對、但夾帶查詢參數、#、帳密、「..」、http：都不採用
        val base = "https://github.com/xupejcj6046-cmd/azu-music/releases/download/v1.1.2-azu9/"
        for (bad in listOf(
            "${base}x?go=https://evil.example/a.apk", "${base}x#.apk", "${base}../../../evil/a.apk",
            "https://github.com@evil.example/xupejcj6046-cmd/azu-music/releases/download/a.apk",
            "https://github.com:8443/xupejcj6046-cmd/azu-music/releases/download/a.apk",
            "http://github.com/xupejcj6046-cmd/azu-music/releases/download/a.apk", "${base}%2e%2e/a.apk",
        )) {
            assertNull(bad, AzuUpdateCheck.parseRelease(json(apkUrl = bad))!!.apkUrl)
        }
        assertNull(AzuUpdateCheck.parseRelease(json(html = "$page?x=1")))
    }

    @Test
    fun notesAreShortenedAndCleaned() {
        val long = "## 這版有什麼\n" + "- [連結](https://x.y) `程式` 很長的說明\n".repeat(200)
        val n = AzuUpdateCheck.cleanNotes(long)
        assertTrue(n.length <= 1501)
        assertTrue(n.endsWith("…"))
        assertFalse(n.contains("](") || n.contains("`") || n.contains("##"))
        assertTrue(n.startsWith("・連結 程式 很長的說明"))
        // 沒有「這版有什麼」標題：整段拿來用
        assertEquals("修了 bug", AzuUpdateCheck.cleanNotes("修了 **bug**"))
        // 「怎麼更新」是安裝說明，不當成更新內容
        assertTrue(AzuUpdateCheck.cleanNotes("## 怎麼更新\n下載\n## 修正\n修了").contains("修了")) // 沒挑到「怎麼更新」那段就整段用
        assertEquals("・新功能", AzuUpdateCheck.cleanNotes("## 怎麼更新\n下載\n## 這版有什麼\n- 新功能\n## 授權\nGPL"))
        // emoji 剛好在第 1500 字：不切成一半
        val emoji = "a".repeat(1499) + "😀" + "b".repeat(10)
        val cut = AzuUpdateCheck.cleanNotes(emoji)
        assertFalse(Character.isHighSurrogate(cut[cut.length - 2]))
    }

    // ----- 連線（本機假伺服器） -----

    private var server: ServerSocket? = null
    private val held = mutableListOf<Socket>()

    @After
    fun tearDown() {
        synchronized(held) { held.forEach { runCatching { it.close() } }; held.clear() }
        runCatching { server?.close() }
    }

    /** 開一個本機伺服器：每個連線回 [respond] 給的原始 HTTP 回應；null 表示接了不回（模擬卡住） */
    private fun serve(respond: () -> ByteArray?): String {
        val s = ServerSocket(0)
        server = s
        thread(isDaemon = true) {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                synchronized(held) { held.add(c) }
                val reply = respond() ?: continue
                runCatching {
                    // 讀掉請求標頭再回
                    val ins = c.getInputStream()
                    val buf = ByteArray(4096)
                    ins.read(buf)
                    c.getOutputStream().write(reply)
                    c.getOutputStream().flush()
                    c.close()
                }
            }
        }
        return "http://127.0.0.1:${s.localPort}/latest"
    }

    private fun http(status: String, body: ByteArray) =
        ("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n").toByteArray() + body

    @Test
    fun fetchReturnsReleaseOnSuccess() {
        val url = serve { http("200 OK", json().toByteArray()) }
        val r = AzuUpdateCheck.fetchLatest(url, timeoutMs = 3000)
        assertNotNull(r)
        assertEquals(9, r!!.versionCode)
    }

    @Test
    fun fetchGivesUpQuietlyOnTimeout() {
        val url = serve { null } // 接了連線但一直不回
        val start = System.nanoTime()
        assertNull(AzuUpdateCheck.fetchLatest(url, timeoutMs = 500))
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("逾時太久：$ms ms", ms < 5000)
    }

    @Test
    fun fetchHasTotalDeadlineForSlowServers() {
        // 對方每 200 毫秒送一點點：單次讀取不會逾時，但整個請求超過總時限就放棄
        val s = ServerSocket(0)
        server = s
        thread(isDaemon = true) {
            val c = runCatching { s.accept() }.getOrNull() ?: return@thread
            synchronized(held) { held.add(c) }
            runCatching {
                c.getInputStream().read(ByteArray(4096))
                val o = c.getOutputStream()
                o.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n".toByteArray())
                repeat(100) { o.write(ByteArray(10_000) { ' '.code.toByte() }); o.flush(); Thread.sleep(200) }
            }
        }
        val start = System.nanoTime()
        assertNull(AzuUpdateCheck.fetchLatest("http://127.0.0.1:${s.localPort}/latest", timeoutMs = 1000))
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("總時限沒作用：$ms ms", ms < 4000)
    }

    @Test
    fun fetchIgnoresRateLimitAndBrokenReplies() {
        val limited = """{"message":"API rate limit exceeded"}""".toByteArray()
        assertNull(AzuUpdateCheck.fetchLatest(serve { http("403 Forbidden", limited) }, 3000))
        tearDown()
        assertNull(AzuUpdateCheck.fetchLatest(serve { http("200 OK", "not json".toByteArray()) }, 3000))
        tearDown()
        // 回應大到不合理（超過 512 KB）：不讀完、直接放棄
        val huge = ByteArray(600 * 1024) { 'a'.code.toByte() }
        assertNull(AzuUpdateCheck.fetchLatest(serve { http("200 OK", huge) }, 3000))
        tearDown()
        // 連不上（沒有伺服器）
        val dead = ServerSocket(0).let { val p = it.localPort; it.close(); p }
        assertNull(AzuUpdateCheck.fetchLatest("http://127.0.0.1:$dead/latest", 1000))
    }

    // ----- 只有正式版會查 -----

    @Test
    fun debugBuildDoesNotCheck() {
        // 單元測試跑的是 debug 版
        assertFalse(AzuUpdateCheck.isOfficialBuild(RuntimeEnvironment.getApplication()))
    }

    @Test
    fun autoCheckIsOnByDefault() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(ctx).edit().clear().commit()
        assertTrue(AzuUpdateCheck.isEnabled(ctx))
    }
}
