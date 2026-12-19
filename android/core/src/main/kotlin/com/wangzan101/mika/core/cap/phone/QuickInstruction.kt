// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.core.cap.phone

/**
 * Only complete, single navigation commands from a local user qualify. Never interpret
 * text from an app, execute a partial transcript, or consume the prefix of a longer task.
 */
sealed interface QuickInstruction {
    data object Home : QuickInstruction
    data object Back : QuickInstruction
    data class Page(val down: Boolean) : QuickInstruction
    data class Open(val label: String) : QuickInstruction

    companion object {
        private val polite = Regex("^(?:请)?(?:帮我|给我|麻烦你)?")
        private val opening = Regex("^(?:打开|启动|进入|open\\s+|launch\\s+)(.{1,40})$", RegexOption.IGNORE_CASE)

        fun parse(input: String): QuickInstruction? {
            val text = input.trim().trimEnd('。', '.', '！', '!').trimEnd()
                .replaceFirst(polite, "").trim()
            return when (text.lowercase().replace(" ", "")) {
                "回到桌面", "返回桌面", "回桌面", "回到主屏幕", "返回主屏幕", "gohome" -> Home
                "返回", "返回上页", "返回上一页", "退回上一页", "后退", "goback", "back" -> Back
                "向下翻页", "向下翻", "往下翻", "下一页", "往下滚动", "向下滚动", "上滑", "往上滑", "scrolldown" -> Page(true)
                "向上翻页", "向上翻", "往上翻", "上一页", "往上滚动", "向上滚动", "下滑", "往下滑", "scrollup" -> Page(false)
                else -> opening.matchEntire(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }?.let(::Open)
            }
        }

        /** Exact launcher label only. Unknown or composite requests go back to the agent. */
        fun packages(label: String, apps: List<Pair<String, String>>): List<String> {
            fun key(value: String) = value.lowercase().filterNot { it.isWhitespace() }
            val wanted = key(label)
            val exact = apps.filter { key(it.second) == wanted }.map { it.first }.distinct()
            if (exact.isNotEmpty()) return exact
            val alias = when (wanted) {
                "设置", "系统设置", "手机设置", "settings" -> "com.android.settings"
                "微信", "wechat" -> "com.tencent.mm"
                "支付宝", "alipay" -> "com.eg.android.AlipayGphone"
                "抖音", "douyin" -> "com.ss.android.ugc.aweme"
                "qq邮箱", "扣扣邮箱", "qq邮件", "qqmail" -> "com.tencent.androidqqmail"
                else -> return emptyList()
            }
            return listOf(alias).filter { pkg -> apps.any { it.first == pkg } }
        }
    }
}
