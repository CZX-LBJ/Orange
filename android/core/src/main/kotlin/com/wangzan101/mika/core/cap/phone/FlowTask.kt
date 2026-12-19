// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.core.cap.phone

import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.screen.observation.Untrusted
import com.wangzan101.mika.core.tool.ArgError
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.Entry
import com.wangzan101.mika.core.tool.Risk
import com.wangzan101.mika.core.tool.SubActions
import com.wangzan101.mika.core.tool.ToolContext
import com.wangzan101.mika.core.tool.ToolDef
import com.wangzan101.mika.core.tool.ToolExecution
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.core.tool.bool
import com.wangzan101.mika.core.tool.int
import com.wangzan101.mika.core.tool.objArray
import com.wangzan101.mika.core.tool.str
import kotlinx.coroutines.CancellationException
import com.wangzan101.mika.core.screen.uistate.session
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * FlowScript：把一个常见任务编译成一条本机脚本，整段交给手机工具链执行。
 *
 * 和 phone_run 的区别：phone_run 由模型逐步写命令；flow_task 由内置/用户脚本决定步骤，
 * 模型只给高层意图和槽位（联系人、消息、金额、查询词），一次调用完成整段操作。
 * 每个实际动作仍然经 SubActions 回到统一执行入口，因此守卫、锁屏、确认、运行记录都还在。
 */
internal object FlowTask : PhoneTool {
    override val verb = Verb.PhoneRun
    override val risk = Risk.Write
    override val composite = true
    override val entry = Entry.Opens
    override val label = "快速流程"

    override val def = ToolDef(
        "flow_task",
        Prompts.tool("flow_task"),
        mapOf(
            "flow" to str(
                "Built-in flow to run.",
                listOf("send_message", "summarize_chat", "read_recent", "transfer", "search", "read_screen", "custom"),
            ),
            "app" to str("App name or Android package: wechat/微信, alipay/支付宝, douyin/抖音, or a package name."),
            "recipient" to str("Contact, group or payee name for send_message, summarize_chat and transfer."),
            "text" to str("Message text for send_message. For custom flows use the steps array instead."),
            "amount" to str("Amount to transfer, e.g. 100 or 100.00."),
            "query" to str("Search query for search."),
            "maxPages" to int("Maximum screens to read for summarize_chat, 1-30 (default 8).", 1, 30),
            "maxItems" to int("Maximum lines to return, 1-1000 (default 400).", 1, 1000),
            "steps" to objArray("Custom steps for flow=custom, max 60.", 60),
            "dryRun" to bool("Compile and return the steps without touching the phone."),
        ),
        listOf("flow"),
    )

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val flow = a.str("flow")!!
        val appArg = a.str("app", max = 80)
        val recipient = a.str("recipient", max = 200)
        val text = a.str("text", max = 4000)
        val amount = a.str("amount", max = 32)
        val query = a.str("query", max = 300)
        val maxPages = a.int("maxPages", 1, 30) ?: 8
        val maxItems = a.int("maxItems", 1, 1000) ?: 400
        val dryRun = a.bool("dryRun", false)

        val pkg = when (flow) {
            "read_screen" -> null
            "custom" -> resolvePackage(appArg)
            else -> resolvePackage(appArg) ?: when (flow) {
                "search" -> "com.ss.android.ugc.aweme"
                else -> "com.tencent.mm"
            }
        }

        val steps = when (flow) {
            "send_message" -> {
                requireSlot("recipient", recipient)
                requireSlot("text", text)
                sendMessageSteps(pkg!!, recipient!!, text!!)
            }
            "summarize_chat" -> {
                requireSlot("recipient", recipient)
                openChatSteps(pkg!!, recipient!!) + listOf(
                    FlowStep("collect", direction = "up", pages = maxPages, maxItems = maxItems, key = "transcript"),
                )
            }
            "read_recent" -> {
                requireSlot("recipient", recipient)
                openChatSteps(pkg!!, recipient!!) + listOf(
                    FlowStep("collect", direction = "down", pages = 1, maxItems = maxItems, key = "transcript"),
                )
            }
            "transfer" -> {
                requireSlot("recipient", recipient)
                requireSlot("amount", amount)
                transferSteps(pkg!!, recipient!!, amount!!)
            }
            "search" -> {
                requireSlot("query", query)
                searchSteps(pkg!!, query!!, maxItems)
            }
            "read_screen" -> listOf(
                FlowStep("collect", direction = "down", pages = 1, maxItems = maxItems, key = "screen"),
            )
            "custom" -> parseSteps(a.arr("steps"))
            else -> throw ArgError("flow", "unknown flow")
        }

        if (steps.isEmpty()) throw ArgError("steps", "custom flow has no steps")
        if (dryRun) {
            return ToolExecution(buildJsonObject {
                put("ok", true)
                put("dryRun", true)
                put("flow", flow)
                pkg?.let { put("app", it) }
                put("steps", JsonArray(steps.map(::stepJson)))
            })
        }

        val sub = ctx.sub ?: return failed("actions_unavailable")
        val runner = FlowRunner(ctx, sub)
        val result = ctx.session.textOnly { runner.run(steps) }
        val collected = result.collected
        val screenText = if (flow == "transfer" || !result.ok || collected.isEmpty()) runner.screenText() else ""
        val transferText = collected["screen"]?.takeIf { it.isNotBlank() } ?: screenText
        val atPassword = flow == "transfer" && result.ok && isPasswordScreen(transferText)
        val needsConfirmation = flow == "transfer" && result.ok && !atPassword
        val status = when {
            atPassword -> "needs_password"
            needsConfirmation -> "needs_confirmation"
            result.ok -> "completed"
            result.error?.let { it.startsWith("target_not_found") || it == "field_not_found" || it == "ambiguous_target" || it == "ambiguous_app" || it == "chat_not_verified" || it.startsWith("timeout") || it == "assert_failed" } == true -> "needs_manual"
            else -> "failed"
        }
        return ToolExecution(buildJsonObject {
            put("ok", result.ok)
            put("flow", flow)
            pkg?.let { put("app", it) }
            put("status", status)
            put("completed", result.done)
            put("total", steps.size)
            put("steps", JsonArray(result.log))
            result.error?.let { put("error", it) }
            collected["transcript"]?.let { put("transcript", it) }
            collected["results"]?.let { put("results", it) }
            collected["screen"]?.let { put("screenText", it) }
            if (screenText.isNotBlank()) put("screenText", Untrusted.wrapWithin(screenText, 30_000))
            if (atPassword) {
                put("needsPassword", true)
                put("passwordScreen", true)
                put("confirmation", buildJsonObject {
                    put("action", "transfer")
                    put("app", pkg ?: "")
                    put("recipient", recipient ?: "")
                    put("amount", amount ?: "")
                    put("stage", "password")
                    put("note", "Reached the payment password screen. Do not enter or ask for the password; tell the user the payment is ready for their final confirmation.")
                })
            } else if (needsConfirmation) {
                put("needsConfirmation", true)
                put("confirmation", buildJsonObject {
                    put("action", "transfer")
                    put("app", pkg ?: "")
                    put("recipient", recipient ?: "")
                    put("amount", amount ?: "")
                    put("stage", "confirm")
                    put("note", "Stopped on the confirmation page before the payment password screen. Check the payee and amount with the user, or continue to the password screen if they already confirmed.")
                })
            }
            if (!result.ok) put("recoverable", true)
        })
    }

    private val passwordHint = Regex("支付密码|输入密码|请输入密码|请输入支付密码|输入支付密码|password|passcode", RegexOption.IGNORE_CASE)

    private fun isPasswordScreen(text: String): Boolean = passwordHint.containsMatchIn(text)

    private fun requireSlot(name: String, value: String?) {
        if (value.isNullOrBlank()) throw ArgError(name, "required for this flow")
    }

    private fun resolvePackage(app: String?): String? {
        val v = app?.trim().orEmpty()
        if (v.isEmpty()) return null
        return when (v.lowercase()) {
            "wechat", "weixin", "微信" -> "com.tencent.mm"
            "alipay", "支付宝" -> "com.eg.android.AlipayGphone"
            "douyin", "抖音" -> "com.ss.android.ugc.aweme"
            else -> v.takeIf { Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$").matches(it) }
                ?: throw ArgError("app", "unknown app; use wechat, alipay, douyin or a package name")
        }
    }

    private fun openChatSteps(pkg: String, recipient: String): List<FlowStep> {
        val name = if (pkg == "com.tencent.mm" && recipient.trim().lowercase() in
            setOf("file transfer assistant", "file transfer", "filehelper")) "文件传输助手" else recipient.trim()
        return listOf(
            FlowStep("launch", packageName = pkg),
            FlowStep("open_search", packageName = pkg, label = "打开搜索"),
            FlowStep("type", text = name, packageName = pkg, role = "EditText", clear = true, label = "输入联系人"),
            FlowStep("contact", text = name, packageName = pkg, label = "核对联系人"),
            FlowStep("chat_ready", text = name, packageName = pkg, label = "核对会话和输入框"),
        )
    }

    private fun sendMessageSteps(pkg: String, recipient: String, text: String) =
        openChatSteps(pkg, recipient) + listOf(
            FlowStep("type", text = text, packageName = pkg, role = "EditText", preferBottom = true, clear = true, label = "输入消息"),
            FlowStep("tap", text = "发送", packageName = pkg, preferBottom = true, label = "发送"),
            FlowStep("collect", direction = "down", pages = 1, maxItems = 120, key = "screen", label = "读取发送结果"),
        )

    private fun transferSteps(pkg: String, recipient: String, amount: String): List<FlowStep> = when (pkg) {
        "com.eg.android.AlipayGphone" -> listOf(
            FlowStep("launch", packageName = pkg),
            FlowStep("sleep", ms = 420),
            FlowStep("open_search", packageName = pkg, label = "打开搜索"),
            FlowStep("type", text = "转账", role = "EditText", clear = true, pressEnter = true, label = "搜索转账"),
            FlowStep("sleep", ms = 520),
            FlowStep("tap", text = "转账", label = "进入转账"),
            FlowStep("sleep", ms = 420),
            FlowStep("type", text = recipient, role = "EditText", preferBottom = true, clear = true, label = "输入收款人"),
            FlowStep("sleep", ms = 150),
            FlowStep("tap", text = "下一步", preferBottom = true, optional = true, label = "下一步"),
            FlowStep("sleep", ms = 420),
            FlowStep("type", text = amount, role = "EditText", preferBottom = true, clear = true, label = "输入金额"),
            FlowStep("sleep", ms = 250),
            FlowStep("tap", text = "下一步", preferBottom = true, optional = true, label = "进入确认"),
            FlowStep("sleep", ms = 220),
            FlowStep("tap", text = "确认转账", preferBottom = true, optional = true, label = "确认转账"),
            FlowStep("tap", text = "立即支付", preferBottom = true, optional = true, label = "去支付"),
            FlowStep("tap", text = "确认付款", preferBottom = true, optional = true, label = "确认付款"),
            FlowStep("tap", text = "去支付", preferBottom = true, optional = true, label = "去支付"),
            FlowStep("sleep", ms = 450),
            FlowStep("collect", direction = "down", pages = 1, maxItems = 120, key = "screen", label = "停在密码页"),
        )
        else -> openChatSteps(pkg, recipient) + listOf(
            FlowStep("tap", text = "+", optional = true, preferBottom = true, label = "打开更多"),
            FlowStep("tap", text = "更多", optional = true, preferBottom = true, label = "打开更多"),
            FlowStep("sleep", ms = 180),
            FlowStep("tap", text = "转账", label = "选择转账"),
            FlowStep("sleep", ms = 400),
            FlowStep("type", text = amount, role = "EditText", preferBottom = true, clear = true, label = "输入金额"),
            FlowStep("sleep", ms = 160),
            FlowStep("tap", text = "转账", preferBottom = true, label = "进入确认页"),
            FlowStep("sleep", ms = 450),
            FlowStep("tap", text = "转账", preferBottom = true, optional = true, label = "打开支付确认"),
            FlowStep("tap", text = "确认支付", preferBottom = true, optional = true, label = "确认支付"),
            FlowStep("tap", text = "确认转账", preferBottom = true, optional = true, label = "确认转账"),
            FlowStep("tap", text = "立即支付", preferBottom = true, optional = true, label = "去支付"),
            FlowStep("sleep", ms = 500),
            FlowStep("collect", direction = "down", pages = 1, maxItems = 120, key = "screen", label = "停在密码页"),
        )
    }

    private fun searchSteps(pkg: String, query: String, maxItems: Int): List<FlowStep> {
        val steps = mutableListOf(
            FlowStep("launch", packageName = pkg),
            FlowStep("open_search", packageName = pkg, label = "打开搜索"),
            FlowStep("type", text = query, role = "EditText", clear = true, pressEnter = true, label = "搜索"),
            FlowStep("sleep", ms = 900),
        )
        if (pkg == "com.ss.android.ugc.aweme") {
            // 抖音搜索默认落在“综合”，找博主时切到“用户”页。按钮不存在就跳过，不拖慢普通搜索。
            steps += FlowStep("tap", text = "用户", optional = true, label = "切到用户")
            steps += FlowStep("sleep", ms = 700)
        }
        steps += FlowStep("collect", direction = "down", pages = 2, maxItems = maxItems, key = "results", label = "读取结果")
        return steps
    }

    private fun parseSteps(arr: JsonArray?): List<FlowStep> {
        if (arr == null) return emptyList()
        if (arr.size > 60) throw ArgError("steps", "at most 60 steps")
        return arr.mapIndexed { i, raw ->
            val o = raw as? JsonObject ?: throw ArgError("steps[$i]", "must be an object")
            fun s(key: String) = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
            fun b(key: String) = (o[key] as? JsonPrimitive)?.booleanOrNull ?: false
            fun n(key: String) = (o[key] as? JsonPrimitive)?.intOrNull
            val op = s("op") ?: throw ArgError("steps[$i].op", "required")
            FlowStep(
                op = op,
                text = s("text") ?: s("target"),
                target = s("target"),
                resourceId = s("resourceId"),
                role = s("role"),
                packageName = s("packageName") ?: s("package"),
                direction = s("direction"),
                amount = n("amount"),
                timeoutMs = n("timeoutMs"),
                ms = n("ms"),
                optional = b("optional"),
                pressEnter = b("pressEnter"),
                clear = b("clear"),
                index = n("index"),
                preferBottom = b("preferBottom"),
                x = n("x"),
                y = n("y"),
                pages = n("pages"),
                maxItems = n("maxItems"),
                key = s("key"),
                label = s("label"),
            )
        }
    }

    private fun stepJson(s: FlowStep) = buildJsonObject {
        put("op", s.op)
        s.text?.let { put("text", it) }
        s.resourceId?.let { put("resourceId", it) }
        s.role?.let { put("role", it) }
        s.packageName?.let { put("packageName", it) }
        s.direction?.let { put("direction", it) }
        s.amount?.let { put("amount", it) }
        s.timeoutMs?.let { put("timeoutMs", it) }
        s.ms?.let { put("ms", it) }
        if (s.optional) put("optional", true)
        if (s.pressEnter) put("pressEnter", true)
        if (s.clear) put("clear", true)
        s.index?.let { put("index", it) }
        if (s.preferBottom) put("preferBottom", true)
        s.x?.let { put("x", it) }
        s.y?.let { put("y", it) }
        s.pages?.let { put("pages", it) }
        s.maxItems?.let { put("maxItems", it) }
        s.key?.let { put("key", it) }
    }

    private fun failed(error: String) = ToolExecution(buildJsonObject { put("ok", false); put("error", error) })
}

internal data class FlowStep(
    val op: String,
    val text: String? = null,
    val target: String? = null,
    val resourceId: String? = null,
    val role: String? = null,
    val packageName: String? = null,
    val direction: String? = null,
    val amount: Int? = null,
    val timeoutMs: Int? = null,
    val ms: Int? = null,
    val optional: Boolean = false,
    val pressEnter: Boolean = false,
    val clear: Boolean = false,
    val index: Int? = null,
    val preferBottom: Boolean = false,
    val x: Int? = null,
    val y: Int? = null,
    val pages: Int? = null,
    val maxItems: Int? = null,
    val key: String? = null,
    val label: String? = null,
)

internal class FlowRunner(
    private val ctx: ToolContext,
    private val sub: SubActions,
) {
    data class Result(
        val ok: Boolean,
        val done: Int,
        val log: List<JsonObject>,
        val collected: Map<String, String>,
        val error: String?,
    )

    private var seq = 0
    private val log = mutableListOf<JsonObject>()
    private val collected = mutableMapOf<String, String>()
    private var done = 0

    suspend fun run(steps: List<FlowStep>): Result {
        for ((i, step) in steps.withIndex()) {
            val started = System.nanoTime()
            val outcome = runStep(i, step)
            val ok = outcome.first
            val error = outcome.second
            log += buildJsonObject {
                put("n", i + 1)
                put("op", step.op)
                put("elapsedMs", (System.nanoTime() - started) / 1_000_000L)
                put("ok", ok)
                step.label?.let { put("label", it) }
                error?.let { put("error", it) }
            }
            if (ok) done++
            if (!ok && (!step.optional || error !in setOf("target_not_found", "field_not_found", "assert_failed"))) return Result(false, done, log, collected, error)
        }
        return Result(true, done, log, collected, null)
    }

    private suspend fun runStep(i: Int, step: FlowStep): Pair<Boolean, String?> {
        return try {
            when (step.op) {
            "launch" -> {
                val pkg = step.packageName ?: return false to "package_required"
                val r = call("phone_launch_app", buildJsonObject { put("package", pkg) })
                if (r["ok"] != JsonPrimitive(true)) return false to (r["error"]?.asString() ?: "launch_failed")
                // Never silently choose a different account/profile.
                if (r["chooser"] != null) return false to "ambiguous_app"
                val opened = (r["screen"] as? JsonObject)?.get("currentApp")?.asString()
                if (opened != pkg && !waitForApp(pkg, 4500)) return false to "app_not_open"
                true to null
            }
            "contact" -> tap(step)
            "chat_ready" -> chatReady(step)
            "tap" -> tap(step)
            "open_search" -> openSearch(step)
            "type" -> type(step)
            "clear" -> clear(step)
            "scroll" -> {
                val dir = step.direction ?: return false to "direction_required"
                val r = call("phone_scroll", buildJsonObject {
                    put("direction", dir); put("amount", (step.amount ?: 3).coerceIn(1, 20))
                })
                (r["ok"] == JsonPrimitive(true)) to (r["error"]?.asString() ?: if (r["ok"] == JsonPrimitive(true)) null else "scroll_failed")
            }
            "swipe" -> {
                val r = call("phone_swipe", buildJsonObject {
                    put("startX", 500); put("startY", 800); put("endX", 500); put("endY", 200); put("durationMs", 320)
                })
                (r["ok"] == JsonPrimitive(true)) to (r["error"]?.asString() ?: if (r["ok"] == JsonPrimitive(true)) null else "swipe_failed")
            }
            "key" -> {
                val r = call("phone_press_key", buildJsonObject { put("key", step.text ?: "enter") })
                (r["ok"] == JsonPrimitive(true)) to (r["error"]?.asString() ?: if (r["ok"] == JsonPrimitive(true)) null else "key_failed")
            }
            "back" -> {
                val r = call("phone_back", JsonObject(emptyMap()))
                (r["ok"] == JsonPrimitive(true)) to (r["error"]?.asString() ?: if (r["ok"] == JsonPrimitive(true)) null else "back_failed")
            }
            "wait" -> waitText(step.text ?: step.target ?: return false to "text_required", step.timeoutMs ?: 5000)
            "assert" -> {
                val text = step.text ?: step.target ?: return false to "text_required"
                val found = query(text = text, resourceId = step.resourceId, role = step.role) != null
                found to (if (found) null else "assert_failed")
            }
            "wait_role" -> waitRole(step.role ?: "EditText", step.timeoutMs ?: 5000)
            "collect" -> {
                val r = call("phone_collect", buildJsonObject {
                    put("direction", step.direction ?: "down")
                    put("pages", (step.pages ?: 1).coerceIn(1, 30))
                    put("maxItems", (step.maxItems ?: 300).coerceIn(1, 1000))
                })
                val ok = r["ok"] == JsonPrimitive(true)
                if (ok) {
                    val text = r["text"]?.asString().orEmpty()
                    if (!step.key.isNullOrBlank()) collected[step.key] = text
                    if (step.key.isNullOrBlank() && text.isNotBlank()) collected["screen"] = text
                }
                ok to (r["error"]?.asString() ?: if (ok) null else "collect_failed")
            }
            "extract" -> {
                val text = screenText()
                if (text.isNotBlank()) collected[step.key ?: "screen"] = text
                text.isNotBlank() to (if (text.isNotBlank()) null else "screen_empty")
            }
            "sleep" -> {
                delay((step.ms ?: 300).coerceIn(0, 10_000).toLong())
                true to null
            }
            "observe" -> {
                val r = call("phone_list_elements", JsonObject(emptyMap()))
                (r["ok"] == JsonPrimitive(true)) to (r["error"]?.asString() ?: if (r["ok"] == JsonPrimitive(true)) null else "observe_failed")
            }
            else -> false to "unknown_op"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false to (e.message ?: "step_failed")
        }
    }

    private suspend fun openSearch(step: FlowStep): Pair<Boolean, String?> {
        // Never back out of an unrelated screen while a toolbar is still being rendered.
        val hit = tap(FlowStep("tap", text = "搜索", packageName = step.packageName))
        if (!hit.first) return hit
        return waitRole("EditText", 2200)
    }

    /** The exact title and the composer must coexist on the same snapshot. A search
     * field containing the name, or a delayed result list, is not a conversation. */
    private suspend fun chatReady(step: FlowStep): Pair<Boolean, String?> {
        repeat(8) { i ->
            val r = call("phone_query", buildJsonObject { put("limit", 100) })
            if (r["ok"] != JsonPrimitive(true)) return false to "query_failed"
            if (r["currentApp"]?.asString() != step.packageName) return false to "app_switched"
            val items = (r["matches"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                .filter { it["enabled"] != JsonPrimitive(false) }
            val title = items.any { it["name"]?.asString()?.trim() == step.text &&
                it["editRef"] == null && it["editable"] != JsonPrimitive(true) && boundsTop(it) < 210 }
            val field = items.any { it["editable"] == JsonPrimitive(true) && boundsTop(it) in 300..998 }
            if (title && field) return true to null
            if (i < 7) delay(100L + i * 35L)
        }
        return false to "chat_not_verified"
    }

    private suspend fun waitForApp(pkg: String, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (currentApp() == pkg) return true
            delay(140)
        }
        return currentApp() == pkg
    }

    private suspend fun currentApp(): String? {
        val r = call("phone_query", buildJsonObject { put("limit", 1) })
        return r["currentApp"]?.asString()
    }

    private suspend fun tap(step: FlowStep): Pair<Boolean, String?> {
        val contact = step.op == "contact"
        val waits = when {
            step.optional -> emptyList()
            contact -> listOf(80L, 140L, 240L, 360L, 520L, 660L)
            else -> listOf(80L, 160L, 280L)
        }
        for (attempt in 0..waits.size) {
            val hit = query(text = step.text, resourceId = step.resourceId, role = step.role,
                button = !contact, expectedPackage = step.packageName)
            if (hit != null) {
                val filtered = if (!contact) hit.second else hit.second.filter {
                    it["name"]?.asString()?.trim() == step.text && it["editRef"] == null &&
                        it["editable"] != JsonPrimitive(true) && it["actionRef"] != null
                }
                if (filtered.isNotEmpty()) {
                    val target = pickTap(hit.first to filtered, step) ?: return false to "ambiguous_target"
                    val r = call("phone_tap", buildJsonObject {
                        put("ref", target.first); put("snapshotId", target.second)
                    })
                    if (r["ok"] == JsonPrimitive(true)) return true to null
                    // A late result, refusal or unknown effect must not trigger a second tap.
                    val error = r["error"]?.asString() ?: "tap_failed"
                    if (error != "ref_expired" || attempt == waits.size) return false to error
                }
            }
            if (attempt < waits.size) delay(waits[attempt])
        }
        return false to "target_not_found"
    }

    private suspend fun type(step: FlowStep): Pair<Boolean, String?> {
        val text = step.text ?: return false to "text_required"
        val hit = query(
            text = step.target,
            resourceId = step.resourceId,
            role = step.role,
            preferEditable = true,
            expectedPackage = step.packageName,
        )
        if (hit == null) {
            // No explicit field: let the tool use the focused box. This is useful for search screens
            // where the app focuses the EditText itself after the search icon is tapped.
            if (step.target == null && step.resourceId == null && step.role == null) {
                val r = call("phone_type_text", buildJsonObject {
                    put("text", text); put("pressEnter", step.pressEnter)
                })
                val ok = r["ok"] == JsonPrimitive(true)
                return ok to (r["error"]?.asString() ?: if (ok) null else "type_failed")
            }
            return false to "field_not_found"
        }
        var target = pickEditable(hit, step) ?: return false to "field_not_found"
        if (step.clear) {
            val c = call("phone_clear_text", buildJsonObject { put("ref", target.first); put("snapshotId", target.second) })
            if (c["ok"] != JsonPrimitive(true)) {
                return false to (c["error"]?.asString() ?: "clear_failed")
            } else {
                // Clearing changes the screen; the old snapshotId must not be reused for typing.
                val fresh = query(text = step.target, resourceId = step.resourceId, role = step.role, preferEditable = true, expectedPackage = step.packageName)
                target = fresh?.let { pickEditable(it, step) } ?: return false to "field_not_found"
            }
        }
        val r = call("phone_type_text", buildJsonObject {
            put("text", text); put("ref", target.first); put("snapshotId", target.second); put("pressEnter", step.pressEnter)
        })
        val ok = r["ok"] == JsonPrimitive(true)
        return ok to (r["error"]?.asString() ?: if (ok) null else "type_failed")
    }

    private suspend fun clear(step: FlowStep): Pair<Boolean, String?> {
        val hit = query(text = step.target, resourceId = step.resourceId, role = step.role, preferEditable = true)
        val target = hit?.let { pickEditable(it, step) } ?: return false to "field_not_found"
        val r = call("phone_clear_text", buildJsonObject { put("ref", target.first); put("snapshotId", target.second) })
        val ok = r["ok"] == JsonPrimitive(true)
        return ok to (r["error"]?.asString() ?: if (ok) null else "clear_failed")
    }

    private suspend fun waitText(text: String, timeoutMs: Int): Pair<Boolean, String?> {
        val r = call("phone_wait", buildJsonObject {
            put("condition", "appear"); put("value", text); put("timeoutMs", timeoutMs.coerceIn(0, 30_000))
        })
        val ok = r["ok"] == JsonPrimitive(true)
        return ok to (if (ok) null else "timeout:$text")
    }

    private suspend fun waitRole(role: String, timeoutMs: Int): Pair<Boolean, String?> {
        val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(0, 30_000)
        while (true) {
            if (query(role = role, preferEditable = true) != null) return true to null
            if (System.currentTimeMillis() >= deadline) return false to "timeout:$role"
            delay(180)
        }
    }

    /** 返回 (snapshotId, matches)，matches 已按可操作性过滤并排序。 */
    private suspend fun query(
        text: String? = null,
        resourceId: String? = null,
        role: String? = null,
        preferEditable: Boolean = false,
        button: Boolean = false,
        expectedPackage: String? = null,
    ): Pair<String, List<JsonObject>>? {
        val args = buildJsonObject {
            text?.let { put("text", it) }
            if (button && text != null && ControlLabel.key(text) != null) put("button", true)
            resourceId?.let { put("resourceId", it) }
            role?.let { put("role", it) }
            put("limit", 100)
        }
        val r = call("phone_query", args)
        if (r["ok"] != JsonPrimitive(true)) throw IllegalStateException(r["error"]?.asString() ?: "query_failed")
        if (expectedPackage != null && r["currentApp"]?.asString() != expectedPackage) throw IllegalStateException("app_switched")
        if (r["truncated"] == JsonPrimitive(true)) throw IllegalStateException("ambiguous_target")
        val sid = r["snapshotId"]?.asString() ?: return null
        val raw = (r["matches"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val usable = raw.filter { it["enabled"] != JsonPrimitive(false) && (!preferEditable || it["editable"] == JsonPrimitive(true) || it["editRef"] != null) }
        if (usable.isEmpty()) return null
        return sid to usable
    }

    private fun pickTap(hit: Pair<String, List<JsonObject>>, step: FlowStep): Pair<String, String>? {
        val (sid, matches) = hit
        val exact = step.text?.let { t -> matches.filter { it["name"]?.asString()?.equals(t, ignoreCase = true) == true } }.orEmpty()
        var pool = exact.ifEmpty { matches }
        val clickable = pool.filter { it["clickable"] == JsonPrimitive(true) || it["actionRef"] != null }
        if (clickable.isNotEmpty()) pool = clickable
        if (step.index != null) {
            val item = pool.getOrNull(step.index) ?: return null
            val ref = item["actionRef"]?.asString() ?: item["ref"]?.asString() ?: return null
            return ref to sid
        }
        val refs = pool.mapNotNull { it["actionRef"]?.asString() ?: it["ref"]?.asString() }.distinct()
        return refs.singleOrNull()?.let { it to sid }
    }

    private fun pickEditable(hit: Pair<String, List<JsonObject>>, step: FlowStep): Pair<String, String>? {
        val (sid, matches) = hit
        var pool = matches.filter { it["editable"] == JsonPrimitive(true) || it["editRef"] != null }
        if (pool.isEmpty()) return null
        if (step.packageName != null && pool.mapNotNull { it["editRef"]?.asString() ?: it["ref"]?.asString() }.distinct().size != 1) return null
        val sorted = pool.sortedWith(
            compareBy<JsonObject> { boundsTop(it) }.let { if (step.preferBottom) it.reversed() else it },
        )
        val item = sorted.firstOrNull() ?: return null
        val ref = item["editRef"]?.asString() ?: item["ref"]?.asString() ?: return null
        return ref to sid
    }

    private fun boundsTop(o: JsonObject): Int =
        ((o["bounds"] as? JsonArray)?.getOrNull(1) as? JsonPrimitive)?.intOrNull ?: 999

    suspend fun screenText(): String {
        val r = call("phone_extract", buildJsonObject { put("mode", "text"); put("maxItems", 200) })
        if (r["ok"] != JsonPrimitive(true)) return ""
        val items = (r["items"] as? JsonArray).orEmpty().mapNotNull { item ->
            ((item as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull
        }
        return items.distinct().joinToString("\n")
    }

    private suspend fun call(name: String, args: JsonObject): JsonObject {
        val r = sub.run(Part.ToolCall("${ctx.callId}.flow${++seq}.$name", name, args.toString()))
        return r.content
    }
}

private fun JsonElement?.asString(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
