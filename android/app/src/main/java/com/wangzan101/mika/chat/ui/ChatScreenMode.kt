// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.chat.ui

import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.settings.Problem
import com.wangzan101.mika.settings.ui.currentScreenMode
import com.wangzan101.mika.ui.components.GlassSurface
import com.wangzan101.mika.ui.theme.*
import dev.chrisbanes.haze.HazeState

/** The selected screen is the destination for new local tasks, independent of a running preview. */
@Composable
internal fun ChatScreenMode(haze: HazeState, check: Prerequisites.Check, openPhoneSetup: () -> Unit, draft: String) {
    if (check.problems.any { it is Problem.SystemTooOld }) return
    val context = LocalContext.current
    val flags = remember(context) { FeatureFlags.get(context) }
    val main = currentScreenMode()
    val c = MikaTheme.colors
    val reduce = MikaTheme.reduceMotion
    val issue = when {
        check.problems.any { it is Problem.Accessibility } -> R.string.chat_screen_accessibility
        !main && check.problems.any { it is Problem.PhoneHelper } -> R.string.chat_screen_connect
        else -> null
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.widthIn(max = 386.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            GlassSurface(
                haze = haze,
                shape = CircleShape,
                modifier = Modifier.weight(1f).widthIn(max = 268.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().selectableGroup(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (physical in listOf(true, false)) {
                        val selected = main == physical
                        val bg by animateColorAsState(
                            targetValue = if (selected) c.accent else Color.Transparent,
                            animationSpec = MikaMotion.switch(reduce),
                            label = "screen-mode-bg",
                        )
                        val ink by animateColorAsState(
                            targetValue = if (selected) c.onAccent else c.ink2,
                            animationSpec = MikaMotion.switch(reduce),
                            label = "screen-mode-label",
                        )
                        val label = stringResource(if (physical) R.string.chat_screen_real else R.string.assistant_virtual_mode)
                        Box(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .selectable(selected, role = Role.RadioButton) {
                                    if (flags.mainScreenMode() != physical) {
                                        flags.setMainScreenMode(physical)
                                        if ((context.applicationContext as? MikaApp)?.taskState?.busy?.value == true) {
                                            Toast.makeText(context, context.getString(R.string.chat_screen_next, label), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                                .testTag(if (physical) "chat-screen-real" else "chat-screen-virtual")
                                .padding(3.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 42.dp)
                                    .clip(CircleShape)
                                    .background(bg)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(if (physical) MikaIcons.Phone else MikaIcons.Screens, null, Modifier.size(16.dp), tint = ink)
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = label,
                                    style = MikaType.Caption,
                                    color = ink,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            if (main && issue == null) com.wangzan101.mika.screenread.ScreenTaskButton(haze, draft)
        }
        if (issue != null) {
            Spacer(Modifier.height(6.dp))
            GlassSurface(haze = haze, shape = CircleShape) {
                Row(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = openPhoneSetup)
                        .testTag("chat-screen-setup")
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(MikaIcons.Exclaim, null, Modifier.size(15.dp), tint = c.warn)
                    Text(
                        text = stringResource(issue),
                        style = MikaType.Caption,
                        color = c.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(MikaIcons.Chevron, null, Modifier.size(14.dp), tint = c.ink3)
                }
            }
        }
    }
}
