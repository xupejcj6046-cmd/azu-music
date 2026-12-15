package org.akanework.gramophone.azu

import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * 阿梓音樂 azu9：播放清單匯入、匯出（M3U）。
 *
 * 只放純邏輯（產生文字、解析、對歌），畫面和存取檔案在 [AzuPlaylistTransfer]。
 * 匯出寫絕對路徑：手機上別的播放器、換手機後同樣路徑都認得；
 * 匯入時先比完整路徑，再用「檔名＋上層資料夾」在手機曲庫裡找，電腦做的清單也能對上。
 */
object AzuPlaylistIO {
    /** 匯入檔大小上限（跟上游讀播放清單一樣 5 MB） */
    const val MAX_BYTES = 5L * 1024L * 1024L

    /** [cueTrack]：CUE 分軌歌的軌號（azu13；一般歌 null），匯出時多寫一行 #AZUCUE:軌號 */
    data class ExportSong(
        val path: String, val title: String?, val artist: String?, val durationMs: Long?,
        val cueTrack: Int? = null,
    )

    private fun oneLine(s: String) = s.replace(Regex("[\\r\\n]+"), " ").trim()

    fun toM3u8(name: String?, songs: List<ExportSong>): String {
        val sb = StringBuilder("#EXTM3U\n")
        if (!name.isNullOrBlank()) sb.append("#PLAYLIST:").append(oneLine(name)).append('\n')
        for (s in songs) {
            val seconds = s.durationMs?.let { (it + 500) / 1000 } ?: -1
            val title = s.title?.let(::oneLine)?.takeIf { it.isNotEmpty() }
                ?: s.path.replace('\\', '/').substringAfterLast('/').substringBeforeLast('.')
            val artist = s.artist?.let(::oneLine)?.takeIf { it.isNotEmpty() }
            // 阿梓音樂 azu13：分軌歌的路徑是整個大檔，前面標第幾軌（別的播放器當註解略過、播整張）
            if (s.cueTrack != null) sb.append(AzuCue.m3uComment(s.cueTrack)).append('\n')
            sb.append("#EXTINF:").append(seconds).append(',')
            if (artist != null) sb.append(artist).append(" - ")
            sb.append(title).append('\n')
            sb.append(s.path).append('\n')
        }
        return sb.toString()
    }

    private val schemeRegex = Regex("^[A-Za-z][A-Za-z0-9+.-]+://.*")

    /** 取出每一首的位置（跳過註解和空行）；file:// 解碼成路徑、Windows 的 \ 換成 / */
    fun parseLocations(text: String): List<String> =
        text.removePrefix("﻿").lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { line ->
                when {
                    line.startsWith("file://", ignoreCase = true) -> {
                        val raw = line.substring("file://".length)
                        val decoded = try {
                            URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
                        } catch (_: IllegalArgumentException) {
                            raw
                        }
                        decoded.replace('\\', '/')
                    }
                    schemeRegex.matches(line) -> line // 網址，之後對不到就略過
                    else -> line.replace('\\', '/')
                }
            }
            .toList()

    /**
     * azu13：每一個位置（跟 [parseLocations] 一一對應）前面有沒有 #AZUCUE:軌號（阿梓音樂自己寫的
     * CUE 分軌標記），有就回軌號，沒有 null。
     */
    fun parseCueTracks(text: String): List<Int?> {
        val out = mutableListOf<Int?>()
        var pending: Int? = null
        for (raw in text.removePrefix("\uFEFF").lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                AzuCue.trackFromComments(listOf(line))?.let { pending = it }
                continue
            }
            out.add(pending)
            pending = null
        }
        return out
    }

    private fun segments(path: String): List<String> {
        val parts = ArrayList<String>()
        for (part in path.split('/')) {
            when (part) {
                "", "." -> continue
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(part.lowercase())
            }
        }
        return parts
    }

    /**
     * 每一個位置對到曲庫裡的哪個檔案（對不到是 null）。
     * 1. 完整路徑一樣 2. 檔名一樣（不分大小寫）；同名很多首時，挑上層資料夾名稱對到最多層的。
     * 同名很多首、又分不出是哪一首（對到的層數一樣多）就不收，寧可算「找不到」也不要放錯歌。
     */
    fun match(locations: List<String>, libraryPaths: Collection<String>): List<String?> {
        val exact = libraryPaths.toHashSet()
        val byName = HashMap<String, MutableList<Pair<String, List<String>>>>()
        for (p in exact) {
            val seg = segments(p)
            val name = seg.lastOrNull() ?: continue
            byName.getOrPut(name) { mutableListOf() }.add(p to seg)
        }
        return locations.map { loc ->
            if (schemeRegex.matches(loc)) return@map null
            if (loc in exact) return@map loc
            val seg = segments(loc)
            val name = seg.lastOrNull() ?: return@map null
            val candidates = byName[name] ?: return@map null
            if (candidates.size == 1) return@map candidates[0].first
            var best: String? = null
            var bestScore = -1
            var tie = false
            for ((path, cs) in candidates) {
                var n = 0
                while (n < seg.size && n < cs.size && seg[seg.size - 1 - n] == cs[cs.size - 1 - n]) n++
                if (n > bestScore) {
                    bestScore = n
                    best = path
                    tie = false
                } else if (n == bestScore) {
                    tie = true
                }
            }
            if (tie) null else best
        }
    }

    private val candidateCharsets = listOf("UTF-8", "Shift_JIS", "Big5", "GBK", "windows-1252")

    private fun strictDecode(bytes: ByteArray, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    /**
     * 電腦上做的 .m3u 常是 Shift_JIS／Big5 等舊編碼（.m3u8 才一定是 UTF-8）。
     * 每種編碼都試著解，挑「對到最多首歌」的；一樣多時照上面的順序（UTF-8 優先）。
     */
    fun decode(bytes: ByteArray, libraryPaths: Collection<String>): String {
        // Windows 匯出的 UTF-16 以 BOM 判斷位元組順序，避免把 NUL 當成檔名的一部分。
        if (bytes.size >= 2) {
            val bom = ((bytes[0].toInt() and 255) shl 8) or (bytes[1].toInt() and 255)
            if (bom == 0xFEFF || bom == 0xFFFE) {
                return strictDecode(bytes, Charsets.UTF_16)
                    ?: throw IllegalArgumentException("UTF-16 播放清單不完整")
            }
        }
        var best: String? = null
        var bestCount = -1
        for (name in candidateCharsets) {
            val cs = try { Charset.forName(name) } catch (_: Exception) { continue }
            val text = strictDecode(bytes, cs) ?: continue
            val count = match(parseLocations(text), libraryPaths).count { it != null }
            if (count > bestCount) {
                best = text
                bestCount = count
            }
        }
        return best ?: String(bytes, Charsets.UTF_8)
    }

    private val badFileChars = Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]")

    private fun safeName(name: String) = badFileChars.replace(name, "_").trim().trim('.')

    /** 匯入的清單名稱：用檔名（去掉副檔名），跟現有清單撞名就加 (2)、(3)… */
    fun uniqueName(fileName: String, exists: (String) -> Boolean): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val stem = if (ext in setOf("m3u", "m3u8", "txt")) fileName.substringBeforeLast('.') else fileName
        val base = safeName(stem).ifEmpty { "播放清單" }
        if (!exists(base)) return base
        var i = 2
        while (exists("$base ($i)")) i++
        return "$base ($i)"
    }

    fun exportFileName(playlistName: String?): String =
        (playlistName?.let(::safeName)?.takeIf { it.isNotEmpty() } ?: "playlist") + ".m3u8"

    /** 檔案大小可以收就回原值，太大回 null */
    fun checkSize(size: Long): Long? = size.takeIf { it <= MAX_BYTES }
}
