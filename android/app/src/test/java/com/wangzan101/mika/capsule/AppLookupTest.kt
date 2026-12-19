// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.capsule

import org.junit.Assert.*
import org.junit.Test

class AppLookupTest {
    @Test fun exactQueriesOnly() {
        assertEquals(AppLookup.Request(AppLookup.DOUYIN, "CCTV", true), AppLookup.parse("打开抖音，搜索一下博主 CCTV。"))
        assertEquals(AppLookup.Request(AppLookup.DOUYIN, "CCTV", true), AppLookup.parse("search Douyin users for CCTV"))
        assertEquals("地图" to "北京", AppLookup.otherSearch("在地图里搜索北京"))
        assertNull(AppLookup.otherSearch("在地图里搜索北京然后下单"))
        assertEquals(AppLookup.Request(AppLookup.DOUYIN, "MrBeast", true), AppLookup.parse("在抖音搜索博主 MrBeast"))
        assertEquals(AppLookup.Request(AppLookup.WECHAT, "文件传输助手", false), AppLookup.parse("search WeChat for File Transfer Assistant"))
        assertEquals(AppLookup.Request(AppLookup.DOUYIN, "MrBeast", false), AppLookup.parse("search Douyin for MrBeast"))
        assertNull(AppLookup.parse("在抖音搜索某人然后关注"))
        assertNull(AppLookup.parse("在微信搜索小王并发送你好"))
        assertNull(AppLookup.parse("不要打开抖音搜索测试"))
    }
}
