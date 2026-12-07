package org.akanework.gramophone

import org.akanework.gramophone.azu.AzuLetterCover
import org.junit.Assert.assertEquals
import org.junit.Test

class AzuLetterCoverTest {
    @Test
    fun firstLetter() {
        assertEquals("C", AzuLetterCover.firstLetter("cagayake!GIRLS"))
        assertEquals("残", AzuLetterCover.firstLetter("残酷な天使のテーゼ"))
        assertEquals("ア", AzuLetterCover.firstLetter("アイドル"))
        assertEquals("東", AzuLetterCover.firstLetter("[東京喰種] OP1 unravel")) // 跳過括號
        assertEquals("U", AzuLetterCover.firstLetter("01 unravel")) // 跳過編號
        assertEquals("1", AzuLetterCover.firstLetter("1984")) // 全是數字就拿第一個
        assertEquals("♪", AzuLetterCover.firstLetter("  "))
        assertEquals("♪", AzuLetterCover.firstLetter(null))
    }

    @Test
    fun sameNameSameColor() {
        assertEquals(AzuLetterCover.colorOf("unravel"), AzuLetterCover.colorOf("unravel"))
    }
}
