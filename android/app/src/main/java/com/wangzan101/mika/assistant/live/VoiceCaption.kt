// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.assistant.live

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.cap.phone.a11y.*
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.assistant.live.VoiceTurns.Mode
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal fun Context.voiceUnlocked() =
    getSystemService(PowerManager::class.java).isInteractive &&
        !getSystemService(KeyguardManager::class.java).isKeyguardLocked

/** One non-focusable, draggable window. A new request replaces only the previous caption. */
internal object VoiceCaption {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var window: OverlayWindow? = null
    private var restrictedTo: String? = null
    private var body by mutableStateOf("")
    private var heard by mutableStateOf("")
    private var expanded by mutableStateOf(false)
    private var expiry: Job? = null
    private var watcher: Job? = null
    private var guard: Job? = null
    private var version = 0L

    fun reset() {
        version++
        watcher?.cancel()
        expiry?.cancel()
        guard?.cancel()
        window?.close()
        window = null
        restrictedTo = null
        body = ""
        heard = ""
        expanded = false
    }

    fun begin(words: String): Long {
        watcher?.cancel()
        expanded = false
        heard = words.take(140)
        val token = ++version
        show("正在处理…", token, 12000)
        return token
    }

    fun listen() {
        if (body.isBlank()) show("", version)
    }

    fun hint(message: String) {
        if (body.isBlank() && heard.isBlank() && HandsFree.listening)
            show(message, version, 2600)
    }

    fun show(message: String, token: Long = version, ms: Long = 7800, privatePackage: String? = null) {
        if (token != version) return
        val service = ScreenAccessibility.instance.value ?: return
        if (!service.voiceUnlocked() || (service.application as MikaApp).appAccess.sensitiveUi) {
            reset()
            return
        }
        fun focused(pkg: String) = service.windowsOn(android.view.Display.DEFAULT_DISPLAY).any {
            it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused &&
                it.root?.packageName?.toString() == pkg
        }
        if (privatePackage != null && !focused(privatePackage)) {
            show("已离开原应用，已隐藏内容。", token)
            return
        }
        if (restrictedTo != privatePackage) {
            guard?.cancel()
            window?.close()
            window = null
            restrictedTo = privatePackage
        }
        body = message
        if (window?.isOpen != true) {
            val host = service.overlays()
            val area = host.area()
            val margin = (service.resources.displayMetrics.density * 22).toInt()
            var top = (area.height * 0.68f).toInt()
            fun where() = OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL, y = top)
            val win = host.open(where(), secure = privatePackage != null) { Content() } ?: return
            window = win
            win.draggable(object : OverlayDrag {
                var startY = 0
                override fun start() { startY = top }
                override fun move(dx: Float, dy: Float) {
                    top = (startY + dy.toInt()).coerceIn(area.insetTop, maxOf(area.insetTop, area.height - margin * 5))
                    win.place(where())
                }
                override fun end(dx: Float, dy: Float) = move(dx, dy)
            }, handle = android.graphics.Rect(0, 0, area.width, margin * 2))
            guard?.cancel()
            guard = scope.launch {
                while (isActive) {
                    delay(320)
                    if (!service.voiceUnlocked() || (service.application as MikaApp).appAccess.sensitiveUi ||
                        service !== ScreenAccessibility.instance.value || !win.isOpen) {
                        reset()
                        break
                    }
                    if (privatePackage != null && !focused(privatePackage)) {
                        reset()
                        if (HandsFree.listening) listen()
                        break
                    }
                }
            }
        }
        expiry?.cancel()
        expiry = scope.launch {
            delay(ms)
            while (expanded) delay(600)
            body = ""
            heard = ""
            if (!HandsFree.listening) {
                window?.close()
                window = null
                guard?.cancel()
            }
        }
    }

    /** Subscribe only to the conversation that accepted this instruction. */
    fun follow(app: MikaApp, conversation: String, token: Long, existing: Boolean = false) {
        if (token != version) return
        watcher?.cancel()
        val previous = if (existing) null else app.taskState.run(conversation)
        watcher = scope.launch {
            val run = withTimeoutOrNull(12000) {
                app.taskState.runs.mapNotNull { list ->
                    list.firstOrNull { it.conversationId == conversation && it !== previous }
                }.first()
            }
            if (run == null) {
                show("还没收到任务进度，请检查模型配置或网络。", token)
                return@launch
            }
            run.state.first { state ->
                val text = describe(state)
                if (!text.isNullOrBlank()) show(text, token, if (state is TaskState.Terminal) 16000 else 12000)
                state is TaskState.Terminal || token != version
            }
        }
    }

    internal fun describe(s: TaskState): String? = when (s) {
        is TaskState.Succeeded -> s.answer.ifBlank { s.note ?: "已完成" }.let {
            if (s.doubtful) "尚未核实 · $it" else it
        }
        is TaskState.Failed -> s.reason.ifBlank { "这一步没能完成" }
        is TaskState.WaitingInput -> s.prompt
        is TaskState.WaitingConfirmation -> "需要你在任务卡片上确认，我会等待。"
        is TaskState.WaitingTakeover -> s.message.ifBlank { "请接手当前操作" }
        is TaskState.Held -> s.reason.why.ifBlank { "正在等待…" }
        is TaskState.Running -> listOf(s.preview, s.narration, s.reason).firstOrNull { !it.isNullOrBlank() }
        TaskState.Cancelled -> "已停止"
        TaskState.Idle -> null
    }

    @Composable private fun Content() {
        val mode by HandsFree.state.collectAsState()
        val speaking by HandsFree.speaking.collectAsState()
        val decoding by HandsFree.decoding.collectAsState()
        val sharing by com.wangzan101.mika.screenread.VoiceShare.sharing.collectAsState()
        val retry by com.wangzan101.mika.screenread.VoiceShare.retry.collectAsState()
        val live = mode == Mode.Continuous || mode == Mode.Once
        val main = com.wangzan101.mika.settings.ui.currentScreenMode()
        val accent = Color(0xFFFFB477)
        Column(Modifier.widthIn(max = 328.dp).padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(22.dp)).background(Color(0xFA29221E))
            .padding(horizontal = 15.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(when {
                    speaking && live -> "●  正在听…"
                    decoding && live -> "●  正在识别…"
                    sharing -> "●  连续看屏"
                    mode == Mode.Continuous -> if (main) "●  连续指挥" else "●  虚拟屏指挥"
                    mode == Mode.Once -> "●  我在听"
                    else -> "Orange"
                }, color = accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                if (retry) Text("授权看屏", Modifier.clickable {
                    com.wangzan101.mika.screenread.VoiceShare.launchConsent()
                }.padding(7.dp), color = accent, fontSize = 14.sp)
                if (mode == Mode.Once) Text("连续",
                    Modifier.clickable { HandsFree.change(Mode.Continuous) }
                        .padding(horizontal = 9.dp, vertical = 8.dp), color = accent, fontSize = 14.sp)
                if (body.length > 70 || body.contains('\n')) Text(if (expanded) "收起" else "展开",
                    Modifier.clickable { expanded = !expanded }.padding(7.dp), fontSize = 13.sp, color = Color.White)
                Text(if (live) "结束对话" else "关闭", Modifier.clickable {
                    if (live) HandsFree.change(Mode.Wake)
                    reset()
                }.padding(horizontal = 8.dp, vertical = 14.dp), fontSize = 14.sp, color = Color(0xFFE3D6CB))
            }
            if (heard.isNotBlank()) Text(heard, fontSize = 13.sp, color = Color(0xFFD9C8B9),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (body.isNotBlank()) {
                val scroll = rememberScrollState()
                LaunchedEffect(body) { scroll.scrollTo(0) }
                Text(body, color = Color.White, fontSize = 16.sp, lineHeight = 22.sp,
                    modifier = Modifier.padding(vertical = 5.dp).then(
                        if (expanded) Modifier.heightIn(max = 168.dp).verticalScroll(scroll) else Modifier
                    ).clickable { expanded = !expanded },
                    maxLines = if (expanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
