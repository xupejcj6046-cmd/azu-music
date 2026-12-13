package org.akanework.gramophone

import org.akanework.gramophone.azu.AzuPlaylistIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

/** 阿梓音樂 azu9：播放清單匯入、匯出（純 JVM） */
class AzuPlaylistIOTest {

    private val library = listOf(
        "/storage/emulated/0/Music/アニメ/鬼滅の刃/紅蓮華.flac",
        "/storage/emulated/0/Music/アニメ/Lisa/紅蓮華.flac",
        "/storage/emulated/0/Music/Other/Song A.mp3",
        "/storage/emulated/0/Download/only once.m4a",
    )

    @Test
    fun exportWritesExtendedM3u() {
        val text = AzuPlaylistIO.toM3u8("通勤", listOf(
            AzuPlaylistIO.ExportSong("/storage/emulated/0/Music/a.flac", "紅蓮華", "LiSA", 239_500),
            AzuPlaylistIO.ExportSong("/storage/emulated/0/Music/b.mp3", null, null, null),
        ))
        assertEquals(
            "#EXTM3U\n#PLAYLIST:通勤\n" +
                    "#EXTINF:240,LiSA - 紅蓮華\n/storage/emulated/0/Music/a.flac\n" +
                    "#EXTINF:-1,b\n/storage/emulated/0/Music/b.mp3\n",
            text
        )
    }

    @Test
    fun exportKeepsLinesOnOneLine() {
        // 歌名有換行也不能把檔案弄壞
        val text = AzuPlaylistIO.toM3u8("a\nb", listOf(
            AzuPlaylistIO.ExportSong("/x/y.mp3", "line1\r\nline2", "", 1000)))
        assertTrue(text.contains("#PLAYLIST:a b\n"))
        assertTrue(text.contains("#EXTINF:1,line1 line2\n"))
    }

    @Test
    fun parseSkipsCommentsAndHandlesUrisAndWindowsPaths() {
        val text = "\uFEFF#EXTM3U\r\n#EXTINF:1,x\r\n\r\n" +
                "file:///storage/emulated/0/Music/Other/Song%20A.mp3\r\n" +
                "D:\\Music\\アニメ\\Lisa\\紅蓮華.flac\r\n" +
                "  ../Download/only once.m4a  \r\n" +
                "https://example.com/stream.mp3\r\n"
        assertEquals(listOf(
            "/storage/emulated/0/Music/Other/Song A.mp3",
            "D:/Music/アニメ/Lisa/紅蓮華.flac",
            "../Download/only once.m4a",
            "https://example.com/stream.mp3",
        ), AzuPlaylistIO.parseLocations(text))
    }

    @Test
    fun matchByExactPathThenFolderThenFileName() {
        val result = AzuPlaylistIO.match(listOf(
            "/storage/emulated/0/Music/Other/Song A.mp3",     // 完全一樣
            "D:/Music/アニメ/Lisa/紅蓮華.flac",               // 電腦路徑：同名有兩首，用資料夾分辨
            "鬼滅の刃/紅蓮華.flac",                            // 相對路徑
            "../download/ONLY ONCE.M4A",                     // 大小寫不同
            "/sdcard/Music/不存在.mp3",                       // 找不到
            "https://example.com/stream.mp3",                // 網址不收
        ), library)
        assertEquals(listOf(
            library[2], library[1], library[0], library[3], null, null
        ), result)
    }

    @Test
    fun ambiguousFileNameIsSkippedInsteadOfGuessing() {
        // 兩首同名、清單又沒給分得出來的資料夾：不猜，算找不到
        assertNull(AzuPlaylistIO.match(listOf("紅蓮華.flac"), library)[0])
        assertNull(AzuPlaylistIO.match(listOf("D:/別的資料夾/紅蓮華.flac"), library)[0])
    }

    @Test
    fun exportTitleFallbackHandlesBackslashPaths() {
        val text = AzuPlaylistIO.toM3u8(null, listOf(
            AzuPlaylistIO.ExportSong("C:\\Music\\x\\song.flac", null, null, null)))
        assertTrue(text.contains("#EXTINF:-1,song\n"))
    }

    @Test
    fun decodePicksCharsetWithMostMatches() {
        val m3u = "#EXTM3U\r\nD:\\Music\\アニメ\\Lisa\\紅蓮華.flac\r\nSong A.mp3\r\n"
        // 日本電腦存的 Shift_JIS
        val sjis = m3u.toByteArray(Charset.forName("Shift_JIS"))
        assertEquals(m3u, AzuPlaylistIO.decode(sjis, library))
        // UTF-8 照常
        assertEquals(m3u, AzuPlaylistIO.decode(m3u.toByteArray(Charsets.UTF_8), library))
        // 什麼都對不到時也回 UTF-8 解出來的字
        assertEquals("abc", AzuPlaylistIO.decode("abc".toByteArray(), emptyList()))
    }

    @Test
    fun importNameAvoidsExistingPlaylists() {
        val existing = setOf("通勤", "通勤 (2)")
        assertEquals("通勤 (3)", AzuPlaylistIO.uniqueName("通勤.m3u8") { it in existing })
        assertEquals("新清單", AzuPlaylistIO.uniqueName("新清單.m3u") { it in existing })
        assertEquals("播放清單", AzuPlaylistIO.uniqueName(".m3u") { false })
        // 檔名裡不能用的字換掉（清單名稱會變成手機裡的檔名）
        assertEquals("a_b", AzuPlaylistIO.uniqueName("a/b") { false })
    }

    @Test
    fun exportFileNameIsSafe() {
        assertEquals("通勤.m3u8", AzuPlaylistIO.exportFileName("通勤"))
        assertEquals("a_b.m3u8", AzuPlaylistIO.exportFileName("a/b"))
        assertEquals("playlist.m3u8", AzuPlaylistIO.exportFileName(""))
    }

    @Test
    fun cueTrackTagsLineUpWithLocations() {
        // azu13：阿梓音樂寫的 #AZUCUE:軌號 對到緊接著的那個位置；其他位置是 null
        val text = "\uFEFF#EXTM3U\r\n#AZUCUE:2\r\n#EXTINF:120,OP\r\n/m/a.flac\r\n" +
            "#EXTINF:200,x\r\n/m/b.flac\r\n\r\n#AZUCUE:5\r\n/m/a.flac\r\nhttp://x/y.mp3\r\n"
        assertEquals(listOf("/m/a.flac", "/m/b.flac", "/m/a.flac", "http://x/y.mp3"), AzuPlaylistIO.parseLocations(text))
        assertEquals(listOf(2, null, 5, null), AzuPlaylistIO.parseCueTracks(text))
        // 標記後面沒有位置 → 不會多出一筆
        assertEquals(listOf<Int?>(null), AzuPlaylistIO.parseCueTracks("/m/a.flac\n#AZUCUE:3\n"))
    }

    @Test
    fun exportedCueTracksComeBackOnImport() {
        // azu13：匯出時分軌歌多寫 #AZUCUE:軌號，匯入讀回同一軌；一般歌沒有標記
        val text = AzuPlaylistIO.toM3u8("x", listOf(
            AzuPlaylistIO.ExportSong("/m/a.flac", "OP", "A", 90_000, cueTrack = 2),
            AzuPlaylistIO.ExportSong("/m/b.mp3", "B", null, 60_000),
            AzuPlaylistIO.ExportSong("/m/a.flac", "ED", "A", 80_000, cueTrack = 7),
        ))
        assertEquals(listOf("/m/a.flac", "/m/b.mp3", "/m/a.flac"), AzuPlaylistIO.parseLocations(text))
        assertEquals(listOf(2, null, 7), AzuPlaylistIO.parseCueTracks(text))
    }

    @Test
    fun tooBigIsRejected() {
        assertNull(AzuPlaylistIO.checkSize(AzuPlaylistIO.MAX_BYTES + 1L))
        assertEquals(100L, AzuPlaylistIO.checkSize(100L))
    }
}
