/*
 *     阿梓音樂：歌曲列表的手勢（azu6）。GPL-3.0-or-later。
 *
 *     ・往右滑＝下一首播放、往左滑＝加到佇列最後（同 Apple Music）。滑的時候露出文字和低彩度底色，
 *       超過門檻會震一下；放手後歌曲回原位，跳一個簡短 Snackbar。滑動不會真的把歌移走。
 *     ・長按進入多選：上方列顯示「已選 N 首」，可以「下一首播放／加到最後／加入播放清單／全選」。
 *     ・格狀排列不支援（格狀的長按是上游的選單，保留）。
 */

package org.akanework.gramophone.azu

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import androidx.appcompat.view.ActionMode
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat
import androidx.media3.common.MediaItem
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import com.google.android.material.snackbar.Snackbar
import org.akanework.gramophone.R
import org.akanework.gramophone.ui.MainActivity
import org.akanework.gramophone.ui.adapters.BaseAdapter
import kotlin.math.abs

object AzuSongActions {
    // 跟字母封面同一組低彩度色
    const val COLOR_PLAY_NEXT = 0xFF6F8A6E.toInt() // 鼠尾草綠
    const val COLOR_ADD_END = 0xFF7E8A97.toInt()   // 灰藍

    fun playNext(activity: MainActivity, items: List<MediaItem>) {
        if (items.isEmpty()) return
        val c = activity.getPlayer() ?: return
        val index = if (c.mediaItemCount == 0) 0 else c.currentMediaItemIndex + 1
        c.addMediaItems(index, items)
    }

    fun addToEnd(activity: MainActivity, items: List<MediaItem>) {
        if (items.isEmpty()) return
        val c = activity.getPlayer() ?: return
        // 隨機播放時，上游會把新歌插在「原本清單最後一首」後面，那首在隨機順序裡可能排在中間；
        // 改插在「隨機順序最後一首」後面，才會真的最後播、佇列也顯示在最後。
        if (c.shuffleModeEnabled && c.mediaItemCount > 0) {
            val last = c.currentTimeline.getLastWindowIndex(true)
            if (last >= 0) {
                c.addMediaItems(last + 1, items)
                return
            }
        }
        c.addMediaItems(items)
    }

    fun snack(activity: MainActivity, text: CharSequence) {
        val root = activity.findViewById<View>(R.id.container) ?: activity.window.decorView
        Snackbar.make(root, text, Snackbar.LENGTH_SHORT).apply {
            // 別被底部播放列蓋住
            if (activity.playerBottomSheet.actuallyVisible)
                anchorView = activity.findViewById(R.id.preview_player)
        }.show()
    }
}

/** 左右滑加佇列。swipe 門檻設成永遠到不了，所以歌不會被滑走，由我們自己判斷放手時有沒有超過 30%。 */
class AzuSongSwipeCallback(
    private val activity: MainActivity,
    private val ownsHolder: (RecyclerView.ViewHolder) -> Boolean,
    private val itemAt: (Int) -> MediaItem?,
    private val enabled: () -> Boolean,
) : ItemTouchHelper.Callback() {

    private var activeHolder: RecyclerView.ViewHolder? = null
    private var activeDx = 0f
    private var armed = false
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int {
        if (!enabled() || !ownsHolder(vh)) return 0
        return makeMovementFlags(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT)
    }

    override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = false
    override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {}
    override fun isLongPressDragEnabled() = false
    override fun getSwipeThreshold(vh: RecyclerView.ViewHolder) = 2f
    override fun getSwipeEscapeVelocity(defaultValue: Float) = Float.MAX_VALUE

    override fun onChildDraw(
        c: Canvas, rv: RecyclerView, vh: RecyclerView.ViewHolder,
        dX: Float, dY: Float, actionState: Int, isCurrentlyActive: Boolean
    ) {
        if (actionState != ItemTouchHelper.ACTION_STATE_SWIPE) {
            super.onChildDraw(c, rv, vh, dX, dY, actionState, isCurrentlyActive)
            return
        }
        val v = vh.itemView
        val w = v.width.toFloat().coerceAtLeast(1f)
        if (isCurrentlyActive) {
            activeHolder = vh
            activeDx = dX
            val nowArmed = abs(dX) > w * 0.3f
            if (nowArmed && !armed)
                ViewCompat.performHapticFeedback(v, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
            armed = nowArmed
        } else if (activeHolder === vh) {
            // 剛放手：超過門檻就執行。快速甩的時候可能來不及畫出「超過門檻」的那一格，
            // 所以也看放手那一刻的位置（回彈動畫的第一格就是放手的位置）
            val releasedDx = if (abs(dX) > abs(activeDx)) dX else activeDx
            if (armed || abs(releasedDx) > w * 0.3f) {
                if (!armed) ViewCompat.performHapticFeedback(v, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
                perform(vh, releasedDx > 0)
            }
            activeHolder = null
            armed = false
        }
        val shown = dX.coerceIn(-w * 0.45f, w * 0.45f) // 最多滑出 45%，不會整首滑走
        if (shown != 0f) {
            val right = shown > 0
            val d = v.resources.displayMetrics.density
            bg.color = if (right) AzuSongActions.COLOR_PLAY_NEXT else AzuSongActions.COLOR_ADD_END
            bg.alpha = if (isCurrentlyActive && abs(dX) > w * 0.3f) 255 else 170
            val l = if (right) v.left.toFloat() else v.right + shown
            val r = if (right) v.left + shown else v.right.toFloat()
            c.drawRect(l, v.top.toFloat(), r, v.bottom.toFloat(), bg)
            text.textSize = 15 * v.resources.displayMetrics.scaledDensity
            val label = v.context.getString(
                if (right) R.string.azu_swipe_play_next else R.string.azu_swipe_add_end)
            val tw = text.measureText(label)
            val y = v.top + v.height / 2f - (text.descent() + text.ascent()) / 2
            c.save()
            c.clipRect(l, v.top.toFloat(), r, v.bottom.toFloat())
            c.drawText(label, if (right) v.left + 20 * d else v.right - 20 * d - tw, y, text)
            c.restore()
        }
        super.onChildDraw(c, rv, vh, shown, dY, actionState, isCurrentlyActive)
    }

    private fun perform(vh: RecyclerView.ViewHolder, right: Boolean) {
        val pos = vh.bindingAdapterPosition
        if (pos == RecyclerView.NO_POSITION) return
        val item = itemAt(pos) ?: return
        val title = item.mediaMetadata.title ?: ""
        if (right) {
            AzuSongActions.playNext(activity, listOf(item))
            AzuSongActions.snack(activity, activity.getString(R.string.azu_snack_play_next, title))
        } else {
            AzuSongActions.addToEnd(activity, listOf(item))
            AzuSongActions.snack(activity, activity.getString(R.string.azu_snack_add_end, title))
        }
    }

    /**
     * 在歌曲列上按下時，請外層分頁（ViewPager2）這次不要把左右滑當成換分頁，
     * 否則分頁會先把手勢搶走，歌曲滑不動。直向捲動不受影響（由列表自己處理）。
     */
    fun touchGuard(): RecyclerView.OnItemTouchListener = object : RecyclerView.SimpleOnItemTouchListener() {
        override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN && enabled()) {
                val child = rv.findChildViewUnder(e.x, e.y)
                val vh = child?.let { rv.getChildViewHolder(it) }
                if (vh != null && ownsHolder(vh)) rv.parent?.requestDisallowInterceptTouchEvent(true)
            }
            return false
        }
    }
}

/** 長按多選。狀態存在 adapter 裡，畫面上方用系統的 ActionMode 列（主題已設定蓋在工具列上）。 */
class AzuSongSelection(
    private val activity: MainActivity,
    private val songs: () -> List<MediaItem>,
    private val notifyChanged: (Int?) -> Unit,
) : ActionMode.Callback {

    private val selected = LinkedHashSet<String>()
    private var mode: ActionMode? = null
    val active get() = mode != null

    fun isSelected(item: MediaItem) = item.mediaId in selected

    fun onLongPress(pos: Int): Boolean {
        val item = songs().getOrNull(pos) ?: return false
        if (mode == null) {
            selected.clear()
            selected.add(item.mediaId)
            mode = activity.startSupportActionMode(this)
            notifyChanged(null)
        } else {
            toggle(pos)
        }
        return true
    }

    fun toggle(pos: Int) {
        val item = songs().getOrNull(pos) ?: return
        if (!selected.remove(item.mediaId)) selected.add(item.mediaId)
        if (selected.isEmpty()) {
            mode?.finish()
            return
        }
        updateTitle()
        notifyChanged(pos)
    }

    fun finish() {
        mode?.finish()
    }

    private fun updateTitle() {
        mode?.title = activity.getString(R.string.azu_select_count, selected.size)
    }

    private fun selectedItems(): List<MediaItem> = songs().filter { it.mediaId in selected }

    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
        mode.menuInflater.inflate(R.menu.azu_song_selection, menu)
        this.mode = mode
        updateTitle()
        return true
    }

    override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false

    override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
        val items = selectedItems()
        when (item.itemId) {
            R.id.azu_sel_play_next -> {
                AzuSongActions.playNext(activity, items)
                AzuSongActions.snack(activity, activity.getString(R.string.azu_snack_play_next_n, items.size))
            }
            R.id.azu_sel_add_end -> {
                AzuSongActions.addToEnd(activity, items)
                AzuSongActions.snack(activity, activity.getString(R.string.azu_snack_add_end_n, items.size))
            }
            R.id.azu_sel_add_playlist -> {
                // 伺服器的歌不是手機檔案，不能進播放清單
                val local = items.filterNot { it.mediaId.startsWith(AzuSubsonic.MEDIA_ID_PREFIX) }
                if (local.isNotEmpty()) activity.addToPlaylistDialog(local)
            }
            R.id.azu_sel_select_all -> {
                songs().forEach { selected.add(it.mediaId) }
                updateTitle()
                notifyChanged(null)
                return true
            }
            else -> return false
        }
        mode.finish()
        return true
    }

    override fun onDestroyActionMode(mode: ActionMode) {
        this.mode = null
        selected.clear()
        notifyChanged(null)
    }

    /** 綁定列表項目時呼叫：選到的那列換底色 */
    @SuppressLint("UseKtx")
    fun bind(holder: BaseAdapter.ViewHolder, item: MediaItem) {
        val v = holder.itemView
        if (v.getTag(R.id.azu_tag_bg) == null) v.setTag(R.id.azu_tag_bg, v.background ?: Unit)
        if (isSelected(item)) {
            v.setBackgroundColor(MaterialColors.getColor(v, com.google.android.material.R.attr.colorSecondaryContainer))
        } else {
            val orig = v.getTag(R.id.azu_tag_bg)
            v.background = orig as? android.graphics.drawable.Drawable
        }
        v.isSelected = isSelected(item)
    }
}
