// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.capsule

import com.wangzan101.mika.core.screen.uistate.*
import java.lang.reflect.Proxy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SettingsLookupTest {
    @Test fun acceptOnlyDirectLookups() {
        assertEquals("蓝牙", SettingsLookup.parse("帮我在设置里搜索蓝牙。"))
        assertEquals("USB", SettingsLookup.parse("search settings for USB"))
        assertNull(SettingsLookup.parse("打开设置搜索蓝牙然后关闭它"))
        assertNull(SettingsLookup.parse("搜索蓝牙"))
        assertNull(SettingsLookup.parse("不要在设置里搜索蓝牙"))
    }

    @Test fun rescanOnlyBeforeDispatchAndAlwaysUseFreshReferences() = runTest {
        for (scenario in listOf("settles", "moving", "uncertain", "differentApp", "locked")) {
            var reads = 0
            var attempts = 0
            var sent = false
            val port = Proxy.newProxyInstance(ScreenPort::class.java.classLoader, arrayOf(ScreenPort::class.java)) { _, m, args ->
                when (m.name) {
                    "openApp" -> ActionResult.Ok()
                    "snapshot", "peek" -> {
                        reads++
                        val field = UiElement("@e$reads", "EditText", if (sent) "USB" else "", 50, 100,
                            listOf(0, 50, 500, 150), "search_src_text", true, true, false, focused = true)
                        ScreenSnapshot("page$reads", if (scenario == "differentApp" && reads > 1) "other" else SettingsLookup.PACKAGE,
                            listOf(field), 1080, 2200, protected = scenario == "locked" && reads > 1)
                    }
                    "typeText" -> {
                        attempts++
                        assertEquals("@e$attempts", args[0])
                        assertEquals("page$attempts", args[1])
                        when {
                            scenario == "uncertain" -> ActionResult.Failed("text_not_verified")
                            scenario == "moving" || attempts == 1 -> ActionResult.Failed("ref_expired")
                            else -> { sent = true; ActionResult.Ok() }
                        }
                    }
                    else -> error(m.name)
                }
            } as ScreenPort
            assertEquals(scenario == "settles", SettingsLookup.run(port, "USB", visual = true))
            assertEquals(when (scenario) { "settles" -> 2; "moving" -> 3; else -> 1 }, attempts)
        }
    }

    @Test fun onlyWriteToVerifiedSearchBoxAndReadBack() = runTest {
        for (visual in listOf(false, true)) for (wrongApp in listOf(false, true)) {
            var taps = 0
            var writes = 0
            fun screen(): ScreenSnapshot {
                val field = UiElement("@e1", "EditText", if (writes == 0) "" else "USB", 50, 100,
                    listOf(0, 50, 500, 150), "search_src_text", true, true, false, focused = taps > 0)
                return ScreenSnapshot("pass$taps", if (wrongApp && taps > 0) "other" else SettingsLookup.PACKAGE,
                    if (visual && taps == 0) emptyList() else listOf(field), 1080, 2200)
            }
            val port = Proxy.newProxyInstance(ScreenPort::class.java.classLoader, arrayOf(ScreenPort::class.java)) { _, m, args ->
                when (m.name) {
                    "openApp" -> ActionResult.Ok()
                    "snapshot", "peek" -> screen()
                    "tapRef" -> { taps++; ActionResult.Ok() }
                    "readVisibleText" -> listOf(VisibleTextLine("搜索", listOf(100, 150, 300, 200)))
                    "tapXY" -> {
                        assertEquals(216, args[0])
                        assertEquals(385, args[1])
                        taps++
                        ActionResult.Ok()
                    }
                    "typeText" -> {
                        assertEquals("pass1", args[1])
                        assertEquals("USB", args[2])
                        writes++
                        ActionResult.Ok()
                    }
                    else -> error(m.name)
                }
            } as ScreenPort
            assertEquals(!wrongApp, SettingsLookup.run(port, "USB", visual = visual))
            assertEquals(1, taps)
            assertEquals(if (wrongApp) 0 else 1, writes)
        }
    }
}
