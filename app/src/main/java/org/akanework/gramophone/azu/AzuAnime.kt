/*
 *     阿梓音樂（Gramophone 改版）動漫向文字處理。GPL-3.0-or-later。
 *     這個檔案只放純文字邏輯，不碰 Android，方便用 JUnit 測。
 */

package org.akanework.gramophone.azu

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** 日文文字工具：亂碼修正、片假名轉平假名。 */
object AzuText {

    private val SJIS: Charset? = charsetOrNull("windows-31j") ?: charsetOrNull("Shift_JIS")
    private val WRONG_GUESSES: List<Charset> = listOfNotNull(
        charsetOrNull("Big5"), charsetOrNull("GBK"), charsetOrNull("EUC-KR")
    )
    private val CP1252: Charset? = charsetOrNull("windows-1252")

    private fun charsetOrNull(name: String): Charset? =
        try { Charset.forName(name) } catch (_: Exception) { null }

    fun isHiragana(c: Char) = c in 'ぁ'..'ゟ'
    fun isKatakana(c: Char) = c in 'ァ'..'ヿ'
    fun isKana(c: Char) = isHiragana(c) || isKatakana(c)
    private fun isHalfwidthKana(c: Char) = c in '｡'..'ﾟ'
    private fun isPrivateUse(c: Char) = c in ''..''

    /** 片假名轉平假名（ア→あ），讓排序時兩種假名排在一起；長音、中黑點等不動。 */
    fun kataToHira(s: String): String {
        if (s.none { it in 'ァ'..'ヶ' }) return s
        val sb = StringBuilder(s.length)
        for (c in s) sb.append(if (c in 'ァ'..'ヶ') c - 0x60 else c)
        return sb.toString()
    }

    /**
     * 舊 MP3 標籤常把 Shift-JIS 的位元組當成 Latin-1、Big5、GBK 讀進來，變成「‚ ‚©‚ç」「����」這種亂碼。
     * 這裡把字串還原成原始位元組，再用 Shift-JIS（或 UTF-8）重新解讀。
     * 只有解出來「像日文」（有全形假名、沒有半形片假名或私用區字元）才採用，否則原樣回傳，避免把正常中文改壞。
     */
    fun fixMojibake(s: String?): String? {
        if (s.isNullOrEmpty()) return s
        if (s.all { it.code < 0x80 }) return s
        // 本來就有假名 → 應該是正常的日文
        if (s.any { isKana(it) }) return s

        // 情況一：被當成 Latin-1（每個字元都 ≤ 0xFF）或 Windows-1252
        val latin = when {
            s.all { it.code <= 0xFF } -> s.toByteArray(Charsets.ISO_8859_1)
            CP1252 != null -> strictEncode(s, CP1252)
            else -> null
        }
        if (latin != null) {
            strictDecode(latin, Charsets.UTF_8)?.let { if (looksFixed(it, needKana = false)) return it }
            SJIS?.let { cs -> strictDecode(latin, cs)?.let { if (looksFixed(it, needKana = true)) return it } }
        }
        // 情況二：被當成 Big5／GBK／EUC-KR（台灣、中國、韓國手機常見）
        if (SJIS != null) {
            for (cs in WRONG_GUESSES) {
                val bytes = strictEncode(s, cs) ?: continue
                strictDecode(bytes, SJIS)?.let { if (looksFixed(it, needKana = true)) return it }
            }
        }
        return s
    }

    private fun looksFixed(t: String, needKana: Boolean): Boolean {
        if (t.isEmpty()) return false
        if (t.any { it == '�' || isHalfwidthKana(it) || isPrivateUse(it) || (it.code in 0x80..0x9F) })
            return false
        if (t.any { it.code < 0x20 && it != '\t' }) return false
        return if (needKana) t.count { isKana(it) } >= 1 else t.any { it.code > 0x7F }
    }

    private fun strictDecode(bytes: ByteArray, cs: Charset): String? = try {
        cs.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) { null }

    private fun strictEncode(s: String, cs: Charset): ByteArray? = try {
        val bb = cs.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(java.nio.CharBuffer.wrap(s))
        ByteArray(bb.remaining()).also { bb.get(it) }
    } catch (_: CharacterCodingException) { null }
}

/** 一首歌有多位歌手、或「角色（CV：聲優）」時，拆成每一位。 */
object AzuArtists {

    // 角色名(CV:聲優)、角色名（CV．聲優）、角色名 [CV: 聲優]
    private val CV = Regex("""^(.+?)\s*[(（\[［]\s*(?:CV|cv|Cv|ＣＶ)\s*[:：.．]?\s*(.+?)\s*[)）\]］]$""")

    // 「、 ， , ／ / ; ； ＆ & × feat. ft. featuring with」都當成分隔
    private val SEPARATORS = Regex(
        """\s*(?:、|，|,|／|;|；|＆|×|\s/\s|\s&\s|\s+x\s+|\s*\(?\s*(?:feat\.?|ft\.|featuring)\s+|\s+with\s+)\s*""",
        RegexOption.IGNORE_CASE
    )

    // 名字本身就有分隔符號、不能拆的（可以之後讓使用者自己加）
    private val KEEP_WHOLE = setOf(
        "AC/DC", "Simon & Garfunkel", "Earth, Wind & Fire", "Crosby, Stills, Nash & Young",
        "Kalafina", "Hall & Oates"
    )

    /** 回傳拆好的名字（去重、保留順序）。拆不出東西就回傳只有原字串的清單；null 或空白回傳空清單。 */
    fun split(raw: String?): List<String> {
        val s = raw?.trim()
        if (s.isNullOrEmpty()) return emptyList()
        if (s in KEEP_WHOLE) return listOf(s)
        val out = LinkedHashSet<String>()
        for (part0 in s.split(SEPARATORS)) {
            // 「A (feat. B)」拆完會剩「B)」：只有括號不成對時才去掉結尾的括號
            var part = part0.trim()
            val opens = part.count { it == '(' || it == '（' }
            val closes = part.count { it == ')' || it == '）' }
            if (closes > opens) part = part.trimEnd(')', '）').trim()
            if (part.isEmpty()) continue
            val m = CV.matchEntire(part)
            if (m != null) {
                out.add(m.groupValues[1].trim())
                // 「CV:A、B」這種一個角色多位聲優少見，照樣拆
                for (va in m.groupValues[2].split('、', '/', '／', '&', '＆'))
                    va.trim().takeIf { it.isNotEmpty() }?.let { out.add(it) }
            } else out.add(part)
        }
        return if (out.isEmpty()) listOf(s) else out.toList()
    }
}

/** 從標題、專輯、曲風、檔名猜出「哪部動畫的 OP／ED」。 */
object AzuAnimeWork {

    enum class Kind(val label: String, val order: Int) {
        OP("OP", 0), ED("ED", 1), INSERT("插入曲", 2), THEME("主題曲", 3), CHARA("角色歌", 4), OTHER("其他", 5)
    }

    data class Work(val name: String, val kind: Kind, val number: Int?)

    private val KIND_PATTERNS: List<Pair<Regex, Kind>> = listOf(
        Regex("""オープニング|opening|片頭曲|(?<![A-Za-z])(?-i:OP)(?![A-Za-z])""", RegexOption.IGNORE_CASE) to Kind.OP,
        Regex("""エンディング|ending|片尾曲|(?<![A-Za-z])(?-i:ED)(?![A-Za-z])""", RegexOption.IGNORE_CASE) to Kind.ED,
        Regex("""挿入歌|插入曲|插曲|insert song""", RegexOption.IGNORE_CASE) to Kind.INSERT,
        Regex("""キャラクターソング|キャラソン|character song|角色歌""", RegexOption.IGNORE_CASE) to Kind.CHARA,
        Regex("""主題歌|主題曲|主题曲|theme song""", RegexOption.IGNORE_CASE) to Kind.THEME,
    )

    // OP1、OP 2、ED02、第2期オープニング → 取數字（只取 OP/ED 緊接的數字）
    private val NUMBER = Regex("""(?<![A-Za-z])(?:OP|ED)\s*0*(\d{1,2})(?!\d)""")

    // 『作品名』 優先，其次 アニメ「作品名」、TVアニメ「作品名」、劇場版「作品名」
    private val DOUBLE_QUOTE = Regex("""『([^』]{1,60})』""")
    private val ANIME_QUOTE = Regex("""(?:アニメ|劇場版|映画|動畫|动画|anime)\s*[「《]([^」》]{1,60})[」》]""", RegexOption.IGNORE_CASE)
    // 英文：Opening theme of XXX、XXX Opening
    private val EN_OF = Regex("""(?:opening|ending|insert song|theme song)(?:\s+theme)?\s+(?:of|from|to|for)\s+(?:the\s+)?(?:tv\s+)?(?:anime\s+)?["“]?(.+?)["”]?\s*$""", RegexOption.IGNORE_CASE)
    // 檔名：[作品名] OP1 曲名、作品名 - OP 曲名、作品名 OP2「曲名」
    private val FILE_BRACKET = Regex("""^[\[【［]([^\]】］]{1,60})[\]】］]""")
    private val FILE_PREFIX = Regex("""^(.{1,60}?)\s*[-_－ ]\s*(?:OP|ED|オープニング|エンディング|片頭曲|片尾曲)\s*\d{0,2}(?![A-Za-z])""", RegexOption.IGNORE_CASE)

    fun parse(title: String?, album: String?, genre: String?, fileName: String?): Work? {
        val fields = listOfNotNull(album, title, genre, fileName?.substringBeforeLast('.'))
        if (fields.isEmpty()) return null
        val joined = fields.joinToString("  ")
        val kind = KIND_PATTERNS.firstOrNull { it.first.containsMatchIn(joined) }?.second ?: return null
        val number = NUMBER.find(joined)?.groupValues?.get(1)?.toIntOrNull()
        val name = findName(fields) ?: return null
        return Work(name.trim(), kind, number)
    }

    private fun findName(fields: List<String>): String? {
        for (f in fields) DOUBLE_QUOTE.find(f)?.let { return clean(it.groupValues[1]) }
        for (f in fields) ANIME_QUOTE.find(f)?.let { return clean(it.groupValues[1]) }
        for (f in fields) EN_OF.find(f)?.let { return clean(it.groupValues[1]) }
        for (f in fields) FILE_BRACKET.find(f)?.let { return clean(it.groupValues[1]) }
        for (f in fields) FILE_PREFIX.find(f)?.let { return clean(it.groupValues[1]) }
        return null
    }

    private fun clean(s: String): String? =
        s.trim().trim('"', '“', '”', '\'').takeIf { it.isNotEmpty() && it.length <= 60 }
}
