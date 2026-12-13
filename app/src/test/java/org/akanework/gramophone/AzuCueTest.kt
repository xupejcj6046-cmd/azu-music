package org.akanework.gramophone

import org.akanework.gramophone.azu.AzuCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

/** 阿梓音樂 azu12：CUE 分軌（純 JVM） */
class AzuCueTest {

    private val sample = """
        REM GENRE "Anime Soundtrack"
        REM DATE 2026
        REM DISCNUMBER 2/2
        REM COMPOSER "作曲者A"
        PERFORMER "梓猫楽団"
        TITLE "TVアニメ『アズの冒険』オリジナルサウンドトラック"
        FILE "アズ劇伴集.wav" WAVE
          TRACK 01 AUDIO
            TITLE "始まりの朝"
            INDEX 01 00:00:00
          TRACK 02 AUDIO
            TITLE "OP「ひかりのうた」"
            PERFORMER "アズ (CV:梓)"
            SONGWRITER "作詞家B"
            INDEX 00 00:19:50
            INDEX 01 00:20:00
          TRACK 03 AUDIO
            TITLE "ED「さよならの歌」"
            INDEX 01 00:45:00
    """.trimIndent().replace("\n", "\r\n")

    @Test
    fun parseTimeUsesSeventyFiveFrames() {
        assertEquals(0L, AzuCue.parseTime("00:00:00"))
        assertEquals(20_000L, AzuCue.parseTime("00:20:00"))
        assertEquals(19_667L, AzuCue.parseTime("00:19:50")) // 50/75 秒 = 666.7 毫秒
        assertEquals(6_000_013L, AzuCue.parseTime("100:00:01")) // 分鐘可以超過 99
        assertNull(AzuCue.parseTime("00:60:00"))
        assertNull(AzuCue.parseTime("00:00:75"))
        assertNull(AzuCue.parseTime("1:2"))
    }

    @Test
    fun parseReadsAlbumAndTrackFields() {
        val s = AzuCue.parse(sample)
        assertEquals("TVアニメ『アズの冒険』オリジナルサウンドトラック", s.title)
        assertEquals("梓猫楽団", s.performer)
        assertEquals("Anime Soundtrack", s.genre)
        assertEquals(2026, s.year)
        assertEquals(2, s.disc)
        assertEquals("作曲者A", s.songwriter)
        assertEquals(1, s.files.size)
        val f = s.files[0]
        assertEquals("アズ劇伴集.wav", f.name)
        assertEquals(3, f.tracks.size)
        val t2 = f.tracks[1]
        assertEquals(2, t2.number)
        assertEquals("OP「ひかりのうた」", t2.title)
        assertEquals("アズ (CV:梓)", t2.performer)
        assertEquals("作詞家B", t2.songwriter)
        assertEquals(19_667L, t2.index00Ms)
        assertEquals(20_000L, t2.index01Ms)
        assertNull(f.tracks[0].performer)
    }

    @Test
    fun parseSkipsDataTracksAndHandlesUnquotedValues() {
        val s = AzuCue.parse("""
            FILE game.bin BINARY
              TRACK 01 MODE1/2352
                INDEX 01 00:00:00
            FILE music.flac WAVE
              TRACK 02 AUDIO
                TITLE Track Two
                INDEX 01 00:00:00
              TRACK 03 AUDIO
                INDEX 01 01:00:00
        """.trimIndent())
        assertEquals(2, s.files.size)
        assertEquals(0, s.files[0].tracks.size) // 遊戲光碟的資料軌不算
        assertEquals("music.flac", s.files[1].name)
        assertEquals("Track Two", s.files[1].tracks[0].title) // 沒加引號：整行剩下的
    }

    @Test
    fun splitEndsAtNextIndex01AndLastPlaysToEnd() {
        val parts = AzuCue.split(AzuCue.parse(sample).files[0], 60_000)!!
        assertEquals(3, parts.size)
        assertEquals(0L, parts[0].startMs)
        assertEquals(20_000L, parts[0].endMs) // pregap 算前一首的尾巴
        assertEquals(20_000L, parts[1].startMs)
        assertEquals(45_000L, parts[1].endMs)
        assertEquals(45_000L, parts[2].startMs)
        assertEquals(-1L, parts[2].endMs)
    }

    @Test
    fun splitDropsTracksBeyondDurationAndRejectsBadSheets() {
        val f = AzuCue.parse(sample).files[0]
        // 音檔只有 30 秒：第 3 首開頭超過長度 → 丟掉，第 2 首變成最後一首
        val parts = AzuCue.split(f, 30_000)!!
        assertEquals(2, parts.size)
        assertEquals(-1L, parts[1].endMs)
        // 只剩 1 首 → 不拆
        assertNull(AzuCue.split(f, 10_000))
        // 時間倒退 → 不拆
        val bad = AzuCue.CueFile("a.flac", listOf(
            AzuCue.Track(1, null, null, null, null, 10_000),
            AzuCue.Track(2, null, null, null, null, 5_000)))
        assertNull(AzuCue.split(bad, null))
        // 一軌一檔的 CUE → 不拆
        assertNull(AzuCue.split(AzuCue.CueFile("a.flac",
            listOf(AzuCue.Track(1, null, null, null, null, 0))), null))
        // 長度不知道（null／0）照拆
        assertEquals(3, AzuCue.split(f, null)!!.size)
        assertEquals(3, AzuCue.split(f, 0)!!.size)
    }

    @Test
    fun resolveFileRules() {
        val sib = listOf("アズ劇伴集.flac", "アズ劇伴集.cue", "cover.jpg", "Other.MP3", "x.ape")
        // ① 完全一樣（不分大小寫）
        assertEquals("Other.MP3", AzuCue.resolveFile("other.mp3", "a.cue", false, sib))
        // ② CUE 寫 .wav、實際是 .flac
        assertEquals("アズ劇伴集.flac", AzuCue.resolveFile("アズ劇伴集.wav", "a.cue", false, sib))
        // Windows 路徑只看檔名
        assertEquals("アズ劇伴集.flac", AzuCue.resolveFile("C:\\rip\\アズ劇伴集.wav", "a.cue", false, sib))
        // ③ 只有一個 FILE、跟 CUE 同名
        assertEquals("アズ劇伴集.flac", AzuCue.resolveFile("CDImage.wav", "アズ劇伴集.cue", true, sib))
        assertNull(AzuCue.resolveFile("CDImage.wav", "アズ劇伴集.cue", false, sib))
        // APE 播不了，不拿來拆
        assertNull(AzuCue.resolveFile("x.ape", "x.cue", true, sib))
        // 同主檔名有兩個音檔 → 分不出來就不猜
        assertNull(AzuCue.resolveFile("a.wav", "z.cue", false, listOf("a.flac", "a.mp3")))
    }

    private fun bytes(text: String, cs: String) = text.toByteArray(Charset.forName(cs))

    @Test
    fun decodeShiftJisWithJapaneseFileName() {
        val sib = listOf("アズ劇伴集.flac")
        val text = AzuCue.decode(bytes(sample, "windows-31j")) { AzuCue.resolveFile(it, "", false, sib) != null }
        assertEquals(sample, text)
    }

    @Test
    fun decodeLegacyEncodingsByCommonCharacters() {
        // FILE 是英文檔名時對檔分不出編碼，要靠常用字判斷
        val gbk = "PERFORMER \"阿梓乐团\"\r\nTITLE \"测试原声带 简体\"\r\nFILE \"a.flac\" WAVE\r\n  TRACK 01 AUDIO\r\n    TITLE \"清晨的风\"\r\n    INDEX 01 00:00:00\r\n  TRACK 02 AUDIO\r\n    TITLE \"夜之歌\"\r\n    INDEX 01 00:20:00\r\n  TRACK 03 AUDIO\r\n    TITLE \"终曲\"\r\n    INDEX 01 00:45:00\r\n"
        val big5 = "PERFORMER \"阿梓樂團\"\r\nTITLE \"測試原聲帶 繁體\"\r\nFILE \"a.flac\" WAVE\r\n  TRACK 01 AUDIO\r\n    TITLE \"晨光\"\r\n    INDEX 01 00:00:00\r\n  TRACK 02 AUDIO\r\n    TITLE \"夜曲\"\r\n    INDEX 01 00:20:00\r\n  TRACK 03 AUDIO\r\n    TITLE \"終章\"\r\n    INDEX 01 00:45:00\r\n"
        val sjis = "PERFORMER \"サークル梓\"\r\nTITLE \"テスト同人ＣＤ\"\r\nFILE \"a.flac\" WAVE\r\n  TRACK 01 AUDIO\r\n    TITLE \"トラック壱\"\r\n    INDEX 01 00:00:00\r\n"
        val exists: (String) -> Boolean = { it == "a.flac" }
        assertEquals(gbk, AzuCue.decode(bytes(gbk, "GBK"), exists))
        assertEquals(big5, AzuCue.decode(bytes(big5, "Big5"), exists))
        assertEquals(sjis, AzuCue.decode(bytes(sjis, "windows-31j"), exists))
    }

    @Test
    fun decodeUtf8WithAndWithoutBom() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + sample.toByteArray(Charsets.UTF_8)
        assertEquals(sample, AzuCue.decode(bom) { false })
        assertEquals(sample, AzuCue.decode(sample.toByteArray(Charsets.UTF_8)) { false })
    }

    @Test
    fun mediaIdRoundTrip() {
        // azu13：id 不帶起訖時間，改了 .cue 的時間 id 也不變
        val id = AzuCue.mediaIdOf(123, 2)
        assertEquals("AzuCue:123:2", id)
        assertEquals(AzuCue.CueId(123, 2), AzuCue.parseId(id))
        assertTrue(AzuCue.isCueId(id))
        assertEquals(123L, AzuCue.mediaStoreIdOf(id))
        assertEquals(77L, AzuCue.mediaStoreIdOf("MediaStore:77"))
        assertNull(AzuCue.mediaStoreIdOf("Subsonic:abc"))
        // azu12 的舊 id（帶時間）還認得，時間放在 legacy 欄位
        assertEquals(AzuCue.CueId(123, 2, 20_000, 45_000), AzuCue.parseId("AzuCue:123:2:20000:45000"))
        assertEquals(AzuCue.CueId(123, 3, 45_000, -1), AzuCue.parseId("AzuCue:123:3:45000:-1"))
        assertEquals(123L, AzuCue.mediaStoreIdOf("AzuCue:123:3:45000:-1"))
        // 壞掉的 id 一律當不是分軌（不剪）
        assertNull(AzuCue.parseId("AzuCue:123:2:20000"))
        assertNull(AzuCue.parseId("AzuCue:123"))
        assertNull(AzuCue.parseId("AzuCue:x:2"))
        assertNull(AzuCue.parseId("AzuCue:x:2:0:100"))
        assertNull(AzuCue.parseId("AzuCue:1:2:500:100")) // 結束比開始早
        assertNull(AzuCue.parseId("AzuCue:1:2:-5:100"))
        assertNull(AzuCue.parseId("MediaStore:1"))
        assertNull(AzuCue.parseId(null))
    }

    @Test
    fun canonicalIdMergesLegacyIds() {
        // 舊 id 不管時間是多少，都換成同一個新 id
        assertEquals("AzuCue:123:2", AzuCue.canonicalId("AzuCue:123:2:20000:45000"))
        assertEquals("AzuCue:123:2", AzuCue.canonicalId("AzuCue:123:2:21000:46000"))
        assertEquals("AzuCue:123:2", AzuCue.canonicalId("AzuCue:123:2"))
        // 一般歌、壞掉的 id 原樣
        assertEquals("MediaStore:5", AzuCue.canonicalId("MediaStore:5"))
        assertEquals("AzuCue:bad", AzuCue.canonicalId("AzuCue:bad"))
    }

    @Test
    fun splitRejectsDuplicateTrackNumbers() {
        // 軌號是分軌歌的身分，同一個大檔裡重複 → 分不出誰是誰，不拆
        val dup = AzuCue.CueFile("a.flac", listOf(
            AzuCue.Track(1, null, null, null, null, 0),
            AzuCue.Track(2, null, null, null, null, 10_000),
            AzuCue.Track(2, null, null, null, null, 20_000)))
        assertNull(AzuCue.split(dup, null))
        // 改了時間、軌號沒變 → 同樣的軌號
        val moved = AzuCue.CueFile("a.flac", listOf(
            AzuCue.Track(1, null, null, null, null, 0),
            AzuCue.Track(2, null, null, null, null, 12_345)))
        assertEquals(listOf(1, 2), AzuCue.split(moved, null)!!.map { it.number })
        assertEquals(12_345L, AzuCue.split(moved, null)!![1].startMs)
    }

    @Test
    fun m3uTagAndPathKey() {
        assertEquals("#AZUCUE:7", AzuCue.m3uComment(7))
        assertEquals(7, AzuCue.trackFromComments(listOf("#EXTALB:x", "#AZUCUE:7")))
        assertEquals(7, AzuCue.trackFromComments(listOf("  #AZUCUE: 7 ")))
        assertNull(AzuCue.trackFromComments(listOf("#AZUCUE:x", "#EXTINF:1,a")))
        assertNull(AzuCue.trackFromComments(null))
        assertNull(AzuCue.trackFromComments(emptyList()))
        val key = AzuCue.pathKey("/storage/emulated/0/Music/a.flac", 3)
        assertTrue(AzuCue.isPathKey(key))
        assertTrue(!AzuCue.isPathKey("/storage/emulated/0/Music/a.flac"))
        // 跟其他軌、其他檔的鍵都不一樣
        assertTrue(key != AzuCue.pathKey("/storage/emulated/0/Music/a.flac", 30))
        assertTrue(key != AzuCue.pathKey("/storage/emulated/0/Music/a.flac3", 0))
    }

    @Test
    fun parseWorksOnGarbage() {
        // 亂七八糟的內容不會丟例外
        val s = AzuCue.parse("TRACK\nINDEX 01\nFILE\n\"\n" + "x".repeat(10_000))
        assertNotNull(s)
        assertEquals(0, s.files.sumOf { it.tracks.size })
    }
}
