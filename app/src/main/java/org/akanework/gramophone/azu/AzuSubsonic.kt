/*
 *     阿梓音樂：Subsonic／OpenSubsonic 串流（Navidrome、Airsonic、Ampache 等自架伺服器）。GPL-3.0-or-later。
 *
 *     - 密碼不存：只存「隨機鹽＋md5(密碼+鹽)」這組 token（Subsonic 標準的 token 登入）。
 *     - 第一版做法：伺服器的歌獨立放在「伺服器」分頁，不混進本機曲庫
 *       （上游很多地方假設歌曲一定是 MediaStore 檔案，混進去容易當機）。
 */

package org.akanework.gramophone.azu

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.core.content.edit
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.preference.PreferenceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import uk.akane.libphonograph.items.EXTRA_ALBUM_ID
import uk.akane.libphonograph.items.Genre
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

object AzuSubsonic {

    private const val TAG = "AzuSubsonic"
    private const val API_VERSION = "1.16.1"
    private const val CLIENT = "AzuMusic"
    const val MEDIA_ID_PREFIX = "Subsonic:"

    const val PREF_URL = "azu_sub_url"
    const val PREF_USER = "azu_sub_user"
    const val PREF_SALT = "azu_sub_salt"
    const val PREF_TOKEN = "azu_sub_token"
    const val PREF_MAX_BITRATE = "azu_sub_max_bitrate" // 0 = 原檔
    private val ALL_KEYS = listOf(PREF_URL, PREF_USER, PREF_SALT, PREF_TOKEN, PREF_MAX_BITRATE)

    /**
     * azu7：伺服器設定（含登入代碼）存在獨立的 azu_server_auth.xml，
     * 備份規則（res/xml/backup_rules.xml、data_extraction_rules.xml）排除這個檔，
     * 登入代碼不會跟著 Android 備份上雲端或搬到新手機。
     */
    const val AUTH_PREFS = "azu_server_auth"

    @Synchronized
    private fun authPrefs(context: Context): android.content.SharedPreferences {
        val auth = context.applicationContext.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE)
        // azu6 以前存在一般設定檔：搬過來、從一般設定檔刪掉（只搬一次）
        val old = PreferenceManager.getDefaultSharedPreferences(context)
        if (ALL_KEYS.any { old.contains(it) }) {
            auth.edit(commit = true) {
                ALL_KEYS.forEach { k ->
                    if (!auth.contains(k)) when (val v = old.all[k]) {
                        is String -> putString(k, v)
                        is Int -> putInt(k, v)
                    }
                }
            }
            old.edit(commit = true) { ALL_KEYS.forEach { remove(it) } }
        }
        return auth
    }

    data class Config(val baseUrl: String, val user: String, val salt: String, val token: String, val maxBitrate: Int)

    sealed class State {
        data object NotConfigured : State()
        data object Loading : State()
        data class Ready(val songCount: Int) : State()
        data class Error(val message: String) : State()
    }

    private val scope = CoroutineScope(Dispatchers.IO)
    private val refreshLock = Mutex()
    private val _albums = MutableStateFlow<List<Genre>>(emptyList())
    /** 伺服器專輯清單（沿用 Genre 型態：id、「專輯 — 歌手」、歌曲）。 */
    val albumsFlow: StateFlow<List<Genre>> = _albums
    private val _state = MutableStateFlow<State>(State.NotConfigured)
    val stateFlow: StateFlow<State> = _state
    @Volatile
    private var songsById: Map<String, MediaItem> = emptyMap()

    fun findSong(mediaId: String): MediaItem? = songsById[mediaId]

    // ---------- 設定 ----------

    fun config(context: Context): Config? {
        val p = authPrefs(context)
        val url = p.getString(PREF_URL, null)?.trim()?.trimEnd('/')
        val user = p.getString(PREF_USER, null)?.trim()
        val salt = p.getString(PREF_SALT, null)
        val token = p.getString(PREF_TOKEN, null)
        if (url.isNullOrEmpty() || user.isNullOrEmpty() || salt.isNullOrEmpty() || token.isNullOrEmpty()) return null
        return Config(url, user, salt, token, p.getInt(PREF_MAX_BITRATE, 0))
    }

    /** 由使用者輸入的密碼算出 token；密碼本身不會被存起來。 */
    fun makeConfig(baseUrl: String, user: String, password: String, maxBitrate: Int): Config {
        val saltBytes = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val salt = saltBytes.joinToString("") { "%02x".format(it) }
        return Config(normalizeUrl(baseUrl), user.trim(), salt, md5(password + salt), maxBitrate)
    }

    fun save(context: Context, c: Config) {
        authPrefs(context).edit {
            putString(PREF_URL, c.baseUrl); putString(PREF_USER, c.user)
            putString(PREF_SALT, c.salt); putString(PREF_TOKEN, c.token)
            putInt(PREF_MAX_BITRATE, c.maxBitrate)
        }
    }

    fun clear(context: Context) {
        authPrefs(context).edit {
            remove(PREF_URL); remove(PREF_USER); remove(PREF_SALT); remove(PREF_TOKEN)
        }
        songsById = emptyMap()
        _albums.value = emptyList()
        _state.value = State.NotConfigured
    }

    fun normalizeUrl(input: String): String {
        var s = input.trim().trimEnd('/')
        if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
        return s
    }

    // ---------- API ----------

    private fun authQuery(c: Config) =
        "u=${enc(c.user)}&t=${c.token}&s=${c.salt}&v=$API_VERSION&c=$CLIENT&f=json"

    fun streamUri(c: Config, songId: String): Uri {
        val br = if (c.maxBitrate > 0) "&maxBitRate=${c.maxBitrate}" else ""
        return Uri.parse("${c.baseUrl}/rest/stream?id=${enc(songId)}&${authQuery(c)}$br")
    }

    /** 測試連線：成功回傳 null，失敗回傳白話錯誤訊息。在背景執行緒呼叫。 */
    fun ping(c: Config): String? = try {
        call(c, "ping", "")
        null
    } catch (e: SubsonicException) {
        e.message
    } catch (e: Exception) {
        "連不上伺服器（${e.javaClass.simpleName}）：請確認網址、手機和伺服器在同一個網路"
    }

    class SubsonicException(message: String) : Exception(message)

    private fun call(c: Config, method: String, params: String): JSONObject {
        val url = "${c.baseUrl}/rest/$method?${authQuery(c)}" + if (params.isNotEmpty()) "&$params" else ""
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8000
            conn.readTimeout = 30000
            conn.setRequestProperty("User-Agent", CLIENT)
            if (conn.responseCode != 200) throw SubsonicException("伺服器回應 HTTP ${conn.responseCode}")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val resp = JSONObject(body).optJSONObject("subsonic-response")
                ?: throw SubsonicException("這不是 Subsonic 伺服器（回應格式不對）")
            if (resp.optString("status") != "ok") {
                val err = resp.optJSONObject("error")
                val code = err?.optInt("code") ?: -1
                throw SubsonicException(
                    when (code) {
                        40 -> "帳號或密碼錯誤"
                        41 -> "這台伺服器不支援 token 登入"
                        else -> "伺服器錯誤 $code：${err?.optString("message")}"
                    }
                )
            }
            return resp
        } finally {
            conn.disconnect()
        }
    }

    // ---------- 曲庫 ----------

    fun refresh(context: Context) {
        val c = config(context.applicationContext)
        if (c == null) {
            _state.value = State.NotConfigured
            return
        }
        scope.launch {
            refreshLock.withLock {
                _state.value = State.Loading
                try {
                    val songs = fetchAllSongs(c)
                    songsById = songs.associateBy { it.mediaId }
                    _albums.value = groupAlbums(songs)
                    _state.value = State.Ready(songs.size)
                } catch (e: Exception) {
                    Log.w(TAG, "讀取伺服器曲庫失敗", e)
                    _state.value = State.Error(e.message ?: e.javaClass.simpleName)
                }
            }
        }
    }

    private fun fetchAllSongs(c: Config): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        val pageSize = 500
        var offset = 0
        while (true) {
            // search3 帶空字串 = 列出全部歌曲（Navidrome、OpenSubsonic 支援）
            val resp = call(c, "search3",
                "query=&songCount=$pageSize&songOffset=$offset&albumCount=0&artistCount=0")
            val arr = resp.optJSONObject("searchResult3")?.optJSONArray("song") ?: break
            for (i in 0 until arr.length()) out.add(toMediaItem(c, arr.getJSONObject(i)))
            if (arr.length() < pageSize) break
            offset += pageSize
            if (offset > 200_000) break // 保險：避免伺服器出錯時無限迴圈
        }
        return out
    }

    private fun toMediaItem(c: Config, o: JSONObject): MediaItem {
        val id = o.getString("id")
        val albumId = o.optString("albumId").takeIf { it.isNotEmpty() }
        val title = AzuText.fixMojibake(o.optString("title").takeIf { it.isNotEmpty() }) ?: id
        val artist = AzuText.fixMojibake(o.optString("artist").takeIf { it.isNotEmpty() })
        val album = AzuText.fixMojibake(o.optString("album").takeIf { it.isNotEmpty() })
        return MediaItem.Builder()
            .setMediaId(MEDIA_ID_PREFIX + id)
            .setUri(streamUri(c, id))
            .setMimeType(o.optString("contentType").takeIf { it.isNotEmpty() })
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .setAlbumArtist(o.optString("albumArtist").takeIf { it.isNotEmpty() } ?: artist)
                    .setGenre(o.optString("genre").takeIf { it.isNotEmpty() })
                    .setTrackNumber(o.optInt("track", 0).takeIf { it > 0 })
                    .setDiscNumber(o.optInt("discNumber", 0).takeIf { it > 0 })
                    .setReleaseYear(o.optInt("year", 0).takeIf { it > 0 })
                    .setDurationMs(o.optLong("duration", 0).takeIf { it > 0 }?.times(1000))
                    .setUserRating(HeartRating(false))
                    .setExtras(Bundle().apply {
                        if (albumId != null) putLong(EXTRA_ALBUM_ID, ("azuSrvAlbum:$albumId").hashCode().toLong())
                    })
                    .build()
            )
            .build()
    }

    private fun groupAlbums(songs: List<MediaItem>): List<Genre> =
        songs.groupBy { (it.mediaMetadata.albumTitle?.toString() ?: "") + "\u0000" + (it.mediaMetadata.albumArtist ?: "") }
            .map { (key, list) ->
                val md = list.first().mediaMetadata
                val name = listOfNotNull(md.albumTitle?.toString(), md.albumArtist?.toString())
                    .joinToString(" — ").ifEmpty { null }
                Genre(
                    ("azuSrvAlbum:$key").hashCode().toLong(),
                    name,
                    list.sortedWith(compareBy({ it.mediaMetadata.discNumber ?: 0 }, { it.mediaMetadata.trackNumber ?: 0 }))
                )
            }

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
