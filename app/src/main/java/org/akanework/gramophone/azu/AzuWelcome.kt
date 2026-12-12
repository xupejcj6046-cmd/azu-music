package org.akanework.gramophone.azu

import android.app.Activity
import android.content.Context
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.graphics.Typeface
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.widget.TextViewCompat
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.akanework.gramophone.R

/**
 * 阿梓音樂 azu12：第一次開啟的說明頁（一頁）。
 * 第一次打開、還沒給「存取音樂」權限時先出現，按「開始使用」才跳系統的權限詢問；
 * 設定首頁「使用說明」可以再打開（那時只是看，不會再要權限）。
 */
object AzuWelcome {

    private const val PREF_SHOWN = "azu_welcome_shown"

    /** 第一次打開才出現：已經給過權限的（從舊版升級的人）不再打擾 */
    fun shouldShow(context: Context, hasAudioPermission: Boolean): Boolean =
        !hasAudioPermission &&
                !PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF_SHOWN, false)

    /** 說明的段落：標題＋內容（給畫面和單元測試用） */
    fun sections(context: Context): List<Pair<String, String>> = listOf(
        context.getString(R.string.azu_welcome_perm_title) to context.getString(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) R.string.azu_welcome_perm_body
            else R.string.azu_welcome_perm_body_old
        ),
        context.getString(R.string.azu_welcome_works_title) to context.getString(R.string.azu_welcome_works_body),
        context.getString(R.string.azu_welcome_lyrics_title) to context.getString(R.string.azu_welcome_lyrics_body),
        context.getString(R.string.azu_welcome_cue_title) to context.getString(R.string.azu_welcome_cue_body),
    )

    /**
     * [onDone] 在按「開始使用」（或返回鍵關掉）後呼叫一次；第一次開啟時用來接著要權限。
     * 回傳對話框：畫面要被關掉（例如轉螢幕）時由呼叫的人用 [dismissQuietly] 收掉。
     */
    fun show(activity: Activity, firstRun: Boolean, onDone: (() -> Unit)? = null): androidx.appcompat.app.AlertDialog {
        val ctx = activity
        val pad = (20 * ctx.resources.displayMetrics.density).toInt()
        val text = SpannableStringBuilder()
        for ((i, s) in sections(ctx).withIndex()) {
            if (i > 0) text.append("\n\n")
            val start = text.length
            text.append(s.first)
            text.setSpan(StyleSpan(Typeface.BOLD), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.append("\n").append(s.second)
        }
        val tv = TextView(ctx).apply {
            TextViewCompat.setTextAppearance(this, com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setText(text)
            setLineSpacing(0f, 1.15f)
            setPadding(pad, pad / 2, pad, 0)
        }
        val scroll = ScrollView(ctx).apply {
            addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        var done = false
        val finish = {
            if (!done) {
                done = true
                PreferenceManager.getDefaultSharedPreferences(ctx).edit { putBoolean(PREF_SHOWN, true) }
                onDone?.invoke()
            }
        }
        return MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.azu_welcome_title)
            .setView(scroll)
            .setPositiveButton(if (firstRun) R.string.azu_welcome_start else R.string.azu_welcome_close) { _, _ -> finish() }
            .setOnDismissListener { finish() }
            .show()
    }

    /** 畫面被關掉時收掉說明頁，不算「看過」、也不接著要權限（新畫面會再出現一次） */
    fun dismissQuietly(dialog: androidx.appcompat.app.AlertDialog?) {
        dialog ?: return
        dialog.setOnDismissListener(null)
        if (dialog.isShowing) dialog.dismiss()
    }
}
