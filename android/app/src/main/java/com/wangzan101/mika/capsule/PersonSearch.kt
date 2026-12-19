// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.capsule

import java.text.Normalizer

/** Convert only the name, never app labels, account IDs or message bodies. No contact permissions. */
internal data class PersonSearch(val app: String, val name: String, val allowRetry: Boolean) {
    /** Always search [name] first. No transliteration until the first list has settled. */
    fun fallback(evidence: NamesFound, romanize: (String) -> String = NamePinyin::encode): String? {
        if (!allowRetry || evidence != NamesFound.MISS || name.none { it in '\u3400'..'\u9fff' }) return null
        return runCatching { romanize(name) }.getOrNull()?.takeIf {
            it.length in 1..80 && it.all { c -> c in 'a'..'z' || c.isDigit() }
        }
    }

    companion object {
        private val request = Regex(
            """^(?:请)?(?:帮我|麻烦你|给我)?(?:在|去|打开|到)?([\p{L}\p{N} ._-]{1,24}?)(?:里面|里|上|中)?[，,。\s]*(?:帮我|给我)?(按拼音|用拼音|拼音|用汉字|按原字)?(?:搜索一下|搜一下|搜一搜|搜索|查找|找一下|搜|找)[，,：:\s]*(按拼音|用拼音|拼音|用汉字|按原字)?(联系人|博主|用户|好友|朋友|主播)?[，,：:\s]*([\p{L}\p{N} ._-]{1,40})$""")
        private val compound = Regex("然后|顺便|并且|再给|再发|再点|发送|私信|发消息|说一下|发个|转账|红包|付款|打开|关注|点赞|加好友|删除|拉黑|下单|并给|帮我|打电话|聊天|视频通话|语音通话")
        private val reserved = setOf("文件传输助手", "微信团队", "微信支付", "公众号", "小程序", "扫一扫", "朋友圈", "聊天记录", "服务通知", "订阅号消息", "视频号")
        fun parse(input: String, spoken: Boolean): PersonSearch? {
            val text = input.trim().trimEnd('。', '！', '!', '.')
            if (text.startsWith("不要") || text.startsWith("别") || text.startsWith("不用")) return null
            val m = request.matchEntire(text)?.groupValues ?: return null
            val app = m[1].trim()
            val policy = m[2] + m[3]
            val person = m[4].isNotBlank()
            val name = m[5].trim()
            if (app.isBlank() || name.isBlank() || compound.containsMatchIn(name) || name in reserved ||
                app in setOf("设置", "手机设置", "系统设置") || app.contains("然后")) return null
            val han = name.replace(" ", "").let { it.length in 2..8 && it.all { c -> c in '\u3400'..'\u9fff' } }
            val implicit = spoken && app == "微信" && han && name.count { !it.isWhitespace() } <= 4
            if (!person && !implicit && policy.isBlank()) return null
            val phonetic = han && (policy.endsWith("拼音") || (policy.isBlank() && spoken))
            return PersonSearch(app, name, phonetic)
        }
    }
}

/** ICU is available on the Android versions supported by this app. Cache it off the UI thread. */
internal object NamePinyin {
    private val chinese by lazy { android.icu.text.Transliterator.getInstance("Han-Latin") }
    private val surnames = mapOf('单' to "shan", '解' to "xie", '区' to "ou", '仇' to "qiu",
        '曾' to "zeng", '查' to "zha", '乐' to "yue", '翟' to "zhai", '缪' to "miao", '朴' to "piao")
    @Synchronized fun encode(input: String): String {
        val text = input.replace(" ", "")
        val surname = if (text.length in 2..4) surnames[text.first()] else null
        return ascii(surname.orEmpty() + chinese.transliterate(if (surname == null) text else text.drop(1)))
    }
    fun ascii(pinyin: String): String = Normalizer.normalize(pinyin.lowercase(), Normalizer.Form.NFD)
        .replace("u\u0308", "v").replace(Regex("""[\p{M}\s'’\-]"""), "")
}
