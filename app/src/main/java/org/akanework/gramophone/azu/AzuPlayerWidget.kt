/*
 *     阿梓音樂：桌面播放小工具（封面、歌名、上一首／播放暫停／下一首）。GPL-3.0-or-later。
 */

package org.akanework.gramophone.azu

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.RemoteViews
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.media3.common.Player
import androidx.media3.session.PlaybackPendingIntentBuilder
import coil3.BitmapImage
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.GramophonePlaybackService
import org.akanework.gramophone.ui.MainActivity

/** 不碰 Android 的判斷，放這裡方便用 JVM 測試。 */
object AzuPlayerWidgetLogic {

    enum class PlayButton { PAUSE, RESUME, OPEN_APP }

    /**
     * 播放鍵按下去要做什麼。
     * - 服務在跑而且正在播（或準備播）→ 暫停
     * - 服務在跑但暫停中，或服務關了但有上次的播放紀錄 → 接著播（前景啟動服務，系統允許從小工具這樣做）
     * - 什麼都沒有 → 打開 App（前景啟動服務卻沒東西播，系統會判定逾時讓 App 當掉）
     */
    fun playButton(serviceRunning: Boolean, playWhenReady: Boolean, hasLastPlayed: Boolean): PlayButton =
        when {
            serviceRunning && playWhenReady -> PlayButton.PAUSE
            serviceRunning || hasLastPlayed -> PlayButton.RESUME
            else -> PlayButton.OPEN_APP
        }

    /** 上一首／下一首只在服務在跑、而且有歌時才有用（跟系統媒體鍵的規則一樣）。 */
    fun skipEnabled(serviceRunning: Boolean, hasItem: Boolean) = serviceRunning && hasItem

    /** 第一行歌名、第二行歌手；沒有歌時顯示 App 名稱和提示。換行壓成一行。 */
    fun texts(title: String?, artist: String?, appName: String, idleHint: String): Pair<String, String> {
        val t = oneLine(title)
        if (t.isEmpty()) return appName to idleHint
        return t to oneLine(artist)
    }

    private fun oneLine(s: String?) = s?.replace(Regex("\\s+"), " ")?.trim() ?: ""

    /** 置中裁成正方形：回傳 [left, top, size]。 */
    fun squareCrop(width: Int, height: Int): List<Int> {
        val size = minOf(width, height)
        return listOf((width - size) / 2, (height - size) / 2, size)
    }
}

class AzuPlayerWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        update(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle?
    ) {
        update(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_PREV, ACTION_NEXT, ACTION_PAUSE -> {
                val service = GramophonePlaybackService.instanceForWidgetAndLyricsOnly
                if (service == null) {
                    // 服務剛好關掉了：畫面重畫一次，按鈕會換成正確的樣子
                    update(context)
                } else {
                    service.azuWidgetCommand(intent.action!!)
                }
            }
            else -> super.onReceive(context, intent)
        }
    }

    /** 從播放服務拿到的目前狀態。 */
    class Snapshot(
        val mediaId: String,
        val title: String?,
        val artist: String?,
        val artworkUri: Uri?,
        val artworkData: ByteArray?,
        val playWhenReady: Boolean,
    )

    companion object {
        private const val TAG = "AzuPlayerWidget"
        const val ACTION_PREV = "com.azucat.music.widget.PREV"
        const val ACTION_NEXT = "com.azucat.music.widget.NEXT"
        const val ACTION_PAUSE = "com.azucat.music.widget.PAUSE"
        private const val PREFS = "azu_player_widget"
        private const val COVER_PX = 192

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var coverJob: Job? = null
        // 只留目前這首的封面，切歌才重新讀
        private var cachedCoverKey: String? = null
        private var cachedCover: Bitmap? = null
        // 目前要讀的是哪一首（讀完時對得上才放進快取）
        private var loadingCoverKey: String? = null
        // 字母封面也只留最近一張，同一首歌播放／暫停時不重畫
        private var letterTitle: String? = null
        private var letterBitmap: Bitmap? = null

        private fun ids(context: Context, awm: AppWidgetManager): IntArray =
            awm.getAppWidgetIds(ComponentName(context, AzuPlayerWidgetProvider::class.java))

        fun hasWidget(context: Context): Boolean {
            val awm = AppWidgetManager.getInstance(context) ?: return false
            return ids(context, awm).isNotEmpty()
        }

        /** 播放狀態、歌曲、封面有變時由播放服務呼叫；服務關掉時也呼叫一次。要在主執行緒呼叫。 */
        fun update(context: Context) {
            val app = context.applicationContext
            val awm = AppWidgetManager.getInstance(app) ?: return
            val widgetIds = ids(app, awm)
            if (widgetIds.isEmpty()) return
            val service = GramophonePlaybackService.instanceForWidgetAndLyricsOnly
            val snap = service?.azuWidgetSnapshot()
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            // 服務在跑時記下目前這首，服務關掉後小工具還能顯示「上次聽的歌」
            if (snap != null && (prefs.getString("id", null) != snap.mediaId ||
                        prefs.getString("title", null) != snap.title ||
                        prefs.getString("artist", null) != snap.artist ||
                        prefs.getString("artwork", null) != snap.artworkUri?.toString())
            ) {
                prefs.edit {
                    putString("title", snap.title)
                    putString("artist", snap.artist)
                    putString("artwork", snap.artworkUri?.toString())
                    putString("id", snap.mediaId)
                }
            }
            val title = snap?.title ?: prefs.getString("title", null)
            val artist = snap?.artist ?: prefs.getString("artist", null)
            val coverKey = snap?.mediaId ?: prefs.getString("id", null)
            val artworkUri = snap?.artworkUri ?: prefs.getString("artwork", null)?.toUri()
            val hasLastPlayed = !app.getSharedPreferences("LastPlayedManager", 0)
                .getString("last_played_grp", null).isNullOrEmpty()

            val playButton = AzuPlayerWidgetLogic.playButton(
                serviceRunning = service != null,
                playWhenReady = snap?.playWhenReady == true,
                hasLastPlayed = hasLastPlayed,
            )
            val skip = AzuPlayerWidgetLogic.skipEnabled(service != null, snap != null)
            val (line1, line2) = AzuPlayerWidgetLogic.texts(
                title, artist,
                appName = app.getString(R.string.app_name),
                // 正在放的歌剛好沒歌名時，不要寫「按播放鍵繼續聽」誤導
                idleHint = if (snap != null) "" else app.getString(R.string.azu_widget_idle),
            )
            val coverKnown = coverKey != null && coverKey == cachedCoverKey
            val cover = if (coverKnown) cachedCover else null
            val views = build(app, line1, line2, playButton, skip, cover ?: letterCover(title))
            for (id in widgetIds) awm.updateAppWidget(id, views)

            if (!coverKnown && coverKey != null && coverKey != loadingCoverKey &&
                (artworkUri != null || snap?.artworkData != null)
            ) {
                coverJob?.cancel()
                loadingCoverKey = coverKey
                val data: Any = snap?.artworkData ?: artworkUri!!
                coverJob = scope.launch {
                    val bmp = withContext(Dispatchers.IO) { loadCover(app, data) }
                    ensureActive()
                    // 讀的時候已經換歌（又開始讀別首）就丟掉，不要把舊歌的封面記成新歌的
                    if (loadingCoverKey != coverKey) return@launch
                    loadingCoverKey = null
                    // 讀不到也記下來（null），同一首歌暫停／播放時不會一直重讀
                    cachedCoverKey = coverKey
                    cachedCover = bmp
                    if (bmp != null) update(app)
                }
            }
        }

        private fun build(
            context: Context, line1: String, line2: String,
            playButton: AzuPlayerWidgetLogic.PlayButton, skipEnabled: Boolean, cover: Bitmap,
        ): RemoteViews = RemoteViews(context.packageName, R.layout.azu_player_widget).apply {
            setTextViewText(R.id.azu_widget_title, line1)
            setTextViewText(R.id.azu_widget_artist, line2)
            setImageViewBitmap(R.id.azu_widget_cover, cover)
            val openApp = PendingIntent.getActivity(
                context, REQ_OPEN,
                Intent(context, MainActivity::class.java)
                    .setAction(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            setOnClickPendingIntent(R.id.azu_widget_cover, openApp)
            setOnClickPendingIntent(R.id.azu_widget_texts, openApp)

            setOnClickPendingIntent(R.id.azu_widget_prev, broadcast(context, ACTION_PREV, REQ_PREV))
            setOnClickPendingIntent(R.id.azu_widget_next, broadcast(context, ACTION_NEXT, REQ_NEXT))
            val alpha = if (skipEnabled) 255 else 90
            setInt(R.id.azu_widget_prev, "setImageAlpha", alpha)
            setInt(R.id.azu_widget_next, "setImageAlpha", alpha)

            when (playButton) {
                AzuPlayerWidgetLogic.PlayButton.PAUSE -> {
                    setImageViewResource(R.id.azu_widget_play, R.drawable.ic_pause_filled)
                    setContentDescription(R.id.azu_widget_play, context.getString(R.string.azu_widget_pause))
                    setOnClickPendingIntent(R.id.azu_widget_play, broadcast(context, ACTION_PAUSE, REQ_PAUSE))
                }
                AzuPlayerWidgetLogic.PlayButton.RESUME -> {
                    setImageViewResource(R.id.azu_widget_play, R.drawable.ic_play_arrow_filled)
                    setContentDescription(R.id.azu_widget_play, context.getString(R.string.play))
                    // 跟通知列的播放鍵同一招：用媒體鍵前景啟動服務，服務關了也能接著播
                    setOnClickPendingIntent(
                        R.id.azu_widget_play,
                        PlaybackPendingIntentBuilder(
                            context, Player.COMMAND_PLAY_PAUSE, GramophonePlaybackService::class.java
                        ).setStartAsForegroundService(true).build()
                    )
                }
                AzuPlayerWidgetLogic.PlayButton.OPEN_APP -> {
                    setImageViewResource(R.id.azu_widget_play, R.drawable.ic_play_arrow_filled)
                    setContentDescription(R.id.azu_widget_play, context.getString(R.string.play))
                    setOnClickPendingIntent(R.id.azu_widget_play, openApp)
                }
            }
        }

        private const val REQ_OPEN = 7100
        private const val REQ_PREV = 7101
        private const val REQ_NEXT = 7102
        private const val REQ_PAUSE = 7103

        private fun broadcast(context: Context, action: String, req: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context, req,
                Intent(context, AzuPlayerWidgetProvider::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        private suspend fun loadCover(context: Context, data: Any): Bitmap? = try {
            // 注意：取消（換歌）要往外丟，不能當成「讀不到」
            val result = withTimeoutOrNull(10_000) {
                context.imageLoader.execute(
                    ImageRequest.Builder(context)
                        .data(data)
                        .size(COVER_PX, COVER_PX)
                        .allowHardware(false)
                        .build()
                )
            }
            (result?.image as? BitmapImage)?.bitmap?.let { rounded(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "cover load failed", e)
            null
        }

        /** 沒封面：跟 App 裡一樣用歌名第一個字＋底色。 */
        private fun letterCover(title: String?): Bitmap {
            letterBitmap?.let { if (title == letterTitle) return it }
            val bmp = Bitmap.createBitmap(COVER_PX, COVER_PX, Bitmap.Config.ARGB_8888)
            val d = AzuLetterCover(title)
            d.setBounds(0, 0, COVER_PX, COVER_PX)
            d.draw(Canvas(bmp))
            return rounded(bmp).also { letterTitle = title; letterBitmap = it }
        }

        /** 裁成正方形、縮到小工具用的大小、切圓角（RemoteViews 在舊版 Android 沒辦法自己切）。 */
        private fun rounded(src: Bitmap): Bitmap {
            val (left, top, size) = AzuPlayerWidgetLogic.squareCrop(src.width, src.height)
            val out = Bitmap.createBitmap(COVER_PX, COVER_PX, Bitmap.Config.ARGB_8888)
            val shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                val scale = COVER_PX.toFloat() / size
                setLocalMatrix(android.graphics.Matrix().apply {
                    setTranslate(-left.toFloat(), -top.toFloat())
                    postScale(scale, scale)
                })
            }
            val radius = COVER_PX * 0.16f
            Canvas(out).drawRoundRect(
                RectF(0f, 0f, COVER_PX.toFloat(), COVER_PX.toFloat()), radius, radius,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
            )
            return out
        }
    }
}
