package org.akanework.gramophone

import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_COLLAPSED
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_DRAGGING
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_HIDDEN
import com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_SETTLING
import org.akanework.gramophone.azu.AzuSheetState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 阿梓音樂 azu13：從「設定」回來後迷你播放列消失的修正 */
class AzuSheetStateTest {

    /**
     * 模擬主執行緒：訊息照順序一個一個跑。BottomSheetBehavior.setState() 在版面配置進行中只把
     * 改變排到佇列後面（state 不變），不在版面配置中就馬上生效。
     */
    private class Sim(var state: Int, val fixed: Boolean) {
        var count = 0
        var layouting = false
        private val queue = ArrayDeque<() -> Unit>()
        fun post(r: () -> Unit) = queue.addLast(r)
        fun runAll() { while (queue.isNotEmpty()) queue.removeFirst()() }
        fun change(s: Int) { if (layouting) post { state = s } else state = s }

        /** 一次版面配置：期間觸發所有 doOnLayout */
        fun layout(listeners: List<() -> Unit>) { layouting = true; listeners.forEach { it() }; layouting = false }

        /** PlayerBottomSheet.onMediaItemTransition 在 doOnLayout 裡做的事 */
        fun onLayout(capturedHide: Boolean): () -> Unit = {
            if (fixed) post { AzuSheetState.target(count <= 0, state)?.let(::change) }
            else AzuSheetState.target(capturedHide, state)?.let(::change) // 原版：事件當下決定、馬上判斷
        }
    }

    /** 實機 log 的順序：兩個事件都在同一次版面配置裡套用 */
    private fun sameLayout(fixed: Boolean): Int {
        val sim = Sim(STATE_COLLAPSED, fixed)
        sim.count = 0
        val a = sim.onLayout(capturedHide = true)   // 控制器連上，佇列還空
        sim.count = 3
        val b = sim.onLayout(capturedHide = false)  // 佇列還原好
        sim.layout(listOf(a, b))
        sim.runAll()
        return sim.state
    }

    /** 另一種順序：「藏」被排進佇列，「顯示」在那之後才判斷 */
    private fun hideQueuedShowLater(fixed: Boolean): Int {
        val sim = Sim(STATE_COLLAPSED, fixed)
        sim.count = 0
        sim.layout(listOf(sim.onLayout(capturedHide = true)))
        // 修正版：排一輪後判斷時剛好又有版面配置要求 →「藏」再被排到後面
        if (fixed) { sim.layouting = true; sim.runAll(); sim.layouting = false }
        sim.count = 3
        sim.onLayout(capturedHide = false)()
        sim.runAll()
        return sim.state
    }

    @Test
    fun originalLogicHidesThePlayer() {
        assertEquals(STATE_HIDDEN, sameLayout(fixed = false))
        assertEquals(STATE_HIDDEN, hideQueuedShowLater(fixed = false))
    }

    @Test
    fun fixKeepsThePlayerVisible() {
        assertEquals(STATE_COLLAPSED, sameLayout(fixed = true))
        assertEquals(STATE_COLLAPSED, hideQueuedShowLater(fixed = true))
    }

    @Test
    fun emptyQueueStillHides() {
        val sim = Sim(STATE_COLLAPSED, fixed = true)
        sim.layout(listOf(sim.onLayout(capturedHide = true)))
        sim.runAll()
        assertEquals(STATE_HIDDEN, sim.state)
    }

    @Test
    fun target() {
        assertEquals(STATE_HIDDEN, AzuSheetState.target(hide = true, state = STATE_EXPANDED))
        assertNull(AzuSheetState.target(hide = false, state = STATE_EXPANDED))
        assertNull(AzuSheetState.target(hide = false, state = STATE_COLLAPSED))
        assertEquals(STATE_COLLAPSED, AzuSheetState.target(hide = false, state = STATE_HIDDEN))
        assertEquals(STATE_COLLAPSED, AzuSheetState.target(hide = false, state = null))
        // 手指拖著時不打斷；動畫中（可能正要藏起來）照樣要求收合
        assertNull(AzuSheetState.target(hide = false, state = STATE_DRAGGING))
        assertEquals(STATE_COLLAPSED, AzuSheetState.target(hide = false, state = STATE_SETTLING))
        assertEquals(STATE_HIDDEN, AzuSheetState.target(hide = true, state = STATE_DRAGGING))
    }
}
