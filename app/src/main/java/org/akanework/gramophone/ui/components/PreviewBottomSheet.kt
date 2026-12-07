/*
 *     Copyright (C) 2024 Akane Foundation
 *
 *     Gramophone is free software: you can redistribute it and/or modify
 *     it under the terms of the GNU General Public License as published by
 *     the Free Software Foundation, either version 3 of the License, or
 *     (at your option) any later version.
 *
 *     Gramophone is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *     GNU General Public License for more details.
 *
 *     You should have received a copy of the GNU General Public License
 *     along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.akanework.gramophone.ui.components

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import coil3.asDrawable
import coil3.dispose
import coil3.imageLoader
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.error
import coil3.size.Scale
import com.google.android.material.button.MaterialButton
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.playOrPause
import org.akanework.gramophone.logic.startAnimation
import org.akanework.gramophone.ui.MainActivity
import kotlin.math.abs

class PreviewBottomSheet(
    context: Context,
    attrs: AttributeSet?,
    defStyleAttr: Int,
    defStyleRes: Int
) :
    ConstraintLayout(context, attrs, defStyleAttr, defStyleRes), Player.Listener {
    private val activity
        get() = context as MainActivity
    private val instance: MediaController?
        get() = activity.getPlayer()
    private val bottomSheetPreviewCover: ImageView
    private val bottomSheetPreviewTitle: TextView
    private val bottomSheetPreviewSubtitle: TextView
    private val bottomSheetPreviewControllerButton: MaterialButton
    private val bottomSheetPreviewNextButton: MaterialButton

    // 阿梓音樂：迷你播放列左右滑切歌（往左＝下一首、往右＝上一首），點一下仍然打開播放畫面、
    // 往上滑仍交給 BottomSheetBehavior 展開。
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minFling = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private var downX = 0f
    private var downY = 0f
    private var swiping = false
    private var velocityTracker: VelocityTracker? = null

    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) :
            this(context, attrs, defStyleAttr, 0)

    constructor(context: Context, attrs: AttributeSet?) : this(context, attrs, 0)

    init {
        inflate(context, R.layout.preview_player, this)
        bottomSheetPreviewTitle = findViewById(R.id.preview_song_name)
        bottomSheetPreviewSubtitle = findViewById(R.id.preview_artist_name)
        bottomSheetPreviewCover = findViewById(R.id.preview_album_cover)
        bottomSheetPreviewControllerButton = findViewById(R.id.preview_control)
        bottomSheetPreviewNextButton = findViewById(R.id.preview_next)

        bottomSheetPreviewControllerButton.setOnClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
            instance?.playOrPause()
        }

        bottomSheetPreviewNextButton.setOnClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
            instance?.seekToNext()
        }

        activity.controllerViewModel.addRecreationalPlayerListener(activity.lifecycle, this) {
            onPlaybackStateChanged(instance?.playbackState ?: Player.STATE_IDLE)
            onMediaItemTransition(
                instance?.currentMediaItem,
                Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
            )
        }
    }

    // 阿梓音樂：判斷是不是「橫向」滑動（橫向位移超過觸控門檻，且明顯大於直向）
    private fun isHorizontalSwipe(ev: MotionEvent): Boolean {
        val dx = ev.rawX - downX
        val dy = ev.rawY - downY
        return abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.5f
    }

    private fun startSwipe() {
        swiping = true
        // 不讓外層（BottomSheetBehavior）把這次手勢當成往上拉
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                swiping = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                // 從播放／下一首按鈕上開始滑也要能切歌：攔下來，按鈕會收到取消
                if (!swiping && isHorizontalSwipe(ev)) {
                    startSwipe()
                    return true
                }
            }
        }
        return swiping
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                swiping = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                if (!swiping && isHorizontalSwipe(ev)) startSwipe()
                if (swiping) {
                    val dx = ev.rawX - downX
                    translationX = dx * 0.6f
                    alpha = (1f - abs(dx) / width.coerceAtLeast(1)).coerceIn(0.4f, 1f)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                velocityTracker?.addMovement(ev)
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                velocityTracker?.recycle()
                velocityTracker = null
                val dx = ev.rawX - downX
                if (swiping) {
                    swiping = false
                    val farEnough = abs(dx) > width * 0.25f
                    val flung = abs(vx) > minFling * 4 && vx * dx > 0
                    if (farEnough || flung) {
                        ViewCompat.performHapticFeedback(this, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
                        val p = instance
                        if (dx < 0) {
                            p?.seekToNextMediaItem()
                        } else if (p != null) {
                            if (p.hasPreviousMediaItem()) p.seekToPreviousMediaItem() else p.seekTo(0)
                        }
                    }
                    animate().translationX(0f).alpha(1f).setDuration(180).start()
                } else if (abs(dx) < touchSlop && abs(ev.rawY - downY) < touchSlop) {
                    // 點一下：照舊打開全螢幕播放器（由外層 PlayerBottomSheet 處理）
                    (parent as? android.view.View)?.performClick()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.recycle()
                velocityTracker = null
                if (swiping) {
                    swiping = false
                    animate().translationX(0f).alpha(1f).setDuration(180).start()
                }
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        onPlaybackStateChanged(instance?.playbackState ?: Player.STATE_IDLE)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_BUFFERING) return
        val myTag = bottomSheetPreviewControllerButton.getTag(R.id.play_next) as Int?
        if (instance?.isPlaying == true && myTag != 1) {
            bottomSheetPreviewControllerButton.icon =
                AppCompatResources.getDrawable(context, R.drawable.play_anim)
            bottomSheetPreviewControllerButton.icon.startAnimation()
            bottomSheetPreviewControllerButton.setTag(R.id.play_next, 1)
        } else if (instance?.isPlaying == false && myTag != 2) {
            bottomSheetPreviewControllerButton.icon =
                AppCompatResources.getDrawable(context, R.drawable.pause_anim)
            bottomSheetPreviewControllerButton.icon.startAnimation()
            bottomSheetPreviewControllerButton.setTag(R.id.play_next, 2)
        }
    }

    override fun onMediaItemTransition(
        mediaItem: MediaItem?,
        reason: @Player.MediaItemTransitionReason Int
    ) {
        if ((instance?.mediaItemCount ?: 0) > 0) {
            bottomSheetPreviewCover.dispose()
            bottomSheetPreviewCover.loadNoPlaceholder(mediaItem?.mediaMetadata?.artworkUri) {
                // do not react to onStart() which sets placeholder
                scale(Scale.FILL)
                // 阿梓音樂：沒封面用歌名第一個字＋底色
                error(org.akanework.gramophone.azu.AzuLetterCover(mediaItem?.mediaMetadata?.title?.toString()))
            }
            bottomSheetPreviewTitle.text = mediaItem?.mediaMetadata?.title
            bottomSheetPreviewSubtitle.text =
                mediaItem?.mediaMetadata?.artist ?: context.getString(R.string.unknown_artist)
        } else {
            bottomSheetPreviewCover.dispose()
        }
    }
}