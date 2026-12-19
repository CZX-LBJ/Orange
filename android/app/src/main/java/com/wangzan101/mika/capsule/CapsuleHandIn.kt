// Modified by Orange contributors for 1.0.8-orange.9. Original Mika code: Apache-2.0. Orange changes: MIT.
package com.wangzan101.mika.capsule

import com.wangzan101.mika.chat.UserScreenSend
import com.wangzan101.mika.assistant.live.VoiceCaption
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.core.screen.user.CapturedScreen
import kotlinx.coroutines.launch

/**
 * 别处(默认数字助理)交来的一句话 [words] 和此刻的屏幕 [shot](没有时只发字):和胶囊上的「发送屏幕」一样,发给 [expand] 会展开的那张卡片里的对话,
 * 空闲时接着用户此刻在的那个对话(见 [loadIdle]);之后卡片跟着那个对话看回答。那张卡片没有输入框(要你接管、同意)时,
 * 发进空闲卡片接着的那个对话。胶囊关着时也照样发(卡片挑哪件只看任务状态,不看胶囊显不显示)。
 * 教学中不发,提示一句、返回 false;发出后用这句话交给了谁调 [sent]。在主线程调,跑在胶囊的协程里(助手面板收起也不打断)。
 */
internal fun CapsuleController.handIn(shot: CapturedScreen?, words: String, spoken: Boolean = false, sent: (CardInputKind) -> Unit): Boolean {
    if (sendBlocked()) return false
    if (shot == null && com.wangzan101.mika.assistant.live.HandsFree.current?.panelCommand(words) == true) return true
    val caption = VoiceCaption.begin(words)
    if (shot == null && quickNavigation(words, caption, spoken) { handInTask(null, words, caption, sent) }) return true
    handInTask(shot, words, caption, sent)
    return true
}

private fun CapsuleController.handInTask(shot: CapturedScreen?, words: String, caption: Long, sent: (CardInputKind) -> Unit) {
    scope.launch {
        val chat = loadIdle()
        val card = CapsuleCards.of(model.cardRuns(), follow, chat)
        val input = card?.let(CapsuleCards::input)?.kind
        val (target, kind) = if (card != null && input != null) card to input else chat to CardInputKind.Start
        fun watch(id: String) = VoiceCaption.follow(context.applicationContext as MikaApp, id, caption,
            existing = kind == CardInputKind.Steer || kind == CardInputKind.Answer)
        if (shot == null) {
            val id = CapsuleCards.conversationOf(target) ?: com.wangzan101.mika.chat.ConversationStore.shared(context).newConversation()
            watch(id)
            submit(target, kind, words, id,
                brief = com.wangzan101.mika.assistant.live.VoiceTurns.screenBrief(flags.mainScreenMode()))
            refresh()
            sent(kind)
            return@launch
        }
        UserScreenSend.send(
            context, scope, shot, words,
            conversationId = { CapsuleCards.conversationOf(target) ?: com.wangzan101.mika.chat.ConversationStore.shared(context).newConversation() },
            onExpired = {},
        ) { text, conversationId ->
            watch(conversationId)
            submit(target, kind, text, conversationId)
            refresh()
            sent(kind)
        }
    }
}
