// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.capsule

import com.wangzan101.mika.cap.phone.a11y.OnDeviceScreen
import com.wangzan101.mika.cap.phone.a11y.SearchRoute
import com.wangzan101.mika.cap.phone.a11y.SearchRoute.Label
import com.wangzan101.mika.core.screen.uistate.*
import kotlinx.coroutines.*

internal enum class NamesFound { MATCH, MISS, UNKNOWN }

/** Read-only result evidence. Never pick a row or submit a second search on uncertainty. */
internal object PersonResults {
    private val blocked = Regex("登录|验证|权限|输入密码|转账|搜索中|加载中|正在加载|请稍候|网络异常|网络错误|加载失败|重试|请稍后|操作频繁|安全提示|连接失败|无网络")
    private val noResult = Regex("^(?:未找到|没有找到|无匹配|暂无匹配|没有搜索到|未搜索到|暂无|没有相关|未搜到|找不到)(?:与.*相关的?)?(?:的|相关|匹配|任何|符合条件的)*(?:搜索结果|结果|用户|联系人|好友|内容|账号|博主)(?:[。！!，,].*)?$|^无搜索结果$")
    private val profile = Regex("^(?:粉丝[：:·.]?|抖音号[：:]|微信号[：:]|账号[：:]|昵称[：:])")
    private val peopleHeaders = setOf("联系人", "好友", "我的好友", "通讯录", "用户", "相关用户")
    private val moreHeaders = setOf("群聊", "公众号", "聊天记录", "小程序", "视频号", "搜一搜", "网络搜索", "更多联系人")
    private fun clean(s: String) = s.filterNot(Char::isWhitespace)
    fun evidence(name: String, rows: List<Label>): NamesFound {
        val labels = rows.filter { it.y in 110..905 }.map { it.copy(text = clean(it.text)) }.filter { it.text.isNotBlank() }
        if (rows.any { blocked.containsMatchIn(clean(it.text)) }) return NamesFound.UNKNOWN
        if (labels.any { it.text.contains(clean(name)) && !it.text.startsWith("搜索") &&
                !it.text.startsWith("搜一搜") && !it.text.startsWith("查找") &&
                !noResult.matches(it.text) }) return NamesFound.MATCH
        if (labels.any { noResult.matches(it.text) }) return NamesFound.MISS
        val results = labels.sortedBy { it.y }
        // A name directly above profile metadata, or an actual row in the contacts section.
        val profiles = results.any { line ->
            profile.containsMatchIn(line.text) && results.any { earlier ->
                line.y - earlier.y in 10..55 && earlier.x in 70..745 &&
                    earlier.text !in peopleHeaders && earlier.text !in moreHeaders &&
                    !profile.containsMatchIn(earlier.text) && earlier.text !in setOf("关注", "已关注", "综合", "视频", "直播", "商品")
            }
        }
        val header = results.firstOrNull { it.x < 350 && it.text in peopleHeaders && it.text != "用户" }
        val contacts = header != null && results.any { row ->
            row.y - header.y in 12..100 && row.x in 75..770 && row.text !in moreHeaders && row.text !in peopleHeaders &&
                results.none { it.y in header.y..row.y && it.text in moreHeaders }
        }
        return if (profiles || contacts) NamesFound.MISS else NamesFound.UNKNOWN
    }

    suspend fun retryIfMissing(
        screen: OnDeviceScreen, request: AppLookup.Request, person: PersonSearch,
        failure: (String) -> Unit, retry: (String) -> Unit,
    ): Boolean {
        var previous: List<String>? = null
        repeat(4) { attempt ->
            delay(if (attempt == 0) 180 else 260)
            val snap = screen.snapshot()
            if (snap.packageName != request.pkg || snap.protected || !snap.hasWindow || snap.changedDuringRead) {
                failure("window")
                return false
            }
            val visual = request.pkg == AppLookup.WECHAT && snap.elements.none { it.meaningful }
            val activity = screen.activity(request.pkg)
            if (visual && activity?.endsWith("FTSMainUI") != true) return true
            val field = snap.elements.singleOrNull { it.editable && SearchRoute.top(it) && it.name.trim() == request.query }
            if (!visual && (field == null || snap.elements.any { it.editable && it.focused && it != field })) return true
            if (request.pkg == AppLookup.DOUYIN && SearchRoute.resultTabs(snap.elements).none {
                    it.name == "用户" && UiStates.SELECTED in it.states }) return true
            val rows = snap.elements.filter { !it.secret && !it.editable && it.bounds.size == 4 }.map {
                Label(it.name, (it.bounds[0] + it.bounds[2]) / 2, (it.bounds[1] + it.bounds[3]) / 2)
            }.toMutableList()
            if (visual || (attempt >= 1 && evidence(person.name, rows) == NamesFound.UNKNOWN)) {
                val extra = screen.readVisibleText() ?: return true
                rows.addAll(SearchRoute.labels(extra))
            }
            when (evidence(person.name, rows)) {
                NamesFound.MATCH -> return true
                NamesFound.UNKNOWN -> previous = null
                NamesFound.MISS -> {
                    val mark = rows.filter { it.y in 110..860 && it.text.isNotBlank() }.take(16).map { it.text }
                    if (previous == mark && mark.isNotEmpty()) {
                        val value = withContext(Dispatchers.Default) { person.fallback(NamesFound.MISS) } ?: return true
                        if (screen.activity(request.pkg) != activity) return true
                        retry(value)
                        return AppLookup.replaceSearch(screen, snap, request, value, failure)
                    }
                    previous = mark
                }
            }
        }
        // A slow, inaccessible or ambiguous result is not evidence of a failed match.
        return true
    }
}
