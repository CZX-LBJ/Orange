// Modified by Orange contributors for 1.0.8-orange.9. Original Mika code: Apache-2.0. Orange changes: MIT.
package com.wangzan101.mika.assistant.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.assistant.AssistantUi
import com.wangzan101.mika.capsule.CapsuleTalk
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaMotion
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSpace
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.voice.HoldToTalk

/** 按住话筒这么久才算按住说话;更短的是点一下(开始 / 结束听写)。 */
private const val HOLD_MS = 300L

/**
 * 默认数字助理的面板:铺在系统给助手的窗口底部,点上面空白处收起。上面一行是这一屏(缩略图、App 名,可以不附;
 * 防截屏的页面只说截不到;禁止名单里的 App 先问放不放行),中间是在听的字和提示,底下输入框、话筒、发送。
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun AssistantPanel(
    ui: AssistantUi,
    talk: CapsuleTalk,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
    onMicTap: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
    onShareChoice: (Int) -> Unit,
    onOpenMika: () -> Unit,
) {
    val colors = MikaTheme.colors
    val reduceMotion = MikaTheme.reduceMotion
    val none = remember { MutableInteractionSource() }
    val context = LocalContext.current
    val flags = remember(context) { FeatureFlags.get(context) }
    val main = com.wangzan101.mika.settings.ui.currentScreenMode()
    var fast by remember(ui.opening) { mutableStateOf(flags.shortDwell(true)) }
    val scrim = colors.floatShadow.copy(alpha = if (colors.isDark) 0.52f else 0.32f)
    val paceBg by animateColorAsState(
        if (fast) colors.accentSoft else colors.fill,
        MikaMotion.switch(reduceMotion),
        label = "assistant-pace-bg",
    )
    val paceText by animateColorAsState(
        if (fast) colors.accent else colors.ink2,
        MikaMotion.switch(reduceMotion),
        label = "assistant-pace-text",
    )
    Box(
        Modifier.fillMaxSize().background(scrim)
            .clickable(interactionSource = none, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(MikaSpace.S12)
                .clip(MikaShapes.Sheet)
                .background(colors.surface)
                .border(1.dp, colors.edge, MikaShapes.Sheet)
                .clickable(interactionSource = none, indication = null) {}
                .animateContentSize(if (reduceMotion) snap() else tween(MikaMotion.SWITCH_MS, easing = MikaMotion.Decelerate))
                .padding(horizontal = MikaSpace.S16, vertical = 14.dp)
                .testTag("assistant-panel"),
            verticalArrangement = Arrangement.spacedBy(MikaSpace.S12),
        ) {
            // Keep the input reachable when the keyboard or large text leaves little space.
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MikaSpace.S12),
            ) {
                FlowRow(
                    verticalArrangement = Arrangement.spacedBy(MikaSpace.S4),
                    horizontalArrangement = Arrangement.spacedBy(MikaSpace.S8),
                ) {
                    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                        Text(stringResource(R.string.app_name), style = MikaType.BodyStrong, color = colors.ink)
                    }
                    Box(
                        Modifier.heightIn(min = 48.dp)
                            .clip(MikaShapes.Chip)
                            .background(colors.accentSoft)
                            .border(1.dp, colors.accent.copy(alpha = 0.22f), MikaShapes.Chip)
                            .clickable(enabled = !talk.active, role = Role.Button) { flags.setMainScreenMode(!main) }
                            .padding(horizontal = 12.dp)
                            .testTag("assistant-mode"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(if (main) R.string.assistant_main_mode else R.string.assistant_virtual_mode) + " ⇄",
                            style = MikaType.Label,
                            color = colors.accent,
                            maxLines = 1,
                        )
                    }
                    if (main) {
                        Box(
                            Modifier.heightIn(min = 48.dp)
                                .clip(MikaShapes.Chip)
                                .background(paceBg)
                                .border(1.dp, if (fast) colors.accent.copy(alpha = 0.22f) else colors.edge, MikaShapes.Chip)
                                .clickable(enabled = !talk.active, role = Role.Button) { fast = !fast; flags.setShortDwell(fast) }
                                .padding(horizontal = 12.dp)
                                .testTag("assistant-pace"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(if (fast) R.string.assistant_fast else R.string.assistant_paced),
                                style = MikaType.Label,
                                color = paceText,
                                maxLines = 1,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier.size(48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            MikaIcons.Close,
                            stringResource(R.string.cancel),
                            tint = colors.ink2,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                ScreenRow(ui, onShareChoice)
                Heard(ui, talk, onOpenMika)
                if (!talk.active && ui.draft.isBlank() && !ui.attach)
                    com.wangzan101.mika.assistant.live.VoiceSwitches(dismiss = onDismiss)
                if (!talk.active && ui.draft.isBlank() && ui.note == null) {
                    if (main && !ui.attach) FlowRow(horizontalArrangement = Arrangement.spacedBy(MikaSpace.S8)) {
                        for (id in listOf(R.string.assistant_back, R.string.assistant_home, R.string.assistant_down)) {
                            val label = stringResource(id)
                            Box(
                                Modifier.heightIn(min = 48.dp)
                                    .clip(MikaShapes.Chip)
                                    .background(colors.fill)
                                    .border(1.dp, colors.edge, MikaShapes.Chip)
                                    .clickable(role = Role.Button) { ui.draft = label; onSend() }
                                    .padding(horizontal = 14.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(label, style = MikaType.Label, color = colors.inkSoft, maxLines = 1)
                            }
                        }
                    }
                    Text(stringResource(R.string.assistant_tip), style = MikaType.Caption, color = colors.ink3)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MikaSpace.S8)) {
                Box(
                    Modifier.weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(MikaShapes.Button)
                        .background(colors.fill)
                        .border(1.dp, colors.edge, MikaShapes.Button)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (ui.draft.isEmpty()) Text(stringResource(R.string.assistant_hint), style = MikaType.Body, color = colors.ink3)
                    BasicTextField(
                        ui.draft, { ui.draft = it },
                        textStyle = MikaType.Body.copy(color = colors.ink),
                        cursorBrush = SolidColor(colors.accent),
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp).testTag("assistant-input"),
                    )
                }
                MicButton(talk, onMicTap, onHoldStart, onHoldEnd)
                val canSend = !talk.active && (ui.draft.isNotBlank() || (ui.screen != null && ui.attach && ui.shareBlocked == null))
                val sendBg by animateColorAsState(
                    if (canSend) colors.accent else colors.fill,
                    MikaMotion.switch(reduceMotion),
                    label = "assistant-send-bg",
                )
                val sendTint by animateColorAsState(
                    if (canSend) colors.onAccent else colors.ink3,
                    MikaMotion.switch(reduceMotion),
                    label = "assistant-send-tint",
                )
                Box(
                    Modifier.size(48.dp)
                        .clip(CircleShape)
                        .background(sendBg)
                        .clickable(enabled = canSend, role = Role.Button, onClick = onSend)
                        .testTag("assistant-send"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(MikaIcons.Up, stringResource(R.string.chat_send), tint = sendTint, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun ScreenRow(ui: AssistantUi, onShareChoice: (Int) -> Unit) {
    val colors = MikaTheme.colors
    if (ui.collecting) {
        Text(stringResource(R.string.assistant_screen_reading), style = MikaType.Caption, color = colors.ink3)
        return
    }
    val screen = ui.screen ?: return
    val app = screen.shot.screen.app
    ui.shareBlocked?.let { (_, label) ->
        Column(
            Modifier.fillMaxWidth()
                .clip(MikaShapes.Chip)
                .background(colors.warnSoft)
                .border(1.dp, colors.warnSolid.copy(alpha = 0.25f), MikaShapes.Chip)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(MikaSpace.S4),
        ) {
            Text(stringResource(R.string.assistant_share_blocked, label), style = MikaType.Caption, color = colors.inkSoft)
            Row(horizontalArrangement = Arrangement.spacedBy(MikaSpace.S8)) {
                TextButton(onClick = { onShareChoice(1) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.appaccess_share_allow), style = MikaType.Label, color = colors.accent)
                }
                TextButton(onClick = { onShareChoice(2) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.appaccess_share_unblock), style = MikaType.Label, color = colors.ink2)
                }
            }
        }
        return
    }
    if (screen.shot.screen.blocked) {
        Text(stringResource(R.string.assistant_screen_blocked, app), style = MikaType.Caption, color = colors.ink3)
        return
    }
    Row(
        Modifier.fillMaxWidth()
            .clip(MikaShapes.Chip)
            .background(colors.fill)
            .border(1.dp, colors.edge, MikaShapes.Chip)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        screen.thumb?.let {
            Image(
                it, null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(width = 36.dp, height = 64.dp).clip(MikaShapes.Micro)
                    .background(colors.surface),
                alpha = if (ui.attach) 1f else 0.35f,
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(
            stringResource(if (ui.attach) R.string.assistant_screen_of else R.string.assistant_screen_dropped, app),
            style = MikaType.Caption, color = if (ui.attach) colors.inkSoft else colors.ink3,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { ui.attach = !ui.attach }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(
                stringResource(if (ui.attach) R.string.assistant_screen_remove else R.string.assistant_screen_add),
                style = MikaType.Label,
                color = colors.accent,
            )
        }
    }
}

/** 在听时的字(按住说的、点一下听写的都显示在这里),或一句提示。 */
@Composable
private fun Heard(ui: AssistantUi, talk: CapsuleTalk, onOpenMika: () -> Unit) {
    val colors = MikaTheme.colors
    val state by talk.hold.state.collectAsState()
    when (val s = state) {
        is HoldToTalk.State.Listening -> Text(
            (s.stable + s.tail).ifBlank { stringResource(R.string.voice_listening) + "…" },
            style = MikaType.Body, color = colors.ink, maxLines = 4, overflow = TextOverflow.Ellipsis,
        )
        HoldToTalk.State.Converting -> Text(stringResource(R.string.voice_converting), style = MikaType.Caption, color = colors.ink3)
        else -> ui.note?.let {
            Text(
                it,
                style = MikaType.Caption,
                color = colors.warn,
                modifier = if (ui.noteOpensMika) {
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clip(MikaShapes.Chip)
                        .clickable(role = Role.Button, onClick = onOpenMika)
                        .padding(vertical = 10.dp)
                } else Modifier,
            )
        }
    }
}

/** 话筒:按住说话、松开发出;点一下开始听写、再点一下结束(字进输入框)。 */
@Composable
private fun MicButton(talk: CapsuleTalk, onTap: () -> Unit, onHoldStart: () -> Unit, onHoldEnd: () -> Unit) {
    val colors = MikaTheme.colors
    val reduceMotion = MikaTheme.reduceMotion
    val listening = talk.active && !talk.released
    val desc = stringResource(R.string.assistant_mic)
    val bg by animateColorAsState(
        if (listening) colors.accent else colors.fill,
        MikaMotion.switch(reduceMotion),
        label = "assistant-mic-bg",
    )
    val tint by animateColorAsState(
        if (listening) colors.onAccent else colors.ink2,
        MikaMotion.switch(reduceMotion),
        label = "assistant-mic-tint",
    )
    Box(
        Modifier.size(48.dp).clip(CircleShape).background(bg)
            .semantics { contentDescription = desc }
            .testTag("assistant-mic")
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    // null:按满了还没松开;true:点了一下;false:手势被别处收走
                    val tapped = withTimeoutOrNull(HOLD_MS) { waitForUpOrCancellation() != null }
                    if (tapped != null) {
                        if (tapped) onTap()
                        return@awaitEachGesture
                    }
                    onHoldStart()
                    do {
                        val e = awaitPointerEvent()
                    } while (e.changes.any { it.pressed })
                    onHoldEnd()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(MikaIcons.Mic, null, tint = tint, modifier = Modifier.size(20.dp))
    }
}
