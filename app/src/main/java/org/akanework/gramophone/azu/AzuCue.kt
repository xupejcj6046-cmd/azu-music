package org.akanework.gramophone.azu

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import kotlin.math.roundToLong

/**
 * 阿梓音樂 azu12：CUE 分軌（一個大音檔＋一個 .cue）的純邏輯部分，不碰 Android，方便單元測試。
 * 解析 .cue、判斷編碼、把 FILE 對到資料夾裡的音檔、算出每一首的起訖時間、mediaId 編解碼。
 * 讀資料夾、建 MediaItem 在 [AzuCueIndex]。
 */
object AzuCue {

    const val MEDIA_ID_PREFIX = "AzuCue:"

    /** 單一 .cue 檔大小上限（正常的不到 10 KB） */
    const val MAX_CUE_BYTES = 512 * 1024

    data class Sheet(
        val title: String?,
        val performer: String?,
        val songwriter: String?,
        val genre: String?,
        val year: Int?,
        val disc: Int?,
        val files: List<CueFile>,
    )

    data class CueFile(val name: String, val tracks: List<Track>)

    data class Track(
        val number: Int,
        val title: String?,
        val performer: String?,
        val songwriter: String?,
        val index00Ms: Long?,
        val index01Ms: Long?,
    )

    /** 拆好的一首：endMs = -1 表示播到檔尾 */
    data class Part(
        val number: Int,
        val title: String?,
        val performer: String?,
        val songwriter: String?,
        val startMs: Long,
        val endMs: Long,
    )

    /**
     * 分軌歌的身分：大檔的 MediaStore id＋軌號。
     * [legacyStartMs]／[legacyEndMs] 只有 azu12 的舊 id（裡面帶起訖時間）才有；新的 id 不帶時間，
     * 起訖一律照目前的 .cue 算，所以改了 .cue 的時間，播放紀錄、最愛、清單都還對得回來（azu13）。
     */
    data class CueId(
        val mediaStoreId: Long,
        val track: Int,
        val legacyStartMs: Long? = null,
        val legacyEndMs: Long? = null,
    )

    // ---------------- mediaId ----------------

    fun mediaIdOf(mediaStoreId: Long, track: Int) = "$MEDIA_ID_PREFIX$mediaStoreId:$track"

    fun isCueId(mediaId: String?) = mediaId?.startsWith(MEDIA_ID_PREFIX) == true

    /** 格式不對回 null（呼叫的地方就當一般歌、不剪）。新格式「id:軌號」、azu12 舊格式「id:軌號:起:訖」都認得 */
    fun parseId(mediaId: String?): CueId? {
        if (!isCueId(mediaId)) return null
        val p = mediaId!!.substring(MEDIA_ID_PREFIX.length).split(':')
        if (p.size != 2 && p.size != 4) return null
        val id = p[0].toLongOrNull() ?: return null
        val track = p[1].toIntOrNull() ?: return null
        if (p.size == 2) return CueId(id, track)
        val start = p[2].toLongOrNull() ?: return null
        val end = p[3].toLongOrNull() ?: return null
        if (start < 0 || (end != -1L && end <= start)) return null
        return CueId(id, track, start, end)
    }

    /** azu12 的舊 id 換成新格式；新格式、一般歌、壞掉的 id 原樣回傳 */
    fun canonicalId(mediaId: String): String =
        parseId(mediaId)?.let { mediaIdOf(it.mediaStoreId, it.track) } ?: mediaId

    // ---------------- 播放清單 ----------------

    /**
     * 分軌歌在 M3U 裡的寫法：路徑照樣寫大檔（別的播放器會播整張），前面加一行這個註解標明第幾軌，
     * 阿梓音樂讀回來時用「路徑＋軌號」對回分軌。
     */
    const val M3U_TAG = "#AZUCUE:"

    fun m3uComment(track: Int) = "$M3U_TAG$track"

    /** 從一首歌的附帶註解找出軌號；沒有（一般歌）回 null */
    fun trackFromComments(comments: List<String>?): Int? =
        comments?.firstNotNullOfOrNull { c ->
            c.trim().takeIf { it.startsWith(M3U_TAG) }?.substring(M3U_TAG.length)?.trim()?.toIntOrNull()
        }

    /** 曲庫 pathMap 裡分軌歌用的鍵（「\u0000」不會出現在真的路徑裡，跟一般歌的路徑不會撞） */
    fun pathKey(path: String, track: Int) = "$path\u0000$track"

    fun isPathKey(key: String) = key.indexOf('\u0000') >= 0

    /** 分軌歌 → 大檔的 MediaStore id；一般歌照原本規則（MediaStore:123） */
    fun mediaStoreIdOf(mediaId: String?): Long? {
        parseId(mediaId)?.let { return it.mediaStoreId }
        if (mediaId?.startsWith("MediaStore:") == true)
            return mediaId.substring("MediaStore:".length).toLongOrNull()
        return null
    }

    // ---------------- 解析 ----------------

    /** mm:ss:ff（ff 是 1/75 秒），分鐘可以超過 99 */
    fun parseTime(s: String): Long? {
        val p = s.trim().split(':')
        if (p.size != 3) return null
        val m = p[0].toLongOrNull() ?: return null
        val sec = p[1].toLongOrNull() ?: return null
        val f = p[2].toLongOrNull() ?: return null
        if (m < 0 || sec !in 0..59 || f !in 0..74) return null
        return (m * 60 + sec) * 1000 + (f * 1000.0 / 75.0).roundToLong()
    }

    /** 把一行拆成指令和參數；雙引號裡的空白不拆 */
    private fun tokenize(line: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        val n = line.length
        while (i < n) {
            while (i < n && line[i].isWhitespace()) i++
            if (i >= n) break
            if (line[i] == '"') {
                val end = line.indexOf('"', i + 1)
                if (end < 0) {
                    out.add(line.substring(i + 1)); break
                }
                out.add(line.substring(i + 1, end))
                i = end + 1
            } else {
                val start = i
                while (i < n && !line[i].isWhitespace()) i++
                out.add(line.substring(start, i))
            }
        }
        return out
    }

    /** 指令後面的值：有引號就是引號裡那段；沒加引號、中間有空白（TITLE Track Two）就整行剩下的 */
    private fun rest(tok: List<String>): String? =
        if (tok.size > 2) tok.drop(1).joinToString(" ") else tok.getOrNull(1)

    private fun clean(s: String?): String? =
        s?.trim()?.takeIf { it.isNotEmpty() }?.let { AzuText.fixMojibake(it) ?: it }

    fun parse(text: String): Sheet {
        var title: String? = null
        var performer: String? = null
        var songwriter: String? = null
        var genre: String? = null
        var year: Int? = null
        var disc: Int? = null
        val files = mutableListOf<CueFile>()
        var curFileName: String? = null
        var curTracks = mutableListOf<Track>()
        // 目前這首（TRACK 之後的 TITLE、PERFORMER、INDEX 都屬於它）
        var tNum = -1
        var tAudio = false
        var tTitle: String? = null
        var tPerf: String? = null
        var tWriter: String? = null
        var t00: Long? = null
        var t01: Long? = null

        fun endTrack() {
            if (tNum >= 0 && tAudio && curFileName != null)
                curTracks.add(Track(tNum, clean(tTitle), clean(tPerf), clean(tWriter), t00, t01))
            tNum = -1; tAudio = false; tTitle = null; tPerf = null; tWriter = null; t00 = null; t01 = null
        }

        fun endFile() {
            endTrack()
            curFileName?.let { files.add(CueFile(it, curTracks)) }
            curFileName = null
            curTracks = mutableListOf()
        }

        for (raw in text.lineSequence()) {
            val tok = tokenize(raw)
            if (tok.isEmpty()) continue
            val inTrack = tNum >= 0
            when (tok[0].uppercase()) {
                "FILE" -> {
                    endFile()
                    curFileName = tok.getOrNull(1)?.takeIf { it.isNotBlank() }
                }
                "TRACK" -> {
                    endTrack()
                    tNum = tok.getOrNull(1)?.toIntOrNull() ?: -1
                    tAudio = tok.getOrNull(2)?.equals("AUDIO", ignoreCase = true) ?: true
                }
                "TITLE" -> if (inTrack) tTitle = rest(tok) else title = clean(rest(tok))
                "PERFORMER" -> if (inTrack) tPerf = rest(tok) else performer = clean(rest(tok))
                "SONGWRITER" -> if (inTrack) tWriter = rest(tok) else songwriter = clean(rest(tok))
                "INDEX" -> if (inTrack) {
                    val idx = tok.getOrNull(1)?.toIntOrNull()
                    val t = tok.getOrNull(2)?.let { parseTime(it) }
                    if (t != null) when (idx) {
                        0 -> t00 = t
                        1 -> t01 = t
                    }
                }
                "REM" -> {
                    val key = tok.getOrNull(1)?.uppercase()
                    // REM 的值可能沒加引號、中間有空白（REM GENRE Anime Soundtrack）
                    val value = if (tok.size > 2) tok.drop(2).joinToString(" ") else null
                    when (key) {
                        "GENRE" -> if (!inTrack) genre = clean(value)
                        "DATE" -> if (!inTrack) year = value?.trim()?.take(4)?.toIntOrNull()
                            ?.takeIf { it in 1000..9999 }
                        "DISCNUMBER" -> if (!inTrack) disc = value?.trim()?.substringBefore('/')
                            ?.toIntOrNull()?.takeIf { it > 0 }
                        "COMPOSER" -> if (inTrack) tWriter = tWriter ?: value
                            else songwriter = songwriter ?: clean(value)
                    }
                }
            }
        }
        endFile()
        return Sheet(title, performer, songwriter, genre, year, disc, files)
    }

    // ---------------- 拆軌 ----------------

    /**
     * 同一個 FILE 底下有 2 首以上才拆。每首從 INDEX 01（沒有就 INDEX 00）開始，
     * 到下一首的 INDEX 01 結束（pregap 算前一首的尾巴），最後一首播到檔尾。
     * 時間沒有一路變大、或開頭已經超過音檔長度的軌丟掉；剩不到 2 首回 null（不拆）。
     */
    fun split(file: CueFile, durationMs: Long?): List<Part>? {
        val starts = file.tracks.mapNotNull { t -> (t.index01Ms ?: t.index00Ms)?.let { t to it } }
        if (starts.size < 2) return null
        val dur = durationMs?.takeIf { it > 0 }
        val kept = mutableListOf<Pair<Track, Long>>()
        for ((t, s) in starts) {
            if (dur != null && s >= dur - 500) continue // 開頭在檔尾半秒內也不算
            if (kept.isNotEmpty() && s <= kept.last().second) return null // 時間倒退 → 這份 CUE 不可信
            kept.add(t to s)
        }
        if (kept.size < 2) return null
        // 軌號是分軌歌的身分（azu13），同一個大檔裡重複就分不出誰是誰 → 這份 CUE 不可信
        if (kept.map { it.first.number }.toSet().size != kept.size) return null
        return kept.mapIndexed { i, (t, s) ->
            val end = if (i + 1 < kept.size) kept[i + 1].second else -1L
            Part(t.number, t.title, t.performer, t.songwriter, s, end)
        }
    }

    // ---------------- 對檔 ----------------

    /** 能拿來拆的大檔副檔名（APE、WMA、DSD 播不了，不拆） */
    val AUDIO_EXTENSIONS = setOf(
        "flac", "wav", "mp3", "m4a", "mp4", "aac", "ogg", "oga", "opus", "aif", "aiff", "aifc", "mka", "wv"
    )

    private fun stem(name: String) = name.substringBeforeLast('.', name)
    private fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

    /**
     * CUE 裡的 FILE 對到資料夾裡哪個檔（回傳 [siblings] 裡的原名，對不到回 null），不分大小寫：
     * ① 檔名完全一樣 ② 主檔名一樣、副檔名不同（CUE 寫 .wav、實際轉成 .flac）
     * ③ CUE 只有一個 FILE，且 CUE 跟音檔主檔名一樣。
     */
    fun resolveFile(fileName: String, cueName: String, singleFile: Boolean, siblings: Collection<String>): String? {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\').trim()
        if (base.isEmpty()) return null
        val audio = siblings.filter { ext(it) in AUDIO_EXTENSIONS }
        audio.firstOrNull { it.equals(base, ignoreCase = true) }?.let { return it }
        val baseStem = stem(base)
        audio.filter { stem(it).equals(baseStem, ignoreCase = true) }.let { if (it.size == 1) return it[0] }
        if (singleFile) {
            val cueStem = stem(cueName)
            audio.filter { stem(it).equals(cueStem, ignoreCase = true) }.let { if (it.size == 1) return it[0] }
        }
        return null
    }

    // ---------------- 編碼 ----------------

    private fun charsetOrNull(name: String): Charset? =
        try { Charset.forName(name) } catch (_: Exception) { null }

    private val SJIS = charsetOrNull("windows-31j") ?: charsetOrNull("Shift_JIS")
    private val GBK = charsetOrNull("GBK")
    private val BIG5 = charsetOrNull("Big5")

    private fun strictDecode(bytes: ByteArray, cs: Charset): String? = try {
        cs.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun isKana(c: Char) = c in 'ぁ'..'ゖ' || c in 'ァ'..'ヺ' || c == 'ー'

    /**
     * 每個非 ASCII 字在這個編碼裡「常不常見」：解錯的編碼常出現罕用字、半形片假名、
     * 自訂字區。用重新編碼後的第一個位元組判斷是哪一區。
     */
    private fun commonness(text: String, cs: Charset): Double {
        var score = 0.0
        val enc = cs.newEncoder()
        for (c in text) {
            if (c.code < 0x80) continue
            if (c in '｡'..'ﾟ') { score -= 2; continue } // 半形片假名：Shift_JIS 解錯的典型
            if (c in ''..'') { score -= 3; continue } // 自訂字區
            val b = try { enc.encode(java.nio.CharBuffer.wrap(charArrayOf(c))) } catch (_: Exception) { null }
            if (b == null || b.remaining() < 2) { score -= 1; continue }
            val lead = b.get(0).toInt() and 0xFF
            val trail = b.get(1).toInt() and 0xFF
            score += when (cs) {
                SJIS -> when {
                    isKana(c) -> 2.0
                    lead in 0x81..0x84 -> 0.5   // 全形符號（「」・など）
                    lead in 0x88..0x98 -> 1.0   // 第一水準漢字
                    else -> -0.5                // 第二水準以後
                }
                GBK -> when {
                    lead in 0xB0..0xD7 && trail >= 0xA1 -> 1.0  // GB2312 一級常用字
                    lead in 0xA1..0xA9 && trail >= 0xA1 -> 0.3  // 符號
                    lead in 0xD8..0xF7 && trail >= 0xA1 -> 0.0  // GB2312 二級
                    else -> -1.0                                 // GBK 擴充區（罕用）
                }
                BIG5 -> when {
                    lead in 0xA4..0xC6 -> 1.0   // 常用字
                    lead in 0xA1..0xA3 -> 0.3   // 符號
                    else -> -1.0                // 次常用字、自訂區
                }
                else -> 0.0
            }
        }
        return score
    }

    /**
     * 把 .cue 的位元組解成文字：BOM → UTF-8（嚴格）→ Shift_JIS／GBK／Big5 挑最像的。
     * 最主要的判斷是「FILE 寫的檔名在資料夾裡找得到」（[fileExists]），其次看常用字比例；
     * 一樣時照 Shift_JIS → Big5 → GBK 的順序（動畫原聲帶日文最多）。
     */
    fun decode(bytes: ByteArray, fileExists: (String) -> Boolean): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte())
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte())
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte())
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        strictDecode(bytes, Charsets.UTF_8)?.let { return it }
        var best: String? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (cs in listOfNotNull(SJIS, BIG5, GBK)) {
            val text = strictDecode(bytes, cs) ?: continue
            val names = parse(text).files.map { it.name }
            val matched = names.isNotEmpty() && names.all(fileExists)
            val score = (if (matched) 10_000.0 else 0.0) + commonness(text, cs)
            if (score > bestScore) {
                best = text
                bestScore = score
            }
        }
        // 都解不出來（混了好幾種編碼的壞檔）→ 用 Shift_JIS 寬鬆解，壞字變成 �
        return best ?: String(bytes, SJIS ?: Charsets.ISO_8859_1)
    }
}
