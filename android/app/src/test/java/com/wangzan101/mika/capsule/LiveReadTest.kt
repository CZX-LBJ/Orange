// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.capsule

import com.wangzan101.mika.core.screen.uistate.VisibleTextLine
import org.junit.Assert.*
import org.junit.Test

class LiveReadTest {
    @Test fun acceptsReadOnlyRequests() {
        assertEquals(LiveRead.Kind.Group, LiveRead.parse("打开微信看一下第一个群聊的最新消息"))
        assertEquals(LiveRead.Kind.Current, LiveRead.parse("帮我读一下最新消息"))
        assertEquals(LiveRead.Kind.WeChat, LiveRead.parse("打开微信看一下谁的信息"))
        assertEquals("人民日报", AppLookup.parse("search Douyin users for Peoples Daily")?.query)
        assertNull(LiveRead.parse("不要打开群聊"))
        assertNull(LiveRead.parse("打开群聊然后回复收到"))
    }
    @Test fun requiresGroupEvidenceAndMainList() {
        fun row(label: String, y: Int) = VisibleTextLine(label, listOf(155, y-8, 420, y+8))
        val base = listOf(row("微信", 80), row("微信", 925), row("通讯录", 925), row("小李", 168), row("普通消息", 193))
        val group = row("同学群", 265)
        assertNull(LiveRead.firstGroup(base))
        assertNull(LiveRead.firstGroup(listOf(group)))
        assertEquals(group, LiveRead.firstGroup(base + group))
    }
}
