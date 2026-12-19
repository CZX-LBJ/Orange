// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.assistant.live

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Process
import android.service.notification.NotificationListenerService
import android.util.Log
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.capsule.AppLookup
import com.wangzan101.mika.miniapp.NoticeFeedListener
import com.wangzan101.mika.proactive.ListenerComponent
import com.wangzan101.mika.proactive.NoticeListenerService
import com.wangzan101.mika.settings.FeatureFlags
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Pull current, system-delivered previews only on an explicit request. No history, actions or network. */
internal object WeChatNotices {
    private val lock = Mutex()
    @Volatile var connecting = false
        private set
    data class Preview(val title: String, val body: String, val group: Boolean)

    private val sensitive = Regex("""验证码|动态口令|一次性密码|支付密码|付款码|转账|安全码|登录确认|verificationcode|passcode|securitycode|(?<!\d)\d{5,}(?!\d)""", RegexOption.IGNORE_CASE)
    private val hidden = Regex("""^(?:微信|WeChat|你收到(?:了)?(?:一|\d+)?条?(?:微信)?新消息|收到新消息|新消息|通知内容已隐藏|内容已隐藏|敏感通知内容已隐藏|\d+条新消息|(?:\d+ )?new messages?)$""", RegexOption.IGNORE_CASE)
    fun request(words: String): Boolean {
        val s = words.trim().trimEnd('。','？','！','!','?').lowercase()
        if (s in setOf("read wechat notifications", "check wechat notifications")) return true
        val compact = s.replace(Regex("[，,。 ]"), "").removePrefix("请").removePrefix("帮我")
        return Regex("""^(?:读一下|读|念一下|查看|看一下|看看|查一下|检查)?微信(?:里|的)?(?:最新|未读|群聊|群)?(?:消息通知|通知|消息预览|新消息|有(?:什么|哪些)新消息|有谁发(?:来|了)?(?:消息|信息)|谁发(?:来|了)?(?:消息|信息))$""").matches(compact) ||
            Regex("""^(?:看看|看一下|查看)?谁(?:给我)?发(?:了|来)?(?:微信|微信消息)$""").matches(compact)
    }
    fun format(input: List<Preview>, groupOnly: Boolean): String {
        val visible = input.asSequence().filter { !groupOnly || it.group }.mapNotNull {
            val title = it.title.trim().take(46)
            val body = it.body.trim().take(150)
            if (sensitive.containsMatchIn((it.title + it.body).replace(Regex("""\s+"""), ""))) return@mapNotNull null
            val name = title.takeUnless { it.isBlank() || hidden.matches(it) }
            val line = body.takeUnless { it.isBlank() || hidden.matches(it) }
            when {
                name == null -> null
                line == null -> "$name（未提供正文）"
                else -> "$name  $line"
            }
        }.distinct().take(4).toList()
        return when {
            visible.isNotEmpty() -> "微信通知预览\n" + visible.joinToString("\n")
            groupOnly -> "通知栏没有可确认的群消息预览。请打开目标群，再说「读一下最新消息」。"
            input.isEmpty() -> "通知栏目前没有微信消息预览。已清除的通知和聊天记录需要在微信中查看。"
            else -> "微信通知未提供可显示的内容，或含敏感信息。请在微信中查看。"
        }
    }
    fun granted(context: Context) = runCatching {
        context.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ListenerComponent.of(context))
    }.getOrDefault(false)
    private fun allowed(app: MikaApp) = app.voiceUnlocked() && !app.appAccess.sensitiveUi &&
        app.appAccess.current().let { it.available && it.denial(AppLookup.WECHAT) == null } && granted(app)

    suspend fun read(app: MikaApp, groupOnly: Boolean): String = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!granted(app)) return@withLock "如要查看微信通知，请在 Orange 的「手机操作」里授权通知使用权。"
            if (!allowed(app)) return@withLock "当前不能读取微信通知。请检查锁屏及应用访问设置。"
            val needConnection = NoticeListenerService.current == null
            try {
                if (needConnection) {
                    connecting = true
                    runCatching { NotificationListenerService.requestRebind(ListenerComponent.of(app)) }
                    withTimeoutOrNull(1400) { while (NoticeListenerService.current == null) delay(60) }
                }
                val active = runCatching { NoticeListenerService.current?.activeNotifications }.getOrNull()
                    ?: return@withLock "系统通知服务暂未连接，请稍后再试。"
                val previews = active.asSequence().filter {
                    it.packageName == AppLookup.WECHAT && it.user == Process.myUserHandle() &&
                        !it.isOngoing && it.notification.visibility != Notification.VISIBILITY_SECRET &&
                        (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 &&
                        (it.notification.category == null || it.notification.category == Notification.CATEGORY_MESSAGE)
                }.sortedByDescending { it.postTime }.take(12).mapNotNull { item ->
                    runCatching {
                        val e = item.notification.extras
                        val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                        val text = e.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
                        val group = e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
                        Preview(title, text, group)
                    }.getOrNull()
                }.toList()
                if (!allowed(app)) return@withLock "微信通知访问已停止。"
                val result = format(previews, groupOnly)
                Log.i("OrangeQuick", "dispatch=WeChatNotice groupOnly=$groupOnly preview=${result.startsWith("微信通知预览")}")
                result
            } finally {
                connecting = false
                if (needConnection && !FeatureFlags.get(app).proactive() && !NoticeFeedListener.keepBound(app))
                    runCatching { NoticeListenerService.current?.requestUnbind() }
            }
        }
    }
}
