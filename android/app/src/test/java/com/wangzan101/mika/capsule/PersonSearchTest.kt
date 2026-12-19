// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.capsule

import com.wangzan101.mika.cap.phone.a11y.SearchRoute.Label
import org.junit.Assert.*
import org.junit.Test

class PersonSearchTest {
    @Test fun speakNamesAlwaysUseChineseFirst() {
        val example = requireNotNull(PersonSearch.parse("帮我去微信里面搜一下小陈。", true))
        assertEquals(PersonSearch("微信", "小陈", true), example)
        assertEquals(PersonSearch("抖音", "小橙", true), PersonSearch.parse("打开抖音，搜索一下博主小橙", true))
        assertEquals(PersonSearch("小红书", "张三", true), PersonSearch.parse("在小红书搜索用户张三", true))
        assertEquals("小陈", PersonSearch.parse("在微信用拼音搜小陈", true)?.name)
        assertEquals("小陈", example.name)
        var calls = 0
        val romanize = { _: String -> calls++; "xiaochen" }
        assertNull(example.fallback(NamesFound.MATCH, romanize))
        assertNull(example.fallback(NamesFound.UNKNOWN, romanize))
        assertEquals(0, calls)
        assertEquals("xiaochen", example.fallback(NamesFound.MISS, romanize))
        assertEquals(1, calls)
        assertEquals("xiaocheng", NamePinyin.ascii("Xiǎo Chéng"))
        assertEquals("lv", NamePinyin.ascii("Lǚ"))
    }
    @Test fun skipIdentifiersAndMessages() {
        assertNull(PersonSearch.parse("在微信搜索文件传输助手", true))
        assertNull(PersonSearch.parse("在微信搜小王然后给他转账", true))
        assertNull(PersonSearch.parse("在微信搜索小陈并发送你好", true))
        assertNull(PersonSearch.parse("在微信搜索小陈", false))
        assertNull(PersonSearch.parse("在抖音搜索用户MrBeast", true)?.fallback(NamesFound.MISS) { "wrong" })
        assertNull(PersonSearch.parse("在微信用汉字搜小陈", true)?.fallback(NamesFound.MISS) { "wrong" })
        assertNull(PersonSearch.parse("在地图里搜索天安门", true))
        assertNull(PersonSearch.parse("在微信搜小陈", true)?.fallback(NamesFound.MISS) { "小陈" })
    }
    @Test fun retryOnlyOnEvidence() {
        fun result(vararg lines: String) = PersonResults.evidence("小陈",
            listOf(Label("小陈", 150, 80)) + lines.mapIndexed { i, text -> Label(text, 210, 180 + i*40) })
        assertEquals(NamesFound.MATCH, result("联系人","小陈同学"))
        assertEquals(NamesFound.MATCH, result("小陈摄影","粉丝 105"))
        assertEquals(NamesFound.MISS, result("未找到相关用户"))
        assertEquals(NamesFound.MISS, result("没有找到与“小陈”相关的联系人"))
        assertEquals(NamesFound.MISS, result("小程","粉丝 105"))
        assertEquals(NamesFound.MISS, result("联系人","小程"))
        assertEquals(NamesFound.UNKNOWN, result("加载中", "未找到相关用户"))
        assertEquals(NamesFound.UNKNOWN, result("安全验证", "未找到相关用户"))
        assertEquals(NamesFound.UNKNOWN, result("网络错误"))
        assertEquals(NamesFound.UNKNOWN, result("用户","视频","商品"))
        assertEquals(NamesFound.UNKNOWN, result("联系人","群聊","其他人"))
        assertEquals(NamesFound.UNKNOWN, result())
    }
}
