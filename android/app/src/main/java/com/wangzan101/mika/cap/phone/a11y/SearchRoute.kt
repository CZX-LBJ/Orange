// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.core.screen.uistate.*

/** A new plan per frame. A button on an old screen is never an instruction for a later one. */
internal object SearchRoute {
    const val WECHAT = "com.tencent.mm"
    const val DOUYIN = "com.ss.android.ugc.aweme"
    data class Label(val text: String, val x: Int, val y: Int)
    enum class Step { ENTRY, FIELD, WECHAT_TAB, HOME_TAB, BACK, WAIT, STOP }
    data class Move(val step: Step, val item: UiElement? = null, val label: Label? = null)
    private val sensitive = Regex("支付密码|输入密码|输入验证码|登录密码|账号登录|手机登录|重新登录|登录已过期|确认支付|确认转账|要放弃|保存草稿|放弃编辑|是否退出|确定退出|发送给|权限申请|应用锁|安全验证|允许访问|discard changes|password|sign in to continue", RegexOption.IGNORE_CASE)
    private val backNames = setOf("返回", "返回上一页", "back", "navigateup", "返回按钮", "返回上一级")
    private val homeNames = setOf("首页", "主页", "home")
    private val searchNames = setOf("搜索", "搜索按钮", "搜索设置项", "搜一搜", "search", "searchbutton", "搜尋", "搜索框", "搜索编辑框")
    private fun key(s: String) = s.lowercase().filterNot { it.isWhitespace() || it in ",，" }
    fun search(e: UiElement) = key(e.name) in searchNames ||
        e.resourceId?.substringAfterLast('/')?.lowercase() in setOf("search", "search_btn", "search_icon", "btn_search", "action_search", "et_search_kw", "search_src_text", "search_input")
    fun top(e: UiElement) = e.bounds.getOrNull(1)?.let { it < 255 } == true && !e.secret && UiStates.DISABLED !in e.states
    private fun center(e: UiElement, axis: Int) = ((e.bounds.getOrNull(axis) ?: 0) + (e.bounds.getOrNull(axis + 2) ?: 0)) / 2
    // The list can be rendered as unnamed controls. Preserve those and their order too.
    fun resultBody(items: List<UiElement>) = items.filter { it.bounds[1] > 230 }
        .take(16).map { it.name to it.resourceId }

    /** A result heading can have the same name as the tab, but is lower down. */
    fun resultTabs(items: List<UiElement>): List<UiElement> {
        val options = items.filter { top(it) && center(it, 1) in 75..235 &&
            it.name in setOf("综合", "用户", "视频", "商品", "直播", "店铺", "图文") }
        val row = options.filter { it.name == "综合" }.minByOrNull { center(it, 1) } ?: return emptyList()
        return options.filter { kotlin.math.abs(center(it, 1) - center(row, 1)) <= 14 }
            .groupBy { it.name }.values.mapNotNull { group ->
                if (group.any { kotlin.math.abs(center(it, 0) - center(group.first(), 0)) > 35 }) null
                else group.firstOrNull { UiStates.SELECTED in it.states } ?: group.minByOrNull { it.bounds[2] - it.bounds[0] }
            }
    }
    fun labels(lines: List<VisibleTextLine>) = lines.mapNotNull { line ->
        val b = line.bounds
        if (b.size != 4) null else Label(line.text.trim(), (b[0]+b[2])/2, (b[1]+b[3])/2)
    }
    fun next(pkg: String, snap: ScreenSnapshot, activity: String?, ocr: List<Label>, opened: Boolean): Move {
        if (snap.packageName != pkg || snap.protected || !snap.hasWindow) return Move(Step.STOP)
        val usable = snap.elements.filter { !it.secret && UiStates.DISABLED !in it.states }
        val all = usable.map { Label(it.name, center(it, 0), center(it, 1)) } + ocr
        if (snap.elements.any { it.secret } || all.any { sensitive.containsMatchIn(it.text) }) return Move(Step.STOP)
        val top = usable.filter(::top)
        val headings = all.filter { it.y in 35..166 }
        val bottom = all.filter { it.y > 840 }
        val fields = top.filter { it.editable }
        val search = top.filter { search(it) && !it.editable }
        val editing = usable.any { it.editable && !it.hint && it.name.isNotBlank() && !search(it) && (it.focused || !top(it)) }
        val isSearch = activity?.substringAfterLast('.')?.contains("Search", true) == true || activity?.endsWith("FTSMainUI") == true
        val good = fields.filter {
            it.searchField || search(it) || it.resourceId?.contains("search", true) == true ||
                it.placeholder?.let { hint -> hint.contains("搜索") || hint.contains("search", true) } == true ||
                (fields.size == 1 && (opened || isSearch || search.any { c -> center(c, 0) > 600 }))
        }
        if (good.size == 1 && fields.size == 1 && usable.none { it.editable && !top(it) && it.focused }) return Move(Step.FIELD, good.single())
        if (editing || fields.size > 1) return Move(Step.STOP)
        if (opened) return Move(Step.WAIT)
        if (pkg == WECHAT) {
            val tabs = bottom.map { key(it.text) }
            val bar = tabs.count { it in setOf("微信","通讯录","发现","我","chats","contacts","discover","me") } >= 2
            val onChats = headings.any { key(it.text).matches(Regex("""(?:微信|chats|wechat)(?:[（(]\d+\+?[)）])?""")) }
            if (bar && !onChats) {
                val chats = bottom.firstOrNull { it.x < 325 && key(it.text) in setOf("微信","chats","wechat") }
                if (chats != null) return Move(Step.WECHAT_TAB, label = chats)
            }
            if (!bar && (activity?.endsWith("SnsTimelineUI") == true ||
                headings.any { it.text == "朋友圈" || it.text.equals("Moments", true) })) return Move(Step.BACK)
        }
        val entry = search.filter { it.clickable }.singleOrNull() ?: search.singleOrNull()
        if (entry != null) return Move(Step.ENTRY, entry)
        if (fields.isNotEmpty()) return Move(Step.WAIT)
        val home = bottom.filter { key(it.text) in homeNames && it.x < 370 }
        if (home.size == 1 && bottom.any { it.text in setOf("我的", "我", "消息", "购物车", "分类", "朋友") } &&
            usable.none { UiStates.SELECTED in it.states && key(it.name) in homeNames })
            return Move(Step.HOME_TAB, label = home.single())
        val video = pkg == DOUYIN && activity?.substringAfterLast('.')?.let { it.contains("Detail") || it.contains("VideoPlay") } == true
        val back = top.any { center(it, 0) < 245 && key(it.name) in backNames }
        if ((back || video) && !editing && usable.none { it.editable && it.focused }) return Move(Step.BACK)
        return Move(Step.WAIT)
    }
}
