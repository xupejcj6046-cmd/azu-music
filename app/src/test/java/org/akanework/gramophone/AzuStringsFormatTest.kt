package org.akanework.gramophone

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 繁中用詞改寫後的保險：每個繁中字串的 %s、%1$d 這類佔位符要跟英文原文一樣，
 * 少一個或寫錯，App 顯示時會當掉或少字。
 */
class AzuStringsFormatTest {

    private val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    private val spec = Regex("""%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[sdfxXc%]""")

    private fun load(dir: String, file: String): Map<String, String> {
        val f = File(res, "$dir/$file")
        if (!f.exists()) return emptyMap()
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
        val nodes = doc.getElementsByTagName("string")
        val out = HashMap<String, String>()
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as org.w3c.dom.Element
            if (e.getAttribute("formatted") == "false") continue
            out[e.getAttribute("name")] = e.textContent
        }
        return out
    }

    private fun specs(s: String) = spec.findAll(s).map { it.value }.filter { it != "%%" }.sorted().toList()

    @Test
    fun zhTwPlaceholdersMatchEnglish() {
        val problems = ArrayList<String>()
        for (file in listOf("strings.xml", "azu_strings.xml")) {
            val en = load("values", file)
            val tw = load("values-zh-rTW", file)
            assertTrue("no zh-TW strings in $file", tw.isNotEmpty())
            for ((name, text) in tw) {
                val base = en[name] ?: continue
                if (specs(base) != specs(text)) problems += "$file/$name: en=${specs(base)} zh-TW=${specs(text)}"
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }
}
