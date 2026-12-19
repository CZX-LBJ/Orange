// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.assistant.live

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.assistant.live.VoiceTurns.Mode
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaMotion
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSpace
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun VoiceSwitches(inSettings: Boolean = false, dismiss: () -> Unit = {}) {
    val context = LocalContext.current
    val mode by HandsFree.state.collectAsState()
    val main = com.wangzan101.mika.settings.ui.currentScreenMode()
    val enabled = mode != Mode.Off
    val sharing by com.wangzan101.mika.screenread.VoiceShare.sharing.collectAsState()
    val colors = MikaTheme.colors
    val reduceMotion = MikaTheme.reduceMotion
    var target by remember { mutableStateOf(Mode.Wake) }
    // A system voice session has no ActivityResultRegistryOwner. Request permissions in Settings only.
    val request = if (inSettings) rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) HandsFree.start(context, target)
    } else null
    fun switch(next: Mode) {
        if (next == Mode.Off) {
            HandsFree.change(next)
            return
        }
        if (request != null && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            target = next
            request.launch(Manifest.permission.RECORD_AUDIO)
        } else if (HandsFree.start(context, next)) dismiss()
    }
    val micTileBg by animateColorAsState(
        if (enabled) colors.accentSoft else colors.neutralSoft,
        MikaMotion.switch(reduceMotion),
        label = "voice-mic-tile-bg",
    )
    val micTint by animateColorAsState(
        if (enabled) colors.accent else colors.ink2,
        MikaMotion.switch(reduceMotion),
        label = "voice-mic-tint",
    )
    val primaryBg by animateColorAsState(
        if (mode == Mode.Continuous) colors.accentSoft else colors.accent,
        MikaMotion.switch(reduceMotion),
        label = "voice-primary-bg",
    )
    val primaryInk by animateColorAsState(
        if (mode == Mode.Continuous) colors.accent else colors.onAccent,
        MikaMotion.switch(reduceMotion),
        label = "voice-primary-ink",
    )
    val cardBg = if (inSettings) colors.surface else colors.fill
    Column(
        Modifier.fillMaxWidth()
            .clip(MikaShapes.Card)
            .background(cardBg)
            .border(1.dp, colors.edge, MikaShapes.Card)
            .animateContentSize(if (reduceMotion) snap() else tween(MikaMotion.SWITCH_MS, easing = MikaMotion.Decelerate))
            .padding(horizontal = MikaSpace.S16, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(MikaSpace.S8),
    ) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MikaSpace.S8),
            verticalArrangement = Arrangement.spacedBy(MikaSpace.S8),
        ) {
            Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MikaSpace.S8)) {
                Box(
                    Modifier.size(32.dp).clip(MikaShapes.Tile).background(micTileBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (enabled) MikaIcons.Mic else MikaIcons.MicOff,
                        null,
                        tint = micTint,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    when (mode) {
                        Mode.Continuous -> if (sharing) "看屏执行中" else "正在听"
                        Mode.Wake -> "小橙小橙"
                        Mode.Paused -> "已暂停"
                        Mode.Once -> "单次指挥"
                        Mode.Off -> "语音唤醒"
                    },
                    color = colors.ink,
                    style = MikaType.BodyStrong,
                )
            }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.heightIn(min = 48.dp)
                    .clip(MikaShapes.Button)
                    .background(if (inSettings) colors.fill else colors.surface.copy(alpha = 0.7f))
                    .border(1.dp, colors.edge, MikaShapes.Button)
                    .clickable(role = Role.Button) { switch(if (enabled) Mode.Off else Mode.Wake) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (enabled) "关闭唤醒" else "开启唤醒", color = colors.ink2, style = MikaType.Label, maxLines = 1)
            }
            Box(
                Modifier.heightIn(min = 48.dp)
                    .clip(MikaShapes.Button)
                    .background(primaryBg)
                    .clickable(role = Role.Button) {
                        switch(if (mode == Mode.Continuous) Mode.Wake else Mode.Continuous)
                    }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (mode == Mode.Continuous) "结束对话" else "连续指挥",
                    color = primaryInk,
                    style = MikaType.Label,
                    maxLines = 1,
                )
            }
        }
        Text(
            when (mode) {
                Mode.Continuous -> when {
                    sharing -> "正在共享真实屏幕。说「关闭看屏执行」可保留对话。"
                    main -> "可以接着说。需要共享时说「打开看屏执行」，说「停止」结束对话。"
                    else -> "正在使用虚拟屏幕。说「使用真实屏幕」可以切回。"
                }
                Mode.Paused -> "麦克风已暂停，解锁或通话结束后恢复。"
                Mode.Off -> "开启后，在其他应用里说「小橙小橙」就能连续指挥。唤醒词在本机识别。"
                Mode.Wake -> if (main) "说「小橙小橙」开始，默认不共享屏幕。"
                else "说「小橙小橙」开始。任务会在虚拟屏幕上执行。"
                Mode.Once -> "正在听一句指令。"
            },
            color = colors.ink2,
            style = MikaType.Caption,
        )
        if (inSettings) Text(
            "说「使用虚拟屏幕」切换操作位置。需要共享时再说「打开看屏执行」并确认系统共享。复杂任务可能将页面信息交给所选模型。",
            color = colors.ink3,
            style = MikaType.Caption,
        )
        if (inSettings && main) {
            var granted by remember { mutableStateOf(WeChatNotices.granted(context)) }
            androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                granted = WeChatNotices.granted(context)
            }
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(MikaShapes.Chip)
                    .background(if (granted) colors.okSoft else colors.accentSoft)
                    .border(
                        1.dp,
                        if (granted) colors.ok.copy(alpha = 0.22f) else colors.accent.copy(alpha = 0.22f),
                        MikaShapes.Chip,
                    )
                    .clickable(role = Role.Button) {
                        val component = com.wangzan101.mika.proactive.ListenerComponent
                        component.enable(context)
                        val detail = android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.of(context).flattenToString())
                        runCatching { context.startActivity(detail) }.onFailure {
                            runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MikaSpace.S8),
            ) {
                if (granted) {
                    Icon(MikaIcons.Check, null, tint = colors.ok, modifier = Modifier.size(16.dp))
                }
                Text(
                    if (granted) "微信通知已授权 · 可说「读一下微信通知」" else "微信通知预览 · 前往授权",
                    color = if (granted) colors.ok else colors.accent,
                    style = MikaType.Label,
                    modifier = Modifier.weight(1f),
                )
                Icon(MikaIcons.Chevron, null, tint = if (granted) colors.ok else colors.accent, modifier = Modifier.size(14.dp))
            }
            Text(
                "Android 通知使用权允许访问各应用通知。查询微信时只在本机显示主微信当前提供的消息预览，不读取历史记录。点上方可管理授权。",
                color = colors.ink3,
                style = MikaType.Caption,
            )
        }
    }
}
