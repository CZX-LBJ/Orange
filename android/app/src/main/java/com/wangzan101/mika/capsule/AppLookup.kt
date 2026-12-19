// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.capsule

import android.util.Log
import com.wangzan101.mika.cap.phone.a11y.OnDeviceScreen
import com.wangzan101.mika.cap.phone.a11y.SearchRoute
import com.wangzan101.mika.cap.phone.a11y.ToolbarSearch
import android.view.KeyEvent
import com.wangzan101.mika.core.screen.uistate.*
import kotlinx.coroutines.delay

/** Single, explicit search only. No following, posting, submitting a chat or picking a contact. */
internal object AppLookup {
    const val DOUYIN = "com.ss.android.ugc.aweme"
    const val WECHAT = "com.tencent.mm"
    data class Request(val pkg: String, val query: String, val people: Boolean)
    private val action = Regex(
        """^(?:请)?(?:帮我)?(?:在|打开|去)?(抖音|微信)(?:里面|里|上|中)?[，, ]*(?:搜索一下|搜一下|搜索|查找|搜)\s*(?:一下)?(博主|用户)?\s*([\p{L}\p{N} _.-]{1,40})$""")
    private val english = Regex("""^search (Douyin|WeChat)(?: users)? for ([a-z0-9 _.-]{1,40})$""", RegexOption.IGNORE_CASE)
    private val composite = Regex("""然后|并且|顺便|关注|私信|发送|转账|发消息|打开|点赞|再点|下单|付款|\band\b""", RegexOption.IGNORE_CASE)
    fun parse(input: String): Request? {
        val s = input.trim().trimEnd('。', '！', '!', '.')
        val cn = action.matchEntire(s)?.groupValues
        val en = english.matchEntire(s)?.groupValues
        val label = cn?.get(1) ?: en?.get(1) ?: return null
        val pkg = if (label == "抖音" || label.equals("Douyin", true)) DOUYIN else WECHAT
        val raw = (cn?.get(3) ?: en?.get(2))?.trim()?.takeIf { it.isNotBlank() && !composite.containsMatchIn(it) } ?: return null
        val query = when {
            pkg == WECHAT && raw.equals("File Transfer Assistant", true) -> "文件传输助手"
            pkg == DOUYIN && raw.equals("Peoples Daily", true) -> "人民日报"
            else -> raw
        }
        return Request(pkg, query, pkg == DOUYIN && (!cn?.get(2).isNullOrBlank() || s.startsWith("search Douyin users for ", true)))
    }
    private val other = Regex("""^(?:请)?(?:帮我)?(?:在|打开|去)([\p{L}\p{N} ._-]{1,24}?)(?:里面|里|上|中)?[，, ]*(?:搜索一下|搜索|搜一下|查找)\s*([\p{L}\p{N} _.-]{1,40})$""")
    fun otherSearch(text: String): Pair<String,String>? {
        val m = other.matchEntire(text.trim().trimEnd('。', '！', '!', '.')) ?: return null
        val query = m.groupValues[2].trim()
        if (query.isEmpty() || composite.containsMatchIn(query)) return null
        return m.groupValues[1].trim() to query
    }
    private fun UiElement.top() = bounds.getOrNull(1)?.let { it < 285 } == true && !secret && UiStates.DISABLED !in states
    private fun UiElement.search() = name.lowercase().replace(" ", "").trim('，', ',') in
        setOf("搜索", "搜索按钮", "搜索,按钮", "搜索，按钮", "搜一搜", "search", "searchbutton", "搜尋") ||
        resourceId?.substringAfterLast('/') in setOf("search", "search_btn", "search_icon", "btn_search", "action_search")

    private class Lookup(val report: (String) -> Unit) {
        fun stop(stage: String): Boolean {
            Log.i("OrangeQuick", "search stopped at $stage")
            report(stage)
            return false
        }
    }

    suspend fun run(screen: ScreenPort, request: Request, report: (String) -> Unit = {}): Boolean {
        val failure = Lookup(report)
        fun stop(stage: String) = failure.stop(stage)
        val pkg = request.pkg
        val current = screen.peek()
        if (current.packageName != pkg && screen.openApp(pkg) !is ActionResult.Ok) return stop("launch")
        var opened = false
        var waits = 0
        val history = mutableSetOf<String>()
        val live = screen as? OnDeviceScreen
        val deadline = android.os.SystemClock.uptimeMillis() + 9000
        repeat(13) {
            if (android.os.SystemClock.uptimeMillis() > deadline) return stop("timeout")
            val snap = screen.snapshot()
            if (snap.packageName != pkg || snap.protected || !snap.hasWindow) return stop("window")
            val activity = live?.activity(pkg)
            val visual = pkg == WECHAT && snap.elements.none { it.meaningful }
            val labels = if (visual) SearchRoute.labels(screen.readVisibleText().orEmpty()) else emptyList()
            val move = SearchRoute.next(pkg, snap, activity, labels, opened)
            if (move.step == SearchRoute.Step.STOP) return stop("unsafe")
            val heads = labels.filter { it.y in 35..159 }
            val fieldVisible = heads.any { it.text.contains("搜索本地") || it.text.contains("本地或网络") ||
                it.text.contains("搜索网络") || it.text.equals("search", true) || it.text == "搜索" }
            val onList = heads.any { it.text.replace(" ", "").startsWith("微信") || it.text.startsWith("Chats") } &&
                labels.count { it.y > 840 && it.text in setOf("微信","通讯录","发现","我","Chats","Contacts","Discover","Me") } >= 2
            Log.i("OrangeQuick", "navigation=${move.step} visual=$visual list=$onList search=$fieldVisible")
            if (visual && live != null && fieldVisible && !onList && (opened || activity?.endsWith("FTSMainUI") == true)) {
                if (!live.searchInput(pkg, request.query)) return stop("focus")
                delay(450)
                val after = screen.peek()
                return if (after.packageName == pkg && !after.protected) true else stop("window")
            }
            if (visual && live != null && onList && !opened) {
                val point = live.withBitmap { bmp ->
                    ToolbarSearch.find(bmp.width, bmp.height, bmp::getPixel)?.let { (x,y) ->
                        (x * snap.width / bmp.width) to (y * snap.height / bmp.height)
                    }
                }
                    ?: return stop("icon")
                if (screen.tapXY(point.first, point.second) !is ActionResult.Ok) return stop("icon-click")
                opened = true
                waits = 0
                delay(220)
                return@repeat
            }
            val step = move.step
            if (step == SearchRoute.Step.WAIT) {
                if (++waits > (if (visual) 2 else 6)) return stop(if (opened) "field" else "entry")
                delay(140)
                return@repeat
            }
            if (step == SearchRoute.Step.FIELD) {
                val field = requireNotNull(move.item)
                if (!field.focused && !opened && !field.searchField && field.hint && field.clickable) {
                    if (screen.tapRef(field.ref, snap.snapshotId) !is ActionResult.Ok) return stop("activate")
                    opened = true
                    return@repeat
                }
                val entered = screen.typeText(field.ref, snap.snapshotId, request.query)
                if (entered is ActionResult.Failed && entered.reason == "ref_expired" && waits++ < 2) {
                    delay(115)
                    return@repeat
                }
                if (entered !is ActionResult.Ok || entered.appSwitched != null) return stop("write")
                return finish(screen, request, failure)
            }
            if (history.size >= 4) return stop("max-navigation")
            val fingerprint = listOf(activity, step, snap.elements.take(12).map { it.name }, heads.map { it.text }).hashCode().toString()
            if (!history.add(fingerprint)) return stop("unchanged")
            val result = when (step) {
                SearchRoute.Step.ENTRY -> {
                    opened = true
                    screen.tapRef(requireNotNull(move.item).ref, snap.snapshotId)
                }
                SearchRoute.Step.WECHAT_TAB, SearchRoute.Step.HOME_TAB -> {
                    val target = requireNotNull(move.label)
                    screen.tapXY(target.x * (snap.width - 1) / 999, target.y * (snap.height - 1) / 999)
                }
                SearchRoute.Step.BACK -> screen.back()
                else -> return stop("unknown")
            }
            if (result is ActionResult.Failed && result.reason == "ref_expired" && waits++ < 2) {
                opened = false
                history.remove(fingerprint)
                delay(115)
                return@repeat
            }
            if (result !is ActionResult.Ok || result.appSwitched != null) return stop("navigation")
            waits = 0
            delay(110)
        }
        return stop("no-progress")
    }
    internal suspend fun replaceSearch(
        screen: ScreenPort, snap: ScreenSnapshot, request: Request, value: String, report: (String) -> Unit,
    ): Boolean {
        val field = snap.elements.singleOrNull { it.top() && it.editable && it.name.trim() == request.query }
        val entered = if (field != null) {
            val result = screen.typeText(field.ref, snap.snapshotId, value)
            result is ActionResult.Ok && result.appSwitched == null
        } else if (screen is OnDeviceScreen && request.pkg == WECHAT && snap.elements.none { it.meaningful }) {
            return screen.searchInput(WECHAT, value, previousSearch = request.query).also { if (!it) report("write") }
        } else false
        if (!entered) { report("write"); return false }
        return finish(screen, request.copy(query = value), Lookup(report))
    }

    private suspend fun finish(screen: ScreenPort, request: Request, failure: Lookup): Boolean {
        fun stop(stage: String) = failure.stop(stage)
        val check = screen.snapshot()
        if (check.packageName != request.pkg || check.protected ||
            check.elements.none { it.top() && it.editable && it.name.trim() == request.query }) return stop("readback")
        // WeChat searches live as text is entered, no Enter or result click.
        if (request.pkg == WECHAT) return true
        if (request.pkg != DOUYIN) {
            val field = check.elements.singleOrNull { it.top() && it.editable && it.focused } ?: return stop("focus")
            if (!field.searchField && field.resourceId?.contains("search", true) != true) return stop("submit")
            return screen.pressKey(KeyEvent.KEYCODE_SEARCH) is ActionResult.Ok
        }
        val controls = check.elements.filter { it.top() && !it.editable && it.search() && it.bounds.first() > 580 }
        val search = controls.filter { it.clickable }.singleOrNull() ?: controls.singleOrNull()
        val before = SearchRoute.resultBody(check.elements)
        val submit = if (search != null) screen.tapXY(search.centerX, search.centerY)
            else if (controls.isEmpty()) screen.pressKey(KeyEvent.KEYCODE_ENTER) else return stop("ambiguous")
        if (submit !is ActionResult.Ok || submit.appSwitched != null) return stop("submit")
        var picked = false
        var refreshed = before.isEmpty()
        repeat(14) {
            val results = screen.snapshot()
            if (results.packageName != request.pkg || results.protected) return stop("result-window")
            val tabs = SearchRoute.resultTabs(results.elements)
            val query = results.elements.any { it.top() && it.editable && it.name.trim() == request.query }
            val body = SearchRoute.resultBody(results.elements)
            if (body != before) refreshed = true
            if (query && tabs.size >= 2) {
                if (!request.people && refreshed && body.isNotEmpty()) return true
                val users = tabs.singleOrNull { it.name == "用户" }
                if (request.people && users != null) {
                    if (UiStates.SELECTED in users.states && body.isNotEmpty()) return true
                    if (!picked && (refreshed || it >= 3)) {
                        val result = screen.tapXY(users.centerX, users.centerY)
                        if (result !is ActionResult.Ok || result.appSwitched != null) return stop("tab")
                        picked = true
                    }
                }
            }
            delay(160)
        }
        return stop("results")
    }
}
