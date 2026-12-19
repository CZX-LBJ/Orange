// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.core.cap.phone

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.FakeScreen
import com.wangzan101.mika.core.tool.SubActions
import com.wangzan101.mika.core.tool.ToolExecution
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowTaskTest {
    @Test fun dryRunCompilesWeChatSendMessage() = runTest {
        val dispatcher = toolDispatcher(FakeScreen())
        val args = Args(FlowTask.def, Json.parseToJsonElement(
            """{"flow":"send_message","app":"wechat","recipient":"张三","text":"晚上一起吃饭","dryRun":true}"""
        ).jsonObject)
        val result = FlowTask.execute(args, dispatcher.ctx).content
        assertEquals("true", result["ok"]!!.jsonPrimitive.content)
        assertEquals("true", result["dryRun"]!!.jsonPrimitive.content)
        assertEquals("com.tencent.mm", result["app"]!!.jsonPrimitive.content)
        assertTrue(result["steps"]!!.jsonArray.size >= 8)
        val ops = result["steps"]!!.jsonArray.map { it.jsonObject["op"]?.jsonPrimitive?.content }
        assertTrue(ops.containsAll(listOf("launch", "contact", "chat_ready", "type", "tap")))
        assertFalse(ops.any { it == "tap_xy" || it == "type_xy" || it == "sleep" })
    }

    @Test fun dryRunTransferIncludesPasswordConfirmationSteps() = runTest {
        val dispatcher = toolDispatcher(FakeScreen())
        val args = Args(FlowTask.def, Json.parseToJsonElement(
            """{"flow":"transfer","app":"wechat","recipient":"张三","amount":"100","dryRun":true}"""
        ).jsonObject)
        val result = FlowTask.execute(args, dispatcher.ctx).content
        assertEquals("true", result["ok"]!!.jsonPrimitive.content)
        val steps = result["steps"]!!.jsonArray.map { it.jsonObject }
        val labels = steps.mapNotNull { it["text"]?.jsonPrimitive?.content }
        assertTrue(steps.any { it["op"]?.jsonPrimitive?.content == "collect" })
        assertTrue(labels.contains("确认支付"))
        assertTrue(labels.contains("确认转账"))
    }

    @Test fun customFlowCompilesSteps() = runTest {
        val dispatcher = toolDispatcher(FakeScreen())
        val args = Args(FlowTask.def, Json.parseToJsonElement(
            """{"flow":"custom","app":"com.example.app","dryRun":true,"steps":[{"op":"launch","packageName":"com.example.app"},{"op":"tap","text":"搜索"},{"op":"type","text":"hello","role":"EditText"},{"op":"collect","key":"results"}]}"""
        ).jsonObject)
        val result = FlowTask.execute(args, dispatcher.ctx).content
        assertEquals("true", result["ok"]!!.jsonPrimitive.content)
        assertEquals(4, result["steps"]!!.jsonArray.size)
        assertEquals("com.example.app", result["app"]!!.jsonPrimitive.content)
    }

    @Test fun sendMessageRunsThroughUnifiedSubActions() = runTest {
        val dispatcher = toolDispatcher(FakeScreen())
        dispatcher.ctx.callId = "test"
        val calls = mutableListOf<Pair<String, JsonObject>>()
        dispatcher.ctx.sub = SubActions { call ->
            val args = Json.parseToJsonElement(call.argsJson).jsonObject
            calls += call.name to args
            val content: JsonObject = when (call.name) {
                "phone_query" -> {
                    val text = args["text"]?.jsonPrimitive?.content
                    val role = args["role"]?.jsonPrimitive?.content
                    val match = when {
                        text == "搜索" -> match("@e1", "搜索", clickable = true)
                        text == "张三" -> match("@e3", "张三", clickable = true)
                        text == "发送" -> match("@e4", "发送", clickable = true)
                        role == "EditText" -> match("@e2", "", editable = true)
                        else -> null
                    }
                    buildJsonObject {
                        put("ok", true); put("snapshotId", "p1")
                        put("currentApp", "com.tencent.mm")
                        put("matches", if (text == null && role == null) chat() else JsonArray(listOfNotNull(match)))
                    }
                }
                "phone_collect" -> buildJsonObject { put("ok", true); put("text", "张三: 收到") }
                "phone_wait" -> buildJsonObject { put("ok", true) }
                else -> buildJsonObject { put("ok", true) }
            }
            ToolExecution(content)
        }
        val args = Args(FlowTask.def, Json.parseToJsonElement(
            """{"flow":"send_message","app":"wechat","recipient":"张三","text":"晚上一起吃饭"}"""
        ).jsonObject)
        val result = FlowTask.execute(args, dispatcher.ctx).content
        assertEquals("true", result["ok"]!!.jsonPrimitive.content)
        assertEquals("completed", result["status"]!!.jsonPrimitive.content)
        val gestures = calls.filter { it.first == "phone_gesture" }.map { it.second }
        val types = calls.filter { it.first == "phone_type_text" }.map { it.second }
        assertTrue(gestures.isEmpty())
        assertEquals(listOf("@e1", "@e3", "@e4"), calls.filter { it.first == "phone_tap" }.map { it.second["ref"]?.jsonPrimitive?.content })
        assertTrue(types.any { it["text"]?.jsonPrimitive?.content == "晚上一起吃饭" })
        assertTrue(types.none { it["x"] != null || it["y"] != null })
    }

    @Test fun transferStopsAtPaymentPasswordScreen() = runTest {
        val dispatcher = toolDispatcher(FakeScreen())
        dispatcher.ctx.callId = "test"
        dispatcher.ctx.sub = SubActions { call ->
            val args = Json.parseToJsonElement(call.argsJson).jsonObject
            val content: JsonObject = when (call.name) {
                "phone_query" -> {
                    val text = args["text"]?.jsonPrimitive?.content
                    val role = args["role"]?.jsonPrimitive?.content
                    val match = when {
                        text == "搜索" -> match("@e1", "搜索", clickable = true)
                        text == "张三" -> match("@e3", "张三", clickable = true)
                        text == "转账" -> match("@e5", "转账", clickable = true)
                        role == "EditText" -> match("@e2", "", editable = true)
                        else -> null
                    }
                    buildJsonObject {
                        put("ok", true); put("snapshotId", "p1")
                        put("currentApp", "com.tencent.mm")
                        put("matches", if (text == null && role == null) chat() else JsonArray(listOfNotNull(match)))
                    }
                }
                "phone_collect" -> buildJsonObject {
                    put("ok", true)
                    put("text", "请输入支付密码，向张三转账 100.00 元")
                }
                "phone_wait" -> buildJsonObject { put("ok", true) }
                else -> buildJsonObject { put("ok", true) }
            }
            ToolExecution(content)
        }
        val args = Args(FlowTask.def, Json.parseToJsonElement(
            """{"flow":"transfer","app":"wechat","recipient":"张三","amount":"100"}"""
        ).jsonObject)
        val result = FlowTask.execute(args, dispatcher.ctx).content
        assertEquals("true", result["ok"]!!.jsonPrimitive.content)
        assertEquals("needs_password", result["status"]!!.jsonPrimitive.content)
        assertEquals("true", result["needsPassword"]!!.jsonPrimitive.content)
        assertEquals("password", result["confirmation"]!!.jsonObject["stage"]!!.jsonPrimitive.content)
        assertEquals("张三", result["confirmation"]!!.jsonObject["recipient"]!!.jsonPrimitive.content)
        assertEquals("100", result["confirmation"]!!.jsonObject["amount"]!!.jsonPrimitive.content)
    }

    @Test fun duplicateNamesNeverPickFirstAndRefusedTapNeverRepeats() = runTest {
        for (duplicate in listOf(true, false)) {
            val dispatcher = toolDispatcher(FakeScreen())
            var taps = 0
            val runner = FlowRunner(dispatcher.ctx, SubActions { call ->
                ToolExecution(buildJsonObject {
                    if (call.name == "phone_query") {
                        put("ok", true); put("snapshotId", "p5")
                        put("currentApp", "chat")
                        put("matches", JsonArray(listOfNotNull(
                            match("@field", "张三", editable = true),
                            match("@one", "张三", true),
                            if (duplicate) match("@two", "张三", true) else null,
                        )))
                    } else {
                        taps++; put("ok", false); put("error", "confirmation_declined")
                    }
                })
            })
            val result = runner.run(listOf(FlowStep("contact", text = "张三", packageName = "chat")))
            assertEquals(if (duplicate) "ambiguous_target" else "confirmation_declined", result.error)
            assertEquals(if (duplicate) 0 else 1, taps)
        }
    }

    private fun chat() = JsonArray(listOf(match("@title", "张三"), match("@field", "", editable = true, top = 740)))

    private fun match(ref: String, name: String, clickable: Boolean = false, editable: Boolean = false, top: Int = 100) = buildJsonObject {
        put("ref", ref)
        if (clickable) put("actionRef", ref)
        if (editable) put("editRef", ref)
        put("role", if (editable) "EditText" else "TextView")
        put("name", name)
        put("bounds", JsonArray(listOf(0, top, 999, top + 50).map(::JsonPrimitive)))
        if (clickable) put("clickable", true)
        if (editable) put("editable", true)
    }
}
