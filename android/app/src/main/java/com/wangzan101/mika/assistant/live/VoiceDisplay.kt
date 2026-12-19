// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.assistant.live

/** A display change must be a direct request, never a keyword found inside a task. */
internal object VoiceDisplay {
    enum class Target { Real, Virtual, Shared, Unshare }
    data class Request(val target: Target, val task: String = "")

    private const val prefix = """^(?:请)?(?:你)?(?:帮我|给我|替我)?(?:先)?"""
    private const val choose = """(?:使用|用|启用|开启|打开|切换到?|切到|换成|改用|转到|换到|回到|切回到?|返回)"""
    private const val share = """(?:看屏(?:执行)?|共享屏幕|屏幕共享)(?:模式)?"""
    private val modes = listOf(
        Target.Unshare to Regex(prefix + """(?:关闭|停用|停止|退出|结束|取消)(?:$share|共享)|stop sharing""", RegexOption.IGNORE_CASE),
        Target.Shared to Regex(prefix + """(?:打开|开启|开始|启用|切换到?|使用|用)$share|enable screen sharing""", RegexOption.IGNORE_CASE),
        Target.Virtual to Regex(prefix + """$choose(?:到)?虚拟屏(?:幕)?(?:模式)?|use virtual screen""", RegexOption.IGNORE_CASE),
        Target.Real to Regex(prefix + """(?:$choose(?:真实屏(?:幕)?|实体屏(?:幕)?|普通模式|默认模式)|(?:使用|切换到?|切回|改用)主屏(?:幕)?|(?:关闭|退出)虚拟屏(?:幕)?)(?:模式)?|use real screen""", RegexOption.IGNORE_CASE),
    )
    private val next = Regex("""^(?:然后|再|接着|帮我|请|打开|搜索|查看|读一下|看看|点击|返回|去|在)""")
    fun parse(words: String): Request? {
        val text = words.trim().trimEnd('。','！','!', '.', '，', ',')
        for ((target, pattern) in modes) {
            val match = pattern.matchAt(text, 0) ?: continue
            val rest = text.substring(match.value.length)
            val task = rest.trimStart('，', ',', '。', '、', ' ', '：', ':')
            if (task.isEmpty() || task in setOf("吧", "一下")) return Request(target)
            if (!next.containsMatchIn(task)) continue
            val follow = task.removePrefix("然后").removePrefix("接着").removePrefix("再").trim()
            if (follow.isNotBlank() && VoiceTurns.parse(follow, false) is VoiceTurns.Action.Command)
                return Request(target, follow)
        }
        return null
    }
}
