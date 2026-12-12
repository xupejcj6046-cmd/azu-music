/*
 *     阿梓音樂：把歌依「哪部動畫」分組（作品分頁）。GPL-3.0-or-later。
 */

package org.akanework.gramophone.azu

import androidx.media3.common.MediaItem
import uk.akane.libphonograph.items.EXTRA_FILE
import uk.akane.libphonograph.items.Genre
import java.io.File
import java.text.Normalizer

object AzuWorks {

    /** 每首歌的作品資訊（給列表顯示「OP1」這類標籤用），key 是 mediaId。 */
    @Volatile
    var lastWorkOfSong: Map<String, AzuAnimeWork.Work> = emptyMap()
        private set

    fun workOf(item: MediaItem): AzuAnimeWork.Work? {
        val md = item.mediaMetadata
        // 阿梓音樂 azu12：CUE 分軌歌的檔名是整張大檔的，不拿來判斷作品
        val fileName = if (AzuCue.isCueId(item.mediaId)) null
            else md.extras?.getString(EXTRA_FILE)?.let { File(it).name }
        return AzuAnimeWork.parse(
            md.title?.toString(), md.albumTitle?.toString(), md.genre?.toString(), fileName
        )
    }

    /** 作品清單沿用曲風的資料型態（id、名稱、歌曲），這樣列表和詳細頁可以共用曲風的畫面。 */
    fun build(songs: List<MediaItem>): List<Genre> {
        val groups = LinkedHashMap<String, MutableList<Pair<MediaItem, AzuAnimeWork.Work>>>()
        val names = HashMap<String, String>()
        val perSong = HashMap<String, AzuAnimeWork.Work>()
        for (song in songs) {
            val w = workOf(song) ?: continue
            perSong[song.mediaId] = w
            val key = normalize(w.name)
            names.putIfAbsent(key, w.name)
            groups.getOrPut(key) { mutableListOf() }.add(song to w)
        }
        lastWorkOfSong = perSong
        return groups.map { (key, list) ->
            Genre(
                idOf(key),
                names[key],
                list.sortedWith(
                    compareBy<Pair<MediaItem, AzuAnimeWork.Work>>(
                        { it.second.kind.order }, { it.second.number ?: 0 },
                        { it.first.mediaMetadata.title?.toString() ?: "" }
                    )
                ).map { it.first }
            )
        }
    }

    fun idOf(name: String): Long = ("azuWork:" + normalize(name)).hashCode().toLong()

    // 全形半形、大小寫、空白差異視為同一部作品
    private fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase().replace(Regex("\\s+"), "")
}
