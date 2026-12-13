package org.akanework.gramophone.azu

import com.google.android.material.bottomsheet.BottomSheetBehavior

/**
 * 阿梓音樂 azu13：底部迷你播放列該藏還是該出來（純邏輯，單元測試用）。
 *
 * 原版問題：從「設定」等別的畫面回來時，播放服務可能剛被系統收掉又重建。控制器連上的當下佇列還是空的
 * （要求「藏」），幾毫秒後佇列還原好（要求「顯示」）。兩次判斷各自在事件當下就決定要藏或顯示，
 * 而 BottomSheetBehavior 在版面配置進行中被 setState() 時只排到下一輪才做、state 還是舊的；
 * 第二次判斷讀到舊的「已經收合」以為不用動，晚一步生效的「藏」就蓋掉了 → 播放列消失到重開 App。
 *
 * 修法（PlayerBottomSheet.onMediaItemTransition）：版面配置完再排一輪才判斷——排進去的 setState
 * 都先生效了，讀到的 state 才是真的；佇列數量也到那時才看，不用事件當下的舊值。
 */
object AzuSheetState {

    /** 回傳要切到的狀態；不用動回 null。[hide]：佇列是空的或這一頁不要播放列 */
    fun target(hide: Boolean, state: Int?): Int? {
        if (hide) return BottomSheetBehavior.STATE_HIDDEN
        // 使用者正用手指拖著（拖著的一定不是藏起來的）：不打斷。動畫中（SETTLING）不能跳過，
        // 那可能正是晚到的「藏」，跳過就又消失了
        if (state == BottomSheetBehavior.STATE_DRAGGING) return null
        return if (state != BottomSheetBehavior.STATE_EXPANDED
            && state != BottomSheetBehavior.STATE_COLLAPSED
        ) BottomSheetBehavior.STATE_COLLAPSED else null
    }
}
