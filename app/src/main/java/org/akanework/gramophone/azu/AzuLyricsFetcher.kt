/*
 *     阿梓音樂：本機沒有歌詞時，到 LRCLIB（社群歌詞庫，免費、不用帳號）抓同步歌詞。GPL-3.0-or-later。
 *
 *     - 只送「歌名、歌手、專輯、長度」給 lrclib.net，不送任何帳號或裝置資料。
 *     - 抓到的歌詞存在 App 自己的資料夾（azu_lyrics），只給自己看；不寫回音樂檔、不分享。
 *     - 找不到也記下來（7 天內不再問），避免一直打擾對方伺服器。
 */

package org.akanework.gramophone.azu

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.preference.PreferenceManager
import org.akanework.gramophone.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

object AzuLyricsFetcher {

    private const val TAG = "AzuLyrics"
    private const val NOT_FOUND = "#AZU_NOT_FOUND"
    private const val NOT_FOUND_TTL_MS = 7L * 24 * 60 * 60 * 1000
    const val PREF_ENABLED = "azu_fetch_lyrics"
    const val PREF_WIFI_ONLY = "azu_fetch_lyrics_wifi_only"
    /** azu7：自動抓預設關，歌詞頁第一次沒歌詞時問一次；回答過（開或不要）就記下來不再問 */
    const val PREF_ASKED = "azu_fetch_lyrics_asked"

    /** 還沒問過、也還沒開自動抓 → 歌詞頁要顯示「要不要開」 */
    fun shouldAsk(context: Context): Boolean {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        return !prefs.getBoolean(PREF_ASKED, false) && !prefs.getBoolean(PREF_ENABLED, false)
    }

    /** 記下使用者的回答；enable＝true 就順便打開自動抓 */
    fun answerAsk(context: Context, enable: Boolean) {
        val editor = PreferenceManager.getDefaultSharedPreferences(context).edit()
        editor.putBoolean(PREF_ASKED, true)
        if (enable) editor.putBoolean(PREF_ENABLED, true)
        editor.apply()
    }

    /** 沒歌詞時要跟使用者說的原因（azu6，歌詞頁空畫面用） */
    enum class Reason { DISABLED, MISSING_INFO, NO_NETWORK, WIFI_ONLY, NOT_FOUND_ONLINE, UNKNOWN }

    /** 推測這首為什麼沒歌詞（只看設定、網路、快取，不上網）。 */
    fun reason(context: Context, item: MediaItem?): Reason {
        if (item == null) return Reason.UNKNOWN
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val md = item.mediaMetadata
        val title = md.title?.toString()?.trim().orEmpty()
        val artist = md.artist?.toString()?.trim().orEmpty()
        if (title.isEmpty() || artist.isEmpty()) return Reason.MISSING_INFO
        val cache = cacheFileFor(context, title, artist, md.durationMs?.let { (it / 1000).toInt() })
        if (cache.exists() && runCatching { cache.readText() }.getOrNull() == NOT_FOUND) return Reason.NOT_FOUND_ONLINE
        if (!prefs.getBoolean(PREF_ENABLED, false)) return Reason.DISABLED
        if (!hasNetwork(context)) return Reason.NO_NETWORK
        if (prefs.getBoolean(PREF_WIFI_ONLY, false) && !onUnmeteredNetwork(context)) return Reason.WIFI_ONLY
        return Reason.UNKNOWN
    }

    /**
     * 回傳 LRC 文字（有時間標籤的優先，沒有就純文字），找不到或不能抓時回傳 null。在背景執行緒呼叫。
     * force＝使用者按了「上網找一次」：不管自動抓開關、只在 Wi-Fi、7 天內找不到的紀錄，直接查一次。
     */
    fun fetch(context: Context, item: MediaItem?, force: Boolean = false): String? {
        if (item == null) return null
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (!force && !prefs.getBoolean(PREF_ENABLED, false)) return null
        val md = item.mediaMetadata
        val title = md.title?.toString()?.trim().orEmpty()
        val artistRaw = md.artist?.toString()?.trim().orEmpty()
        if (title.isEmpty() || artistRaw.isEmpty()) return null
        val durationSec = md.durationMs?.let { (it / 1000).toInt() }
        val album = md.albumTitle?.toString()?.trim()

        val cacheFile = cacheFileFor(context, title, artistRaw, durationSec)
        if (cacheFile.exists()) {
            val text = cacheFile.readText()
            if (text != NOT_FOUND) return text
            if (!force && System.currentTimeMillis() - cacheFile.lastModified() < NOT_FOUND_TTL_MS) return null
        }
        if (!force && prefs.getBoolean(PREF_WIFI_ONLY, false) && !onUnmeteredNetwork(context)) return null

        val result = try {
            getExact(title, artistRaw, album, durationSec)
                ?: search(title, AzuArtists.split(artistRaw).firstOrNull() ?: artistRaw, durationSec)
        } catch (e: Exception) {
            Log.w(TAG, "抓歌詞失敗（網路？）：${e.javaClass.simpleName}")
            // 使用者按「上網找一次」時要分得出「連不上」和「網路上沒有」，所以丟出去讓呼叫的人知道
            if (force) throw java.io.IOException("lrclib", e)
            return null // 網路錯誤不記成「找不到」，下次再試
        }
        try {
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(result ?: NOT_FOUND)
        } catch (_: Exception) { }
        return result
    }

    private fun getExact(title: String, artist: String, album: String?, durationSec: Int?): String? {
        val q = buildString {
            append("track_name=").append(enc(title))
            append("&artist_name=").append(enc(artist))
            if (!album.isNullOrEmpty()) append("&album_name=").append(enc(album))
            if (durationSec != null && durationSec > 0) append("&duration=").append(durationSec)
        }
        val body = httpGet("https://lrclib.net/api/get?$q") ?: return null
        return pick(JSONObject(body))
    }

    private fun search(title: String, artist: String, durationSec: Int?): String? {
        val body = httpGet("https://lrclib.net/api/search?track_name=${enc(title)}&artist_name=${enc(artist)}")
            ?: return null
        val arr = JSONArray(body)
        var best: JSONObject? = null
        var bestScore = Int.MAX_VALUE
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optBoolean("instrumental")) continue
            val d = o.optDouble("duration", -1.0)
            // 長度差超過 3 秒很可能是別的版本（TV size、Full size），不要
            val diff = if (durationSec != null && d > 0) kotlin.math.abs(d - durationSec).toInt() else 0
            if (durationSec != null && d > 0 && diff > 3) continue
            val score = diff * 10 + if (o.optString("syncedLyrics").isNullOrBlank()) 5 else 0
            if (score < bestScore) { bestScore = score; best = o }
        }
        return best?.let { pick(it) }
    }

    private fun pick(o: JSONObject): String? {
        if (o.optBoolean("instrumental")) return null
        val synced = o.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
        val plain = o.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }
        return synced ?: plain
    }

    private fun httpGet(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8000
            conn.readTimeout = 10000
            // LRCLIB 請客戶端寫清楚是哪個 App；不帶任何個人資料
            conn.setRequestProperty("User-Agent", "AzuMusic/${BuildConfig.VERSION_NAME}")
            conn.setRequestProperty("Accept", "application/json")
            return when (conn.responseCode) {
                200 -> conn.inputStream.bufferedReader().use { it.readText() }
                404 -> null
                else -> throw java.io.IOException("HTTP ${conn.responseCode}")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun hasNetwork(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun onUnmeteredNetwork(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun cacheFileFor(context: Context, title: String, artist: String, durationSec: Int?): File {
        val key = "$title|$artist|${durationSec ?: ""}"
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
            .joinToString("") { "%02x".format(it) }.take(32)
        return File(File(context.filesDir, "azu_lyrics"), "$hash.lrc")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
