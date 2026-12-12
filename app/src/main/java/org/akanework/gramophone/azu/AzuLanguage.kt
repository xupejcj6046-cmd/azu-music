package org.akanework.gramophone.azu

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.akanework.gramophone.R
import java.util.Locale

/**
 * 阿梓音樂 azu9：App 內切換語言。
 *
 * 用 AppCompat 的 setApplicationLocales：Android 13 以上直接交給系統的「應用程式語言」
 * （兩邊會同步），12 以下由 AppCompat 自己記（Manifest 的 AppLocalesMetadataHolderService）。
 * 可選的語言 = 有翻譯的 res/values-xx；單元測試會檢查兩邊一致。
 */
object AzuLanguage {
    /** 順序：中文、英文、日文、韓文排前面，其他照語言代碼 */
    val TAGS = listOf(
        "zh-TW", "zh-CN", "en", "ja", "ko",
        "ar", "ca", "cs", "de", "es", "et", "fa", "fr", "gl", "hr", "hu", "id", "lo",
        "pl", "pt", "pt-BR", "ru", "sv", "ta", "th", "uk", "vi",
    )

    /** 第一個（空字串）＝跟隨系統 */
    fun options(): List<String> = listOf("") + TAGS

    /** 目前存的語言（例如 "zh-Hant-TW"、"ja-JP"）對到選單第幾項；認不得就當跟隨系統 */
    fun indexOf(storedTags: String): Int {
        val first = storedTags.split(',').firstOrNull()?.trim().orEmpty()
        if (first.isEmpty()) return 0
        val loc = Locale.forLanguageTag(first)
        val lang = loc.language.let { if (it == "in") "id" else it }
        val options = options()
        if (lang == "zh") {
            val traditional = loc.script == "Hant" ||
                    (loc.script.isEmpty() && loc.country in setOf("TW", "HK", "MO"))
            return options.indexOf(if (traditional) "zh-TW" else "zh-CN")
        }
        val withCountry = if (loc.country.isNotEmpty()) "$lang-${loc.country}" else lang
        val exact = options.indexOf(withCountry)
        if (exact >= 0) return exact
        val byLang = options.indexOf(lang)
        return if (byLang >= 0) byLang else 0
    }

    /** 用那個語言自己的寫法顯示名稱（日本語、English…），使用者切錯了也找得回來 */
    fun nativeName(tag: String): String = when (tag) {
        "zh-TW" -> "繁體中文"
        "zh-CN" -> "简体中文"
        else -> {
            val loc = Locale.forLanguageTag(tag)
            loc.getDisplayName(loc).replaceFirstChar { it.titlecase(loc) }
        }
    }

    fun currentIndex(): Int = indexOf(AppCompatDelegate.getApplicationLocales().toLanguageTags())

    fun label(context: Context, index: Int): String =
        if (index <= 0) context.getString(R.string.azu_language_system) else nativeName(options()[index])

    fun apply(tag: String) {
        AppCompatDelegate.setApplicationLocales(
            if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList()
            else LocaleListCompat.forLanguageTags(tag)
        )
    }

    /** 設定裡按「語言」跳出的單選清單；選了 AppCompat 會自己重建畫面 */
    fun showPicker(context: Context, onChanged: () -> Unit = {}) {
        val options = options()
        val labels = options.indices.map { label(context, it) }.toTypedArray()
        val current = currentIndex()
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.azu_language_title)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                dialog.dismiss()
                if (which != current) {
                    apply(options[which])
                    onChanged()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
