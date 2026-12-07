package org.akanework.gramophone

import org.akanework.gramophone.azu.AzuReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AzuReportTest {
    private fun enc(s: String) = AzuReport.encodedLength(s)

    // 真的表單網址前段（到 entry=），算總長用
    private val prefix = "https://docs.google.com/forms/d/e/1FAIpQLSdI_ZicJGQrbLIsnigq_tB9jCK4y2tdcmHyxwm9f0l2nHnLvg/viewform?usp=pp_url&entry.1063932174="

    @Test
    fun encodedLengthMatchesUriEncode() {
        assertEquals(3, enc("abc"))
        assertEquals(3, enc(" ")) // 空白變 %20
        assertEquals(9, enc("中")) // UTF-8 三個位元組
        assertEquals(10, enc("-_.!~*'()a"))
    }

    @Test
    fun shortBodyUnchanged() {
        val body = "App: 阿梓音樂 1.1.2-azu4\n\n【問題描述】\n播到一半停了"
        assertEquals(body, AzuReport.formText(body, prefix.length, "\n…截斷"))
    }

    @Test
    fun longChineseBodyFitsAndKeepsHead() {
        val body = "App: 阿梓音樂\n【問題描述】" + "中文說明".repeat(2000)
        val out = AzuReport.formText(body, prefix.length, "\n…截斷")
        assertTrue(prefix.length + enc(out) <= AzuReport.FORM_MAX_URL)
        assertTrue(out.startsWith("App: 阿梓音樂"))
        assertTrue(out.endsWith("\n…截斷"))
        // 再多一個字就會超過，表示有盡量塞滿
        val kept = out.removeSuffix("\n…截斷")
        assertTrue(prefix.length + enc(body.take(kept.length + 1) + "\n…截斷") > AzuReport.FORM_MAX_URL)
    }

    @Test
    fun stackTraceKeepsExceptionAndCausedBy() {
        val stack = buildString {
            append("java.lang.RuntimeException: outer boom\n")
            repeat(40) { append("\tat a.b.C.f$it(C.kt:$it)\n") }
            append("Caused by: java.lang.IllegalStateException: root cause\n")
            repeat(40) { append("\tat x.y.Z.g$it(Z.kt:$it)\n") }
            append("\t... 12 more\n")
        }
        val body = "App: 阿梓音樂\n\n【閃退紀錄】\n$stack"
        val out = AzuReport.formText(body, prefix.length, "\n…截斷")
        assertTrue(prefix.length + enc(out) <= AzuReport.FORM_MAX_URL)
        assertTrue(out.contains("RuntimeException: outer boom"))
        assertTrue(out.contains("Caused by: java.lang.IllegalStateException: root cause"))
        assertTrue(out.contains("a.b.C.f0("))
        assertTrue(out.contains("x.y.Z.g0("))
        assertFalse(out.contains("a.b.C.f10("))
        assertFalse(out.contains("12 more"))
    }
}
