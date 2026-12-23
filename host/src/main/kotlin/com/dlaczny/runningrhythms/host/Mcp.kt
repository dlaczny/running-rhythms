package com.dlaczny.runningrhythms.host

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * The Model Context Protocol over plain HTTP ("Streamable HTTP", JSON replies only): one JSON-RPC
 * message per POST. No sessions and no streaming, which is all a tool-only server needs.
 */
class McpHandler(
    private val tools: PlanTools,
    private val serverVersion: String,
    /** Called for every tool call, with its name and whether it worked. */
    private val onToolCall: (name: String, ok: Boolean) -> Unit = { _, _ -> },
) {
    /** The reply to [body], or null when nothing is to be sent back (a notification). */
    suspend fun handle(body: String): String? {
        val parsed = try {
            HostJson.parseToJsonElement(body)
        } catch (e: Exception) {
            return error(JsonNull, -32700, "Parse error").toString()
        }
        return when (parsed) {
            is JsonArray -> {
                val replies = parsed.mapNotNull { (it as? JsonObject)?.let { m -> handleOne(m) } }
                if (replies.isEmpty()) null else JsonArray(replies).toString()
            }
            is JsonObject -> handleOne(parsed)?.toString()
            else -> error(JsonNull, -32600, "Invalid Request").toString()
        }
    }

    private suspend fun handleOne(msg: JsonObject): JsonObject? {
        val id = msg["id"]
        val method = (msg["method"] as? JsonPrimitive)?.contentOrNull
        // A message with no method is a reply to something we never sent: ignore it.
        if (method == null) return null
        // No id: a notification, which gets no reply.
        if (id == null) return null
        val params = msg["params"] as? JsonObject ?: JsonObject(emptyMap())
        return try {
            when (method) {
                "initialize" -> result(id, initialize(params))
                "ping" -> result(id, JsonObject(emptyMap()))
                "tools/list" -> result(id, toolList())
                "tools/call" -> result(id, callTool(params))
                else -> error(id, -32601, "Method not found: $method")
            }
        } catch (e: IllegalArgumentException) {
            error(id, -32602, e.message ?: "Invalid params")
        }
    }

    private fun initialize(params: JsonObject): JsonObject {
        val asked = (params["protocolVersion"] as? JsonPrimitive)?.contentOrNull
        val version = if (asked in SUPPORTED) asked!! else SUPPORTED.first()
        return buildJsonObject {
            put("protocolVersion", version)
            putJsonObject("capabilities") { putJsonObject("tools") { put("listChanged", false) } }
            putJsonObject("serverInfo") { put("name", "running-rhythms"); put("version", serverVersion) }
            put(
                "instructions",
                "Running Rhythms is the runner's personal running plan, kept on their phone. Start with get_overview; if it says there is no plan yet, this is a first start: call get_onboarding, ask the runner for their goal (a booked race or a distance and weeks), level and run days, then build the plan with create_plan. " +
                    "You can read everything and change everything except history (completed runs, past days) and the Garmin connection: " +
                    "future workouts, races and goals, training settings (update_settings) and plan regeneration. " +
                    "Changes are saved right away, go into the change log (list_changes) and can be undone (undo_change). Give a short reason in English for every change.",
            )
        }
    }

    private fun toolList() = buildJsonObject {
        put("tools", buildJsonArray {
            for (t in tools.tools) add(buildJsonObject {
                put("name", t.name)
                put("description", t.description)
                put("inputSchema", t.inputSchema)
                putJsonObject("annotations") {
                    put("readOnlyHint", t.readOnly)
                    put("destructiveHint", false)
                }
            })
        })
    }

    private suspend fun callTool(params: JsonObject): JsonObject {
        val name = (params["name"] as? JsonPrimitive)?.contentOrNull ?: throw IllegalArgumentException("Missing tool name")
        val args = (params["arguments"] as? JsonObject) ?: JsonObject(emptyMap())
        return try {
            val out = tools.call(name, args)
            onToolCall(name, true)
            toolResult(out.toString(), isError = false)
        } catch (e: ToolException) {
            onToolCall(name, false)
            toolResult(e.message ?: "Error", isError = true)
        } catch (e: Exception) {
            onToolCall(name, false)
            toolResult("Error in the app: ${e.message ?: e::class.simpleName}", isError = true)
        }
    }

    private fun toolResult(text: String, isError: Boolean) = buildJsonObject {
        put("content", buildJsonArray { add(buildJsonObject { put("type", "text"); put("text", text) }) })
        put("isError", isError)
    }

    private fun result(id: JsonElement, result: JsonObject) = buildJsonObject {
        put("jsonrpc", "2.0"); put("id", id); put("result", result)
    }

    private fun error(id: JsonElement, code: Int, message: String) = buildJsonObject {
        put("jsonrpc", "2.0"); put("id", id)
        putJsonObject("error") { put("code", code); put("message", message) }
    }

    companion object {
        val SUPPORTED = listOf("2025-06-18", "2025-03-26", "2024-11-05")
    }
}
