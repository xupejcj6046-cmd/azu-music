package org.akanework.gramophone

import org.akanework.gramophone.azu.AzuAnimeWork
import org.akanework.gramophone.azu.AzuArtists
import org.akanework.gramophone.azu.AzuText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.charset.Charset

class AzuAnimeTest {

    private fun garble(s: String, wrong: String): String =
        String(s.toByteArray(Charset.forName("windows-31j")), Charset.forName(wrong))

    @Test
    fun mojibakeLatin1() {
        val bad = garble("ふわふわ時間", "ISO-8859-1")
        assertEquals("ふわふわ時間", AzuText.fixMojibake(bad))
    }

    @Test
    fun mojibakeBig5() {
        // 台灣手機把 Shift-JIS 當 Big5 讀；只要能來回轉換就修得回來
        val orig = "ありがとう"
        val bytes = orig.toByteArray(Charset.forName("windows-31j"))
        val bad = String(bytes, Charset.forName("Big5"))
        val back = bad.toByteArray(Charset.forName("Big5"))
        if (back.contentEquals(bytes)) assertEquals(orig, AzuText.fixMojibake(bad))
    }

    @Test
    fun mojibakeUtf8AsLatin1() {
        val bad = String("君の知らない物語".toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
        assertEquals("君の知らない物語", AzuText.fixMojibake(bad))
    }

    @Test
    fun normalTextUntouched() {
        for (s in listOf("海闊天空", "千本桜", "Café del Mar", "Beyoncé", "残酷な天使のテーゼ", "周杰倫", "Hello")) {
            assertEquals(s, AzuText.fixMojibake(s))
        }
    }

    @Test
    fun kana() {
        assertEquals("あいうえお", AzuText.kataToHira("アイウエオ"))
        assertEquals("ろっく", AzuText.kataToHira("ロック"))
        assertEquals("ー", AzuText.kataToHira("ー"))
    }

    @Test
    fun artists() {
        assertEquals(listOf("平沢唯", "豊崎愛生"), AzuArtists.split("平沢唯(CV:豊崎愛生)"))
        assertEquals(listOf("平沢唯", "豊崎愛生", "秋山澪", "日笠陽子"),
            AzuArtists.split("平沢唯(CV:豊崎愛生)、秋山澪(CV:日笠陽子)"))
        assertEquals(listOf("LiSA", "Uru"), AzuArtists.split("LiSA × Uru"))
        assertEquals(listOf("YOASOBI", "Ayase"), AzuArtists.split("YOASOBI feat. Ayase"))
        assertEquals(listOf("ClariS"), AzuArtists.split("ClariS"))
        assertEquals(listOf("AC/DC"), AzuArtists.split("AC/DC"))
        assertEquals(emptyList<String>(), AzuArtists.split("  "))
    }

    @Test
    fun works() {
        val w1 = AzuAnimeWork.parse("Cagayake!GIRLS", "TVアニメ「けいおん!」オープニングテーマ", null, null)
        assertEquals("けいおん!", w1?.name); assertEquals(AzuAnimeWork.Kind.OP, w1?.kind)
        val w2 = AzuAnimeWork.parse("Don't say \"lazy\"", "TVアニメ『けいおん!』エンディングテーマ", null, null)
        assertEquals("けいおん!", w2?.name); assertEquals(AzuAnimeWork.Kind.ED, w2?.kind)
        val w3 = AzuAnimeWork.parse("unravel", null, null, "[東京喰種] OP1 unravel.flac")
        assertEquals("東京喰種", w3?.name); assertEquals(AzuAnimeWork.Kind.OP, w3?.kind); assertEquals(1, w3?.number)
        val w4 = AzuAnimeWork.parse("God knows...", null, null, "涼宮ハルヒの憂鬱 - 挿入歌 God knows.mp3")
        // 檔名只有「挿入歌」沒有 OP/ED，名稱抓不到時寧可不分類
        assertEquals(null, w4?.takeIf { it.kind != AzuAnimeWork.Kind.INSERT })
        assertNull(AzuAnimeWork.parse("Bohemian Rhapsody", "A Night at the Opera", "Rock", "Queen.mp3"))
        val w5 = AzuAnimeWork.parse("Opening theme of Cowboy Bebop", null, null, null)
        assertEquals("Cowboy Bebop", w5?.name)
    }

    /** 作品內頁：OP 一定排在 ED 前面，就算 ED 的歌名照字母比較前面；同類照 OP1、OP2 的數字排。 */
    @Test
    fun worksOrderOpBeforeEd() {
        fun song(id: String, title: String, album: String) = androidx.media3.common.MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder().setTitle(title).setAlbumTitle(album).build()
            ).build()
        val songs = listOf(
            song("1", "Aaa（ED）", "TVアニメ「テスト」エンディングテーマ"),
            song("2", "Zzz（OP2）", "TVアニメ「テスト」OP2"),
            song("3", "Mmm（OP1）", "TVアニメ「テスト」OP1"),
        )
        val works = org.akanework.gramophone.azu.AzuWorks.build(songs)
        assertEquals(1, works.size)
        assertEquals(listOf("3", "2", "1"), works[0].songList.map { it.mediaId })
    }
}
