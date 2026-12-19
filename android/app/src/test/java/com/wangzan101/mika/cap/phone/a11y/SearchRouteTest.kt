// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.core.screen.uistate.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class SearchRouteTest {
    private fun item(name: String, id: String? = null, edit: Boolean = false, x: Int = 60, y: Int = 95) =
        UiElement("@e1", "view", name, x, y, listOf(x-10, y-15, x+10, y+15), id, true, edit, false)
    private fun decide(pkg: String, activity: String?, vararg items: UiElement, labels: List<SearchRoute.Label> = emptyList()) =
        SearchRoute.next(pkg, ScreenSnapshot("a", pkg, items.toList(), 1080, 2400), activity, labels, false).step

    @Test fun fromMomentsReturnThenSelectChatsThenSearch() {
        val wx = SearchRoute.WECHAT
        assertEquals(SearchRoute.Step.BACK, decide(wx, "com.tencent.mm.ImproveSnsTimelineUI"))
        val bottom = listOf(SearchRoute.Label("微信",125,951), SearchRoute.Label("通讯录",390,950), SearchRoute.Label("发现",630,952))
        assertEquals(SearchRoute.Step.WECHAT_TAB, decide(wx, null, labels = bottom + SearchRoute.Label("发现",500,80)))
        assertEquals(SearchRoute.Step.ENTRY, decide(wx, null, item("搜索"), labels = bottom + SearchRoute.Label("微信(3)",500,80)))
    }

    @Test fun videoDetailAndPreviousQueryAndDraft() {
        val d = SearchRoute.DOUYIN
        assertEquals(SearchRoute.Step.BACK, decide(d, "UltraDetailActivity"))
        assertEquals(SearchRoute.Step.FIELD, decide(d, "SearchResultActivity", item("old", "et_search_kw", true), item("搜索",x=880)))
        assertEquals(SearchRoute.Step.STOP, decide(d, "UltraDetailActivity", item("my draft", edit = true, y = 850)))
        assertEquals(SearchRoute.Step.STOP, decide("generic", null, item("返回"), item("保存草稿")))
        assertEquals(SearchRoute.Step.BACK, decide("generic", null, item("返回")))
        assertEquals(SearchRoute.Step.WAIT, decide("generic", null, item("图片")))
    }

    @Test fun selectTabInRowNotTheUserResultsHeadingOrDuplicateContainer() {
        val target = item("用户", x = 390, y = 143).copy(states = setOf(UiStates.SELECTED))
        val tabs = SearchRoute.resultTabs(listOf(item("用户", x = 100, y = 260), item("综合", y = 143),
            item("用户", x = 390, y = 143), target, item("视频", x = 240, y = 141)))
        assertEquals(target, tabs.single { it.name == "用户" })
        assertEquals(3, tabs.size)
    }

    @Test fun queryAndTabAreNotResultsButUnlabelledRowControlsAre() {
        val header = listOf(item("新博主", edit=true), item("用户", y=140))
        assertTrue(SearchRoute.resultBody(header).isEmpty())
        val rows = listOf(item("", "row", y=260), item("关注", y=280), item("", "row", y=380))
        val body = SearchRoute.resultBody(header + rows)
        assertEquals(listOf("", "关注", ""), body.map { it.first })
        assertEquals(SearchRoute.resultBody(rows), body)
        assertNotEquals(body, SearchRoute.resultBody(rows + item("新博主", y=420)))
    }

    @Test fun ringWithStemButNotPlus() {
        val point = ToolbarSearch.find(1080, 2400) { x, y ->
            val a = x-894
            val b = y-184
            val r = hypot(a.toDouble(),b.toDouble())
            if (r in 18.0..22.0 || (a in 13..26 && abs(a-b)<=2)) 0 else 0xffffff
        }
        assertNotNull(point)
        assertNull(ToolbarSearch.find(720,1600) { x,y -> if (x in 575..579 || y in 120..124) 0 else 0xffffff })
    }
}
