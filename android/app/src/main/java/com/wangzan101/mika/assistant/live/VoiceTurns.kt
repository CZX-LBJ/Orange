// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.assistant.live

/** Only final utterances reach this parser. Never treat the suffix of a sentence as a control. */
internal object VoiceTurns {
    enum class Mode { Off, Paused, Wake, Once, Continuous }
    val onWake = Mode.Continuous
    fun screenBrief(main: Boolean): String = if (main) com.wangzan101.mika.core.cap.phone.VoicePage.NOTE
        else "Operate only on the selected virtual display. Resolve follow-ups from the task context and the current virtual screen. " +
            "If the virtual display is unavailable, explain how to connect it. Do not switch to the physical display."
    fun afterCommand(mode: Mode) = if (mode == Mode.Once) Mode.Wake else mode
    fun afterInterruption(mode: Mode, unlocked: Boolean) =
        if (unlocked && mode == Mode.Continuous) Mode.Continuous else Mode.Wake
    sealed interface Action {
        data object Wait : Action
        data object Sleep : Action
        data object Cancel : Action
        data object Off : Action
        data class Listen(val continuous: Boolean, val command: String = "") : Action
        data class Command(val text: String, val addressed: Boolean = false) : Action
    }
    private val punctuation = " \n\t。，,.！!、：:？?"
    private val name = """小\s*[橙城成程诚承丞澄晨陈辰乘呈臣沉尘]"""
    private val wake = Regex("""^(?:$name|你好)[\s，,、。.!！?？:：]*$name""")
    private val together = Regex("""^(?:开启|开始|进入)?(?:连续指挥|连续对话|连续模式|持续聆听)(?:模式)?(?:[，,。！!\s]+(.*))?$""")
    private val once = Regex("""^(?:单次模式|单句模式|就说一句|只说一句|只执行一次)[，,。！!\s]*(.*)$""")
    fun parse(transcript: String, first: Boolean): Action {
        val clean = transcript.trim(*punctuation.toCharArray())
        // KWS fires on similar sounding words. For joined commands also require a matching prefix.
        val prefix = wake.find(clean)
        if (first && prefix == null) return Action.Wait
        val text = clean.removePrefix(prefix?.value.orEmpty()).trimStart(*punctuation.toCharArray())
        if (text.isBlank()) return Action.Wait
        when (text.replace(" ", "")) {
            "关闭语音唤醒", "关闭唤醒", "关闭麦克风" -> return Action.Off
            "停止", "停止吧", "stop", "停", "停下", "停一下", "取消", "取消任务", "停止操作", "停止任务" -> return Action.Cancel
            "退出连续模式", "结束", "结束连续指挥", "结束对话", "退出对话", "停止聆听", "休息吧", "不用听了" -> return Action.Sleep
            "单次模式", "说一句", "单句模式" -> return Action.Listen(false)
        }
        together.matchEntire(text)?.let { return Action.Listen(true, it.groupValues[1].trim()) }
        once.matchEntire(text)?.let { return Action.Listen(false, it.groupValues[1].trim()) }
        return Action.Command(text, prefix != null)
    }
    // Ambient dialogue is not a task. Accept an explicit address, a request or a navigation command.
    private val directive = Regex(
        """^(?:(?:好[的了]?|那就|接下来|然后|现在|再|接着|继续)[，,。\s]*)*(?:请|麻烦|帮我|帮忙|给我|替我|我要|我想|你帮|你能|能不能|可不可以|把|打开|启动|进入|切换|点击|点开|点一下|点第|点这个|点那个|选择|选第|第[一二三四五六七八九十\d]|下一|上一|上滑|下滑|左滑|右滑|向[上下左右]|往[上下左右]|翻页|退回|返回|回到|回桌面|回主屏|后退|关闭|退出|取消|停止|搜|查|找|看下|看一下|看一眼|查看|看群|直接读屏|直接识屏|看一看|看看|识别|读|念|总结|翻译|解释|告诉我|分析|对比|比较|整理|记录|记下|提醒|设置|输入|填|写|复制|粘贴|分享|发给|回复|播放|暂停|放大|缩小|跳过|刷新|保存|下载|截图|这页|这是什么|当前|怎么|为什么|哪个|哪里|谁是|有没|[在去到].{1,15}(?:搜|查|找|打开|看|点)|(?:微信|抖音|小红书|微博|快手|淘宝|哔哩哔哩).{0,5}(?:搜|查|找)|open |search |go |scroll |click |show |what |how )""",
        RegexOption.IGNORE_CASE)
    fun directed(command: Action.Command): Boolean =
        command.addressed || directive.containsMatchIn(command.text) || followup.containsMatchIn(command.text) ||
            VoiceDisplay.parse(command.text) != null ||
            command.text in setOf("继续", "下一个", "就这个", "换一个", "再来一遍", "重试", "再试一次") ||
            command.text.endsWith("怎么用") || command.text.endsWith("是什么")
    private val followup = Regex("""^(?:那|再|现在|然后|接着|继续|接下来|好|，|。|\s)*(?:这[是个封条里张份篇段]|它[是说的]|看[看下第]|读|发件人|正文|主题|内容|谁发的|什么内容|什么意思|最上面|最下面|[上下一二两三四五六七八九十\d]+[个封条项篇张行]|第[一二两三四五六七八九十\d]|[点选]它|[点选]这|[点选]那|点进|能帮我|告诉我|换成|改成|有几|多少|具体|详细|为什么|哪一|哪个|是[谁什么]|什么意思|再说一遍)""")
    private val followUp = Regex("""^(?:请)?(?:帮我|给我)?(?:再|继续|然后|接着)?(?:搜索一下|搜一下|搜一搜|搜索|查找|搜)[，,：:\s]*([\p{L}\p{N} ._-]{1,40})$""")
    fun bareSearch(text: String) = followUp.matchEntire(text)?.groupValues?.get(1)?.trim()
}

/**
 * The keyword detector and ASR are independent. If ASR missed the name, the only
 * safe retry is audio that arrived *after* the keyword hit. Never strip the guard
 * from a transcript that includes pre-wake audio.
 */
internal suspend fun decodeVoiceClip(
    pcm: ShortArray, wakeSamples: Int, transcribe: suspend (ShortArray) -> String,
): String {
    val words = transcribe(pcm)
    if (wakeSamples <= 0 || VoiceTurns.parse(words, first = true) != VoiceTurns.Action.Wait) return words
    // Wake alone typically ends in 480 ms of quiet. Do not decode that silence as a request.
    if (pcm.size - wakeSamples < 16_000 * 650 / 1000) return ""
    return transcribe(pcm.copyOfRange(wakeSamples, pcm.size))
}

/** Reassemble decoder windows, including long uninterrupted speech, without sending fragments. */
internal class VoiceText {
    private val parts = StringBuilder()
    fun add(text: String, last: Boolean): String? {
        val segment = text.trim()
        if (segment.isNotEmpty()) {
            if (parts.lastOrNull()?.let { it.isLetterOrDigit() && it.code < 128 } == true &&
                segment.first().let { it.isLetterOrDigit() && it.code < 128 }) parts.append(' ')
            parts.append(segment)
        }
        if (!last) return null
        return parts.toString().also { parts.clear() }
    }
}
