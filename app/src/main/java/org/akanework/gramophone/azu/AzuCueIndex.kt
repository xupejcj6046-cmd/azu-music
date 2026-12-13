package org.akanework.gramophone.azu

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.edit
import androidx.media3.common.MediaItem
import androidx.preference.PreferenceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.akanework.gramophone.logic.getFile
import org.akanework.gramophone.logic.gramophoneApplication
import org.akanework.gramophone.logic.toMediaStoreId
import org.json.JSONArray
import org.json.JSONObject
import uk.akane.libphonograph.items.EXTRA_ALBUM_ID
import uk.akane.libphonograph.items.EXTRA_ARTIST_ID
import uk.akane.libphonograph.reader.azuArtistId
import java.io.File
import java.util.ArrayDeque

/**
 * 阿梓音樂 azu12：CUE 分軌的 Android 部分。
 *
 * 系統媒體庫把 .cue 當一般檔案，App 只有「存取音樂」權限時讀不到，所以請使用者用系統的
 * 「選擇資料夾」畫面選一次放音樂的資料夾（唯讀、持久授權），App 只在那些資料夾裡找 .cue。
 * 找到的結果存在 files/azu_cue_index.json；曲庫讀取（Reader）只用記憶體裡的結果，不會每次都去走資料夾。
 */
object AzuCueIndex {

    private const val TAG = "AzuCue"
    const val PREF_TREES = "azu_cue_trees"
    private const val PREF_LAST_SCAN = "azu_cue_last_scan"
    private const val INDEX_FILE = "azu_cue_index.json"
    private const val INDEX_VERSION = 1
    private const val MAX_DEPTH = 12
    private const val MAX_FOLDERS = 5000
    // 啟動時重找的間隔：新複製進來的 CUE 專輯不用等太久；只列資料夾、讀 .cue，在背景跑
    private const val RESCAN_AFTER_MS = 30L * 60 * 1000
    const val EXTRA_CUE = "AzuCue"

    /** 一個大音檔對到的 CUE（只存拆軌要的東西；起訖在讀曲庫時照音檔長度算） */
    data class Entry(
        val cueName: String,
        val album: String?,
        val performer: String?,
        val songwriter: String?,
        val genre: String?,
        val year: Int?,
        val disc: Int?,
        val file: AzuCue.CueFile,
        /** 從哪個授權資料夾找到的（掃描沒跑完時，用來決定舊結果要不要留） */
        val tree: String = "",
    )

    data class Snapshot(
        val byId: Map<Long, Entry>,
        val byPath: Map<String, Entry>,
        val cueCount: Int,
        val unreadableTrees: Int,
    ) {
        companion object {
            val EMPTY = Snapshot(emptyMap(), emptyMap(), 0, 0)
        }
    }

    @Volatile
    private var snapshot: Snapshot? = null
    private val scanMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ---------------- 資料夾授權 ----------------

    fun trees(context: Context): List<Uri> =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getStringSet(PREF_TREES, emptySet())!!.sorted().map { Uri.parse(it) }

    fun pickIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
    )

    /** 使用者選好資料夾：只接受手機儲存空間的資料夾。回傳 false＝不支援（雲端之類） */
    fun addTree(context: Context, tree: Uri, then: (() -> Unit)? = null): Boolean {
        if (tree.authority != "com.android.externalstorage.documents") return false
        try {
            context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            Log.w(TAG, "takePersistableUriPermission failed", e)
            return false
        }
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit { putStringSet(PREF_TREES, prefs.getStringSet(PREF_TREES, emptySet())!! + tree.toString()) }
        rescan(context, force = true, then)
        return true
    }

    fun removeTree(context: Context, tree: Uri, then: (() -> Unit)? = null) {
        try {
            context.contentResolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
        }
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit { putStringSet(PREF_TREES, prefs.getStringSet(PREF_TREES, emptySet())!! - tree.toString()) }
        rescan(context, force = true, then)
    }

    /** 給設定頁顯示：「Music」「SD 卡/Anime」 */
    fun treeLabel(tree: Uri): String {
        val docId = try { DocumentsContract.getTreeDocumentId(tree) } catch (_: Exception) { return tree.toString() }
        val vol = docId.substringBefore(':')
        val path = docId.substringAfter(':', "")
        return if (vol == "primary") path.ifEmpty { "/" } else "$vol/${path}"
    }

    // ---------------- 給 Reader 用 ----------------

    fun current(context: Context): Snapshot {
        snapshot?.let { return it }
        synchronized(this) {
            snapshot?.let { return it }
            val s = try { load(context) } catch (e: Exception) {
                Log.w(TAG, "load index failed", e); Snapshot.EMPTY
            }
            snapshot = s
            return s
        }
    }

    /**
     * 讀曲庫時每首歌問一次：這個大檔有 CUE 而且拆得開 → 回傳拆好的每一首，不然回 null。
     * [song] 是 Reader 剛建好的原本那首（MediaStore 的歌）。
     */
    fun tracksFor(context: Context, mediaStoreId: Long, path: String, song: MediaItem, durationMs: Long?): List<MediaItem>? {
        val snap = current(context)
        if (snap.byId.isEmpty() && snap.byPath.isEmpty()) return null
        val entry = snap.byId[mediaStoreId] ?: snap.byPath[path] ?: return null
        val parts = AzuCue.split(entry.file, durationMs) ?: return null
        val albumId = albumIdOf(path, entry)
        return parts.map { buildTrack(song, mediaStoreId, entry, it, durationMs, albumId) }
    }

    /**
     * 分軌歌自己的專輯 id：照「資料夾＋CUE 的專輯名（沒有就用 CUE 檔名）」算。
     * 不用系統的專輯 id：沒有專輯標籤的大檔放在同一個資料夾時，系統會給同一個 id，好幾張原聲帶就併成一張。
     * 用 62 位元的雜湊（不用 32 位元的 hashCode，免得兩張撞在一起），再加上第 62 位元，跟系統的專輯 id（小的正整數）不會撞到。
     */
    fun albumIdOf(path: String, e: Entry): Long {
        val folder = path.substringBeforeLast('/', "")
        val key = "$folder\u0000${e.album ?: e.cueName}"
        val h = java.util.UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8)).mostSignificantBits
        return (1L shl 62) or (h and ((1L shl 62) - 1))
    }

    private fun buildTrack(song: MediaItem, msId: Long, e: Entry, p: AzuCue.Part, durationMs: Long?, albumId: Long): MediaItem {
        val md = song.mediaMetadata
        val artist = p.performer ?: e.performer ?: md.artist?.toString()
        val names = AzuArtists.split(artist)
        val extras = Bundle(md.extras ?: Bundle()).apply {
            putBoolean(EXTRA_CUE, true)
            putLong(EXTRA_ALBUM_ID, albumId)
            names.firstOrNull()?.let { putLong(EXTRA_ARTIST_ID, azuArtistId(it)) }
        }
        val dur = when {
            p.endMs >= 0 -> p.endMs - p.startMs
            durationMs != null && durationMs > p.startMs -> durationMs - p.startMs
            else -> null
        }
        val clip = MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(p.startMs)
            .apply { if (p.endMs >= 0) setEndPositionMs(p.endMs) }
            .build()
        return song.buildUpon()
            .setMediaId(AzuCue.mediaIdOf(msId, p.number))
            .setClippingConfiguration(clip)
            .setMediaMetadata(
                md.buildUpon()
                    .setTitle(p.title ?: "Track %02d".format(p.number))
                    .setArtist(artist)
                    .setAlbumTitle(e.album ?: md.albumTitle)
                    .setAlbumArtist(e.performer ?: md.albumArtist)
                    .setComposer(p.songwriter ?: e.songwriter ?: md.composer)
                    .setGenre(e.genre ?: md.genre)
                    .setReleaseYear(e.year ?: md.releaseYear)
                    .setTrackNumber(p.number)
                    .setDiscNumber(e.disc ?: md.discNumber)
                    .setDurationMs(dur)
                    .setExtras(extras)
                    .build()
            ).build()
    }

    /**
     * 刪除專輯／歌手時要刪哪些檔：一般歌照原樣；分軌歌換成大檔，但只有那個大檔的分軌
     * 「全部」都在 [selected] 裡才刪（不然刪一位 OP 歌手就把整張原聲帶刪掉）。
     * 回傳（要刪的檔和 MediaStore id、因此沒刪的大檔數）。
     */
    fun filesToDelete(selected: List<MediaItem>, library: List<MediaItem>): Pair<List<Pair<File, Long>>, Int> {
        val plain = selected.filterNot { AzuCue.isCueId(it.mediaId) }
            .mapNotNull { s -> s.getFile()?.let { f -> s.mediaId.toMediaStoreId()?.let { f to it } } }
        val cueSel = selected.filter { AzuCue.isCueId(it.mediaId) }
            .groupBy { AzuCue.mediaStoreIdOf(it.mediaId) }
        val libCount = library.filter { AzuCue.isCueId(it.mediaId) }
            .groupingBy { AzuCue.mediaStoreIdOf(it.mediaId) }.eachCount()
        var skipped = 0
        val big = cueSel.mapNotNull { (id, tracks) ->
            if (id == null) return@mapNotNull null
            val all = tracks.map { it.mediaId }.distinct().size >= (libCount[id] ?: 0)
            if (!all) { skipped++; return@mapNotNull null }
            tracks.first().getFile()?.let { it to id }
        }
        return (plain + big).distinctBy { it.second } to skipped
    }

    /** 分軌歌（從 mediaId 看，不靠 extras：播放佇列還原的項目沒有 extras） */
    fun isCueTrack(item: MediaItem?) = AzuCue.isCueId(item?.mediaId)

    /**
     * 分軌歌現在的起訖（照目前的 .cue 算）。找不到這張 CUE、或這一軌不見了，就用 azu12 舊 id 裡帶的時間；
     * 都沒有回 null。
     */
    fun partOf(context: Context, id: AzuCue.CueId, path: String?): Pair<Long, Long>? {
        val snap = current(context)
        val entry = snap.byId[id.mediaStoreId] ?: path?.let { snap.byPath[it] }
        // 不知道大檔長度（佇列還原時沒有）→ 不丟「開頭超過檔尾」的軌；中間的軌起訖跟讀曲庫時一樣
        val part = entry?.let { AzuCue.split(it.file, null) }?.find { it.number == id.track }
        if (part != null) return part.startMs to part.endMs
        val start = id.legacyStartMs ?: return null
        return start to (id.legacyEndMs ?: -1L)
    }

    /**
     * 保證分軌歌帶著目前的剪輯設定、用新格式的 mediaId：播放佇列還原、外部控制（Android Auto 等）
     * 加進來的項目可能沒有剪輯，或是 azu12 存下來的舊 id、舊時間。一般歌原樣回傳。
     * 找不到起訖（CUE 資料夾被移除了）就不剪：整個大檔照樣能播，不會播到別的歌。
     */
    fun ensureClipping(context: Context, item: MediaItem): MediaItem {
        val id = AzuCue.parseId(item.mediaId) ?: return item
        val newId = AzuCue.mediaIdOf(id.mediaStoreId, id.track)
        val (startMs, endMs) = partOf(context, id, item.getFile()?.path)
            ?: return if (item.mediaId == newId) item else item.buildUpon().setMediaId(newId).build()
        val c = item.clippingConfiguration
        val wantEndUs = if (endMs >= 0) endMs * 1000 else Long.MIN_VALUE
        // 改過 .cue 時間後，存檔裡的長度是舊的；播放器還沒準備好前畫面會先顯示它，一起換掉
        val wantDurMs = if (endMs >= 0) endMs - startMs else item.mediaMetadata.durationMs
        if (item.mediaId == newId && c.startPositionMs == startMs && c.endPositionUs == wantEndUs
            && item.mediaMetadata.durationMs == wantDurMs) return item
        return item.buildUpon().setMediaId(newId).setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(startMs)
                .apply { if (endMs >= 0) setEndPositionMs(endMs) }
                .build()
        ).setMediaMetadata(item.mediaMetadata.buildUpon().setDurationMs(wantDurMs).build()).build()
    }

    // ---------------- 掃描 ----------------

    /** 首頁 onStart 時呼叫：上次掃描超過 30 分鐘（RESCAN_AFTER_MS）才重掃 */
    fun maybeRescanOnStart(context: Context) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (trees(context).isEmpty()) return
        val last = prefs.getLong(PREF_LAST_SCAN, 0)
        val now = System.currentTimeMillis()
        if (now - last in 0..RESCAN_AFTER_MS) return
        rescan(context, force = false)
    }

    /** 背景重找 CUE；結果跟上次不同才讓曲庫重讀。[then] 在背景執行緒呼叫（給設定頁更新說明）。 */
    fun rescan(context: Context, force: Boolean, then: (() -> Unit)? = null) {
        val app = context.applicationContext
        scope.launch {
            var changed = false
            scanMutex.withLock {
                val old = current(app)
                val (scanned, complete) = try { scan(app) } catch (e: Exception) {
                    Log.e(TAG, "scan failed", e); return@withLock
                }
                // 沒掃完（資料夾太多、某個資料夾讀失敗）：還在授權清單裡的舊結果先留著，
                // 不然一次讀取失敗就讓整張原聲帶變回大檔
                val snap = if (complete) scanned
                    else mergeKeepingOld(scanned, old, trees(app).map { it.toString() }.toSet())
                val json = toJson(snap)
                PreferenceManager.getDefaultSharedPreferences(app).edit {
                    putLong(PREF_LAST_SCAN, System.currentTimeMillis())
                }
                changed = snap.byId != old.byId || snap.byPath != old.byPath
                if (changed || force) {
                    save(app, json)
                    snapshot = snap
                }
            }
            then?.invoke()
            // 曲庫重讀放在鎖外、最後才做：曲庫畫面不在前景時 refresh() 會一直等到回前景才讀完，
            // 不能讓它卡住下一次掃描和設定頁的說明
            if (changed) {
                Log.i(TAG, "index changed, reloading library")
                try { app.gramophoneApplication.reader.refresh() } catch (e: Exception) {
                    Log.w(TAG, "reader refresh failed", e)
                }
            }
        }
    }

    private class Child(val docId: String, val name: String, val isDir: Boolean, val size: Long)

    private fun listChildren(context: Context, tree: Uri, docId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val out = mutableListOf<Child>()
        context.contentResolver.query(
            uri, arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
            ), null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                val isDir = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                val size = if (c.isNull(3)) -1L else c.getLong(3)
                out.add(Child(id, name, isDir, size))
            }
        }
        return out
    }

    private fun mergeKeepingOld(new: Snapshot, old: Snapshot, liveTrees: Set<String>): Snapshot {
        val byId = LinkedHashMap(new.byId)
        val byPath = LinkedHashMap(new.byPath)
        for ((k, v) in old.byId) if (v.tree in liveTrees && !byId.containsKey(k)) byId[k] = v
        for ((k, v) in old.byPath) if (v.tree in liveTrees && !byPath.containsKey(k)) byPath[k] = v
        return new.copy(byId = byId, byPath = byPath)
    }

    /** 回傳（掃到的結果、有沒有完整掃完） */
    private fun scan(context: Context): Pair<Snapshot, Boolean> {
        val byId = LinkedHashMap<Long, Entry>()
        val byPath = LinkedHashMap<String, Entry>()
        var complete = true
        var cueCount = 0
        var unreadable = 0
        var folders = 0
        for (tree in trees(context)) {
            val rootId = try { DocumentsContract.getTreeDocumentId(tree) } catch (_: Exception) {
                unreadable++; complete = false; continue
            }
            val queue = ArrayDeque<Pair<String, Int>>()
            queue.add(rootId to 0)
            var treeOk = false
            while (queue.isNotEmpty()) {
                if (folders >= MAX_FOLDERS) {
                    Log.w(TAG, "folder limit reached ($MAX_FOLDERS), stop scanning")
                    complete = false
                    break
                }
                val (dirId, depth) = queue.removeFirst()
                folders++
                val children = try { listChildren(context, tree, dirId) } catch (e: Exception) {
                    Log.w(TAG, "list failed: $dirId", e); complete = false; continue
                }
                treeOk = true
                val names = children.filter { !it.isDir }.map { it.name }
                for (ch in children.sortedBy { it.name.lowercase() }) {
                    if (ch.isDir) {
                        if (!ch.name.startsWith('.') && depth < MAX_DEPTH) queue.add(ch.docId to depth + 1)
                        continue
                    }
                    if (!ch.name.endsWith(".cue", ignoreCase = true)) continue
                    if (ch.size > AzuCue.MAX_CUE_BYTES) continue
                    val bytes = try {
                        context.contentResolver.openInputStream(
                            DocumentsContract.buildDocumentUriUsingTree(tree, ch.docId)
                        )?.use { readLimited(it) }
                    } catch (e: Exception) {
                        Log.w(TAG, "read failed: ${ch.name}", e); null
                    } ?: continue
                    cueCount++
                    // 編碼判斷只看「FILE 的檔名（或同主檔名）找得到」，不用「跟 CUE 同名」那條，
                    // 不然每種解法都算對到，分不出來
                    val text = AzuCue.decode(bytes) { n -> AzuCue.resolveFile(n, "", false, names) != null }
                    val sheet = AzuCue.parse(text)
                    val single = sheet.files.size == 1
                    for (f in sheet.files) {
                        if (f.tracks.size < 2) continue
                        val audioName = AzuCue.resolveFile(f.name, ch.name, single, names) ?: continue
                        val audio = children.first { !it.isDir && it.name == audioName }
                        val entry = Entry(ch.name, sheet.title, sheet.performer, sheet.songwriter,
                            sheet.genre, sheet.year, sheet.disc, f, tree.toString())
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, audio.docId)
                        val msId = mediaStoreIdOf(context, docUri)
                        if (msId != null) {
                            if (byId.containsKey(msId)) continue // 同一個大檔被好幾份 CUE 指到：取檔名排序第一份
                            byId[msId] = entry
                        } else {
                            val path = legacyPathOf(audio.docId) ?: continue
                            if (byPath.containsKey(path)) continue
                            byPath[path] = entry
                        }
                    }
                }
            }
            if (!treeOk) { unreadable++; complete = false }
        }
        return Snapshot(byId, byPath, cueCount, unreadable) to complete
    }

    private fun toJson(snap: Snapshot): String {
        val raw = JSONArray()
        for ((id, e) in snap.byId) raw.put(entryToJson(e).put("id", id))
        for ((path, e) in snap.byPath) raw.put(entryToJson(e).put("path", path))
        return JSONObject()
            .put("v", INDEX_VERSION)
            .put("cueCount", snap.cueCount)
            .put("unreadable", snap.unreadableTrees)
            .put("entries", raw)
            .toString()
    }

    private fun readLimited(input: java.io.InputStream): ByteArray? {
        val buf = java.io.ByteArrayOutputStream()
        val tmp = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(tmp)
            if (n < 0) break
            total += n
            if (total > AzuCue.MAX_CUE_BYTES) return null
            buf.write(tmp, 0, n)
        }
        return buf.toByteArray()
    }

    /** Android 10 以上：用系統的對照功能把資料夾裡的檔換成媒體庫 id（不猜路徑） */
    private fun mediaStoreIdOf(context: Context, docUri: Uri): Long? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            MediaStore.getMediaUri(context, docUri)?.let { ContentUris.parseId(it) }?.takeIf { it >= 0 }
        } catch (e: Exception) {
            Log.w(TAG, "getMediaUri failed: $docUri", e); null
        }
    }

    /**
     * 外部儲存空間的資料夾 id（primary:Music/x）→ 路徑。Android 9 以下一律用它；
     * Android 10 以上是備援：檔案剛複製進來、系統媒體庫還沒收錄時 getMediaUri 會失敗，
     * 先記路徑，之後曲庫讀到這個檔時用路徑對得上。
     */
    private fun legacyPathOf(docId: String): String? {
        val vol = docId.substringBefore(':', "")
        val rel = docId.substringAfter(':', "")
        if (vol.isEmpty()) return null
        @Suppress("DEPRECATION")
        val root = if (vol == "primary") android.os.Environment.getExternalStorageDirectory().absolutePath
        else "/storage/$vol"
        return if (rel.isEmpty()) root else "$root/$rel"
    }

    // ---------------- 存讀 ----------------

    private fun entryToJson(e: Entry): JSONObject {
        val tracks = JSONArray()
        for (t in e.file.tracks) {
            tracks.put(JSONObject()
                .put("n", t.number)
                .putOpt("title", t.title)
                .putOpt("perf", t.performer)
                .putOpt("writer", t.songwriter)
                .putOpt("i0", t.index00Ms)
                .putOpt("i1", t.index01Ms))
        }
        return JSONObject()
            .put("cue", e.cueName)
            .putOpt("album", e.album)
            .putOpt("perf", e.performer)
            .putOpt("writer", e.songwriter)
            .putOpt("genre", e.genre)
            .putOpt("year", e.year)
            .putOpt("disc", e.disc)
            .put("file", e.file.name)
            .put("tree", e.tree)
            .put("tracks", tracks)
    }

    private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k)
    private fun JSONObject.int(k: String): Int? = if (isNull(k)) null else optInt(k)
    private fun JSONObject.long(k: String): Long? = if (isNull(k)) null else optLong(k)

    private fun entryFromJson(o: JSONObject): Entry {
        val arr = o.getJSONArray("tracks")
        val tracks = (0 until arr.length()).map { i ->
            val t = arr.getJSONObject(i)
            AzuCue.Track(t.getInt("n"), t.str("title"), t.str("perf"), t.str("writer"), t.long("i0"), t.long("i1"))
        }
        return Entry(o.getString("cue"), o.str("album"), o.str("perf"), o.str("writer"),
            o.str("genre"), o.int("year"), o.int("disc"), AzuCue.CueFile(o.getString("file"), tracks),
            o.optString("tree", ""))
    }

    private fun indexFile(context: Context) = File(context.filesDir, INDEX_FILE)

    private fun load(context: Context): Snapshot {
        val f = indexFile(context)
        if (!f.exists() || trees(context).isEmpty()) return Snapshot.EMPTY
        val o = JSONObject(f.readText())
        if (o.optInt("v") != INDEX_VERSION) return Snapshot.EMPTY
        val byId = LinkedHashMap<Long, Entry>()
        val byPath = LinkedHashMap<String, Entry>()
        val arr = o.getJSONArray("entries")
        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i)
            val entry = try { entryFromJson(e) } catch (_: Exception) { continue }
            if (e.has("id")) byId[e.getLong("id")] = entry
            else e.str("path")?.let { byPath[it] = entry }
        }
        return Snapshot(byId, byPath, o.optInt("cueCount"), o.optInt("unreadable"))
    }

    /** 先寫暫存檔再改名，避免寫到一半 App 被關掉留下壞檔 */
    private fun save(context: Context, json: String) {
        val f = indexFile(context)
        val tmp = File(f.parentFile, "$INDEX_FILE.tmp")
        tmp.writeText(json)
        if (!tmp.renameTo(f)) {
            f.delete()
            tmp.renameTo(f)
        }
    }
}
