// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.screenread

import com.wangzan101.mika.core.screen.uistate.VisibleTextLine
import org.junit.Assert.*
import org.junit.Test

class DirectReadTextTest {
                                                  @Test fun systemBarsAloneDoNotCountAsSharedAppContent() {
        assertTrue(DirectReadText.blankCenter(640, 1280) { _, y -> if (y < 80 || y > 1200) -1 else 0 })
        assertFalse(DirectReadText.blankCenter(640, 1280) { x, y -> if (y in 400..520 && x in 100..400) -1 else 0 })
    }

    private fun line(y: Int, text: String) = VisibleTextLine(text, listOf(50, y, 900, y + 15))

    @Test fun requiresWholeSpokenRequest() {
        assertTrue(DirectReadText.request("帮我直接读屏。"))
        assertFalse(DirectReadText.request("不要直接读屏"))
        assertFalse(DirectReadText.request("直接读屏并发给他"))
    }
    @Test fun keepsOcrInReadingOrderAndDeduplicates() {
        val text = DirectReadText.render(listOf(line(250, "第二行"), line(80, "第一行"), line(80, "第一行"), line(0, "时钟")))
        assertEquals("第一行\n第二行", text)
    }
    @Test fun hiddenOrCredentialScreensAreNotReportedAsReadable() {
        assertTrue(DirectReadText.render(emptyList()).contains("没有识别到文字"))
        assertFalse(DirectReadText.render(listOf(line(90, "验 证 码"), line(130, "135791"))).contains("135791"))
        assertTrue(DirectReadText.render(listOf(line(90, "a".repeat(5000)))).length <= 4000)
    }
}
