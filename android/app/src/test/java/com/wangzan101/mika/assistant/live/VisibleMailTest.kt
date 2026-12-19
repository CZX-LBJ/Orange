// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.assistant.live

import com.wangzan101.mika.core.screen.uistate.*
import java.lang.reflect.Proxy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class VisibleMailTest {
    @Test fun ordinalAndCurrentReferences() {
        assertEquals(VisibleMail.Request(1, true), VisibleMail.parse("帮我查看第一封邮件的内容。"))
        assertEquals(VisibleMail.Request(2, true), VisibleMail.parse("再看第二封"))
        assertEquals(VisibleMail.Request(2, false), VisibleMail.parse("点开第2个"))
        assertEquals(VisibleMail.Request(null, true), VisibleMail.parse("这封邮件是谁发的？"))
        assertNull(VisibleMail.parse("删除第一封邮件"))
        assertNull(VisibleMail.parse("打开第一封邮件并回复"))
        assertNull(VisibleMail.parse("不要打开第一封"))
    }

    private val area = listOf(0, 100, 999, 999)
    private fun view(nodes: List<UiTreeNode>, elements: List<UiElement> = emptyList()) =
        ScreenSnapshot("new", VisibleMail.QQ, elements, 1080, 2376, windows = listOf(
            UiWindowTree(12, "application", 1, null, VisibleMail.QQ, true, true, nodes)))

    private fun inbox(first: String = "样例通知一"): ScreenSnapshot {
        val elements = mutableListOf<UiElement>()
        val children = mutableListOf(
            UiTreeNode("TextView", area, text = "收件箱"),
            UiTreeNode("ViewGroup", area, clickable = true, ref = "@ad", description = "广告"))
        listOf(first, "样例通知二").forEachIndexed { i, description ->
            val top = 368 + i * 126
            val rect = listOf(0, top, 999, top + 126)
            val ref = "@row$i"
            elements += UiElement(ref, "RelativeLayout", description, 540, top * 2, rect, null, true, false, false)
            children += UiTreeNode("RelativeLayout", rect, ref = ref, clickable = true, longClickable = true, children = listOf(
                UiTreeNode("View", rect, description = description),
                UiTreeNode("TextView", rect, text = "标为已读", clickable = true),
                UiTreeNode("TextView", rect, text = "删除", clickable = true)))
        }
        return view(listOf(UiTreeNode("ListView", area, children = children)), elements)
    }

    private fun detail(body: String) = view(listOf(UiTreeNode("WebView", area, children = listOf(
        UiTreeNode("TextView", area, text = body), UiTreeNode("Button", area, text = "转发")))))

    @Test fun mailOrderIgnoresHeaderAdsAndSwipeActions() {
        assertEquals(listOf("@row0", "@row1"), VisibleMail.rows(inbox()).map { it.ref })
        assertTrue(VisibleMail.rows(inbox().copy(protected = true)).isEmpty())
        assertTrue(VisibleMail.rows(inbox().copy(packageName = "other")).isEmpty())
        assertNull(VisibleMail.excerpt(inbox()))
        assertFalse(VisibleMail.excerpt(detail("本次登录验证码 123456"))!!.contains("123456"))
    }

    @Test fun recheckBeforeOpeningAndReadFromTheNewPage() = runTest {
        for (changed in listOf(false, true)) {
            val taps = mutableListOf<String>()
            val port = Proxy.newProxyInstance(ScreenPort::class.java.classLoader, arrayOf(ScreenPort::class.java)) { _, m, args ->
                when (m.name) {
                    "snapshot" -> if (changed) inbox("另一封新邮件") else inbox()
                    "tapRef" -> {
                        assertEquals("new", args[1])
                        taps += args[0] as String
                        ActionResult.Ok()
                    }
                    "peek" -> detail("明天下午三点开会，请带好笔记。")
                    else -> error(m.name)
                }
            } as ScreenPort
            val result = VisibleMail.run(port, VisibleMail.parse("帮我查看第一封邮件的内容")!!, inbox().copy(snapshotId = "old"))
            assertEquals(!changed, result.personal)
            assertEquals(!changed, result.text.contains("明天下午三点开会"))
            assertEquals(if (changed) emptyList<String>() else listOf("@row0"), taps)
        }
    }
}
