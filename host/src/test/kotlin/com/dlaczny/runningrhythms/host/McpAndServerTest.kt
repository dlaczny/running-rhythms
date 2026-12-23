package com.dlaczny.runningrhythms.host

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class McpHandlerTest {
    private val access = FakeAccess(testPlan())
    private val tools = PlanTools(access, FutureGuard { TODAY }, ProposalBox())
    private val calls = mutableListOf<Pair<String, Boolean>>()
    private val mcp = McpHandler(tools, "1") { n, ok -> calls += n to ok }

    private fun send(json: String) = runBlocking { mcp.handle(json) }

    @Test
    fun `initialize echoes a supported version and advertises tools`() {
        val r = HostJson.parseToJsonElement(send("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}""")!!).jsonObject
        assertEquals("2025-03-26", r["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content)
        assertTrue(r["result"]!!.jsonObject["capabilities"]!!.jsonObject.containsKey("tools"))
        val unknown = HostJson.parseToJsonElement(send("""{"jsonrpc":"2.0","id":2,"method":"initialize","params":{"protocolVersion":"1999-01-01"}}""")!!).jsonObject
        assertEquals(McpHandler.SUPPORTED.first(), unknown["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content)
    }

    @Test
    fun `notifications get no reply`() {
        assertNull(send("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
    }

    @Test
    fun `lists every tool with a schema`() {
        val r = HostJson.parseToJsonElement(send("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")!!).jsonObject
        val names = r["result"]!!.jsonObject["tools"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertTrue(names.containsAll(listOf("get_overview", "update_workout", "move_workout", "propose_change", "undo_change")))
    }

    @Test
    fun `a tool call returns text, and a refusal is a tool error not a protocol error`() {
        val ok = HostJson.parseToJsonElement(send("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"get_overview","arguments":{}}}""")!!).jsonObject
        assertFalse(ok["result"]!!.jsonObject["isError"]!!.jsonPrimitive.content.toBoolean())
        val bad = HostJson.parseToJsonElement(send("""{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"move_workout","arguments":{"id":"nope","date":"2026-12-30","reason":"x"}}}""")!!).jsonObject
        assertTrue(bad["result"]!!.jsonObject["isError"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(listOf("get_overview" to true, "move_workout" to false), calls)
    }

    @Test
    fun `unknown methods and garbage are JSON-RPC errors`() {
        val m = HostJson.parseToJsonElement(send("""{"jsonrpc":"2.0","id":5,"method":"nope"}""")!!).jsonObject
        assertEquals(-32601, m["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
        val g = HostJson.parseToJsonElement(send("not json")!!).jsonObject
        assertEquals(-32700, g["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
    }
}

class NetworkTest {
    @Test
    fun `only home addresses pass`() {
        for (ok in listOf("127.0.0.1", "192.168.1.20", "10.0.0.5", "172.16.4.4", "169.254.1.1", "::1", "fd12:3456::1")) assertTrue(Network.isHomeAddress(ok), ok)
        for (no in listOf("8.8.8.8", "1.1.1.1", "172.32.0.1", "2001:4860:4860::8888", "nonsense!")) assertFalse(Network.isHomeAddress(no), no)
    }
}

class HostServerTest {
    private val access = FakeAccess(testPlan())
    private val tools = PlanTools(access, FutureGuard { TODAY }, ProposalBox())
    private val server = HostServer(tools, token = "rr_secret", version = "1", bindAddress = { "127.0.0.1" }, ports = 18765..18775)
    private val http = HttpClient.newHttpClient()

    @AfterEach
    fun stop() = server.stop()

    private fun request(path: String, body: String? = null, token: String? = "rr_secret"): HttpResponse<String> {
        val b = HttpRequest.newBuilder(URI("http://${server.status.value.address}$path"))
        if (token != null) b.header("Authorization", "Bearer $token")
        if (body == null) b.GET() else b.POST(HttpRequest.BodyPublishers.ofString(body))
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun `requires the token`() {
        assertTrue(server.start())
        assertEquals(401, request("/api/tools", token = null).statusCode())
        assertEquals(401, request("/api/tools", token = "wrong").statusCode())
        assertEquals(200, request("/api/tools").statusCode())
    }

    @Test
    fun `mcp round trip edits the plan and the status counts it`() {
        assertTrue(server.start())
        val w = testPlan().future().first()
        val r = request(
            "/mcp",
            """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"move_workout","arguments":{"id":"${w.id}","date":"2026-12-31","reason":"test"}}}""",
        )
        assertEquals(200, r.statusCode())
        assertEquals("2026-12-31", access.plan!!.workouts.first { it.id == w.id }.date)
        assertEquals(1, server.status.value.requests)
        assertEquals("move_workout", server.status.value.recent.first().tool)
        // The spinner clears just after the reply is sent.
        val until = System.currentTimeMillis() + 2000
        while (server.status.value.busy && System.currentTimeMillis() < until) Thread.sleep(20)
        assertFalse(server.status.value.busy)
    }

    @Test
    fun `rest tools report refusals as 422`() {
        assertTrue(server.start())
        val r = request("/api/tools/remove_workout", """{"id":"nope","reason":"x"}""")
        assertEquals(422, r.statusCode())
        assertEquals(200, request("/api/tools/get_overview", "{}").statusCode())
    }

    @Test
    fun `notifications answer 202`() {
        assertTrue(server.start())
        assertEquals(202, request("/mcp", """{"jsonrpc":"2.0","method":"notifications/initialized"}""").statusCode())
    }

    @Test
    fun `without a home network it does not start`() {
        val s = HostServer(tools, "t", "1", bindAddress = { null })
        assertFalse(s.start())
        assertTrue(s.status.value.error!!.contains("Wi-Fi"))
    }

    @Test
    fun `stop frees the port and clears the address`() {
        assertTrue(server.start())
        val addr = server.status.value.address
        server.stop()
        assertFalse(server.status.value.running)
        assertNull(server.status.value.address)
        assertTrue(addr != null)
    }
}
