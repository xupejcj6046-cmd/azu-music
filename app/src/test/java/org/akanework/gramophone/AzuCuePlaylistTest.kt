package org.akanework.gramophone

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import org.akanework.gramophone.azu.AzuCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import uk.akane.libphonograph.items.EXTRA_FILE
import uk.akane.libphonograph.manipulator.PlaylistSerializer
import java.io.File

/**
 * 阿梓音樂 azu13：CUE 分軌歌能進播放清單／最愛。
 * 清單裡記成「大檔路徑＋#AZUCUE:軌號」，寫成 M3U 再讀回來，要對回同一首分軌。
 */
@RunWith(RobolectricTestRunner::class)
class AzuCuePlaylistTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun song(id: String, file: File, title: String) = MediaItem.Builder()
        .setMediaId(id)
        .setUri(Uri.fromFile(file))
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setDurationMs(60_000)
            .setExtras(Bundle().apply { putString(EXTRA_FILE, file.absolutePath) }).build())
        .build()

    @Test
    fun cueTracksRoundTripThroughM3u() {
        val dir = tmp.newFolder("music")
        val big = File(dir, "album.flac").apply { writeText("x") }
        val other = File(dir, "other.mp3").apply { writeText("x") }
        val t2 = song(AzuCue.mediaIdOf(9, 2), big, "OP")
        val t5 = song(AzuCue.mediaIdOf(9, 5), big, "ED")
        val whole = song("MediaStore:9", big, "album")
        val plain = song("MediaStore:10", other, "other")

        val e2 = PlaylistSerializer.Entry.ofMediaItem(t2)!!
        val e5 = PlaylistSerializer.Entry.ofMediaItem(t5)!!
        val ep = PlaylistSerializer.Entry.ofMediaItem(plain)!!
        assertEquals(2, e2.azuCueTrack)
        assertEquals(5, e5.azuCueTrack)
        assertNull(ep.azuCueTrack)
        // 同一個大檔的不同分軌不算同一首；同一軌算
        assertFalse(e2.fuzzyEquals(e5))
        assertTrue(e2.fuzzyEquals(PlaylistSerializer.Entry.ofMediaItem(t2)!!))
        // 要拿掉某一軌時，整個大檔那筆不受影響
        val ew = PlaylistSerializer.Entry.ofMediaItem(whole)!!
        assertFalse(e2.fuzzyEquals(ew))
        // 要拿掉整個大檔（CUE 資料夾移除後退回整張、愛心亮著）時，同檔的分軌一起拿掉，不然取消不了最愛
        assertTrue(ew.fuzzyEquals(e2))
        assertTrue(ew.fuzzyEquals(e5))
        assertFalse(ew.fuzzyEquals(ep))

        val out = File(tmp.root, "list.m3u")
        val list = PlaylistSerializer.Playlist.create().copy(entries = listOf(e2, ep, e5))
        PlaylistSerializer.write(RuntimeEnvironment.getApplication(), out, Uri.fromFile(out), list)
        val text = out.readText()
        assertTrue(text, text.contains("#AZUCUE:2"))
        assertTrue(text, text.contains("#AZUCUE:5"))

        val back = PlaylistSerializer.read(out).entries
        assertEquals(listOf(2, null, 5), back.map { it.azuCueTrack })

        val path = big.absolutePath
        val pathMap = mapOf(
            path to whole,
            AzuCue.pathKey(path, 2) to t2,
            AzuCue.pathKey(path, 5) to t5,
            other.absolutePath to plain,
        )
        assertSame(t2, back[0].resolveMediaItem(pathMap))
        assertSame(plain, back[1].resolveMediaItem(pathMap))
        assertSame(t5, back[2].resolveMediaItem(pathMap))
        // CUE 資料夾移除了（曲庫裡沒有分軌）→ 退回整個大檔
        assertSame(whole, back[0].resolveMediaItem(mapOf(path to whole)))
    }
}
