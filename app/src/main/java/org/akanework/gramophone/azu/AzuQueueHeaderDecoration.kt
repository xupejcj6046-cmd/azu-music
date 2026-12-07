/*
 *     阿梓音樂：佇列裡標出「正在播放」和「接下來播放」（azu6）。GPL-3.0-or-later。
 *
 *     用 ItemDecoration 畫在項目上方，不插假項目，拖拉排序和刪除的位置計算都不受影響。
 */

package org.akanework.gramophone.azu

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import org.akanework.gramophone.R

class AzuQueueHeaderDecoration(
    private val currentPosition: () -> Int?,
) : RecyclerView.ItemDecoration() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun labelFor(parent: RecyclerView, pos: Int): String? {
        val cur = currentPosition() ?: return null
        val count = parent.adapter?.itemCount ?: 0
        return when {
            pos == cur -> parent.context.getString(R.string.azu_queue_now_playing)
            pos == cur + 1 && pos < count -> parent.context.getString(R.string.azu_queue_up_next)
            else -> null
        }
    }

    private fun headerHeight(parent: RecyclerView) =
        (36 * parent.resources.displayMetrics.density).toInt()

    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        val pos = parent.getChildAdapterPosition(view)
        if (pos == RecyclerView.NO_POSITION) return
        if (labelFor(parent, pos) != null) outRect.top = headerHeight(parent)
    }

    override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val d = parent.resources.displayMetrics.density
        paint.textSize = 14 * parent.resources.displayMetrics.scaledDensity
        paint.color = MaterialColors.getColor(parent, com.google.android.material.R.attr.colorOnSurfaceVariant)
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            val pos = parent.getChildAdapterPosition(child)
            if (pos == RecyclerView.NO_POSITION) continue
            val label = labelFor(parent, pos) ?: continue
            val top = child.top + child.translationY - headerHeight(parent)
            val baseline = top + headerHeight(parent) - 10 * d
            c.drawText(label, parent.paddingLeft + 24 * d, baseline, paint)
        }
    }
}
