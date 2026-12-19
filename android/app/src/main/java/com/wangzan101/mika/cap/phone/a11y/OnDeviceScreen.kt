// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.cap.phone.a11y

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo as Window
import com.wangzan101.mika.core.device.access.AppAccessPolicy
import com.wangzan101.mika.screenread.PageProof
import com.wangzan101.mika.screenread.ScreenTaskService
import com.wangzan101.mika.core.screen.uistate.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import java.io.ByteArrayOutputStream

/**
 * One local task, one physical display. The system accessibility service owns
 * the window and gestures. No shell, keyboard switch, clipboard or virtual display.
 * All tool calls still pass through AppAccessScreenPort and the task gate.
 */
internal class OnDeviceScreen(
    private val service: ScreenAccessibility,
    override val appAccess: AppAccessPolicy,
    private val protectedUi: () -> Boolean,
    private val projection: ScreenTaskService? = null,
    private val owner: String = "",
    private val reserve: (String) -> Boolean,
) : ScreenPort {
    private val id = Display.DEFAULT_DISPLAY
    private val keyguard = service.getSystemService(KeyguardManager::class.java)
    private val nodes = NodeIds()
    private val unavailable = ActionResult.Failed("phone_unavailable")
    private val stale = ActionResult.Failed("ref_expired")
    private val denied = ActionResult.Failed("app_access_protected")
    private data class Focus(val pkg: String, val window: Int, val width: Int, val height: Int)
    @Volatile private var anchor: Focus? = null
    @Volatile private var protectedWindow: Int? = null
    @Volatile private var observed: Pair<Focus, PageProof>? = null
    private fun ready() = ScreenAccessibility.instance.value === service &&
        !keyguard.isKeyguardLocked && !protectedUi() && projection?.active(owner) != false
    private fun allowed(pkg: String) = appAccess.current().let { it.available && it.denial(pkg) == null }
    private fun windows() = service.windowsOn(id).filter { it.type == Window.TYPE_APPLICATION }
    private val privatePage = Regex("Login|Password|Passcode|VerifyCode|PayConfirm|PinEntry|Authenticator|FaceFlash|FaceVerify", RegexOption.IGNORE_CASE)
    private fun privateActivity(f: Focus) =
        service.activityOf(f.pkg, f.window)?.substringAfterLast('.')?.let(privatePage::containsMatchIn) == true
    private fun focus(windows: List<Window> = windows()): Focus? {
        if (!ready()) return null
        val active = windows.firstOrNull { it.isFocused } ?: return null
        val pkg = active.root?.packageName?.toString() ?: return null
        if (!allowed(pkg)) return null
        val metrics = service.resources.displayMetrics
        val size = runCatching { service.overlays().area() }.getOrNull()
        return Focus(pkg, active.id, size?.width ?: metrics.widthPixels, size?.height ?: metrics.heightPixels)
    }

    private suspend fun capture(register: Boolean) = withContext(Dispatchers.IO) {
        val list = windows()
        val f = focus(list)
        val token = snapshotId()
        if (f == null || protectedWindow == f.window || privateActivity(f)) {
            if (register) { nodes.clear(); anchor = null }
            val m = service.resources.displayMetrics
            return@withContext ScreenSnapshot(token, null, emptyList(), m.widthPixels, m.heightPixels,
                protected = true, hasWindow = false)
        }
        val read = ScreenReader.read(list.filter { it.id == f.window }, f.width, f.height)
        // After an expired target, tie a newly requested control list to a fresh frame.
        val needsFrame = register && projection != null && f.pkg != service.packageName && observed?.first != f
        val missingFrame = needsFrame && !read.passwordField && !verifyPage(f, compare = false)
        val moved = focus() != f
        val blocked = moved || read.passwordField || missingFrame
        if (register) {
            if (blocked) { nodes.clear(); anchor = null }
            else { nodes.put(NodeSnapshot(token, read.entries)); anchor = f }
        }
        ScreenSnapshot(token, f.pkg, if (blocked) emptyList() else read.entries.map { it.element },
            f.width, f.height, changedDuringRead = moved, protected = blocked,
            hasWindow = read.hasAppWindow, windows = if (blocked) emptyList() else read.windows)
    }
    override suspend fun snapshot() = capture(true)
    override suspend fun peek() = capture(false)
    override suspend fun isProtected() = withContext(Dispatchers.IO) {
        val f = focus()
        f == null || f.window == protectedWindow || privateActivity(f)
    }

    internal suspend fun <T> withBitmap(block: suspend (Bitmap) -> T): T? = captureBitmap(null, block)

    private suspend fun <T> captureBitmap(checked: Focus?, block: suspend (Bitmap) -> T): T? = withContext(Dispatchers.IO) {
        val list = windows()
        val f = focus(list) ?: return@withContext null
        if (checked != null && checked != f) return@withContext null
        if (f.window == protectedWindow || privateActivity(f) || list.any { it.root?.packageName?.toString() != f.pkg } ||
            (checked == null && ScreenReader.read(list, f.width, f.height).passwordField)) return@withContext null
        // Keep Orange's own captions and controls out of OCR and model screenshots.
        val shot = withContext(Dispatchers.Main.immediate) {
            val host = service.overlays()
            val hidden = host.conceal()
            try {
                host.awaitFrames()
                if (focus() != f) return@withContext null
                if (projection == null) service.takeMainScreenshot()
                else projection.frame(owner, f.width, f.height)?.let { ScreenAccessibility.MainShot.Ok(it) }
            } finally { hidden.restore() }
        } ?: return@withContext null
        when (shot) {
            ScreenAccessibility.MainShot.Secure -> { protectedWindow = f.window; null }
            is ScreenAccessibility.MainShot.Failed -> null
            is ScreenAccessibility.MainShot.Ok -> try {
                if (focus() == f && windows().all { it.root?.packageName?.toString() == f.pkg }) block(shot.bitmap) else null
            } finally { shot.bitmap.recycle() }
        }
    }
    private suspend fun verifyPage(f: Focus?, compare: Boolean, recheckNode: Boolean = false): Boolean {
        if (projection == null) return true
        if (f == null || f.pkg == service.packageName || !ready()) return false
        // act() just checked this window for password fields. Post-action reads must check the new page.
        val proof = captureBitmap(f.takeIf { compare }) { bmp ->
            PageProof.sample(bmp.width, bmp.height, bmp::getPixel)
        } ?: return false
        if (focus() != f) return false
        val previous = observed
        if (compare && (previous == null || previous.first != f || (!recheckNode && !previous.second.matches(proof)))) {
            observed = null
            nodes.clear()
            anchor = null
            return false
        }
        observed = f to proof
        return true
    }
    override suspend fun screenshotPng() = withBitmap { bmp ->
        if (projection != null) focus()?.let { observed = it to PageProof.sample(bmp.width, bmp.height, bmp::getPixel) }
        ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
    override suspend fun readVisibleText() = withBitmap { bmp ->
        if (projection != null) focus()?.let { observed = it to PageProof.sample(bmp.width, bmp.height, bmp::getPixel) }
        PhoneOcr.read(bmp)
    }
    internal suspend fun activity(pkg: String) = withContext(Dispatchers.IO) {
        focus()?.takeIf { it.pkg == pkg }?.let { service.activityOf(pkg, it.window) }
    }
    internal suspend fun searchInput(pkg: String, query: String, previousSearch: String? = null): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 33 || pkg != SearchRoute.WECHAT) return false
        val f = withContext(Dispatchers.IO) { focus() } ?: return false
        if (f.pkg != pkg || f != anchor || protectedWindow == f.window || !allowed(pkg) || privateActivity(f)) return false
        if (projection != null && !verifyPage(f, true)) return false
        // Only replace an exact search this operation wrote, never an arbitrary draft.
        return withContext(Dispatchers.Main.immediate) {
            val ime = service.inputMethod ?: return@withContext false
            val editor = ime.currentInputEditorInfo ?: return@withContext false
            if (!ready() || editor.packageName != pkg || (editor.inputType and 15) != 1 ||
                (editor.inputType and 4080) in setOf(128, 144, 224)) return@withContext false
            val connection = ime.currentInputConnection ?: return@withContext false
            val expected = previousSearch.orEmpty()
            fun contents() = connection.getSurroundingText(expected.length + 1, expected.length + 1, 0)
            if (contents()?.text?.toString() != expected) return@withContext false
            if (expected.isNotEmpty()) {
                if (service.activityOf(pkg, f.window)?.endsWith("FTSMainUI") != true) return@withContext false
                connection.setSelection(0, expected.length)
                delay(60)
                val selected = contents() ?: return@withContext false
                if (selected.selectionStart != 0 || selected.selectionEnd != expected.length ||
                    selected.text.toString() != expected || ime.currentInputEditorInfo?.packageName != pkg) return@withContext false
            }
            if (service.rootInActiveWindow?.windowId != f.window || !ready()) return@withContext false
            connection.commitText(query, 1, null)
            delay(140)
            ime.currentInputEditorInfo?.packageName == pkg && ready() &&
                connection.getSurroundingText(query.length + 1, 1, 0)?.text?.toString() == query
        }
    }

    private fun resolve(ref: String, sid: String?, f: Focus): Node? {
        if (sid == null || f != anchor) return null
        val entry = (nodes.lookup(ref, sid) as? NodeIds.Lookup.Current)?.entry ?: return null
        val node = entry.node
        if (!node.refresh() || !node.isEnabled || node.isPassword || node.windowId != f.window) return null
        val now = ScreenReader.locatorOf(node, f.width, f.height) ?: return null
        val old = entry.locator
        if (now.role != old.role || now.resourceId != old.resourceId || now.name != old.name ||
            now.centerX != old.centerX || now.centerY != old.centerY) return null
        return node
    }

    // A video can change most pixels between frames. Only an exact, refreshed control can
    // survive that change. Pixel gestures always require the original page proof.
    private suspend fun act(recheckNode: Boolean = false, block: suspend (Focus) -> ActionResult) = withContext(Dispatchers.IO) {
        val f = focus() ?: return@withContext unavailable
        if (protectedWindow == f.window || f.pkg == service.packageName || privateActivity(f)) return@withContext denied
        if (anchor != null && anchor != f) return@withContext stale
        val list = windows().filter { it.id == f.window }
        val read = ScreenReader.read(list, f.width, f.height)
        if (read.passwordField || !read.hasAppWindow || focus() != f) return@withContext denied
        if (!reserve(f.pkg)) return@withContext ActionResult.Failed(APP_IN_USE_BY_OTHER_TASK)
        if (projection != null && (!verifyPage(f, true, recheckNode) || focus() != f)) return@withContext stale
        val result = block(f)
        if (result !is ActionResult.Ok) return@withContext result
        nodes.clear()
        anchor = null
        val quiet = settlePage(f.pkg)
        var after = focus()
        if (projection != null && after == null) {
            val until = SystemClock.uptimeMillis() + 560
            while (after == null && ready() && SystemClock.uptimeMillis() < until) {
                delay(55)
                after = focus()
            }
        }
        if (projection != null && !verifyPage(after, false)) {
            observed = null
            return@withContext ActionResult.Failed("screen_changed_after_action")
        }
        result.copy(appSwitched = after?.pkg?.takeIf { it != f.pkg }, settled = quiet,
            changed = when {
                after == null -> null
                after != f -> true
                else -> ScreenReader.hash(windows().filter { it.id == f.window }) != read.hash
            })
    }
    private fun sent(ok: Boolean) = if (ok) ActionResult.Ok() else ActionResult.Failed("action_rejected")

    /** A heads-up notification can cover a button while the app still owns focus. */
    private fun covered(f: Focus, x: Int, y: Int): Boolean {
        val windows = service.windowsOn(id)
        val target = windows.firstOrNull { it.id == f.window } ?: return true
        return windows.any { win ->
            win.layer > target.layer && win.type != Window.TYPE_ACCESSIBILITY_OVERLAY &&
                if (android.os.Build.VERSION.SDK_INT >= 30)
                    android.graphics.Region().also(win::getRegionInScreen).contains(x, y)
                else Rect().also(win::getBoundsInScreen).contains(x, y)
        }
    }

    private suspend fun touch(f: Focus, paths: List<List<Pair<Int, Int>>>, ms: Long): ActionResult {
        if (paths.size !in 1..2 || paths.any { it.size !in 1..32 || it.any { (x, y) ->
            x !in 0 until f.width || y !in 0 until f.height
        } }) return ActionResult.Failed("invalid_gesture")
        val (x, y) = paths.first().first()
        if (covered(f, x, y)) {
            val end = SystemClock.uptimeMillis() + 1600
            val tree = ScreenReader.hash(windows().filter { it.id == f.window })
            while (covered(f, x, y)) {
                if (focus() != f || SystemClock.uptimeMillis() >= end) return ActionResult.Failed("screen_obstructed")
                delay(100)
            }
            if (focus() != f || anchor != f || tree != ScreenReader.hash(windows().filter { it.id == f.window })) return stale
        }
        val strokes = paths.map { pts ->
            Path().apply {
                moveTo(pts.first().first.toFloat(), pts.first().second.toFloat())
                for ((x, y) in pts.drop(1)) lineTo(x.toFloat(), y.toFloat())
            }
        }
        if (focus() != f) return stale
        return sent(service.gesture(id, strokes, ms.coerceIn(50L, 5000L)))
    }
    private suspend fun point(f: Focus, x: Int, y: Int, ms: Long = 65L) =
        touch(f, listOf(listOf(x to y)), ms)
    private suspend fun click(ref: String, sid: String, hold: Long?) = act(recheckNode = hold == null) { f ->
        val node = resolve(ref, sid, f) ?: return@act stale
        val target = node.selfAndAncestors(5).firstOrNull { if (hold == null) it.isClickable else it.isLongClickable }
        if (target != null && (!target.isEnabled || !target.isVisibleToUser || target.isPassword)) return@act denied
        if (focus() != f) return@act stale
        if (target != null && hold == null) {
            // A submitted click is never followed by a second speculative tap.
            return@act sent(target.performAction(Node.ACTION_CLICK))
        }
        if (projection != null && hold == null) return@act stale
        val r = Rect().also(node::getBoundsInScreen)
        point(f, r.centerX(), r.centerY(), hold ?: 65L)
    }
    override suspend fun tapRef(ref: String, snapshotId: String) = click(ref, snapshotId, null)
    override suspend fun tapXY(x: Int, y: Int) = act { point(it, x, y) }
    override suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long) = click(ref, snapshotId, holdMs)
    override suspend fun longPressXY(x: Int, y: Int, holdMs: Long) = act { point(it, x, y, holdMs) }
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) =
        gesture(listOf(listOf(x1 to y1, x2 to y2)), durationMs)
    override suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long) =
        act { touch(it, paths, durationMs) }

    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean) = act { f ->
        val action = if (down) Node.ACTION_SCROLL_FORWARD else Node.ACTION_SCROLL_BACKWARD
        fun scrollable(n: Node) = n.isVisibleToUser && n.isEnabled && n.isScrollable &&
            !n.isCheckable && !n.isEditable && !n.isPassword &&
            n.className?.toString()?.let { it.endsWith("SeekBar") || it.endsWith("NumberPicker") } != true &&
            n.actionList.any { it.id == action }
        val target = if (ref != null) {
            val n = resolve(ref, snapshotId, f) ?: return@act stale
            n.selfAndAncestors(6).firstOrNull(::scrollable) ?: return@act ActionResult.Failed("not_scrollable")
        } else service.rootInActiveWindow?.takeIf { it.windowId == f.window }?.breadthFirst(180)?.firstOrNull(::scrollable)
        if (focus() != f) return@act stale
        if (target != null) return@act sent(target.performAction(action))
        val x = f.width / 2
        val path = listOf(x to (f.height * 3 / 4), x to (f.height / 4))
        touch(f, listOf(if (down) path else path.reversed()), 310)
    }

    private suspend fun write(ref: String?, sid: String?, text: String, at: Pair<Int, Int>? = null) = act(recheckNode = ref != null) { f ->
        val root = service.rootInActiveWindow?.takeIf { it.windowId == f.window } ?: return@act stale
        val field = when {
            ref != null -> resolve(ref, sid, f)?.selfAndAncestors(4)?.firstOrNull(ScreenReader::canSetText)
                ?: return@act stale
            at != null -> root.breadthFirst(350).filter { n ->
                n.isVisibleToUser && ScreenReader.canSetText(n) &&
                    Rect().also(n::getBoundsInScreen).contains(at.first, at.second)
            }.singleOrNull()
            else -> root.findFocus(Node.FOCUS_INPUT)
        } ?: return@act ActionResult.Failed("no_focused_field")
        if (!field.isEnabled || field.isPassword || !field.isVisibleToUser || !ScreenReader.canSetText(field))
            return@act denied
        if (!field.isFocused) field.performAction(Node.ACTION_FOCUS)
        if (!field.refresh() || !field.isVisibleToUser || field.isPassword || focus() != f) return@act stale
        val args = Bundle().apply { putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (!field.performAction(Node.ACTION_SET_TEXT, args)) return@act ActionResult.Failed("set_text_failed")
        // No paste or second write on an ambiguous readback.
        delay(75)
        val actual = if (field.refresh() && !field.isPassword && focus() == f) ScreenReader.fieldText(field, typing = text) else null
        if (actual != text) return@act ActionResult.Failed("text_not_verified")
        ActionResult.Ok(verification = Verification.MATCH)
    }
    override suspend fun typeText(ref: String?, snapshotId: String?, text: String) = write(ref, snapshotId, text)
    override suspend fun clearText(ref: String?, snapshotId: String?) = write(ref, snapshotId, "")
    override suspend fun typeAt(x: Int, y: Int, text: String) = write(null, null, text, x to y)
    override suspend fun clearAt(x: Int, y: Int) = write(null, null, "", x to y)
    override suspend fun back() = pressKey(KeyEvent.KEYCODE_BACK)
    override suspend fun pressKey(keyCode: Int) = act { f ->
        when (keyCode) {
            KeyEvent.KEYCODE_BACK -> sent(service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
            KeyEvent.KEYCODE_HOME -> sent(service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            KeyEvent.KEYCODE_APP_SWITCH -> sent(service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS))
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SEARCH -> {
                val field = service.rootInActiveWindow?.findFocus(Node.FOCUS_INPUT)
                if (field == null || field.isPassword || field.windowId != f.window || !field.isEditable)
                    return@act ActionResult.Failed("no_focused_field")
                sent(field.performAction(Node.AccessibilityAction.ACTION_IME_ENTER.id))
            }
            else -> ActionResult.Failed("unsupported")
        }
    }

    override suspend fun listApps() = withContext(Dispatchers.IO) { launchableApps(service.packageManager, service.packageName) }
    override suspend fun openApp(packageName: String, cold: Boolean): ActionResult = withContext(Dispatchers.IO) {
        val launch = service.packageManager.getLaunchIntentForPackage(packageName)
            ?: return@withContext ActionResult.Failed("app_not_found")
        start(launch, packageName)
    }
    override suspend fun openLink(action: String?, uri: String?, packageName: String?): ActionResult = withContext(Dispatchers.IO) {
        val link = uri?.let(Uri::parse)
        if (link == null || link.scheme !in setOf("https", "http") ||
            action != null && action != Intent.ACTION_VIEW && action != "VIEW") return@withContext ActionResult.Failed("unsupported")
        val intent = Intent(Intent.ACTION_VIEW, link).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(packageName)
        val handler = intent.resolveActivity(service.packageManager)?.packageName
        if (handler == null || handler == "android" || (packageName != null && handler != packageName))
            return@withContext ActionResult.Failed("no_handler")
        start(intent.setPackage(handler), handler)
    }
    private suspend fun start(intent: Intent, pkg: String): ActionResult {
        if (!ready() || !allowed(pkg) || pkg == service.packageName) return denied
        if (!reserve(pkg)) return ActionResult.Failed(APP_IN_USE_BY_OTHER_TASK)
        try {
            service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: RuntimeException) { return ActionResult.Failed("launch_failed") }
        nodes.clear()
        anchor = null
        val until = SystemClock.uptimeMillis() + 4800L
        var selected = false
        while (ready() && SystemClock.uptimeMillis() < until) {
            if (focus()?.pkg == pkg) {
                val quiet = settlePage(pkg, launch = true)
                if (focus()?.pkg == pkg) {
                    if (projection != null && !verifyPage(focus(), false)) return unavailable
                    return ActionResult.Ok(changed = true, settled = quiet)
                }
            }
            if (!selected && PrimaryApp.choose(service, pkg) { ready() && allowed(it) }) {
                selected = true
                delay(110)
            }
            delay(65)
        }
        return ActionResult.Failed("app_not_open")
    }

    // IME animations, our own caption and notification updates should not reset the page's idle timer.
    private suspend fun settlePage(pkg: String, launch: Boolean = false): Boolean {
        if (projection == null) return waitStable(750)
        val changes = service.eventsFor(id).filter { it.packageName?.toString() == pkg }
        return withTimeoutOrNull(if (launch) 440L else 330L) {
            if (launch) delay(100)
            while (withTimeoutOrNull(100L) { changes.first() } != null) currentCoroutineContext().ensureActive()
            true
        } ?: false
    }

    override fun uiChanges() = service.eventsFor(id).map { Unit }
    override suspend fun awaitChange(timeoutMs: Long) =
        withTimeoutOrNull(timeoutMs) { uiChanges().first(); true } ?: false
    override suspend fun waitStable(timeoutMs: Long): Boolean = withTimeoutOrNull(timeoutMs) {
        while (awaitChange(150)) currentCoroutineContext().ensureActive()
        true
    } ?: false

    override suspend fun waitFor(condition: String, value: String?, timeoutMs: Long): Boolean {
        if (condition == "stable") return waitStable(timeoutMs)
        if (value.isNullOrBlank() || condition !in setOf("appear", "disappear", "activity")) return false
        val until = SystemClock.uptimeMillis() + timeoutMs
        do {
            val snap = peek()
            if (!snap.hasWindow || snap.protected) return false
            if (condition == "activity") {
                if (snap.packageName == value) return true
            } else if (snap.elements.any { it.name.contains(value, true) } == (condition == "appear")) return true
            val remaining = until - SystemClock.uptimeMillis()
            if (remaining <= 0) return false
            awaitChange(minOf(remaining, 220L))
        } while (ready())
        return false
    }
}
