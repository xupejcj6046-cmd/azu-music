package org.akanework.gramophone

import org.akanework.gramophone.azu.AzuLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 阿梓音樂 azu9：App 內切換語言（純 JVM） */
class AzuLanguageTest {

    /** res/values-xx 的資料夾名稱 → 語言標籤（zh-rTW → zh-TW、in → id） */
    private fun qualifierToTag(q: String): String {
        val parts = q.split("-")
        val lang = if (parts[0] == "in") "id" else parts[0]
        return if (parts.size > 1 && parts[1].startsWith("r")) "$lang-${parts[1].substring(1)}" else lang
    }

    @Test
    fun everyTranslatedLanguageIsListed() {
        val dirs = File("src/main/res").listFiles()!!
            .filter { it.isDirectory && it.name.startsWith("values-") &&
                    File(it, "strings.xml").exists() }
            .map { qualifierToTag(it.name.removePrefix("values-")) }
            .filter { !Regex("v\\d+").matches(it) && it != "night" }
            .toSet()
        assertTrue("至少要有繁中、簡中、日文", dirs.containsAll(listOf("zh-TW", "zh-CN", "ja")))
        val listed = AzuLanguage.TAGS.toSet()
        assertEquals("有翻譯的語言都要出現在選單（English 是預設語言）",
            dirs + "en", listed)
    }

    @Test
    fun systemLocaleConfigListsTheSameLanguages() {
        // Android 13 以上系統「應用程式語言」看這個檔；要跟 App 內的選單一致
        val xml = File("src/main/res/xml/locales_config.xml").readText()
        val names = Regex("android:name=\"([^\"]+)\"").findAll(xml).map { it.groupValues[1] }
            .map { when (it) { "in" -> "id"; "en-US" -> "en"; else -> it } }.toList()
        assertEquals(names.size, names.toSet().size)
        assertEquals(AzuLanguage.TAGS.toSet(), names.toSet())
        assertTrue(File("src/main/AndroidManifest.xml").readText()
            .contains("android:localeConfig=\"@xml/locales_config\""))
        assertTrue(File("build.gradle.kts").readText().contains("generateLocaleConfig = false"))
    }

    @Test
    fun orderStartsWithSystemThenChineseEnglishJapanese() {
        val options = AzuLanguage.options()
        assertEquals("", options[0]) // 跟隨系統
        assertEquals(listOf("zh-TW", "zh-CN", "en", "ja"), options.subList(1, 5))
        assertEquals(options.size, options.toSet().size)
    }

    @Test
    fun currentIndexMatchesStoredTags() {
        val options = AzuLanguage.options()
        assertEquals(0, AzuLanguage.indexOf(""))
        assertEquals(1, AzuLanguage.indexOf("zh-TW"))
        // 系統「應用程式語言」可能存成較長的寫法
        assertEquals(1, AzuLanguage.indexOf("zh-Hant-TW"))
        assertEquals(2, AzuLanguage.indexOf("zh-CN"))
        assertEquals(2, AzuLanguage.indexOf("zh-Hans-CN"))
        assertEquals(options.indexOf("ja"), AzuLanguage.indexOf("ja-JP"))
        assertEquals(options.indexOf("pt-BR"), AzuLanguage.indexOf("pt-BR"))
        assertEquals(options.indexOf("pt"), AzuLanguage.indexOf("pt-PT"))
        assertEquals(options.indexOf("en"), AzuLanguage.indexOf("en-US,ja"))
        // 不認得的語言當成跟隨系統
        assertEquals(0, AzuLanguage.indexOf("xx"))
    }

    @Test
    fun labelsAreInTheirOwnLanguage() {
        assertEquals("繁體中文", AzuLanguage.nativeName("zh-TW"))
        assertEquals("简体中文", AzuLanguage.nativeName("zh-CN"))
        assertEquals("English", AzuLanguage.nativeName("en"))
        assertEquals("日本語", AzuLanguage.nativeName("ja"))
    }
}
