// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.screenread

import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.ui.components.GlassSurface
import com.wangzan101.mika.ui.theme.*
import dev.chrisbanes.haze.HazeState

@Composable
internal fun ScreenTaskButton(haze: HazeState, draft: String) {
    val context = LocalContext.current
    val app = context.applicationContext as? MikaApp ?: return
    var show by remember { mutableStateOf(false) }
    var goal by remember { mutableStateOf("") }
    var pending by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val running by ScreenTaskService.running.collectAsState()
    fun notice(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    fun ready(): Boolean {
        val issue = when {
            app.taskState.busy.value || DirectRead.service != null || ScreenTaskService.running.value -> "请先结束正在运行的任务或共享。"
            !DirectRead.allowed(context) -> "请解锁手机，或检查应用访问设置。"
            ScreenAccessibility.instance.value == null -> "请先开启 Orange 无障碍服务以执行手势。"
            !context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() -> "请允许通知，以便随时停止任务。"
            else -> return true
        }
        notice(issue)
        return false
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val words = pending
        pending = null
        val grant = result.data
        if (words != null && result.resultCode == Activity.RESULT_OK && grant != null && ready()) {
            try {
                context.startForegroundService(Intent(context, ScreenTaskService::class.java)
                    .setAction("start").putExtra("goal", words).putExtra("permission", grant))
                goal = ""
            } catch (_: RuntimeException) { notice("系统未允许开始看屏任务。") }
        }
    }
    GlassSurface(haze = haze) {
        val tint = if (running) MikaTheme.colors.bad else MikaTheme.colors.ink2
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.heightIn(min = 48.dp).clip(MikaShapes.Pill)
                .clickable(role = Role.Button, enabled = pending == null) {
                if (running) ScreenTaskService.stopCurrent()
                else if (ready()) {
                    goal = draft.take(2000)
                    show = true
                }
            }.testTag("chat-screen-task").padding(horizontal = 11.dp, vertical = 8.dp)) {
            Icon(if (running) MikaIcons.Stop else MikaIcons.Eye, null, Modifier.size(17.dp), tint = tint)
            Text(if (running) "停止看屏" else "看屏执行", style = MikaType.Caption, color = tint)
        }
    }
    if (show) AlertDialog(
        onDismissRequest = { show = false },
        title = { Text("看屏执行") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(goal, { goal = it.take(2000) }, minLines = 2, maxLines = 5,
                    modifier = Modifier.fillMaxWidth().testTag("screen-task-goal"),
                    label = { Text("要完成的任务") }, placeholder = { Text("在抖音搜索人民日报") })
                Text("仅本次任务共享屏幕。小橙会逐步查看页面，完成任务或锁屏后结束共享。也可以随时从通知中停止。", style = MikaType.Body)
                Text("请仅共享整块屏幕，避开密码、支付及私人内容。任务可能将画面和文字发给你配置的模型。", style = MikaType.Caption)
            }
        },
        confirmButton = {
            TextButton(enabled = goal.isNotBlank(), onClick = {
                if (ready()) {
                    val manager = context.getSystemService(MediaProjectionManager::class.java)
                    try {
                        pending = goal.trim()
                        show = false
                        request.launch(if (Build.VERSION.SDK_INT >= 34)
                            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                            else manager.createScreenCaptureIntent())
                    } catch (_: RuntimeException) { pending = null; notice("当前系统无法共享画面。") }
                }
            }) { Text("授权并执行") }
        },
        dismissButton = { TextButton(onClick = { show = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
