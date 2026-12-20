// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.assistant.live

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.*
import android.widget.Toast
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.assistant.live.VoiceTurns.Mode
import com.wangzan101.mika.assistant.live.VoiceTurns.Action
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.capsule.*
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.enterForeground
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.screenread.ScreenTaskService
import com.wangzan101.mika.screenread.DirectRead
import com.wangzan101.mika.screenread.DirectReadText
import com.wangzan101.mika.screenread.VoiceShare
import com.wangzan101.mika.voice.PcmRecorder
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import com.wangzan101.mika.voice.ondevice.OnDeviceEngines
import com.wangzan101.mika.voice.ondevice.OnDeviceSttException
import com.wangzan101.mika.voice.ondevice.InstalledVoicePack
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

internal object HandsFree {
    val state = MutableStateFlow(Mode.Off)
    val speaking = MutableStateFlow(false)
    val decoding = MutableStateFlow(false)
    val listening get() = state.value == Mode.Continuous || state.value == Mode.Once
    var current: HandsFreeService? = null
    @Volatile var manualMic = false
        private set
    fun manual(active: Boolean) {
        manualMic = active
        if (active) current?.change(Mode.Paused)
    }
    fun change(mode: Mode) = current?.change(mode)
    fun start(context: Context, mode: Mode): Boolean {
        val problem = when {
            !context.voiceUnlocked() || ScreenAccessibility.instance.value == null -> "请先解锁并开启 Orange 无障碍服务"
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> "请先在 Orange 的应用权限中允许麦克风"
            else -> null
        }
        if (problem != null) {
            Toast.makeText(context, problem, Toast.LENGTH_LONG).show()
            return false
        }
        return try {
            context.startForegroundService(Intent(context, HandsFreeService::class.java).setAction(mode.name))
            true
        } catch (_: RuntimeException) {
            Toast.makeText(context, "请在 Orange 设置的手机操作页面开启语音唤醒", Toast.LENGTH_LONG).show()
            false
        }
    }
}

/** User-initiated microphone service only. There is no boot receiver or remote command input. */
class HandsFreeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as MikaApp
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val channel = "orange.wake"
    private val notificationId = 48731
    private var recording: Job? = null
    private var singleTimeout: Job? = null
    private var resumeMode = Mode.Wake
    private var operations: Job? = null
    private var runningStep: Job? = null
    private var conversation = UUID.randomUUID().toString()
    private val screenFlags by lazy { FeatureFlags.get(this) }
    private var targetMain = true
    private var pending = 0
    @Volatile private var generation = 0L
    @Volatile private var recorder: PcmRecorder? = null
    private var closing = false

    override fun onBind(intent: Intent?): IBinder? = null

    private val lockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) pauseCapture()
        }
    }

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(NotificationChannel(channel, "语音唤醒", NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        registerReceiver(lockReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        targetMain = screenFlags.mainScreenMode()
        scope.launch {
            screenFlags.mainScreenChanges().collect { main ->
                if (main != targetMain && main == screenFlags.mainScreenMode()) {
                    targetMain = main
                    resetDisplay()
                    if (HandsFree.listening) VoiceCaption.listen()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val mode = Mode.entries.firstOrNull { it.name == intent?.action } ?: Mode.Off
        if (mode == Mode.Off || closing) {
            shutdown()
            return START_NOT_STICKY
        }
        if (recording == null) {
            if (!voiceUnlocked() || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
                !enterForeground(notificationId, type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                    typeSince = Build.VERSION_CODES.R) { notification(Mode.Wake) }) {
                fail("无法使用麦克风，请从 Orange 的手机操作设置重新开启")
                return START_NOT_STICKY
            }
            HandsFree.current = this
            recording = scope.launch(Dispatchers.IO) {
                try {
                    runMicrophone()
                } catch (cancel: CancellationException) { throw cancel }
                catch (e: Throwable) {
                    android.util.Log.w("OrangeWake", "Local speech unavailable: " + e.javaClass.simpleName)
                    withContext(Dispatchers.Main) { fail("离线语音暂不可用，请检查本地语音包和麦克风后重新开启") }
                }
            }
        }
        change(if (voiceUnlocked()) mode else Mode.Paused)
        return START_NOT_STICKY
    }

    private fun notification(mode: Mode): Notification {
        fun action(target: Mode) = PendingIntent.getService(this, target.ordinal,
            Intent(this, HandsFreeService::class.java).setAction(target.name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = when (mode) {
            Mode.Paused -> "麦克风已暂停 · 解锁或通话结束后恢复"
            Mode.Continuous -> "连续指挥中 · 说「停止」结束对话"
            Mode.Once -> "正在听一句指令"
            else -> "说「小橙小橙」开始连续指挥 · 锁屏暂停"
        }
        return Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Orange · 语音唤醒").setContentText(text).setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true).setShowWhen(false)
            .setContentIntent(action(VoiceTurns.onWake))
            .addAction(Notification.Action.Builder(null, if (mode == Mode.Continuous) "结束对话" else "连续指挥",
                action(if (mode == Mode.Continuous) Mode.Wake else Mode.Continuous)).build())
            .addAction(Notification.Action.Builder(null, "关闭唤醒", action(Mode.Off)).build())
            .setDeleteIntent(action(Mode.Off)).build()
    }

    private fun state(mode: Mode) {
        HandsFree.state.value = mode
        if (mode != Mode.Paused) resumeMode = mode
        notifications.notify(notificationId, notification(mode))
    }

    internal fun change(mode: Mode) {
        if (mode == Mode.Off) { shutdown(); return }
        if (closing) return
        if (mode == Mode.Paused) { pauseCapture(); return }
        if (mode != Mode.Continuous) {
            VoiceShare.stop()
            runningStep?.cancel()
            operations?.cancel()
            conversation = UUID.randomUUID().toString()
        }
        generation++
        singleTimeout?.cancel()
        HandsFree.speaking.value = false
        state(mode)
        if (mode == Mode.Wake) {
            VoiceCaption.reset()
        } else {
            VoiceCaption.reset()
            VoiceCaption.listen()
            if (mode == Mode.Once) timeout(generation)
        }
    }

    // Invalidate work captured on a different display or under an old projection grant.
    private fun resetDisplay() {
        generation++
        runningStep?.cancel()
        operations?.cancel()
        conversation = UUID.randomUUID().toString()
        VoiceShare.stop()
        HandsFree.speaking.value = false
        if (HandsFree.state.value == Mode.Once) timeout(generation)
        VoiceCaption.reset()
    }

    internal fun sharingEnded() = resetDisplay()

    private fun selectDisplay(request: VoiceDisplay.Request, fromPanel: Boolean) {
        val target = request.target
        val share = target == VoiceDisplay.Target.Shared
        val stop = target == VoiceDisplay.Target.Unshare
        val main = if (stop) targetMain else target != VoiceDisplay.Target.Virtual
        val owned = VoiceShare.belongs(conversation)
        if (share && !owned && (ScreenTaskService.running.value ||
                DirectRead.service != null || app.taskState.busy.value)) {
            VoiceCaption.show("请先结束当前任务或共享，再打开看屏执行。")
            return
        }
        if (share && HandsFree.state.value == Mode.Once) {
            singleTimeout?.cancel()
            state(Mode.Continuous)
        }
        if (main != targetMain || share != owned) {
            targetMain = main
            resetDisplay()
            if (screenFlags.mainScreenMode() != main) screenFlags.setMainScreenMode(main)
        }
        when {
            share && !owned -> VoiceShare.begin(conversation)
            share -> VoiceCaption.show(if (VoiceShare.waiting(conversation)) "请在系统窗口确认共享。" else "看屏执行已开启，可以继续说。")
            stop && !owned -> VoiceCaption.show("语音对话没有共享屏幕。")
            main -> VoiceCaption.show("正在使用真实屏幕，未开启看屏执行。")
            app.phone.hub.shell.value == null -> VoiceCaption.show("已选虚拟屏幕。请在「手机操作」里连接手机助手。")
            else -> VoiceCaption.show("已切换到虚拟屏幕，可以继续说。")
        }
        if (request.task.isNotBlank()) enqueue(request.task, fromPanel)
    }

    // Typed input in the system assistant panel joins the same foreground voice session.
    internal fun panelCommand(words: String): Boolean {
        if (HandsFree.state.value != Mode.Continuous || words.isBlank() || !canListen()) return false
        val action = VoiceTurns.parse(words, first = false)
        accept(action, fromPanel = true)
        return true
    }

    private fun timeout(turn: Long) {
        singleTimeout?.cancel()
        singleTimeout = scope.launch {
            delay(12500)
            if (generation == turn && HandsFree.state.value == Mode.Once && !HandsFree.speaking.value) change(Mode.Wake)
        }
    }

    private fun canListen() = !HandsFree.manualMic && voiceUnlocked() && !app.appAccess.sensitiveUi &&
        ScreenAccessibility.instance.value != null && audio.mode == AudioManager.MODE_NORMAL

    private fun pauseCapture() {
        generation++
        val keepSession = voiceUnlocked() && audio.mode == AudioManager.MODE_NORMAL &&
            !app.appAccess.sensitiveUi
        resumeMode = VoiceTurns.afterInterruption(resumeMode, keepSession)
        if (!keepSession) {
            VoiceShare.stop()
            runningStep?.cancel()
            operations?.cancel()
            conversation = UUID.randomUUID().toString()
        }
        singleTimeout?.cancel()
        recorder?.cancel()
        HandsFree.speaking.value = false
        if (!closing && HandsFree.state.value != Mode.Paused) state(Mode.Paused)
        VoiceCaption.reset()
    }

    private suspend fun runMicrophone() {
        val env = VoiceModelEnvironment.get(this)
        val entry = requireNotNull(env.voicePackCatalog?.invoke()?.entry("sensevoice-small-int8"))
        val store = requireNotNull(env.voicePacks)
        // First launch extracts and verifies the bundled model on a separate startup worker.
        // Don't race that worker by starting a second extraction, or hold the microphone while waiting.
        val pack = store.installed(entry) ?: run {
            withContext(Dispatchers.Main) {
                Toast.makeText(this@HandsFreeService, "正在准备离线语音，完成后自动开始聆听", Toast.LENGTH_SHORT).show()
            }
            requireNotNull(awaitVoicePack { store.installed(entry) })
        }
        VoiceActivity(assets).use { activity ->
            runMicrophone(activity, pack)
        }
    }

    private suspend fun runMicrophone(activity: VoiceActivity, pack: InstalledVoicePack) {
        KeywordGate(assets).use { gate ->
            var retries = 0
            while (currentCoroutineContext().isActive) {
                if (!canListen()) {
                    if (HandsFree.state.value != Mode.Paused) withContext(Dispatchers.Main) { pauseCapture() }
                    delay(600)
                    continue
                }
                val mic = PcmRecorder(streaming = true, unbounded = true, chunkMs = 40,
                    inputSource = MediaRecorder.AudioSource.VOICE_RECOGNITION)
                recorder = mic
                try {
                    if (!canListen() || !mic.start()) {
                        if (++retries >= 3) error("microphone unavailable")
                    } else {
                        retries = 0
                        gate.reset()
                        withContext(Dispatchers.Main) {
                            if (HandsFree.state.value == Mode.Paused && canListen()) change(resumeMode)
                        }
                        android.util.Log.i("OrangeWake", "Local wake detector ready")
                        capture(mic, gate, activity, pack)
                    }
                } finally {
                    mic.cancel()
                    recorder = null
                }
                withContext(Dispatchers.Main) { pauseCapture() }
                delay(800)
            }
        }
    }

    private data class Clip(val id: Long, val wakeSamples: Int, val last: Boolean, val data: ShortArray)

    private suspend fun capture(mic: PcmRecorder, gate: KeywordGate, activity: VoiceActivity,
        pack: InstalledVoicePack) = coroutineScope {
        val clips = Channel<Clip>(8)
        val decoder = launch {
            var id = -1L
            var text = VoiceText()
            var discardRemainder = false
            for (clip in clips) {
                if (clip.id != generation || !canListen()) continue
                if (id != clip.id) { text = VoiceText(); id = clip.id; discardRemainder = false }
                if (discardRemainder) {
                    discardRemainder = !clip.last
                    continue
                }
                HandsFree.decoding.value = true
                val result = try {
                    decodeVoiceClip(clip.data, clip.wakeSamples) { pcm ->
                        OnDeviceEngines.shared.engine(pack).transcribe(pcm, "zh")
                    }
                } catch (e: OnDeviceSttException) {
                    android.util.Log.w("OrangeWake", "Local transcription failed: ${e.kind}")
                    text = VoiceText()
                    discardRemainder = !clip.last
                    withContext(Dispatchers.Main) {
                        if (clip.id == generation && canListen() && HandsFree.listening)
                            VoiceCaption.show("这句识别失败了，请直接再说一次。")
                    }
                    continue
                } finally {
                    HandsFree.decoding.value = false
                }
                val words = text.add(result, clip.last) ?: continue
                withContext(Dispatchers.Main) {
                    if (clip.id == generation && canListen() && HandsFree.listening) {
                        val action = VoiceTurns.parse(words, first = false)
                        if (action == Action.Wait && words.isBlank() && clip.wakeSamples == 0 && pending == 0)
                            VoiceCaption.hint("没听清，请直接再说一遍")
                        accept(action)
                    }
                }
            }
        }
        val recent = ArrayDeque<ShortArray>()
        var local = -1L
        var frames: SpeechFrames? = null
        fun process(pcm: ShortArray) {
            val detector = frames ?: return
            val wasSpeaking = detector.speaking
            detector.push(pcm) { samples, last ->
                check(clips.trySend(Clip(local, detector.wakeSamples, last, samples)).isSuccess)
            }
            if (local == generation && wasSpeaking != detector.speaking) HandsFree.speaking.value = detector.speaking
        }
        try {
            while (isActive) {
                val frame = mic.chunks.receiveCatching().getOrNull() ?: break
                if (mic.silenced.value || !canListen()) break
                if (generation != local) {
                    local = generation
                    gate.reset()
                    recent.clear()
                    frames = if (HandsFree.listening) activity.session() else null
                }
                if (HandsFree.state.value == Mode.Wake) {
                    recent.addLast(frame)
                    if (recent.size > 55) recent.removeFirst()
                    if (!gate.push(frame)) continue
                    val woke = withContext(Dispatchers.Main) {
                        if (local != generation || !canListen() || closing) false else {
                            state(VoiceTurns.onWake)
                            VoiceCaption.reset()
                            VoiceCaption.listen()
                            true
                        }
                    }
                    if (!woke) continue
                    OnDeviceEngines.shared.prewarm(pack)
                    val detector = activity.session()
                    detector.prime(recent)
                    frames = detector
                    if (local == generation) HandsFree.speaking.value = detector.speaking
                    recent.clear()
                } else if (HandsFree.listening) {
                    process(frame)
                }
            }
        } finally {
            clips.cancel()
            decoder.cancel()
        }
    }

    private fun accept(action: Action, fromPanel: Boolean = false) {
        when (action) {
            Action.Off -> shutdown()
            Action.Sleep -> change(Mode.Wake)
            Action.Cancel -> {
                ScreenTaskService.stopCurrent()
                operations?.cancel()
                runningStep?.cancel()
                app.taskState.run(conversation)?.let { run ->
                    if (run.state.value !is TaskState.Terminal) TaskService.cancel(this, run.key)
                }
                change(Mode.Wake)
                VoiceCaption.show("已停止本次语音指挥")
            }
            Action.Wait -> if (HandsFree.state.value == Mode.Once) timeout(generation)
            is Action.Listen -> {
                // Do not discard the next sentence already arriving during local decoding.
                singleTimeout?.cancel()
                state(if (action.continuous) Mode.Continuous else Mode.Once)
                if (!action.continuous) { VoiceShare.stop(); timeout(generation) }
                VoiceCaption.show(if (action.continuous) "可以接着说。说「结束对话」即可暂停。" else "我在听")
                if (action.command.isNotBlank()) dispatch(action.command, fromPanel)
            }
            is Action.Command -> {
                // Honour the one-shot reader only if the user already started it from settings.
                if (targetMain && DirectRead.service != null && DirectReadText.request(action.text)) {
                    if (!DirectRead.request()) VoiceCaption.show("本次识屏正在处理，请稍后再试。")
                    if (HandsFree.state.value == Mode.Once) change(Mode.Wake)
                } else if (fromPanel || VoiceTurns.directed(action) || WeChatNotices.request(action.text) ||
                    LiveRead.parse(action.text) != null) dispatch(action.text, fromPanel)
                else if (HandsFree.state.value == Mode.Once) {
                    VoiceCaption.show("没有听清指令，请说「帮我…」或重新叫小橙。")
                    timeout(generation)
                } else if (pending == 0) VoiceCaption.hint("没听出要做什么，请直接说「打开…」或「帮我…」")
            }
        }
    }

    private fun dispatch(words: String, fromPanel: Boolean) {
        val request = VoiceDisplay.parse(words)
        if (request != null) selectDisplay(request, fromPanel) else enqueue(words, fromPanel)
    }

    /** Serialise short gestures. Longer tasks accept steering in this voice conversation only. */
    private fun enqueue(words: String, fromPanel: Boolean = false) {
        singleTimeout?.cancel()
        if (VoiceTurns.afterCommand(HandsFree.state.value) == Mode.Wake) {
            generation++
            HandsFree.speaking.value = false
            state(Mode.Wake)
        }
        if (pending >= 5) {
            VoiceCaption.show("前面的操作还没完成，请稍后再说这一句。")
            return
        }
        val earlier = operations
        val admission = generation
        val main = targetMain
        val session = conversation
        val live = main && VoiceShare.belongs(session)
        fun stillCurrent() = generation == admission && main == screenFlags.mainScreenMode() && canListen()
        pending++
        operations = scope.launch {
            earlier?.join()
            // handIn() runs before the assistant panel calls hide(). Let the app regain focus.
            if (fromPanel) delay(220)
            if (!stillCurrent() || app.capsule.sendBlocked()) return@launch
            val projection = if (live) VoiceShare.await(session) ?: return@launch else null
            if (!stillCurrent()) return@launch
            val token = VoiceCaption.begin(words)
            val request = if (main) resolveSearch(words) else words
            if (!stillCurrent()) return@launch
            suspend fun preview(groupOnly: Boolean, weChatOnly: Boolean) {
                val service = ScreenAccessibility.instance.value ?: return
                val pkg = withContext(Dispatchers.IO) {
                    service.windowsOn(android.view.Display.DEFAULT_DISPLAY).firstOrNull {
                        it.isFocused && it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
                    }?.root?.packageName?.toString()
                }
                if (pkg == null || weChatOnly && pkg != AppLookup.WECHAT) {
                    VoiceCaption.show("请回到要查看的应用后再试。", token)
                    return
                }
                val text = WeChatNotices.read(app, groupOnly)
                if (stillCurrent()) VoiceCaption.show(text, token, 16000, privatePackage = pkg)
            }
            if (main && WeChatNotices.request(words)) {
                preview(words.contains("群"), false)
                return@launch
            }
            val run = app.taskState.run(session)
            val active = run?.state?.value
            if (active is TaskState.WaitingConfirmation || active is TaskState.WaitingTakeover || active is TaskState.Held) {
                VoiceCaption.show("需要你在任务卡片上处理，语音不会代为确认。", token)
                return@launch
            }
            var needAgent = false
            fun agent() {
                if (closing || !stillCurrent()) return
                val ongoing = active != null && active !is TaskState.Terminal
                if (projection != null && !ongoing && !projection.admit(session)) {
                    VoiceCaption.show("上一步仍在执行，请稍后再说。", token)
                    return
                }
                VoiceCaption.follow(app, session, token, ongoing)
                if (active is TaskState.WaitingInput) TaskService.answer(this@HandsFreeService, words, run.key)
                else app.capsule.startIn(session, words, if (projection != null) ScreenTaskService.BRIEF else VoiceTurns.screenBrief(main))
            }
            if (!main || active != null && active !is TaskState.Terminal) {
                agent()
                return@launch
            }
            val owner = UUID.randomUUID().toString()
            if (projection != null && (!projection.admit(session) ||
                    ScreenTaskService.claim(session, owner, true) !== projection)) {
                VoiceCaption.show("上一步还没结束，请稍后再说。", token)
                return@launch
            }
            var quick: Job? = null
            try {
                if (!app.capsule.quickNavigation(request, token, spoken = true, projection = projection,
                        owner = owner, onJob = { quick = it }, fallback = { needAgent = true })) needAgent = true
                runningStep = quick
                quick?.join()
            } finally {
                if (runningStep === quick) runningStep = null
                if (!isActive) quick?.cancel()
                projection?.completed(owner)
            }
            if (stillCurrent() && projection?.missed(owner) == true) {
                when (LiveRead.parse(request)) {
                    LiveRead.Kind.Group -> preview(true, true)
                    LiveRead.Kind.WeChat -> preview(false, true)
                    else -> Unit
                }
            }
            if (needAgent && stillCurrent() && (projection == null || !projection.missed(owner))) agent()
        }.also { it.invokeOnCompletion { pending-- } }
    }

    // Resolve follow-ups only after the preceding gesture, against the live focused app.
    private suspend fun resolveSearch(words: String): String {
        val query = VoiceTurns.bareSearch(words) ?: return words
        val service = ScreenAccessibility.instance.value ?: return words
        val pkg = withContext(Dispatchers.IO) {
            service.windowsOn(android.view.Display.DEFAULT_DISPLAY).firstOrNull {
                it.isFocused && it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
            }?.root?.packageName?.toString()
        } ?: return words
        val name = when (pkg) {
            AppLookup.WECHAT -> "微信"
            AppLookup.DOUYIN -> "抖音"
            SettingsLookup.PACKAGE -> "设置"
            else -> withContext(Dispatchers.IO) {
                com.wangzan101.mika.cap.phone.a11y.launchableApps(packageManager, packageName)
                    .firstOrNull { it.first == pkg }?.second
            } ?: return words
        }
        return "在${name}里搜索$query"
    }

    private fun fail(message: String) {
        if (!closing) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        shutdown()
    }

    private fun shutdown() {
        if (closing) return
        closing = true
        VoiceShare.stop()
        runningStep?.cancel()
        generation++
        recorder?.cancel()
        scope.cancel()
        HandsFree.state.value = Mode.Off
        HandsFree.speaking.value = false
        HandsFree.current = null
        VoiceCaption.reset()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        unregisterReceiver(lockReceiver)
        shutdown()
        super.onDestroy()
    }
}
