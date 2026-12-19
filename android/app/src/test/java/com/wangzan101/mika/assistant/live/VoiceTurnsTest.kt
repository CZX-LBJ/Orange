// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.assistant.live

import com.wangzan101.mika.assistant.live.VoiceTurns.Action
import com.wangzan101.mika.core.agent.TaskState
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

class VoiceTurnsTest {
    @Test fun wakingAndReadingDoNotRequestProjection() {
        assertEquals(Action.Wait, VoiceTurns.parse("小橙小橙", true))
        for (text in listOf("打开微信", "看看当前页面", "不要打开看屏执行", "帮我搜打开看屏执行",
            "打开看屏执行是什么意思", "用虚拟屏幕吗", "搜索使用虚拟屏幕", "当前页面有什么", "回到主屏幕", "打开共享")) {
            val command = VoiceTurns.parse("小橙小橙，$text", true) as Action.Command
            assertNull(text, VoiceDisplay.parse(command.text))
        }
    }

    @Test fun explicitDisplaySelectionWorksBetweenTasksAndWithAWakeWord() {
        val modes = mapOf("使用虚拟屏幕" to VoiceDisplay.Target.Virtual,
            "切换到真实屏幕" to VoiceDisplay.Target.Real, "打开看屏执行" to VoiceDisplay.Target.Shared,
            "关闭看屏执行" to VoiceDisplay.Target.Unshare, "停止共享" to VoiceDisplay.Target.Unshare,
            "结束看屏" to VoiceDisplay.Target.Unshare, "启用虚拟屏" to VoiceDisplay.Target.Virtual,
            "use real screen" to VoiceDisplay.Target.Real, "enable screen sharing" to VoiceDisplay.Target.Shared)
        for ((text, expected) in modes) {
            val cmd = VoiceTurns.parse(text, false) as Action.Command
            assertTrue(text, VoiceTurns.directed(cmd))
            assertEquals(text, expected, VoiceDisplay.parse(cmd.text)?.target)
        }
        val cmd = VoiceTurns.parse("小橙小橙，打开看屏执行，然后打开抖音。", true) as Action.Command
        assertEquals(VoiceDisplay.Request(VoiceDisplay.Target.Shared, "打开抖音"), VoiceDisplay.parse(cmd.text))
        assertEquals(Action.Cancel, VoiceTurns.parse("停止", false))
    }

    @Test fun virtualVoiceInstructionsNeverRequestThePhysicalPage() {
        assertEquals(com.wangzan101.mika.core.cap.phone.VoicePage.NOTE, VoiceTurns.screenBrief(true))
        assertTrue(VoiceTurns.screenBrief(false).contains("only on the selected virtual display"))
        assertNotEquals(VoiceTurns.screenBrief(true), VoiceTurns.screenBrief(false))
    }

    @Test fun oneWakeSurvivesSeveralCommandsAndABriefMicInterruption() {
        var mode = VoiceTurns.onWake
        val words = listOf("小橙小橙，打开QQ邮箱", "帮我查看第一封邮件的内容", "这封邮件是谁发的", "返回", "再看第二封")
        words.forEachIndexed { index, phrase ->
            val command = VoiceTurns.parse(phrase, index == 0) as Action.Command
            assertTrue(phrase, VoiceTurns.directed(command))
            mode = VoiceTurns.afterCommand(mode)
            assertEquals(VoiceTurns.Mode.Continuous, mode)
            if (index == 1) mode = VoiceTurns.afterInterruption(mode, unlocked = true)
        }
        assertEquals(VoiceTurns.Mode.Wake, VoiceTurns.afterInterruption(mode, unlocked = false))
        assertEquals(Action.Sleep, VoiceTurns.parse("结束对话", false))
        assertEquals(Action.Listen(false, "打开设置"), VoiceTurns.parse("小橙小橙，只说一句，打开设置", true))
        assertEquals(VoiceTurns.Mode.Wake, VoiceTurns.afterCommand(VoiceTurns.Mode.Once))
    }

    @Test fun joinedWakeAndControl() {
        assertEquals(Action.Wait, VoiceTurns.parse("小程小城。", true))
        assertEquals(Action.Command("打开设置", true), VoiceTurns.parse("小程，小程，打开设置。", true))
        assertEquals(Action.Command("打开设置", true), VoiceTurns.parse("你好小陈打开设置。", true))
        assertEquals(Action.Listen(true), VoiceTurns.parse("小橙小橙，连续指挥。", true))
        assertEquals(Action.Listen(true, "向下翻页"), VoiceTurns.parse("开启连续指挥，向下翻页", false))
        assertEquals(Action.Wait, VoiceTurns.parse("旁边有人在说小橙小橙打开设置", true))
        assertEquals(Action.Wait, VoiceTurns.parse("打开设置", true))
        assertEquals(Action.Sleep, VoiceTurns.parse("结束对话。", false))
        assertEquals(Action.Off, VoiceTurns.parse("关闭语音唤醒", false))
        assertEquals(Action.Cancel, VoiceTurns.parse("停一下", false))
        assertTrue(VoiceTurns.parse("帮我搜索停止操作", false) is Action.Command)
    }

    @Test fun ignoreAmbientDialogueAndKeepSearchFollowUps() {
        assertFalse(VoiceTurns.directed(Action.Command("今天他们到公园去了")))
        assertFalse(VoiceTurns.directed(Action.Command("他说帮我打开设置")))
        assertTrue(VoiceTurns.directed(Action.Command("帮我看下这页")))
        assertTrue(VoiceTurns.directed(Action.Command("搜一下小陈")))
        assertTrue(VoiceTurns.directed(Action.Command("第二个")))
        assertTrue(VoiceTurns.directed(Action.Command("在抖音搜博主张三")))
        assertTrue(VoiceTurns.directed(Action.Command("明天的天气", addressed=true)))
        assertEquals("小陈", VoiceTurns.bareSearch("再搜一下小陈"))
        assertNull(VoiceTurns.bareSearch("打开微信"))
    }

    @Test fun longUtteranceIsOnlySubmittedOnSilence() {
        val speech = SpeechFrames()
        val text = VoiceText()
        val actions = mutableListOf<String>()
        fun frame(value: Short) = speech.push(ShortArray(640) { value }) { _, last ->
            text.add(if (last) "说完了" else "没说完", last)?.let { actions += it }
        }
        repeat(800) { frame(1500) }
        assertTrue(actions.isEmpty())
        repeat(21) { frame(0) }
        assertEquals(listOf("没说完没说完说完了"), actions)
        repeat(20) { frame(1200) }
        repeat(21) { frame(0) }
        assertEquals(2, actions.size)
    }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun presentVisibleRepliesNotInternalNotes() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            assertEquals("第一句", VoiceCaption.describe(TaskState.Running(1,"internal",preview="第一句")))
            assertNull(VoiceCaption.describe(TaskState.Running(1,"internal")))
            assertEquals("请选择联系人", VoiceCaption.describe(TaskState.WaitingInput("请选择联系人")))
            assertEquals("找到两项", VoiceCaption.describe(TaskState.Succeeded("找到两项")))
        } finally {
            Dispatchers.resetMain()
        }
    }
}
