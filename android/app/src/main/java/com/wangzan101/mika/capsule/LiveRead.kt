// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.capsule

import android.util.Log
import com.wangzan101.mika.core.screen.uistate.*
import com.wangzan101.mika.screenread.DirectReadText
import kotlinx.coroutines.delay

/** Local read-only intents. No page text goes into a prompt, persistence or logs. */
internal object LiveRead {
    enum class Kind { Current, WeChat, Group, Douyin }
    data class Reply(val text: String, val verified: Boolean = false, val pkg: String? = null)
    private val group = Regex("""^(?:打开|进入|去|在)?(?:微信(?:里|里面|中)?)?[，,。 ]*(?:打开|查看|看看|看一下|看下|读一下|读|进入|点开)(?:一下)?(?:第一个|首个|一个|任意一个|最上面(?:的)?|随便一个)?群聊(?:里|里面|中)?(?:的)?(?:最新|最近)?(?:消息|信息|内容|聊天记录)?$""")
    fun parse(words: String): Kind? {
        val s = words.trim().trimEnd('。','！','!','？','?').removePrefix("请").removePrefix("帮我").lowercase()
        val body = s.replace(Regex("[，,。 ]"), "")
        return when {
            DirectReadText.request(s) || s in setOf("read screen", "read this page", "read visible messages") ||
                body in setOf("读屏", "看屏", "看一下当前页面", "看看当前页面", "当前页面有什么", "读一下当前页面",
                    "看一下这页", "看看这页", "读一下这个页面", "看一下谁的信息", "读一下最新消息", "看一下最新消息",
                    "看看最新消息", "看看谁发的消息", "看一下搜索结果", "读一下搜索结果", "查看搜索结果") -> Kind.Current
            s in setOf("read first group chat", "open first group chat") || group.matches(s) -> Kind.Group
            s == "read wechat messages" || Regex("""^(?:打开|在|去)?微信(?:里|里面)?(?:看看|看下|查看|看一下|读一下)(?:谁发来?的?|谁给我发了?|谁的|最新|收到的|未读)?(?:消息|信息)$""").matches(body) -> Kind.WeChat
            s == "read douyin" || Regex("""^(?:打开|在|去)?抖音(?:里|里面)?(?:看看|看下|查看|看一下|读一下)(?:当前|这页|这个|谁的|最新|搜索)?(?:内容|页面|信息|结果)$""").matches(body) -> Kind.Douyin
            else -> null
        }
    }

    private val groupHeading = Regex("""^.{1,45}[(（]\s*[1-9]\d{0,4}\s*[)）]$""")
    private val groupName = Regex("""(?:群聊|群组|交流群|讨论群|通知群|同学群|家人群|工作群|群$)""")
    private val sender = Regex("""^(?:[【\[]\d+条[】\]])?\s*[^\s:：\d][^:：]{0,22}[:：]\s*.+$""")
    private val privatePage = Regex("验证码|动态口令|安全验证|登录密码|输入密码|手机登录|确认支付|转账确认|邀请你加入|申请加入")
    private fun y(l: VisibleTextLine) = (l.bounds[1] + l.bounds[3]) / 2
    private fun heading(lines: List<VisibleTextLine>) = lines.any {
        y(it) in 36..111 && !it.text.startsWith("微信") && groupHeading.matches(it.text.trim())
    }
    private fun tabs(lines: List<VisibleTextLine>) = lines.filter { y(it) > 844 &&
        it.text.trim() in setOf("微信","通讯录","发现","我") }.map { it.text.trim() }.distinct().size >= 2

    /** Only select a title from the main chat list, never a suggested contact, message link or ad. */
    internal fun firstGroup(lines: List<VisibleTextLine>): VisibleTextLine? {
        if (!tabs(lines) || lines.none { y(it) in 35..114 && it.text.trim().startsWith("微信") }) return null
        return lines.sortedBy(::y).firstOrNull { line ->
            val b = line.bounds
            val text = line.text.trim()
            b[0] in 105..280 && y(line) in 110..830 && text.length in 2..45 &&
                !text.contains('：') && !text.contains(':') &&
                !text.contains("服务通知") && !text.contains("订阅号") && !text.contains("公众号") &&
                (groupName.containsMatchIn(text) || groupHeading.matches(text) ||
                    lines.any { sub -> sub.bounds[0] in (b[0]-22)..(b[0]+22) && y(sub)-y(line) in 13..49 &&
                        sender.matches(sub.text.trim()) && sub.text.contains(Regex("""[【\[]\d+条[】\]]""")) })
        }
    }

    private suspend fun lines(screen: ScreenPort, page: ScreenSnapshot): List<VisibleTextLine> {
        val native = page.elements.filter { !it.secret && !it.editable && it.name.isNotBlank() && it.bounds.size == 4 &&
            it.bounds[3] - it.bounds[1] in 3..110 && it.name.length <= 450 }.map { VisibleTextLine(it.name.trim(), it.bounds) }
        if (native.size >= 5) return native
        return screen.readVisibleText()?.filter { it.bounds.size == 4 && it.text.isNotBlank() }?.ifEmpty { native } ?: native
    }
    suspend fun run(screen: ScreenPort, kind: Kind): Reply {
        val target = when (kind) {
            Kind.WeChat, Kind.Group -> AppLookup.WECHAT
            Kind.Douyin -> AppLookup.DOUYIN
            Kind.Current -> null
        }
        val unavailable = Reply("当前页没有可用的文字。可以换页后继续说。")
        if (target != null && screen.peek().packageName != target && screen.openApp(target) !is ActionResult.Ok)
            return unavailable
        var entered = false
        var returned = false
        var selected: String? = null
        repeat(6) { attempt ->
            if (attempt > 0) delay(175)
            val page = screen.snapshot()
            val pkg = page.packageName
            if ((pkg == null || page.changedDuringRead || !page.hasWindow) && attempt < 3 && !entered) return@repeat
            if (pkg == null || target != null && pkg != target || page.protected || !page.hasWindow || page.changedDuringRead) return unavailable
            val items = lines(screen, page)
            if (items.isEmpty()) return@repeat
            if (items.any { privatePage.containsMatchIn(it.text) }) return Reply("页面可能包含私密验证信息，已停止本次读取。")
            if (kind == Kind.Group) {
                val thread = heading(items) && !tabs(items)
                Log.i("OrangeQuick", "chat list=${tabs(items)} group=$thread labels=${items.size} entered=$entered")
                if (!thread) {
                    if (entered) return@repeat
                    val row = firstGroup(items)
                    if (row == null) {
                        val back = items.any { it.text.trim() in setOf("返回", "返回上一页", "聊天信息") && y(it) < 120 }
                        if (!returned && !tabs(items) && back && page.elements.none { it.editable && !it.hint && it.name.isNotBlank() }) {
                            if (screen.back() !is ActionResult.Ok) return unavailable
                            returned = true
                            return@repeat
                        }
                        if (attempt < 2) return@repeat
                        return Reply("没有找到能确认的群聊。请打开目标群，再说「读一下最新消息」。")
                    }
                    val b = row.bounds
                    val tapped = screen.tapXY((b[0] + b[2]) * (page.width-1) / 1998, y(row) * (page.height-1) / 999)
                    if (tapped !is ActionResult.Ok || tapped.appSwitched != null) return unavailable
                    selected = row.text.trim().take(5)
                    entered = true
                    return@repeat
                }
                if (selected != null && items.none { y(it) < 112 && it.text.trim().startsWith(selected.orEmpty()) }) return@repeat
            }
            val body = items.filter { y(it) in 112..893 && it.text.trim() !in setOf("发送","按住 说话","表情","更多","切换到语音输入") }
                .sortedBy(::y)
            if (body.isEmpty()) return@repeat
            val recent = kind == Kind.Group || (pkg == AppLookup.WECHAT && heading(items) && !tabs(items))
            val visible = if (recent) body.takeLast(6) else body.take(12)
            val text = DirectReadText.render(visible).take(650)
            if (screen.peek().let { it.protected || !it.hasWindow || it.packageName != pkg }) return unavailable
            return Reply((if (recent) "群聊当前可见内容" else "当前页可见内容") + "\n" + text, true, pkg)
        }
        return unavailable
    }
}
