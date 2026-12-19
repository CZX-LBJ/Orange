// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.assistant.live

import com.wangzan101.mika.core.screen.uistate.*
import kotlinx.coroutines.delay

/** A mail list is a set of message containers, not a flat list of every tappable control. */
internal object VisibleMail {
    const val QQ = "com.tencent.androidqqmail"
    data class Request(val number: Int?, val read: Boolean, val count: Boolean = false)
    data class Row(val ref: String, val top: Int, val description: String)
    data class Result(val text: String, val personal: Boolean = false)
    private val ask = Regex(
        """^(?:请)?(?:你)?(?:帮我|给我|麻烦你)?(?:再|接着|然后|继续)?(?:在(?:QQ|扣扣)邮箱(?:里面|里|中)?)?(查看一下|查看|看一下|看一看|看看|看下|看|读一下|读一读|读出|读|打开|点开|点击|点进去|点|告诉我|念一下)?(?:一下)?(?:当前|这页|列表里|收件箱里|最上面)?(?:的)?(?:第?([一二两三四五六七八九十1-9]|10)(封|条|个)|这封|当前这封)(邮件|电子邮件|信件|信)?(?:的)?(内容是什么|内容是什么呢|具体内容|内容|正文|写了什么|说了什么|讲了什么|是什么|是什么内容|是什么邮件|发件人是谁|是谁发的|谁发的)?$""",
        RegexOption.IGNORE_CASE)
    fun parse(words: String): Request? {
        val s = words.trim().trimEnd('。', '！', '!', '？', '?', '.').replace(Regex("""[\s，,]"""), "")
        if (s.lowercase() in setOf("countvisibleemails", "当前有几封邮件", "现在有几封邮件", "数一下当前邮件", "这页有几封邮件", "有几封邮件"))
            return Request(null, false, count = true)
        val m = ask.matchEntire(s)?.groupValues ?: return null
        if (m[1].isBlank() && m[4].isBlank() && m[5].isBlank() && m[3] != "封" && !s.startsWith("第")) return null
        val n = m[2].takeIf { it.isNotEmpty() }?.let { it.toIntOrNull() ?: "一二三四五六七八九十".indexOf(it.replace("两", "二")) + 1 }
        return Request(n, m[5].isNotBlank() || m[1] !in setOf("打开","点开","点击","点进去","点"))
    }

    private fun UiTreeNode.walk(): Sequence<UiTreeNode> = sequence {
        yield(this@walk)
        for (child in children) yieldAll(child.walk())
    }
    private fun nodes(s: ScreenSnapshot) = s.windows.asSequence()
        .filter { it.focused && it.packageName == s.packageName }.flatMap { it.nodes.asSequence() }.flatMap { it.walk() }
    private fun usable(s: ScreenSnapshot) = s.packageName == QQ && s.hasWindow && !s.protected &&
        !s.changedDuringRead && s.captureError == null && s.elements.none { it.secret || (it.editable && it.focused) }
    private val menu = setOf("标为已读","标为未读","标记为已读","标记为未读","删除","标星","取消星标","移至","更多")
    private val headers = setOf("收件箱","全部收件箱","全部邮件","未读邮件","星标邮件","我的邮件")
    private fun UiTreeNode.width() = bounds[2] - bounds[0]
    private fun UiTreeNode.height() = bounds[3] - bounds[1]

    fun rows(s: ScreenSnapshot): List<Row> {
        if (!usable(s)) return emptyList()
        val all = nodes(s).toList()
        if (all.none { it.text in headers || it.description in headers }) return emptyList()
        val lists = all.filter { it.role in setOf("ListView", "RecyclerView") && it.bounds.size == 4 && it.width() >= 750 }
        val groups = lists.mapNotNull { list ->
            val rows = list.children.mapNotNull row@{ node ->
                val ref = node.ref ?: return@row null
                if (!node.enabled || node.editable || node.checkable || !node.clickable || !node.longClickable ||
                    node.bounds.size != 4 || node.width() < 760 || node.height() !in 60..280 ||
                    node.bounds[1] < 80 || node.bounds[3] > 999) return@row null
                val children = node.walk().drop(1).toList()
                val labels = children.mapNotNull { it.text?.trim() }
                // QQ Mail 7.1 exposes the hidden swipe commands beside each message.
                if ("删除" !in labels || labels.none { it in menu && it.contains('读') }) return@row null
                val description = children.firstOrNull {
                    !it.secret && !it.clickable && it.bounds.size == 4 && it.width() >= 720 &&
                        it.description.orEmpty().trim().length >= 3
                }?.description?.trim() ?: return@row null
                if (s.elements.none { it.ref == ref && it.clickable && it.bounds == node.bounds }) return@row null
                Row(ref, node.bounds[1], description)
            }.sortedBy { it.top }
            rows.takeIf { it.isNotEmpty() && it.zipWithNext().all { (a,b) -> a.top < b.top } }
        }
        return groups.singleOrNull().orEmpty()
    }

    private val detailButtons = setOf("返回","更多","回复","回复全部","全部回复","转发","删除","移动","标记","上一封","下一封","写邮件","邮件详情","查看详情","收起","展开","显示图片","加载更多","加载中","加载中…")
    private val credential = Regex("""验证码|动态口令|一次性密码|重置密码|安全验证|登录验证|verification code|one.time pass|security code""", RegexOption.IGNORE_CASE)
    private val detailTools = setOf("转发","回复","回复全部","全部回复","下一封","上一封","发件人","收件人","邮件详情")
    fun excerpt(s: ScreenSnapshot): String? {
        if (!usable(s) || rows(s).isNotEmpty()) return null
        val all = nodes(s).toList()
        if (all.any { it.text in headers && it.bounds.getOrNull(1)?.let { v -> v < 170 } == true }) return null
        val web = all.filter { it.role.contains("WebView") }
        val detail = web.isNotEmpty() || all.any { it.text in detailTools || it.description in detailTools }
        if (!detail) return null
        val lines = all.asSequence().filter {
            !it.secret && !it.editable && it.bounds.size == 4 && it.bounds[1] in 72..915 &&
                it.role !in setOf("ImageButton", "Button", "ImageView")
        }.sortedWith(compareBy({ it.bounds[1] }, { it.bounds[0] })).mapNotNull {
            (it.text ?: it.description)?.trim()?.takeIf { text ->
                text.isNotBlank() && text !in detailButtons && text !in menu && text !in headers
            }
        }.distinct().take(55).toList()
        val body = lines.joinToString("\n").take(2400)
        if (credential.containsMatchIn(body)) return "这封邮件可能包含验证信息，请直接在邮箱中查看。"
        return body.takeIf { it.length >= 8 }
    }

    suspend fun run(screen: ScreenPort, request: Request, initial: ScreenSnapshot): Result {
        if (!usable(initial)) return Result("当前页面不可用，请先检查邮箱是否已解锁。")
        if (request.count) {
            val count = rows(initial).size
            return Result(if (count > 0) "当前列表能确认 $count 封可见邮件。" else "当前未识别到邮件列表。")
        }
        val index = request.number?.minus(1)
        if (index == null) return excerpt(initial)?.let { Result("当前邮件 · 可见内容\n$it", true) }
            ?: Result("当前还没有可读取的邮件正文。")
        val row = rows(initial).getOrNull(index) ?: return Result("没能在当前列表确认第${index + 1}封邮件，未点击。")
        delay(100)
        val fresh = screen.snapshot()
        val check = rows(fresh).getOrNull(index)
        if (check == null || check.top != row.top || check.description != row.description ||
            fresh.windows.firstOrNull { it.focused }?.id != initial.windows.firstOrNull { it.focused }?.id)
            return Result("邮件列表发生了变化，请重新说要看哪一封。")
        val click = screen.tapRef(check.ref, fresh.snapshotId)
        if (click !is ActionResult.Ok || click.appSwitched != null) return Result("无法确认邮件是否打开，已停止。")
        repeat(9) {
            val after = screen.peek()
            if (!usable(after)) return Result("页面已切换，已停止读取。")
            if (rows(after).isEmpty()) {
                val text = excerpt(after)
                if (text != null) {
                    if (!request.read) return Result("已打开第${index + 1}封邮件。")
                    return Result("第${index + 1}封邮件 · 可见内容\n$text", true)
                }
            }
            delay(160)
        }
        return Result("已点击第${index + 1}封，暂时无法确认正文。请查看邮箱页面。")
    }
}
