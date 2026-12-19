// Modified by Orange contributors for 1.0.8-orange.9. Original Mika code: Apache-2.0. Orange changes: MIT.
package com.wangzan101.mika.assist

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.assistant.AssistantUi
import com.wangzan101.mika.assistant.ui.AssistantPanel
import com.wangzan101.mika.capsule.CapsuleTalk
import com.wangzan101.mika.capsule.CapsuleVoice
import com.wangzan101.mika.capsule.handIn
import com.wangzan101.mika.ui.MainActivity
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.voice.HoldToTalk
import com.wangzan101.mika.voice.ui.VoiceCopy

/** OEMs may route ASSIST to this activity without binding VoiceInteractionService.
 * Show the same small panel over the current app. Never use incoming extras as commands. */
class MikaAssistActivity : ComponentActivity() {
    private val app get() = application as MikaApp
    private val ui = AssistantUi()
    private var mic: CapsuleTalk? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked || MikaVoiceInteractionService.showSession()) {
            finish()
            return
        }
        val talk = CapsuleTalk(this, { app.voice }, lifecycleScope, ::spoken)
        mic = talk
        fun begin(touch: Boolean) {
            ui.note = null
            when (talk.begin("", touch)) {
                CapsuleTalk.Begin.Started -> return
                CapsuleTalk.Begin.NoPermission -> ui.note = getString(R.string.capsule_voice_need_mic)
                is CapsuleTalk.Begin.Unavailable -> ui.note = getString(R.string.capsule_voice_not_ready)
            }
            ui.noteOpensMika = true
        }
        setContent {
            MikaTheme {
                AssistantPanel(
                    ui, talk,
                    onSend = { submit(ui.draft) },
                    onDismiss = ::finish,
                    onMicTap = { if (talk.active) talk.finish(CapsuleVoice.Drop.Send) else begin(false) },
                    onHoldStart = { begin(true) },
                    onHoldEnd = { talk.finish(CapsuleVoice.Drop.Send) },
                    onShareChoice = {},
                    onOpenMika = { startActivity(Intent(this, MainActivity::class.java)); finish() },
                )
            }
        }
    }

    private fun spoken(drop: CapsuleVoice.Drop, state: HoldToTalk.State) {
        if (isFinishing || drop == CapsuleVoice.Drop.Cancel) return
        when (state) {
            is HoldToTalk.State.Done -> {
                if (ui.draft.isBlank() && drop == CapsuleVoice.Drop.Send) submit(state.text, spoken = true)
                else ui.draft = HoldToTalk.join(ui.draft.trim(), state.text)
            }
            is HoldToTalk.State.Problem -> ui.note = state.why?.let { VoiceCopy.failure(it) } ?: VoiceCopy.NO_MATCH
            else -> Unit
        }
    }

    private fun submit(text: String, spoken: Boolean = false) {
        if (isFinishing || text.isBlank()) return
        if (app.capsule.handIn(null, text.trim(), spoken) {
            Toast.makeText(applicationContext, CapsuleVoice.sent(it, text), Toast.LENGTH_SHORT).show()
        }) finish()
    }

    override fun onStop() {
        mic?.abort()
        super.onStop()
    }

    companion object {
        /** Long-pressing the launcher icon works even on ROMs that reserve the power key. */
        fun publishShortcut(context: Context) {
            val shortcuts = context.getSystemService(ShortcutManager::class.java)
            val label = context.getString(R.string.assistant_shortcut)
            if (shortcuts.dynamicShortcuts.any { it.id == "orange.assist" && it.shortLabel == label }) return
            val item = ShortcutInfo.Builder(context, "orange.assist")
                .setShortLabel(label)
                .setIcon(Icon.createWithResource(context, R.drawable.ic_notification))
                .setIntent(Intent(context, MikaAssistActivity::class.java).setAction(Intent.ACTION_ASSIST))
                .build()
            shortcuts.addDynamicShortcuts(listOf(item))
        }
    }
}
