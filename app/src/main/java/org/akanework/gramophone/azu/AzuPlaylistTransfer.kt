package org.akanework.gramophone.azu

import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.media3.common.MediaItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.getFile
import org.akanework.gramophone.ui.MainActivity
import uk.akane.libphonograph.manipulator.ItemManipulator
import uk.akane.libphonograph.manipulator.PlaylistSerializer

/**
 * 阿梓音樂 azu9：播放清單匯入、匯出的畫面流程（用系統的「選檔／存檔」畫面 SAF，不用額外權限）。
 * 一定要在 MainActivity 建立時就建好（registerForActivityResult 的規定）。
 */
class AzuPlaylistTransfer(private val activity: MainActivity) {

    // 待匯出的歌放在 companion（整個 App 程序共用）：選存檔位置時畫面若被重建（轉向、換深色模式），
    // 新的 MainActivity 拿到結果時還找得到。讀寫檔用 App 層級的 scope，畫面關掉也不會寫到一半被取消。

    private val importLauncher =
        activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) import(uri)
        }

    private val exportLauncher =
        activity.registerForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
            val songs = pendingExport
            pendingExport = null
            if (uri != null) {
                if (songs == null) {
                    // 程序被系統收掉過，不知道要匯出哪些歌：把剛建立的空檔刪掉，請使用者再匯出一次
                    val ctx = activity.applicationContext
                    ioScope.launch {
                        try {
                            DocumentsContract.deleteDocument(ctx.contentResolver, uri)
                        } catch (_: Exception) {
                        }
                    }
                    toast(activity.getString(R.string.azu_playlist_export_failed, "-"))
                } else export(uri, songs)
            }
        }

    fun startImport() {
        // 各家檔案管理員給 .m3u／.m3u8 的類型不一樣，多列幾種；選到不是清單的檔會在讀的時候擋掉
        importLauncher.launch(arrayOf(
            "audio/x-mpegurl", "audio/mpegurl", "application/x-mpegurl",
            "application/vnd.apple.mpegurl", "text/plain", "application/octet-stream"
        ))
    }

    fun startExport(playlistName: String?, songs: List<MediaItem>?) {
        if (songs.isNullOrEmpty() || songs.none { it.getFile() != null }) {
            toast(activity.getString(R.string.azu_playlist_export_empty))
            return
        }
        pendingExport = songs
        exportLauncher.launch(AzuPlaylistIO.exportFileName(playlistName))
    }

    private fun toast(msg: String) {
        Toast.makeText(activity.applicationContext, msg, Toast.LENGTH_LONG).show()
    }

    private fun export(uri: Uri, songs: List<MediaItem>) {
        val ctx = activity.applicationContext
        val name = queryName(uri)?.substringBeforeLast('.')
        ioScope.launch {
            val msg = try {
                val list = songs.mapNotNull { s ->
                    val f = s.getFile() ?: return@mapNotNull null
                    AzuPlaylistIO.ExportSong(
                        f.absolutePath, s.mediaMetadata.title?.toString(),
                        s.mediaMetadata.artist?.toString(), s.mediaMetadata.durationMs,
                        AzuCue.parseId(s.mediaId)?.track,
                    )
                }
                val text = AzuPlaylistIO.toM3u8(name, list)
                // 有些存檔位置（雲端硬碟等）不支援 "wt"；檔案剛建立是空的，退回 "w" 一樣
                val os = try {
                    ctx.contentResolver.openOutputStream(uri, "wt")
                } catch (_: Exception) {
                    null
                } ?: ctx.contentResolver.openOutputStream(uri, "w")!!
                os.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                val skipped = songs.size - list.size
                if (skipped > 0) ctx.getString(R.string.azu_playlist_export_skipped, list.size, skipped)
                else ctx.getString(R.string.azu_playlist_export_done, list.size)
            } catch (e: Exception) {
                Log.e(TAG, "export failed", e)
                ctx.getString(R.string.azu_playlist_export_failed, e.javaClass.simpleName)
            }
            withContext(Dispatchers.Main) { toast(ctx, msg) }
        }
    }

    private fun queryName(uri: Uri): String? = try {
        activity.applicationContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    } catch (_: Exception) {
        null
    }

    private fun querySize(uri: Uri): Long? = try {
        activity.applicationContext.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
    } catch (_: Exception) {
        null
    }

    private fun import(uri: Uri) {
        val ctx = activity.applicationContext
        val reader = activity.reader
        ioScope.launch {
            val msg = try {
                val size = querySize(uri)
                if (size != null && AzuPlaylistIO.checkSize(size) == null) {
                    ctx.getString(R.string.azu_playlist_too_big)
                } else {
                    // 大小查不到時邊讀邊數，超過上限就停
                    val bytes = ctx.contentResolver.openInputStream(uri)!!.use { ins ->
                        val buf = ByteArray(64 * 1024)
                        val out = java.io.ByteArrayOutputStream()
                        while (true) {
                            val n = ins.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            if (out.size() > AzuPlaylistIO.MAX_BYTES) break
                        }
                        out.toByteArray()
                    }
                    if (bytes.size > AzuPlaylistIO.MAX_BYTES) {
                        ctx.getString(R.string.azu_playlist_too_big)
                    } else {
                        importBytes(ctx, bytes, queryName(uri) ?: "playlist.m3u", reader)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "import failed", e)
                ctx.getString(R.string.azu_playlist_import_failed, e.javaClass.simpleName)
            }
            withContext(Dispatchers.Main) { toast(ctx, msg) }
        }
    }

    private suspend fun importBytes(
        ctx: android.content.Context, bytes: ByteArray, fileName: String,
        reader: uk.akane.libphonograph.reader.FlowReader
    ): String {
        val pathMap = reader.pathMapFlow.first()
        // pathMap 裡還有分軌歌用的鍵（不是檔案路徑），比對檔名時不算
        val paths = pathMap.keys.filterNot { AzuCue.isPathKey(it) }
        val text = AzuPlaylistIO.decode(bytes, paths)
        val locations = AzuPlaylistIO.parseLocations(text)
        val cueTracks = AzuPlaylistIO.parseCueTracks(text)
        val matched = AzuPlaylistIO.match(locations, paths)
        val entries = matched.mapIndexedNotNull { i, p ->
            p?.let { cueTracks.getOrNull(i)?.let { t -> pathMap[AzuCue.pathKey(p, t)] } ?: pathMap[p] }
                ?.let { PlaylistSerializer.Entry.ofMediaItem(it) }
        }
        if (entries.isEmpty()) return ctx.getString(R.string.azu_playlist_import_none)
        val titles = reader.playlistListFlow.first().mapNotNull { it.title }.toSet()
        val name = AzuPlaylistIO.uniqueName(fileName) {
            it in titles || ItemManipulator.getDefaultPlaylistFile(it).exists()
        }
        val path = ItemManipulator.getDefaultPlaylistFile(name)
        val uri = ItemManipulator.createPlaylist(ctx, path)
        ItemManipulator.setPlaylistContent(
            ctx, uri, PlaylistSerializer.Playlist.create().copy(entries = entries), true
        )
        val missing = locations.size - entries.size
        return if (missing > 0) ctx.getString(R.string.azu_playlist_import_missing, name, entries.size, missing)
        else ctx.getString(R.string.azu_playlist_import_done, name, entries.size)
    }

    companion object {
        private const val TAG = "AzuPlaylistTransfer"

        @Volatile
        private var pendingExport: List<MediaItem>? = null

        private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private fun toast(ctx: android.content.Context, msg: String) {
            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
        }
    }
}
