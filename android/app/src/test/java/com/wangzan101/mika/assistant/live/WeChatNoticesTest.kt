// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.assistant.live

import org.junit.Assert.*
import org.junit.Test

class WeChatNoticesTest {
    @Test fun explicitQueriesOnly() {
        assertTrue(WeChatNotices.request("帮我读一下微信通知。"))
        assertTrue(WeChatNotices.request("微信有谁发了信息"))
        assertTrue(WeChatNotices.request("看看微信群通知"))
        assertFalse(WeChatNotices.request("看一下微信通知并回复"))
        assertFalse(WeChatNotices.request("不要查看微信通知"))
    }
    @Test fun hidesSecretsAndIdentifiesTheSource() {
        val ordinary = WeChatNotices.Preview("普通联系人", "吃饭了", false)
        val group = WeChatNotices.Preview("同学群", "明天见", true)
        val hidden = WeChatNotices.Preview("微信","你收到了一条新消息",false)
        val secret = WeChatNotices.Preview("服务", "验 证 码 6 5 4 3 2 1", false)
        val notices = listOf(ordinary, group, hidden, secret)
        val groupOnly = WeChatNotices.format(notices, true)
        assertTrue(groupOnly.startsWith("微信通知预览"))
        assertTrue(groupOnly.contains("明天见"))
        assertFalse(groupOnly.contains("吃饭了"))
        assertEquals("微信通知预览\n普通联系人  吃饭了\n同学群  明天见", WeChatNotices.format(notices, false))
        assertFalse(WeChatNotices.format(listOf(ordinary), true).contains("普通联系人"))
        assertFalse(WeChatNotices.format(emptyList(), false).startsWith("微信通知预览"))
    }
}
