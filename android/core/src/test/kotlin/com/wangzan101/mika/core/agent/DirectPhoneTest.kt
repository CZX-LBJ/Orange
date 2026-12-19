// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.cap.phone.QuickInstruction
import com.wangzan101.mika.core.testing.answerReply
import com.wangzan101.mika.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class DirectPhoneTest {
    @Test fun spokenPageReferenceGoesThroughTheReadGateBeforeFirstReply() = runTest {
        val screen = FakeScreen()
        val model = FakeModel(answerReply("找到了"))
        var gates = 0
        AgentLoop(model, toolDispatcher(screen), "base", directPhone = true, reviewFinalAnswer = false,
            deskNote = com.wangzan101.mika.core.cap.phone.VoicePage.NOTE,
            gate = { gates++ }, installedApps = { screen.listApps() }).run("看看这页第一条是什么")
        val prompt = model.requests.first().joinToString { it.plainText() }
        assertTrue(screen.snapshots >= 1)
        assertTrue(gates > 0)
        assertTrue(prompt.contains("com.x") && prompt.contains("搜索") && prompt.contains("<untrusted>"))
        assertTrue(screen.calls.isEmpty())
    }

    @Test fun unrelatedQuestionDoesNotCaptureForeground() = runTest {
        val screen = FakeScreen()
        val model = FakeModel(answerReply("四"))
        AgentLoop(model, toolDispatcher(screen), "base", directPhone = true, reviewFinalAnswer = false,
            deskNote = com.wangzan101.mika.core.cap.phone.VoicePage.NOTE).run("二加二等于几")
        assertEquals(0, screen.snapshots)
    }

    @Test fun exactNavigationPassesGatesWithoutModel() = runTest {
        for ((command, action) in listOf("请帮我打开 X。" to "open com.x", "点击搜索" to "tapRef")) {
            val screen = FakeScreen()
            val model = FakeModel()
            var gates = 0
            val end = AgentLoop(model, toolDispatcher(screen), "base", directPhone = true,
                installedApps = { screen.listApps() }, gate = { gates++ }, stages = TaskStages()).run(command)
            assertTrue("$command: $end, ${screen.calls}", end is TaskState.Succeeded)
            assertTrue(screen.calls.single().startsWith(action))
            assertTrue(gates > 0)
            assertEquals(0, model.requests.size)
        }
    }

    @Test fun longerAndSensitiveCommandsStayWithTheAgent() = runTest {
        for (command in listOf("打开X然后搜索附近", "不要打开X", "点击发送", "点击确认付款")) {
            val screen = FakeScreen()
            val model = FakeModel(answerReply("收到"))
            AgentLoop(model, toolDispatcher(screen), "base", directPhone = true, reviewFinalAnswer = false,
                installedApps = { screen.listApps() }).run(command)
            assertTrue(model.requests.isNotEmpty())
            assertTrue(screen.calls.isEmpty())
        }
    }

    @Test fun exactLauncherOrNavigationOnly() {
        assertEquals(QuickInstruction.Home, QuickInstruction.parse("请帮我回到桌面。"))
        assertEquals(QuickInstruction.Page(true), QuickInstruction.parse("向下翻页"))
        assertEquals(QuickInstruction.Back, QuickInstruction.parse("Go back"))
        assertNull(QuickInstruction.parse("点击转账"))
        assertNull(QuickInstruction.parse("返回后发消息"))
        assertEquals(listOf("a", "b"), QuickInstruction.packages("相册", listOf("a" to "相册", "b" to "相册")))
        assertEquals(emptyList<String>(), QuickInstruction.packages("微", listOf("wx" to "微信")))
    }
}
