// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.screenread

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import com.wangzan101.mika.assistant.live.HandsFree
import com.wangzan101.mika.assistant.live.VoiceCaption
import com.wangzan101.mika.assistant.live.VoiceTurns.Mode
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** Only the microphone service can create a request. No grant or conversation survives process death. */
internal object VoiceShare {
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private class Session(val id: String) {
        val ready = CompletableDeferred<ScreenTaskService?>()
        var launched = false
    }
    private var session: Session? = null
    val sharing = MutableStateFlow(false)
    val retry = MutableStateFlow(false)
    fun belongs(id: String) = session?.id == id && HandsFree.state.value == Mode.Continuous
    fun waiting(id: String) = belongs(id) && session?.ready?.isCompleted == false
    fun begin(id: String) {
        if (session != null || HandsFree.state.value != Mode.Continuous) return
        val turn = Session(id)
        session = turn
        VoiceCaption.show("请确认整屏共享。复杂任务可能将画面发给所选模型，随时说「停止」。", ms = 18000)
        scope.launch {
            delay(250) // let the system assistant panel dismiss
            if (session !== turn) return@launch
            launchConsent()
            delay(1800)
            if (session === turn && !turn.launched && !turn.ready.isCompleted) {
                retry.value = true
                VoiceCaption.show("点「授权看屏」确认共享，或说「关闭看屏执行」继续普通对话。", ms = 50000)
            }
            delay(58000)
            if (session === turn && !turn.ready.isCompleted) failed(id)
        }
    }
    fun launchConsent() {
        val turn = session ?: return
        if (!waiting(turn.id) || turn.launched) return
        val service = ScreenAccessibility.instance.value
        if (service == null || !DirectRead.allowed(service) || DirectRead.service != null ||
            ScreenTaskService.running.value) return failed(turn.id)
        runCatching {
            service.startActivity(Intent(service, VoiceShareActivity::class.java)
                .putExtra("conversation", turn.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { retry.value = true }
    }
    fun opened(id: String, restoring: Boolean): Boolean {
        val turn = session ?: return false
        if (!waiting(id) || turn.launched && !restoring) return false
        turn.launched = true
        retry.value = false
        return true
    }
    fun granted(id: String, service: ScreenTaskService): Boolean {
        val turn = session ?: return false
        if (!waiting(id) || !turn.launched) return false
        sharing.value = true
        VoiceCaption.show("看屏执行已开启。说「关闭看屏执行」可继续普通对话。")
        return turn.ready.complete(service)
    }
    suspend fun await(id: String): ScreenTaskService? =
        session?.takeIf { it.id == id }?.ready?.await()?.takeIf { belongs(id) }
    fun stop() {
        val turn = session ?: return
        session = null
        sharing.value = false
        retry.value = false
        turn.ready.complete(null)
        ScreenTaskService.stopVoice(turn.id)
    }
    fun failed(id: String) {
        if (session?.id != id) return
        stop()
        if (HandsFree.state.value == Mode.Continuous) {
            HandsFree.current?.sharingEnded()
            VoiceCaption.show("当前未共享屏幕，可以继续说。")
        }
    }
}

@Suppress("DEPRECATION")
class VoiceShareActivity : Activity() {
    private val sessionId by lazy { intent.getStringExtra("conversation").orEmpty() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!VoiceShare.opened(sessionId, savedInstanceState != null)) return finish()
        // Keep Orange's touchable overlay clear of Android's own Start / Cancel buttons.
        VoiceCaption.reset()
        if (savedInstanceState != null) return
        try {
            val manager = getSystemService(MediaProjectionManager::class.java)
            val request = if (Build.VERSION.SDK_INT >= 34)
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else manager.createScreenCaptureIntent()
            startActivityForResult(request, 11)
        } catch (_: RuntimeException) {
            VoiceShare.failed(sessionId)
            finish()
        }
    }
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        try {
            if (code == 11 && result == RESULT_OK && data != null && VoiceShare.waiting(sessionId)) {
                startForegroundService(Intent(this, ScreenTaskService::class.java)
                    .setAction("start").putExtra("conversation", sessionId).putExtra("permission", data))
            } else VoiceShare.failed(sessionId)
        } catch (_: RuntimeException) {
            VoiceShare.failed(sessionId)
        } finally { finish() }
    }
}
