/*
 *     阿梓音樂：播放紀錄（首頁的「最近播放」「最常播」用，azu6）。GPL-3.0-or-later。
 *
 *     上游沒有播放次數和歷史，這裡自己記在 App 的 SharedPreferences（azu_history），
 *     存的是歌曲的 mediaId 和次數，只留在這支手機、不上傳。不另外加資料庫套件。
 */

package org.akanework.gramophone.azu

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

object AzuHistory {

    const val PREFS = "azu_history"
    private const val KEY_RECENT = "recent"
    private const val KEY_COUNTS = "counts"
    const val MAX_RECENT = 30
    const val MAX_COUNTS = 500

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 開始播某首歌時呼叫（播放服務裡）。 */
    @Synchronized
    fun record(context: Context, mediaId: String) {
        if (mediaId.isEmpty()) return
        val id = AzuCue.canonicalId(mediaId)
        val p = prefs(context)
        val recent = pushRecent(canonicalList(readList(p.getString(KEY_RECENT, null))), id, MAX_RECENT)
        val counts = bumpCount(canonicalMap(readMap(p.getString(KEY_COUNTS, null))), id, MAX_COUNTS)
        p.edit {
            putString(KEY_RECENT, JSONArray(recent).toString())
            putString(KEY_COUNTS, JSONObject(counts as Map<*, *>).toString())
        }
    }

    /** 最近播放（新的在前）的 mediaId */
    fun recent(context: Context): List<String> =
        canonicalList(readList(prefs(context).getString(KEY_RECENT, null)))

    /** 播放次數最多的 mediaId（同次數時照 mediaId 排，順序才固定） */
    fun mostPlayed(context: Context, n: Int): List<String> =
        top(canonicalMap(readMap(prefs(context).getString(KEY_COUNTS, null))), n)

    // ---- 以下是純邏輯，單元測試用 ----

    /**
     * azu13：CUE 分軌歌的 mediaId 改成不帶起訖時間的新格式。azu12 記下的舊 id 換成新的，
     * 同一首（舊 id、新 id 都有）只留一筆，順序照第一次出現的位置。
     */
    fun canonicalList(list: List<String>): List<String> = list.map { AzuCue.canonicalId(it) }.distinct()

    /** 同上，次數相加 */
    fun canonicalMap(map: Map<String, Int>): Map<String, Int> {
        val m = LinkedHashMap<String, Int>()
        for ((k, v) in map) {
            val id = AzuCue.canonicalId(k)
            m[id] = (m[id] ?: 0) + v
        }
        return m
    }

    fun pushRecent(list: List<String>, id: String, max: Int): List<String> =
        (listOf(id) + list.filter { it != id }).take(max)

    fun bumpCount(map: Map<String, Int>, id: String, max: Int): Map<String, Int> {
        val m = LinkedHashMap(map)
        m[id] = (m[id] ?: 0) + 1
        // 太多首就丟掉次數最少的（不丟剛播的這首）
        while (m.size > max) {
            val victim = m.entries.filter { it.key != id }.minByOrNull { it.value }?.key ?: break
            m.remove(victim)
        }
        return m
    }

    fun top(map: Map<String, Int>, n: Int): List<String> =
        map.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(n).map { it.key }

    fun readList(s: String?): List<String> = try {
        if (s.isNullOrEmpty()) emptyList() else JSONArray(s).let { a -> List(a.length()) { a.getString(it) } }
    } catch (_: Exception) {
        emptyList()
    }

    fun readMap(s: String?): Map<String, Int> = try {
        if (s.isNullOrEmpty()) emptyMap() else JSONObject(s).let { o ->
            o.keys().asSequence().associateWith { o.optInt(it, 0) }
        }
    } catch (_: Exception) {
        emptyMap()
    }
}
