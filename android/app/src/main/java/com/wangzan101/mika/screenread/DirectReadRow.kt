// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.screenread

import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.theme.MikaIcons

@Composable
internal fun DirectReadRow() {
    val context = LocalContext.current
    val state by DirectRead.state.collectAsState()
    val result by DirectRead.result.collectAsState()
    fun notice(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { response ->
        val grant = response.data
        if (response.resultCode == Activity.RESULT_OK && grant != null) {
            try {
                context.startForegroundService(Intent(context, DirectReadService::class.java)
                    .setAction("start").putExtra("permission", grant))
            } catch (_: RuntimeException) { notice("无法开始共享，请回到 Orange 重新授权。") }
        }
    }
    val idle = state == DirectRead.State.Idle
    GroupCard {
        ListRow(
            MikaIcons.Camera, if (idle) "直接识屏" else "停止共享",
            subtitle = when (state) {
                DirectRead.State.Idle -> "系统授权后切到目标页面，点通知读取一次。图片只在本机识字，结果保留两分钟。请避开敏感内容。"
                DirectRead.State.Waiting -> "切到目标页面，60 秒内点通知或对小橙说「直接读屏」。点击此处取消。"
                DirectRead.State.Reading -> "正在本机识别，点击此处取消。"
            },
            first = true,
            onClick = {
                when {
                    !idle -> DirectRead.service?.finish()
                    ScreenTaskService.running.value -> notice("请先结束正在进行的看屏任务。")
                    !DirectRead.allowed(context) -> notice("设备未解锁或应用访问受限，无法核对共享来源。")
                    !context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() ->
                        notice("请先允许 Orange 通知，以便你控制读取和停止共享。")
                    else -> try {
                        permission.launch(context.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
                    } catch (_: RuntimeException) { notice("系统不支持画面共享。") }
                }
            },
            modifier = Modifier.testTag("direct-screen-read"),
        )
    }
    result?.let { text ->
        DisposableEffect(context) {
            val guard = (context.applicationContext as MikaApp).appAccess.protectUi()
            onDispose { guard.close() }
        }
        AlertDialog(
            onDismissRequest = DirectRead::forget,
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text("本机识屏结果") },
            text = { Text(text, Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = DirectRead::forget) { Text("关闭并清除") } },
        )
    }
}
