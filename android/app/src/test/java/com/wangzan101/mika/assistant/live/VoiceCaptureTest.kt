// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.assistant.live

import com.wangzan101.mika.assistant.live.VoiceTurns.Action
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class VoiceCaptureTest {
    @Test fun coldStartWaitsForTheVerifiedPackAndTimesOutIfMissing() = runTest {
        var checks = 0
        assertEquals("ready", awaitVoicePack { if (++checks == 4) "ready" else null })
        assertEquals(4, checks)
        assertNull(awaitVoicePack<String> { null })
    }

    private fun frames() = SpeechFrames { input ->
        if (input.last() >= .015f) .97f else .01f
    }

    @Test fun backgroundNoiseCannotHoldTheMicOpenBetweenCommands() {
        val speech = frames()
        val ends = mutableListOf<Int>()
        var at = 0
        fun feed(n: Int, amplitude: Short) = repeat(n) {
            at++
            speech.push(ShortArray(640) { amplitude }) { _, last -> if (last) ends += at }
        }
        feed(10, 1600)
        feed(20, 280)
        feed(12, 1600)
        feed(20, 280)
        assertEquals(2, ends.size)
        assertTrue(ends.first() in 22..24)
        assertFalse(speech.speaking)
    }

    @Test fun completedPreWakeSpeechIsDroppedAndLateWakeDoesNotConsumeTheFirstCommand() {
        val speech = frames()
        speech.prime(List(40) { i -> ShortArray(640) { if (i < 14) 1600 else 0 } })
        assertEquals(0, speech.wakeSamples)
        assertFalse(speech.speaking)
        val clips = mutableListOf<ShortArray>()
        repeat(35) { i ->
            speech.push(ShortArray(640) { if (i < 14) 1300 else 0 }) { pcm, _ -> clips += pcm }
        }
        assertFalse(clips.single().contains(1600.toShort()))
    }

    @Test fun joinedSpeechMarksExactWakeBoundaryEvenAcrossUnevenMicReads() {
        val speech = frames()
        speech.prime(List(13) { ShortArray(640) { 1000 } })
        var ends = 0
        repeat(45) { i ->
            speech.push(ShortArray(397) { if (i < 19) 2000 else 0 }) { pcm, _ ->
                assertEquals(13 * 640, speech.wakeSamples)
                assertEquals(1000, pcm[speech.wakeSamples - 1].toInt())
                assertEquals(2000, pcm[speech.wakeSamples].toInt())
                ends++
            }
        }
        assertEquals(1, ends)
        assertEquals(0, speech.wakeSamples)
    }

    @Test fun missingNameRetriesOnlyAudioAfterTheWakeHit() = runBlocking {
        val calls = mutableListOf<Int>()
        val pcm = ShortArray(32000) { if (it < 14000) 920 else 450 }
        val text = decodeVoiceClip(pcm, 14000) { part ->
            calls += part.size
            if (part === pcm) "打开相机" else {
                assertTrue(part.all { it == 450.toShort() })
                "打开计算器"
            }
        }
        assertEquals(listOf(32000, 18000), calls)
        assertEquals(Action.Command("打开计算器"), VoiceTurns.parse(text, false))
        assertEquals("", decodeVoiceClip(pcm, 30000) { "打开相机" })
        assertEquals(Action.Wait, VoiceTurns.parse("打开相机", first = true))
    }

    @Test fun joinedNameAndQuietFollowupsAreBothDetected() = runBlocking {
        val words = decodeVoiceClip(ShortArray(31000), 16000) { "小 陈 小 陈，打开计算器。" }
        assertEquals(Action.Command("打开计算器", true), VoiceTurns.parse(words, false))
        var level = .95f
        val speech = SpeechFrames { level }
        var count = 0
        repeat(60) { i ->
            level = if (i % 30 < 10) .95f else .02f
            speech.push(ShortArray(640) { 75 }) { _, _ -> count++ }
        }
        assertEquals(2, count)
    }

    @Test fun longDictationDoesNotDispatchAPartialCommand() {
        val speech = frames()
        val segments = mutableListOf<Boolean>()
        repeat(780) { i ->
            speech.push(ShortArray(640) { if (i < 760) 1500 else 0 }) { _, last -> segments += last }
        }
        assertEquals(listOf(false, false, true), segments)
    }
}
