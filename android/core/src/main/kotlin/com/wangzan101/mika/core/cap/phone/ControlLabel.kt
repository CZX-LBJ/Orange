// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.core.cap.phone

/** Small, bounded equivalence classes for controls. Never alias free text or contact names. */
internal object ControlLabel {
    private val groups = listOf(
        listOf("搜索", "搜尋", "搜一搜", "全局搜索", "搜索设置项", "搜索设置", "search", "searchsettings"),
        listOf("更多", "更多功能", "更多选项", "更多操作", "更多選項", "more", "moreoptions"),
        listOf("返回", "返回上一级", "返回上一页", "back", "navigateup"),
        listOf("设置", "設定", "settings"),
        listOf("关闭", "關閉", "close"),
        listOf("发送", "發送", "send"),
    )
    private val controls = groups.flatMap { group -> group.map { it to group.first() } }.toMap()
    private val icons = mapOf("search" to "搜索", "more" to "更多", "back" to "返回", "settings" to "设置", "close" to "关闭")
    private val separator = Regex("[\\s\\u00a0\\u200b\\u3000,，:：]+")
    private val idName = Regex("(?:(?:action|btn|iv|icon|img|menu|toolbar)_?)?(search|more|back|settings|close)(?:_?(?:button|btn|icon|view|iv))?")

    fun key(text: String): String? {
        val compact = text.lowercase().replace(separator, "").removeSuffix("按钮").removeSuffix("按鈕").removeSuffix("button")
        return controls[compact]
    }

    fun icon(id: String?): String? =
        id?.substringAfterLast('/')?.lowercase()?.let { idName.matchEntire(it) }?.let { icons[it.groupValues[1]] }

    fun same(request: String, actual: String): Boolean = request.trim().equals(actual.trim(), true) ||
        key(request)?.let { it == key(actual) } == true
}
