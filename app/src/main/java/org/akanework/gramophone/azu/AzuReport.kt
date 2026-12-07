/*
 *     阿梓音樂：回報問題、閃退紀錄。GPL-3.0-or-later。
 *
 *     - 不接 Firebase／Crashlytics 等第三方追蹤：閃退紀錄只存在手機（filesDir/azu_crash），
 *       使用者按了「傳送」或在回報框按送出，才帶進 Google 表單或系統分享畫面。
 *     - 送出前一律看得到內容：回報框可以直接改；表單、分享目標（LINE、信件等）也都還能改。
 *     - 不預填任何收件信箱。
 */

package org.akanework.gramophone.azu

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.akanework.gramophone.BuildConfig
import org.akanework.gramophone.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AzuReport {

    private const val CRASH_DIR = "azu_crash"
    private const val CRASH_FILE = "last_crash.txt"
    private const val CRASH_MAX_CHARS = 60_000
    /** 表單網址（含內容）總長上限：太長會被瀏覽器或 Google 擋，司令塔建議 2,000 字元內。中文一個字編碼後 9 個字元。 */
    internal const val FORM_MAX_URL = 2000
    /** 表單用的閃退紀錄：每段例外只留前幾行呼叫位置（例外名稱、Caused by 都會留）。 */
    private const val FORM_FRAMES_PER_CAUSE = 4

    /** 跟 Uri.encode 一樣的編碼後長度：英數和 -_.!~*'() 算 1，其他每個 UTF-8 位元組算 3（%XX）。 */
    internal fun encodedLength(t: String): Int {
        var n = 0
        for (b in t.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            n += if (c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code ||
                "-_.!~*'()".indexOf(c.toChar()) >= 0) 1 else 3
        }
        return n
    }

    /** 讓內容編碼後不超過 maxEncoded；太長就從後面截掉並加上提示。 */
    internal fun fitForUrl(body: String, suffix: String, maxEncoded: Int): String {
        if (encodedLength(body) <= maxEncoded) return body
        var lo = 0
        var hi = body.length
        while (lo < hi) { // 二分找最長、加上提示後仍放得下的長度
            val mid = (lo + hi + 1) / 2
            if (encodedLength(body.take(mid) + suffix) <= maxEncoded) lo = mid else hi = mid - 1
        }
        if (lo > 0 && Character.isHighSurrogate(body[lo - 1])) lo-- // 不要把表情符號切一半
        return body.take(lo) + suffix
    }

    /**
     * 表單網址放不下整段閃退紀錄，先瘦身：每段例外（開頭那行、每個 Caused by）只留前幾行「at …」，
     * 「... N more」也拿掉。例外名稱和發生位置都還在，通常就夠找原因；要完整紀錄用「分享」。
     */
    internal fun compactStack(text: String): String {
        val out = StringBuilder()
        var frames = 0
        var skipped = 0
        fun flushSkipped() {
            if (skipped > 0) out.append("\t…(").append(skipped).append(")\n")
            skipped = 0
        }
        for (line in text.lines()) {
            val t = line.trimStart()
            when {
                t.startsWith("at ") -> {
                    if (frames < FORM_FRAMES_PER_CAUSE) out.append(line).append('\n') else skipped++
                    frames++
                }
                t.startsWith("...") && t.endsWith("more") -> skipped++
                else -> {
                    flushSkipped()
                    frames = 0
                    out.append(line).append('\n')
                }
            }
        }
        flushSkipped()
        return out.toString().trimEnd()
    }

    /** 表單網址：先瘦身閃退紀錄，再依網址總長上限截斷。 */
    internal fun formText(body: String, prefixLength: Int, suffix: String): String =
        fitForUrl(compactStack(body), suffix, FORM_MAX_URL - prefixLength)

    private val io = CoroutineScope(Dispatchers.IO)

    fun crashFile(context: Context) = File(File(context.filesDir, CRASH_DIR), CRASH_FILE)

    private fun now() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    /** 閃退當下呼叫：只寫進手機。這裡絕對不能再丟例外。 */
    fun saveCrash(context: Context, threadName: String, stack: String?) {
        try {
            val f = crashFile(context)
            f.parentFile?.mkdirs()
            val body = (stack ?: "(no stack trace)").take(CRASH_MAX_CHARS)
            f.writeText("time: ${now()}\nthread: $threadName\n\n$body")
        } catch (_: Throwable) {
        }
    }

    /** 第一行固定格式：三個 App 共用同一份表單，靠這行分辨（不跟手機語言改名字）。 */
    fun appLine(context: Context) = "App: 阿梓音樂 ${BuildConfig.MY_VERSION_NAME} (${context.packageName})"

    fun deviceInfo(): String = buildString {
        appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}")
        append("Time: ${now()}")
    }

    fun buildBody(context: Context, crashLog: String?): String = buildString {
        append(appLine(context)).append("\n\n")
        append(context.getString(R.string.azu_report_desc_header)).append('\n')
        append(context.getString(R.string.azu_report_desc_hint)).append("\n\n")
        append(context.getString(R.string.azu_report_device_header)).append('\n')
        append(deviceInfo())
        if (!crashLog.isNullOrBlank()) {
            append("\n\n").append(context.getString(R.string.azu_report_crash_header)).append('\n')
            append(crashLog.trim())
        }
    }

    private fun formUrl(context: Context): String? =
        context.getString(R.string.azu_report_form_url).trim().takeIf { it.startsWith("https://") }

    private fun formEntry(context: Context): String? =
        context.getString(R.string.azu_report_form_entry).trim().takeIf { it.startsWith("entry.") }

    fun hasForm(context: Context) = formUrl(context) != null && formEntry(context) != null

    /** 開預填好的 Google 表單；沒設定表單或開不了就改用分享。回傳有沒有成功開出去。 */
    fun sendViaForm(activity: Activity, body: String): Boolean {
        val url = formUrl(activity) ?: return sendViaShare(activity, body)
        val entry = formEntry(activity) ?: return sendViaShare(activity, body)
        val prefix = "$url?usp=pp_url&$entry="
        val text = formText(body, prefix.length, "\n" + activity.getString(R.string.azu_report_truncated))
        val uri = Uri.parse(url).buildUpon()
            .appendQueryParameter("usp", "pp_url")
            .appendQueryParameter(entry, text)
            .build()
        return try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, uri))
            true
        } catch (_: ActivityNotFoundException) {
            sendViaShare(activity, body)
        }
    }

    /** 系統分享畫面（LINE、Gmail、Discord…），不預填收件人。 */
    fun sendViaShare(activity: Activity, body: String): Boolean {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, activity.getString(R.string.azu_report_subject))
            putExtra(Intent.EXTRA_TEXT, body)
        }
        return try {
            activity.startActivity(Intent.createChooser(send, activity.getString(R.string.azu_report_title)))
            true
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, R.string.azu_report_no_app, Toast.LENGTH_LONG).show()
            false
        }
    }

    private fun send(activity: Activity, body: String) =
        if (hasForm(activity)) sendViaForm(activity, body) else sendViaShare(activity, body)

    private fun deleteCrash(context: Context) {
        val app = context.applicationContext
        io.launch { crashFile(app).delete() } // filesDir 會讀磁碟，不放主執行緒
    }

    /**
     * 回報框：內容全部看得到、可以改。crashLog 不是 null 時一起帶上（來自閃退詢問的「看內容」）。
     */
    fun showEditor(activity: Activity, crashLog: String? = null) {
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val layout = TextInputLayout(activity)
        val edit = TextInputEditText(layout.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 8
            maxLines = 14
            gravity = Gravity.TOP or Gravity.START
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setText(buildBody(activity, crashLog))
            // 游標放在「問題描述」那段，使用者可以直接打字
            val hint = activity.getString(R.string.azu_report_desc_hint)
            val at = text?.indexOf(hint) ?: -1
            if (at >= 0) setSelection(at, at + hint.length)
        }
        layout.addView(edit)
        box.addView(layout, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val hasForm = hasForm(activity)
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.azu_report_title)
            .setMessage(if (hasForm) R.string.azu_report_explain_form else R.string.azu_report_explain_share)
            .setView(box)
            .setPositiveButton(if (hasForm) R.string.azu_report_open_form else R.string.azu_report_share) { _, _ ->
                val body = edit.text?.toString().orEmpty()
                val ok = if (hasForm) sendViaForm(activity, body) else sendViaShare(activity, body)
                if (ok && crashLog != null) deleteCrash(activity)
            }
            .apply {
                if (hasForm) setNeutralButton(R.string.azu_report_share) { _, _ ->
                    val ok = sendViaShare(activity, edit.text?.toString().orEmpty())
                    if (ok && crashLog != null) deleteCrash(activity)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 主畫面準備好之後呼叫：上次有閃退紀錄就問要不要傳。預設不傳。 */
    fun maybeAskAboutCrash(activity: AppCompatActivity) {
        val app = activity.applicationContext
        activity.lifecycleScope.launch {
            val log = withContext(Dispatchers.IO) {
                val f = crashFile(app) // filesDir 會讀磁碟，不放主執行緒
                try {
                    if (f.exists()) f.readText() else null
                } catch (_: Exception) {
                    f.delete(); null
                }
            } ?: return@launch
            if (activity.isFinishing || activity.isDestroyed) return@launch
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.azu_crash_title)
                .setMessage(R.string.azu_crash_message)
                .setCancelable(false)
                .setPositiveButton(R.string.azu_crash_send) { _, _ ->
                    if (send(activity, buildBody(activity, log))) deleteCrash(activity)
                }
                .setNeutralButton(R.string.azu_crash_view) { _, _ ->
                    showEditor(activity, log)
                }
                .setNegativeButton(R.string.azu_crash_no) { _, _ ->
                    deleteCrash(activity)
                }
                .show()
        }
    }
}
