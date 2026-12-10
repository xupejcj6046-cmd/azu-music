package org.akanework.gramophone.azu

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.akanework.gramophone.BuildConfig
import org.akanework.gramophone.R
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 阿梓音樂 azu8：打開 App 時到 GitHub Releases 查有沒有新版。
 * - 只連 api.github.com 的公開 API，不登入、不送任何使用者資料（只有 App 名稱和版本的 User-Agent）。
 * - 一天最多自動查一次；沒網路、被限流、回應壞掉都靜靜略過。
 * - 只比 tag 裡的 azu 編號（＝versionCode），比現在的新才提醒；「略過這版」之後同一版不再提醒。
 * - 只有正式簽章的 release 版會查（debug 版、別人自己簽的版本都不查）。
 * - App 自己不下載、不安裝：「下載」只把 GitHub 上的 APK 網址交給瀏覽器。
 */
object AzuUpdateCheck {
    const val REPO = "xupejcj6046-cmd/azu-music"
    const val LATEST_API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val RELEASE_PATH_PREFIX = "/$REPO/releases/"
    private const val APK_PATH_PREFIX = "/$REPO/releases/download/"

    /** 設定頁開關（一般設定檔，預設開） */
    const val PREF_ENABLED = "azu_update_check"
    const val PREFS = "azu_updates"
    const val KEY_LAST_CHECK = "last_check"
    const val KEY_SKIPPED_CODE = "skipped_code"

    const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
    const val TIMEOUT_MS = 10_000
    private const val MAX_BYTES = 512 * 1024
    private const val MAX_NOTES = 1500

    /** 正式簽章憑證的 SHA-256（公開資訊，Release 說明裡也有） */
    private const val OFFICIAL_CERT_SHA256 =
        "34c4a5149903b4a584b159bb81d33198ec4fb75f22ec82be01fc671c0a623247"

    class Release(
        val tag: String,
        val versionCode: Int,
        val versionName: String,
        val notes: String,
        val pageUrl: String,
        val apkUrl: String?,
    )

    // ----- 純邏輯（單元測試用） -----

    /** 「v1.1.2-azu8」→ 8；格式不對回 null */
    fun parseVersionCode(tag: String?): Int? {
        val m = Regex("""^v?\d+(?:\.\d+)*-azu(\d{1,6})$""").matchEntire(tag?.trim() ?: return null)
            ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    /** GitHub 回的 JSON → Release；少欄位、草稿、預覽版、網址不是這個倉庫的，都回 null */
    fun parseRelease(json: String): Release? = try {
        val o = JSONObject(json)
        val tag = o.optString("tag_name", "")
        val code = parseVersionCode(tag)
        val page = o.optString("html_url", "")
        if (code == null || o.optBoolean("draft", false) || o.optBoolean("prerelease", false) ||
            !isRepoUrl(page, RELEASE_PATH_PREFIX, apk = false)
        ) {
            null
        } else {
            var apk: String? = null
            val assets = o.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val url = assets.optJSONObject(i)?.optString("browser_download_url", "") ?: ""
                    if (isRepoUrl(url, APK_PATH_PREFIX, apk = true)) {
                        apk = url; break
                    }
                }
            }
            Release(tag, code, tag.removePrefix("v"), cleanNotes(o.optString("body", "")), page, apk)
        }
    } catch (_: Exception) {
        null
    }

    /** 只接受 https://github.com/這個倉庫/… 的網址：不能帶帳密、埠號、查詢參數、#、「..」 */
    fun isRepoUrl(url: String, pathPrefix: String, apk: Boolean): Boolean = try {
        val u = java.net.URI(url)
        val path = u.rawPath ?: ""
        u.scheme == "https" && u.rawAuthority == "github.com" && u.rawQuery == null &&
            u.rawFragment == null && path.startsWith(pathPrefix) && !path.contains("..") &&
            !path.contains("%") && (!apk || path.endsWith(".apk"))
    } catch (_: Exception) {
        false
    }

    /** Release 說明：有「這版有什麼」那段就只取那段，再拿掉 Markdown 符號、限制長度 */
    fun cleanNotes(body: String): String {
        val lines = body.replace("\r\n", "\n").split('\n')
        // 先找「這版有什麼」，沒有才找含「更新」的標題（避免挑到「怎麼更新」這種安裝說明）
        val start = lines.indexOfFirst { it.startsWith("#") && it.contains("有什麼") }
            .takeIf { it >= 0 } ?: lines.indexOfFirst { it.startsWith("#") && it.contains("更新") && !it.contains("怎麼") }
        val picked = if (start >= 0) {
            val rest = lines.drop(start + 1)
            val end = rest.indexOfFirst { it.startsWith("#") }
            if (end >= 0) rest.take(end) else rest
        } else lines
        val text = picked.joinToString("\n") { line ->
            line.trimEnd()
                .replace(Regex("""^#+\s*"""), "")
                .replace(Regex("""^\s*[-*]\s+"""), "・")
                .replace(Regex("""\[([^\]]*)]\([^)]*\)"""), "$1")
                .replace("**", "")
                .replace("`", "")
        }.replace(Regex("\n{3,}"), "\n\n").trim()
        if (text.length <= MAX_NOTES) return text
        // 不把 emoji 這類兩個字元組成的字切成一半
        val cut = if (Character.isHighSurrogate(text[MAX_NOTES - 1])) MAX_NOTES - 1 else MAX_NOTES
        return text.take(cut).trimEnd() + "…"
    }

    /** 自動檢查：距離上次超過一天才查（時間倒退也算該查） */
    fun isDue(lastCheck: Long, now: Long): Boolean = now - lastCheck !in 0 until CHECK_INTERVAL_MS

    /** 比現在新、而且不是按過「略過」的那版（或更舊）才提醒 */
    fun shouldPrompt(latestCode: Int, currentCode: Int, skippedCode: Int): Boolean =
        latestCode > currentCode && latestCode > skippedCode

    /** 連到 GitHub 拿 latest release；任何失敗（逾時、限流、格式壞掉）都回 null */
    fun fetchLatest(url: String = LATEST_API, timeoutMs: Int = TIMEOUT_MS): Release? {
        // 連線和每次讀取各有逾時；另外整個請求也有總時限（避免對方一點一點慢慢送）。
        // 查網域名稱（DNS）沒辦法設逾時，交給系統自己的時限。
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "AzuMusic/${BuildConfig.VERSION_NAME}")
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            if (conn.responseCode != 200) return null
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BYTES || System.nanoTime() > deadline) return null
                }
            }
            parseRelease(out.toString("UTF-8"))
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    // ----- 手機上的判斷 -----

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context) =
        PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF_ENABLED, true)

    /** release 版＋用正式鑰匙簽的才查 */
    fun isOfficialBuild(context: Context): Boolean {
        if (BuildConfig.DEBUG || BuildConfig.BUILD_TYPE != "release") return false
        return try {
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val si = info.signingInfo ?: return false
                if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            } else {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
            } ?: return false
            sigs.any { sha256(it.toByteArray()) == OFFICIAL_CERT_SHA256 }
        } catch (_: Exception) {
            false
        }
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** 主畫面畫好後呼叫：該查才查，有新版跳提示；失敗都不出聲 */
    fun maybeCheck(activity: AppCompatActivity) {
        val app = activity.applicationContext
        activity.lifecycleScope.launch {
            val release = withContext(Dispatchers.IO) {
                if (!isEnabled(app) || !isOfficialBuild(app)) return@withContext null
                // 上次閃退了：這次讓「要不要傳閃退紀錄」先問，不同時跳兩個
                if (AzuReport.crashFile(app).exists()) return@withContext null
                val p = prefs(app)
                val now = System.currentTimeMillis()
                if (!isDue(p.getLong(KEY_LAST_CHECK, 0L), now)) return@withContext null
                // 先記時間：查失敗也算查過，一天最多一次
                p.edit().putLong(KEY_LAST_CHECK, now).commit()
                val r = fetchLatest() ?: return@withContext null
                if (shouldPrompt(r.versionCode, BuildConfig.VERSION_CODE, p.getInt(KEY_SKIPPED_CODE, 0))) r else null
            } ?: return@launch
            if (activity.isFinishing || activity.isDestroyed) return@launch
            showPrompt(activity, release)
        }
    }

    /** 設定頁「立即檢查」：不管一天一次和「略過」，查到新版就顯示 */
    private var manualRunning = false

    fun checkNow(activity: AppCompatActivity) {
        if (manualRunning) return // 連點不會同時查好幾次、疊好幾個提示
        if (!isOfficialBuild(activity)) {
            Toast.makeText(activity, R.string.azu_update_not_official, Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(activity, R.string.azu_update_checking, Toast.LENGTH_SHORT).show()
        manualRunning = true
        val app = activity.applicationContext
        activity.lifecycleScope.launch {
            val r = try {
                withContext(Dispatchers.IO) {
                    fetchLatest().also { prefs(app).edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).commit() }
                }
            } finally {
                manualRunning = false
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            when {
                r == null -> Toast.makeText(activity, R.string.azu_update_failed, Toast.LENGTH_LONG).show()
                r.versionCode > BuildConfig.VERSION_CODE -> showPrompt(activity, r)
                else -> Toast.makeText(
                    activity, activity.getString(R.string.azu_update_latest, BuildConfig.VERSION_NAME),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    fun skip(context: Context, versionCode: Int) {
        prefs(context).edit().putInt(KEY_SKIPPED_CODE, versionCode).apply()
    }

    private fun showPrompt(activity: AppCompatActivity, r: Release) {
        val notes = r.notes.ifBlank { activity.getString(R.string.azu_update_no_notes) }
        MaterialAlertDialogBuilder(activity)
            .setTitle(activity.getString(R.string.azu_update_title, r.versionName))
            .setMessage(activity.getString(R.string.azu_update_message, BuildConfig.VERSION_NAME, notes))
            // 不擋操作：點外面或按返回就關，下次（隔天）再提醒
            .setCancelable(true)
            .setPositiveButton(R.string.azu_update_download) { _, _ ->
                open(activity, r.apkUrl ?: r.pageUrl)
            }
            .setNegativeButton(R.string.azu_update_skip) { _, _ ->
                skip(activity, r.versionCode)
            }
            .show()
    }

    private fun open(activity: AppCompatActivity, url: String) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, R.string.azu_update_no_browser, Toast.LENGTH_LONG).show()
        }
    }
}
