// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.capsule

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.assistant.live.VisibleMail
import com.wangzan101.mika.assistant.live.VoiceCaption
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.cap.phone.a11y.launchableApps
import com.wangzan101.mika.core.cap.phone.QuickInstruction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val navigating = java.util.concurrent.atomic.AtomicBoolean(false)

/** Final user instructions only. Local lookups never select contacts, send or follow. */
internal fun CapsuleController.quickNavigation(
    words: String,
    caption: Long? = null,
    spoken: Boolean = false,
    projection: com.wangzan101.mika.screenread.ScreenTaskService? = null,
    owner: String = "",
    onJob: (kotlinx.coroutines.Job) -> Unit = {},
    fallback: () -> Unit,
): Boolean {
    if (!flags.mainScreenMode() || model.cardRuns().any { it.kind.active }) return false
    val read = if (caption != null || projection != null) LiveRead.parse(words) else null
    val mail = VisibleMail.parse(words)
    val lookup = SettingsLookup.parse(words)
    val person = PersonSearch.parse(words, spoken)
    val search = when (person?.app) {
        "微信" -> AppLookup.Request(AppLookup.WECHAT, person.name, false)
        "抖音" -> AppLookup.Request(AppLookup.DOUYIN, person.name, true)
        else -> if (person == null) AppLookup.parse(words) else null
    }
    val other = if (lookup == null && search == null)
        person?.let { it.app to it.name } ?: AppLookup.otherSearch(words) else null
    val command = if (read != null) QuickInstruction.Open("当前屏幕")
        else if (mail != null) QuickInstruction.Open(VisibleMail.QQ)
        else if (other != null) QuickInstruction.Open(other.first)
        else if (lookup == null && search == null) QuickInstruction.parse(words) ?: return false
        else QuickInstruction.Open(search?.pkg ?: SettingsLookup.PACKAGE)
    val app = context.applicationContext as MikaApp
    if (sendBlocked()) return true
    if (!navigating.compareAndSet(false, true)) {
        caption?.let { VoiceCaption.show(context.getString(R.string.assistant_screen_busy), it) }
        Toast.makeText(context, R.string.assistant_screen_busy, Toast.LENGTH_SHORT).show()
        return true
    }
    val started = SystemClock.elapsedRealtime()
    if (expanded) collapse()
    val job = scope.launch {
        fun notice(id: Int) {
            if (caption != null) VoiceCaption.show(context.getString(id), caption)
            else Toast.makeText(context, id, Toast.LENGTH_SHORT).show()
        }
        var reason = R.string.assistant_failed
        fun failedAt(stage: String) {
            reason = when (stage) {
                "field", "focus", "write", "readback", "activate" -> R.string.assistant_no_input
                "icon", "icon-click", "entry", "max-navigation", "unchanged" -> R.string.assistant_no_entry
                "window", "unsafe" -> R.string.assistant_blocked
                "submit", "results", "tab" -> R.string.assistant_no_result
                else -> R.string.assistant_failed
            }
        }
        val service = ScreenAccessibility.instance.value
        fun ready() = service != null && service === ScreenAccessibility.instance.value &&
            !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        fun allowed(pkg: String?) = !pkg.isNullOrBlank() && !app.appAccess.sensitiveUi &&
            app.appAccess.current().let { it.available && it.denial(pkg) == null }
        var personKeyword = person?.name
        suspend fun lookupPerson(screen: com.wangzan101.mika.cap.phone.a11y.OnDeviceScreen, request: AppLookup.Request): Boolean {
            val ok = AppLookup.run(screen, request, ::failedAt)
            if (!ok || person?.allowRetry != true) return ok
            return PersonResults.retryIfMissing(screen, request, person, ::failedAt) { value ->
                personKeyword = value
                if (caption != null) VoiceCaption.show("汉字没有匹配，正在尝试拼音「$value」", caption)
            }
        }
        val ok = try {
            if (projection != null && !projection.active(owner)) return@launch
            if (read != null) {
                if (service == null || !ready()) return@launch notice(R.string.assistant_unavailable)
                val screen = com.wangzan101.mika.cap.phone.a11y.OnDeviceScreen(
                    service, app.appAccess, protectedUi = { app.appAccess.sensitiveUi }, projection = projection,
                    owner = owner, reserve = { allowed(it) })
                val reply = LiveRead.run(screen, read)
                Log.i("OrangeQuick", "dispatch=LiveRead kind=$read verified=${reply.verified} ms=${SystemClock.elapsedRealtime()-started}")
                if (caption != null && projection?.active(owner) != false)
                    VoiceCaption.show(reply.text, caption, 18000, reply.pkg)
                return@launch
            }
            if (mail != null) {
                if (service == null || !ready()) return@launch notice(R.string.assistant_unavailable)
                val screen = com.wangzan101.mika.cap.phone.a11y.OnDeviceScreen(
                    service, app.appAccess, protectedUi = { app.appAccess.sensitiveUi }, projection = projection, owner = owner,
                    reserve = { it == VisibleMail.QQ },
                )
                var page = screen.snapshot()
                // Wait for the preceding gesture or assistant panel to relinquish focus.
                for (i in 1..5) {
                    if (page.hasWindow && !page.changedDuringRead && page.packageName != context.packageName) break
                    delay(65)
                    page = screen.snapshot()
                }
                if (page.protected || !page.hasWindow || !ready() || !allowed(page.packageName))
                    return@launch notice(R.string.assistant_blocked)
                if (page.packageName != VisibleMail.QQ) {
                    fallback()
                    return@launch
                }
                val reply = VisibleMail.run(screen, mail, page)
                val rows = if (mail.count) VisibleMail.rows(page).size else null
                Log.i("OrangeQuick", "dispatch=VisibleMail rows=$rows excerpt=${reply.personal} ms=${SystemClock.elapsedRealtime() - started}")
                if (caption != null) VoiceCaption.show(reply.text, caption, if (reply.personal) 18000 else 7800,
                    privatePackage = if (reply.personal) VisibleMail.QQ else null)
                else if (!reply.personal) Toast.makeText(context, reply.text, Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (lookup != null || search != null) {
                if (service == null || !ready()) return@launch notice(R.string.assistant_unavailable)
                val pkg = search?.pkg ?: SettingsLookup.PACKAGE
                if (!allowed(pkg)) return@launch notice(R.string.assistant_blocked)
                val screen = com.wangzan101.mika.cap.phone.a11y.OnDeviceScreen(
                    service, app.appAccess, protectedUi = { app.appAccess.sensitiveUi }, projection = projection, owner = owner,
                    reserve = { it == pkg },
                )
                if (search != null) lookupPerson(screen, search)
                else SettingsLookup.run(screen, requireNotNull(lookup), visual = projection != null)
            } else if (command is QuickInstruction.Open) {
                val pkgList = withContext(Dispatchers.IO) {
                    QuickInstruction.packages(command.label, launchableApps(context.packageManager, context.packageName))
                }
                if (pkgList.isEmpty()) {
                    fallback()
                    return@launch
                }
                if (pkgList.size != 1) return@launch notice(R.string.assistant_ambiguous)
                val pkg = pkgList.single()
                if (!allowed(pkg)) return@launch notice(R.string.assistant_blocked)
                if (service == null || !ready()) return@launch notice(R.string.assistant_unavailable)
                val screen = com.wangzan101.mika.cap.phone.a11y.OnDeviceScreen(
                    service, app.appAccess, protectedUi = { app.appAccess.sensitiveUi }, projection = projection, owner = owner,
                    reserve = { it == pkg },
                )
                if (other != null) lookupPerson(screen, AppLookup.Request(pkg, other.second, false))
                else screen.openApp(pkg) is com.wangzan101.mika.core.screen.uistate.ActionResult.Ok
            } else {
                if (service == null || !ready()) return@launch notice(R.string.assistant_unavailable)
                // Allow the assistant window to relinquish focus before global navigation.
                delay(60)
                val window = withContext(Dispatchers.IO) {
                    repeat(5) { attempt ->
                        if (attempt > 0) delay(55)
                        val win = service.windowsOn(Display.DEFAULT_DISPLAY).firstOrNull {
                            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused
                        }
                        val root = win?.root
                        if (root != null && root.packageName?.toString() != context.packageName &&
                            service.rootInActiveWindow?.windowId == root.windowId
                        ) return@withContext root
                    }
                    null
                }
                val pkg = window?.packageName?.toString()
                if (!ready() || !allowed(pkg) || window == null) return@launch notice(R.string.assistant_blocked)
                if (projection != null) {
                    val live = com.wangzan101.mika.cap.phone.a11y.OnDeviceScreen(
                        service, app.appAccess, protectedUi = { app.appAccess.sensitiveUi }, projection = projection,
                        owner = owner, reserve = { allowed(it) && it == pkg })
                    val page = live.snapshot()
                    if (page.protected || page.packageName != pkg || !page.hasWindow) return@launch notice(R.string.assistant_blocked)
                    val result = when (command) {
                        QuickInstruction.Home -> live.pressKey(android.view.KeyEvent.KEYCODE_HOME)
                        QuickInstruction.Back -> live.back()
                        is QuickInstruction.Page -> live.scroll(null, null, command.down)
                        else -> null
                    }
                    result is com.wangzan101.mika.core.screen.uistate.ActionResult.Ok
                } else when (command) {
                    QuickInstruction.Home -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                    QuickInstruction.Back -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    is QuickInstruction.Page -> withContext(Dispatchers.IO) {
                        val node = scrollTarget(window, command.down) ?: return@withContext false
                        ready() && allowed(pkg) && node.refresh() && node.isVisibleToUser &&
                            service.rootInActiveWindow?.windowId == window.windowId &&
                            node.performAction(if (command.down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                    }
                    else -> false
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            false
        }
        val action = if (lookup != null) "SettingsLookup" else if (search != null) "AppLookup" else command.javaClass.simpleName
        Log.i("OrangeQuick", "dispatch=$action ok=$ok ms=${SystemClock.elapsedRealtime() - started}")
        if (!ok) notice(reason)
        else if (caption != null) VoiceCaption.show(when {
            personKeyword != null -> "已搜索「$personKeyword」，请核对候选人。"
            search != null || lookup != null || other != null -> "已输入关键词并发起搜索"
            command is QuickInstruction.Open -> "已打开 ${command.label}"
            command is QuickInstruction.Back -> "已返回上一页"
            command is QuickInstruction.Home -> "已回到桌面"
            command is QuickInstruction.Page && command.down -> "已向下翻页"
            else -> "已向上翻页"
        }, caption)
    }
    job.invokeOnCompletion { navigating.set(false) }
    onJob(job)
    return true
}

private fun scrollTarget(root: AccessibilityNodeInfo, down: Boolean): AccessibilityNodeInfo? {
    val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    var remaining = 180
    while (queue.isNotEmpty() && remaining-- > 0) {
        val node = queue.removeFirst()
        if (node.isVisibleToUser && node.isEnabled && node.isScrollable && node.actionList.any { it.id == action } &&
            !node.isPassword && !node.isEditable && !node.isCheckable &&
            node.className?.toString()?.let { it.endsWith("SeekBar") || it.endsWith("NumberPicker") } != true
        ) return node
        repeat(minOf(node.childCount, (remaining - queue.size).coerceAtLeast(0))) { i ->
            node.getChild(i)?.let { queue.addLast(it) }
        }
    }
    return null
}
