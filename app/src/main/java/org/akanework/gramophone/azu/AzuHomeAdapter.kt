/*
 *     阿梓音樂：「首頁」分頁（azu6）。GPL-3.0-or-later。
 *
 *     四排橫向卡片：最近播放、最常播、最近加進手機、隨機一個作品。
 *     播放紀錄來自 AzuHistory（App 自己記的），歌曲和作品沿用曲庫已經讀好的清單，不另外查資料庫。
 *     點卡片＝從這排的那首開始播；長按＝下一首播放／加到佇列最後。
 */

package org.akanework.gramophone.azu

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.PopupMenu
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import coil3.request.crossfade
import coil3.request.error
import coil3.request.placeholder
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.setMediaItemsSeamlessly
import org.akanework.gramophone.logic.ui.ItemHeightHelper
import org.akanework.gramophone.logic.ui.MyRecyclerView
import org.akanework.gramophone.ui.MainActivity
import org.akanework.gramophone.ui.adapters.BaseAdapter
import org.akanework.gramophone.ui.adapters.Sorter
import org.akanework.gramophone.ui.fragments.AdapterFragment
import org.akanework.gramophone.ui.fragments.GeneralSubFragment
import uk.akane.libphonograph.items.Genre
import uk.akane.libphonograph.items.addDate

class AzuHomeAdapter(private val fragment: Fragment) :
    AdapterFragment.BaseInterface<AzuHomeAdapter.RowHolder>() {

    companion object {
        private const val ROW_SIZE = 20
    }

    private enum class Kind { RECENT, MOST, ADDED, WORK }

    private data class Row(val kind: Kind, val songs: List<MediaItem>, val work: Genre?)

    override val context: Context = fragment.requireContext()
    private val activity get() = context as MainActivity
    override val layoutInflater: LayoutInflater get() = fragment.layoutInflater
    override val canChangeLayout = false
    override val sortType: StateFlow<Sorter.Type> = MutableStateFlow(Sorter.Type.None)
    override val sortTypes: Set<Sorter.Type> = setOf(Sorter.Type.None)
    override var layoutType: BaseAdapter.LayoutType? = null
    override fun sort(type: Sorter.Type) {}
    override val itemCountForDecor get() = itemCount
    override val concatAdapter by lazy { ConcatAdapter(this) }
    override val itemHeightHelper: ItemHeightHelper? = null
    override fun getPopupText(view: View, position: Int): CharSequence = ""

    private var rows: List<Row> = Kind.entries.map { Row(it, emptyList(), null) }
    private var recyclerView: MyRecyclerView? = null
    private var workId: Long? = null
    private var lastSongs: List<MediaItem> = emptyList()
    private var lastWorks: List<Genre> = emptyList()

    init {
        val owner = fragment.viewLifecycleOwner
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val history = callbackFlow {
                    val prefs = AzuHistory.prefs(context)
                    val l = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
                    prefs.registerOnSharedPreferenceChangeListener(l)
                    trySend(Unit)
                    awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(l) }
                }
                combine(activity.reader.songListFlow, activity.reader.azuWorkListFlow, history) { s, w, _ ->
                    s to w
                }.collect { (songs, works) ->
                    lastSongs = songs ?: emptyList()
                    lastWorks = works ?: emptyList()
                    rebuild()
                }
            }
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun rebuild() {
        val songs = lastSongs
        val byId = songs.associateBy { it.mediaId }
        val recent = AzuHistory.recent(context).mapNotNull { byId[it] }.take(ROW_SIZE)
        val most = AzuHistory.mostPlayed(context, ROW_SIZE * 2).mapNotNull { byId[it] }.take(ROW_SIZE)
        val added = songs.sortedByDescending { it.mediaMetadata.addDate ?: -1 }.take(ROW_SIZE)
        val works = lastWorks.filter { it.songList.isNotEmpty() }
        var work = works.firstOrNull { it.id == workId }
        if (work == null && works.isNotEmpty()) {
            work = works.random()
            workId = work.id
        }
        rows = listOf(
            Row(Kind.RECENT, recent, null),
            Row(Kind.MOST, most, null),
            Row(Kind.ADDED, added, null),
            Row(Kind.WORK, work?.songList ?: emptyList(), work),
        )
        notifyDataSetChanged()
        recyclerView?.post { reportFullyDrawn() }
    }

    private fun shuffleWork() {
        val works = lastWorks.filter { it.songList.isNotEmpty() && it.id != workId }
        if (works.isEmpty()) return
        workId = works.random().id
        rebuild()
    }

    override fun onAttachedToRecyclerView(recyclerView: MyRecyclerView) {
        this.recyclerView = recyclerView
    }

    override fun onDetachedFromRecyclerView(recyclerView: MyRecyclerView) {
        this.recyclerView = null
    }

    override fun onTabReselected() {
        recyclerView?.smoothScrollToPosition(0)
    }

    override fun getItemCount() = rows.size

    // 用自己的版面 id 當類型，避免跟其他分頁共用的 RecycledViewPool 混在一起
    override fun getItemViewType(position: Int) = R.layout.azu_home_row

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowHolder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.azu_home_row, parent, false)
        return RowHolder(v)
    }

    override fun onBindViewHolder(holder: RowHolder, position: Int) {
        val row = rows[position]
        holder.title.text = when (row.kind) {
            Kind.RECENT -> context.getString(R.string.azu_home_recent)
            Kind.MOST -> context.getString(R.string.azu_home_most)
            Kind.ADDED -> context.getString(R.string.azu_home_added)
            Kind.WORK -> row.work?.title?.let { context.getString(R.string.azu_home_work, it) }
                ?: context.getString(R.string.azu_home_work_none)
        }
        // 作品那排：標題點了打開作品頁，右邊「換一個」
        if (row.kind == Kind.WORK && row.work != null) {
            holder.action.visibility = View.VISIBLE
            holder.action.setText(R.string.azu_home_work_shuffle)
            holder.action.setOnClickListener { shuffleWork() }
            holder.title.setOnClickListener {
                activity.startFragment(GeneralSubFragment()) {
                    putString("Id", row.work.id?.toString())
                    putInt("Item", R.id.azu_work)
                }
            }
        } else {
            holder.action.visibility = View.GONE
            holder.title.setOnClickListener(null)
            holder.title.isClickable = false
        }
        holder.empty.visibility = if (row.songs.isEmpty()) View.VISIBLE else View.GONE
        holder.cards.visibility = if (row.songs.isEmpty()) View.GONE else View.VISIBLE
        holder.empty.setText(when (row.kind) {
            Kind.RECENT -> R.string.azu_home_recent_empty
            Kind.MOST -> R.string.azu_home_most_empty
            Kind.ADDED -> R.string.azu_home_added_empty
            Kind.WORK -> R.string.azu_home_work_empty
        })
        holder.cardAdapter.submit(row.songs, holder.title.text.toString())
        holder.cards.scrollToPosition(0)
    }

    inner class RowHolder(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.azu_home_row_title)
        val action: MaterialButton = v.findViewById(R.id.azu_home_row_action)
        val empty: TextView = v.findViewById(R.id.azu_home_row_empty)
        val cards: RecyclerView = v.findViewById(R.id.azu_home_cards)
        val cardAdapter = CardAdapter()

        init {
            cards.layoutManager = LinearLayoutManager(v.context, LinearLayoutManager.HORIZONTAL, false)
            cards.adapter = cardAdapter
            cards.isNestedScrollingEnabled = false
            // 橫向捲卡片時，不要讓外層分頁（ViewPager2）搶去換分頁；
            // 但看出是上下滑時要放手，讓整個首頁可以上下捲
            cards.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
                private var x0 = 0f
                private var y0 = 0f
                private val slop = android.view.ViewConfiguration.get(v.context).scaledTouchSlop
                override fun onInterceptTouchEvent(rv: RecyclerView, e: android.view.MotionEvent): Boolean {
                    when (e.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> {
                            x0 = e.x; y0 = e.y
                            if (rv.canScrollHorizontally(1) || rv.canScrollHorizontally(-1))
                                rv.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        android.view.MotionEvent.ACTION_MOVE -> {
                            val dx = kotlin.math.abs(e.x - x0)
                            val dy = kotlin.math.abs(e.y - y0)
                            if (dy > slop && dy > dx) rv.parent?.requestDisallowInterceptTouchEvent(false)
                        }
                    }
                    return false
                }
            })
        }
    }

    inner class CardAdapter : RecyclerView.Adapter<CardHolder>() {
        private var songs: List<MediaItem> = emptyList()
        private var queueTitle = ""

        @SuppressLint("NotifyDataSetChanged")
        fun submit(list: List<MediaItem>, title: String) {
            songs = list
            queueTitle = title
            notifyDataSetChanged()
        }

        override fun getItemCount() = songs.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            CardHolder(LayoutInflater.from(parent.context).inflate(R.layout.azu_home_card, parent, false))

        override fun onBindViewHolder(holder: CardHolder, position: Int) {
            val item = songs[position]
            val md = item.mediaMetadata
            holder.title.text = md.title
            holder.subtitle.text = md.artist ?: context.getString(R.string.unknown_artist)
            val letter = AzuLetterCover(md.title?.toString())
            holder.cover.load(md.artworkUri) {
                placeholder(letter)
                error(letter)
                crossfade(true)
            }
            holder.itemView.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                activity.getPlayer()?.apply {
                    setMediaItemsSeamlessly(songs, pos, queueTitle)
                    prepare()
                    play()
                }
            }
            holder.itemView.setOnLongClickListener { v ->
                val pos = holder.bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnLongClickListener false
                val song = songs[pos]
                PopupMenu(v.context, v).apply {
                    menu.add(0, 1, 0, R.string.azu_home_play_next)
                    menu.add(0, 2, 1, R.string.azu_home_add_end)
                    setOnMenuItemClickListener {
                        val t = song.mediaMetadata.title ?: ""
                        if (it.itemId == 1) {
                            AzuSongActions.playNext(activity, listOf(song))
                            AzuSongActions.snack(activity, context.getString(R.string.azu_snack_play_next, t))
                        } else {
                            AzuSongActions.addToEnd(activity, listOf(song))
                            AzuSongActions.snack(activity, context.getString(R.string.azu_snack_add_end, t))
                        }
                        true
                    }
                }.show()
                true
            }
        }
    }

    class CardHolder(v: View) : RecyclerView.ViewHolder(v) {
        val cover: ImageView = v.findViewById(R.id.azu_home_card_cover)
        val title: TextView = v.findViewById(R.id.azu_home_card_title)
        val subtitle: TextView = v.findViewById(R.id.azu_home_card_subtitle)
    }
}
