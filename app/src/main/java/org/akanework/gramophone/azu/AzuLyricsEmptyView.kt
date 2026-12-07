/*
 *     阿梓音樂：歌詞頁沒有歌詞時的說明畫面（azu6）。GPL-3.0-or-later。
 *
 *     上游只寫一行「找不到歌詞」，使用者不知道為什麼、也不知道能做什麼。
 *     這裡寫出原因（沒內嵌、沒同名 .lrc、自動抓沒開／沒網路／網路上也沒有），
 *     並給一個「上網找一次」按鈕：請播放服務不管設定和快取查一次 LRCLIB，抓到就直接換上歌詞。
 */

package org.akanework.gramophone.azu

import android.content.Context
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.media3.session.SessionCommand
import com.google.android.material.button.MaterialButton
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.GramophonePlaybackService
import org.akanework.gramophone.ui.MainActivity

class AzuLyricsEmptyView(context: Context) : LinearLayout(context) {

    private val titleView = TextView(context)
    private val detailView = TextView(context)
    private val button = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
    private var searching = false
    /** 「上網找一次」查過但沒找到的那首歌（換歌就重設） */
    private var triedMediaId: String? = null
    private var triedNetError = false

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(32), dp(32), dp(32), dp(32))
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        titleView.gravity = Gravity.CENTER
        titleView.setText(R.string.azu_lyrics_empty_title)
        detailView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        detailView.setLineSpacing(dp(4).toFloat(), 1f)
        addView(titleView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(detailView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(16)
        })
        button.minHeight = dp(48)
        button.cornerRadius = dp(6) // 不要膠囊大圓角
        button.setText(R.string.azu_lyrics_search_once)
        addView(button, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(24)
        })
        button.setOnClickListener { searchOnce() }
        setTextColor(ContextCompat.getColor(context, android.R.color.darker_gray))
    }

    fun setTextColor(color: Int) {
        titleView.setTextColor(color)
        detailView.setTextColor(color)
        button.setTextColor(color)
        button.strokeColor = android.content.res.ColorStateList.valueOf(color and 0x66FFFFFF)
    }

    /** 重新判斷原因（換歌、歌詞變成空的時候呼叫） */
    fun refresh() {
        val item = (context as? MainActivity)?.getPlayer()?.currentMediaItem
        if (item?.mediaId != triedMediaId) triedMediaId = null
        val reason = AzuLyricsFetcher.reason(context, item)
        val reasonText = when {
            triedMediaId != null && triedNetError -> context.getString(R.string.azu_lyrics_reason_net_error)
            triedMediaId != null -> context.getString(R.string.azu_lyrics_reason_tried)
            else -> context.getString(when (reason) {
                AzuLyricsFetcher.Reason.DISABLED -> R.string.azu_lyrics_reason_disabled
                AzuLyricsFetcher.Reason.MISSING_INFO -> R.string.azu_lyrics_reason_missing_info
                AzuLyricsFetcher.Reason.NO_NETWORK -> R.string.azu_lyrics_reason_no_network
                AzuLyricsFetcher.Reason.WIFI_ONLY -> R.string.azu_lyrics_reason_wifi_only
                AzuLyricsFetcher.Reason.NOT_FOUND_ONLINE -> R.string.azu_lyrics_reason_not_found
                AzuLyricsFetcher.Reason.UNKNOWN -> R.string.azu_lyrics_reason_unknown
            })
        }
        detailView.text = hangingBullets(context.getString(R.string.azu_lyrics_empty_detail, reasonText))
        // 歌名或歌手空白時上網也查不到，不給按鈕
        button.visibility = if (reason == AzuLyricsFetcher.Reason.MISSING_INFO) GONE else VISIBLE
        if (!searching) {
            button.isEnabled = true
            button.setText(R.string.azu_lyrics_search_once)
        }
    }

    /** 「・」開頭的行換行時，第二行對齊「・」後面的字（手機窄螢幕第三行會換行） */
    private fun hangingBullets(raw: String): CharSequence {
        // 整段只掛一個縮排：每段第一行不縮、換行後縮 1 個字。前提是 azu_lyrics_empty_detail（中、英）
        // 每一行都用全形「・」開頭（全形＝1 字寬）；改字串時要維持。
        // 每行各掛一個縮排時，縮排會疊加（realme 實機看到 3 倍寬），所以不要拆開掛。
        val sb = android.text.SpannableStringBuilder(raw)
        sb.setSpan(android.text.style.LeadingMarginSpan.Standard(0, detailView.textSize.toInt()),
            0, sb.length, android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        return sb
    }

    private fun searchOnce() {
        val activity = context as? MainActivity ?: return
        val player = activity.getPlayer() ?: return
        val mediaId = player.currentMediaItem?.mediaId
        searching = true
        button.isEnabled = false
        button.setText(R.string.azu_lyrics_searching)
        val future = player.sendCustomCommand(
            SessionCommand(GramophonePlaybackService.SERVICE_AZU_FETCH_LYRICS, Bundle.EMPTY),
            Bundle.EMPTY
        )
        future.addListener({
            searching = false
            val extras = runCatching { future.get().extras }.getOrNull()
            // 拿不到結果＝跟播放服務的連線出問題（不是網路），照舊顯示原本的原因，讓使用者再按一次
            if (extras != null) {
                triedNetError = extras.getBoolean("netError")
                // 找到的話服務會送出新歌詞，這個畫面會被藏起來；沒找到就寫明「剛剛找過」
                if (!extras.getBoolean("found")) triedMediaId = mediaId
            }
            refresh()
        }, ContextCompat.getMainExecutor(context))
    }
}
