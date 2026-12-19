// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.capsule

import com.wangzan101.mika.core.screen.uistate.ActionResult
import com.wangzan101.mika.core.screen.uistate.ScreenPort
import com.wangzan101.mika.core.screen.uistate.UiElement
import com.wangzan101.mika.core.screen.uistate.UiStates
import kotlinx.coroutines.delay

/** Read-only settings lookup. No result selection, switch, permission or confirmation. */
internal object SettingsLookup {
    const val PACKAGE = "com.android.settings"
    private val command = Regex(
        """^(?:请)?(?:帮我)?(?:(?:在|打开)?(?:手机|系统)?设置(?:中|里|里面)?(?:搜索|查找|搜一下)|search settings for )\s*([\p{L}\p{N} _-]{1,32})[。！!]?$""",
        RegexOption.IGNORE_CASE,
    )
    private val more = Regex("然后|接着|并且|再点|开启|关闭|打开|修改|删除|切换|\\band\\b", RegexOption.IGNORE_CASE)
    fun parse(input: String): String? = command.matchEntire(input.trim())?.groupValues?.get(1)?.trim()
        ?.takeIf { it.isNotEmpty() && !more.containsMatchIn(it) }

    private fun searchName(e: UiElement) = e.name.trim().lowercase() in setOf(
        "搜索", "搜索设置项", "搜索设置", "搜索系统设置", "search", "search settings",
    ) || e.resourceId?.substringAfterLast('/') in setOf("search", "search_bar", "search_src_text", "search_box", "search_action_bar")

    suspend fun run(screen: ScreenPort, query: String, visual: Boolean = false): Boolean {
        if ((visual || screen.peek().packageName != PACKAGE) && screen.openApp(PACKAGE) !is ActionResult.Ok) return false
        var tapped = false
        var rescans = 0
        // A stale reference is rejected before dispatch. Never repeat a submitted or uncertain action.
        suspend fun rescan(result: ActionResult): Boolean {
            if (!visual || result !is ActionResult.Failed || result.reason != "ref_expired" || rescans >= 2)
                return false
            delay(120L * ++rescans)
            return true
        }
        repeat(7) {
            val snap = screen.snapshot()
            if (snap.packageName != PACKAGE || snap.protected || snap.changedDuringRead || !snap.hasWindow) return false
            val items = snap.elements.filter { !it.secret && UiStates.DISABLED !in it.states &&
                it.bounds.getOrNull(1)?.let { y -> y < 350 } == true }
            val controls = items.filter(::searchName)
            val field = items.filter { it.editable }.singleOrNull()
            if (field != null && (searchName(field) || field.searchField || controls.isNotEmpty() || tapped)) {
                if (field.focused || tapped) {
                    if (visual && field.name.isNotBlank() && !field.hint && !searchName(field)) return false
                    val written = screen.typeText(field.ref, snap.snapshotId, query)
                    if (rescan(written)) return@repeat
                    return written is ActionResult.Ok && written.appSwitched == null &&
                        screen.peek().let { after -> after.packageName == PACKAGE && after.hasWindow &&
                            !after.protected && !after.changedDuringRead &&
                            after.elements.any { it.editable && it.name.trim() == query } }
                }
            }
            if (!tapped) {
                val options = controls.filter { it.clickable }
                val button = options.filterNot { it.editable }.singleOrNull()
                    ?: field?.takeIf { searchName(it) || it.searchField }
                    ?: options.singleOrNull() ?: if (options.isEmpty() && controls.isNotEmpty()) field else null
                val label = if (visual && button == null) screen.readVisibleText()?.singleOrNull {
                    it.text.trim().lowercase() in setOf("搜索", "搜索设置项", "搜索设置", "搜索系统设置", "search", "search settings") &&
                        it.bounds.size == 4 && it.bounds[1] in 35..310 && it.bounds[3] <= 350
                } else null
                if (button != null || label != null) {
                    // Some OEMs expose a decorative EditText until the toolbar actually receives a touch.
                    val clicked = if (button == null) {
                        val b = requireNotNull(label).bounds
                        screen.tapXY((b[0] + b[2]) * snap.width / 2000, (b[1] + b[3]) * snap.height / 2000)
                    } else if (visual || screen is com.wangzan101.mika.cap.phone.a11y.OnDeviceScreen)
                        screen.tapXY(button.centerX, button.centerY)
                    else screen.tapRef(button.ref, snap.snapshotId)
                    if (rescan(clicked)) return@repeat
                    if (clicked !is ActionResult.Ok || clicked.appSwitched != null) return false
                    tapped = true
                }
            }
            delay(95)
        }
        return false
    }
}
