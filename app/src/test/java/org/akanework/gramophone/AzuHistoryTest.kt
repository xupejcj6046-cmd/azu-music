package org.akanework.gramophone

import org.akanework.gramophone.azu.AzuHistory
import org.junit.Assert.assertEquals
import org.junit.Test

/** 阿梓音樂 azu6：首頁播放紀錄的純邏輯 */
class AzuHistoryTest {
    @Test
    fun recentMovesToFrontWithoutDuplicates() {
        var l = emptyList<String>()
        l = AzuHistory.pushRecent(l, "a", 3)
        l = AzuHistory.pushRecent(l, "b", 3)
        l = AzuHistory.pushRecent(l, "a", 3)
        assertEquals(listOf("a", "b"), l)
        l = AzuHistory.pushRecent(l, "c", 3)
        l = AzuHistory.pushRecent(l, "d", 3)
        assertEquals(listOf("d", "c", "a"), l) // 超過上限丟最舊的
    }

    @Test
    fun countsAndTop() {
        var m = emptyMap<String, Int>()
        repeat(3) { m = AzuHistory.bumpCount(m, "x", 10) }
        m = AzuHistory.bumpCount(m, "y", 10)
        repeat(2) { m = AzuHistory.bumpCount(m, "z", 10) }
        assertEquals(listOf("x", "z", "y"), AzuHistory.top(m, 5))
        assertEquals(listOf("x"), AzuHistory.top(m, 1))
    }

    @Test
    fun countsCapDropsLeastPlayedButKeepsCurrent() {
        var m = mapOf("a" to 5, "b" to 1, "c" to 3)
        m = AzuHistory.bumpCount(m, "new", 3)
        assertEquals(setOf("a", "c", "new"), m.keys) // 丟掉次數最少的 b，剛播的 new 留著
        assertEquals(1, m["new"])
    }
}
