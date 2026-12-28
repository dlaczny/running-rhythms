package com.dlaczny.runningrhythms.host

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.http.withCharset
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One request the AI made, for the "last requests" list on the screen. */
data class HostCall(val at: String, val tool: String, val ok: Boolean)

/** What the Host server screen shows. */
data class HostStatus(
    val running: Boolean = false,
    /** "192.168.1.24:8765" while running. */
    val address: String? = null,
    /** True while a request is being handled. */
    val busy: Boolean = false,
    val requests: Int = 0,
    val lastRequestAt: String? = null,
    val recent: List<HostCall> = emptyList(),
    /** Why the server could not start, or null. */
    val error: String? = null,
)

/**
 * The HTTP server: MCP at POST /mcp and the same tools as REST at GET /api/tools and
 * POST /api/tools/{name}. Every request needs the token and must come from the home network.
 * It binds only the phone's home-network address, never all interfaces.
 */
class HostServer(
    private val tools: PlanTools,
    private val token: String,
    private val version: String,
    private val bindAddress: () -> String? = Network::homeIpv4,
    private val ports: IntRange = 8765..8774,
    private val onlyHomeClients: Boolean = true,
    private val now: () -> Instant = Instant::now,
) {
    private val state = MutableStateFlow(HostStatus())
    private val inFlight = AtomicInteger(0)
    private var engine: EmbeddedServer<*, *>? = null
    private val mcp = McpHandler(tools, version) { name, ok -> record(name, ok) }

    val status: StateFlow<HostStatus> get() = state

    /** Starts listening. Returns false (and sets [HostStatus.error]) when it cannot. */
    @Synchronized
    fun start(): Boolean {
        if (engine != null) return true
        val host = bindAddress()
        if (host == null) {
            state.value = HostStatus(error = "No home Wi-Fi connection. Connect the phone to the network and try again.")
            return false
        }
        var lastError: Exception? = null
        for (port in ports) {
            val server = embeddedServer(CIO, port = port, host = host, module = { routes() })
            try {
                server.start(wait = false)
                engine = server
                state.value = HostStatus(running = true, address = "$host:$port")
                return true
            } catch (e: Exception) {
                lastError = e
                runCatching { server.stop(0, 0) }
            }
        }
        state.value = HostStatus(error = "Could not start the server: ${lastError?.message ?: "port in use"}")
        return false
    }

    @Synchronized
    fun stop() {
        engine?.let { runCatching { it.stop(200, 1000) } }
        engine = null
        state.update { it.copy(running = false, busy = false, address = null) }
    }

    private fun record(tool: String, ok: Boolean) = state.update {
        it.copy(recent = (listOf(HostCall(now().toString(), tool, ok)) + it.recent).take(20))
    }

    private fun Application.routes() {
        routing {
            get("/") { handled(call) { call.respondText("Running Rhythms host server\n") } }
            get("/api/tools") {
                handled(call) {
                    val list = buildJsonArray {
                        for (t in tools.tools) add(buildJsonObject {
                            put("name", t.name); put("description", t.description); put("inputSchema", t.inputSchema); put("readOnly", t.readOnly)
                        })
                    }
                    json(call, HttpStatusCode.OK, list.toString())
                }
            }
            get("/api/plan.pdf") {
                handled(call) {
                    try {
                        val bytes = tools.planPdf(call.request.queryParameters["from"], call.request.queryParameters["to"])
                        record("export_plan_pdf", true)
                        call.response.header("Content-Disposition", "attachment; filename=\"running-rhythms-plan.pdf\"")
                        call.respondBytes(bytes, ContentType.Application.Pdf)
                    } catch (e: ToolException) {
                        record("export_plan_pdf", false)
                        json(call, HttpStatusCode.UnprocessableEntity, error(e.message ?: "Error"))
                    } catch (e: Exception) {
                        record("export_plan_pdf", false)
                        json(call, HttpStatusCode.InternalServerError, error(e.message ?: "Error in the app"))
                    }
                }
            }
            get("/api/backup") {
                handled(call) {
                    try {
                        val text = tools.backup()
                        record("export_backup", true)
                        call.response.header("Content-Disposition", "attachment; filename=\"running-rhythms-backup.json\"")
                        json(call, HttpStatusCode.OK, text)
                    } catch (e: Exception) {
                        record("export_backup", false)
                        json(call, HttpStatusCode.InternalServerError, error(e.message ?: "Error in the app"))
                    }
                }
            }
            post("/api/tools/{name}") {
                handled(call) {
                    val name = call.parameters["name"].orEmpty()
                    val text = utf8Body(call)
                    val args = try {
                        if (text.isBlank()) JsonObject(emptyMap()) else HostJson.parseToJsonElement(text) as? JsonObject
                    } catch (e: Exception) {
                        null
                    }
                    if (args == null) {
                        json(call, HttpStatusCode.BadRequest, error("The body must be a JSON object"))
                    } else try {
                        val out = tools.call(name, args)
                        record(name, true)
                        json(call, HttpStatusCode.OK, out.toString())
                    } catch (e: ToolException) {
                        record(name, false)
                        json(call, HttpStatusCode.UnprocessableEntity, error(e.message ?: "Error"))
                    } catch (e: Exception) {
                        record(name, false)
                        json(call, HttpStatusCode.InternalServerError, error(e.message ?: "Error in the app"))
                    }
                }
            }
            post("/mcp") {
                handled(call) {
                    val reply = mcp.handle(utf8Body(call))
                    if (reply == null) call.respondText("", status = HttpStatusCode.Accepted)
                    else json(call, HttpStatusCode.OK, reply)
                }
            }
            // This server never streams, so there is no event stream to open.
            get("/mcp") { handled(call) { call.respondText("", status = HttpStatusCode.MethodNotAllowed) } }
        }
    }

    /** Checks the caller, counts the request and shows the spinner state while [block] runs. */
    private suspend fun handled(call: RoutingCall, block: suspend () -> Unit) {
        val remote = call.request.local.remoteAddress
        if (onlyHomeClients && !Network.isHomeAddress(remote)) {
            return json(call, HttpStatusCode.Forbidden, error("Home network only"))
        }
        if (!tokenOk(call.request.header("Authorization"))) {
            call.response.header("WWW-Authenticate", "Bearer")
            return json(call, HttpStatusCode.Unauthorized, error("Missing or wrong token"))
        }
        inFlight.incrementAndGet()
        state.update { it.copy(busy = true, requests = it.requests + 1, lastRequestAt = now().toString()) }
        try {
            block()
        } finally {
            if (inFlight.decrementAndGet() == 0) state.update { it.copy(busy = false) }
        }
    }

    private fun tokenOk(header: String?): Boolean {
        val given = header?.removePrefix("Bearer ")?.trim() ?: return false
        return MessageDigest.isEqual(given.toByteArray(), token.toByteArray())
    }

    private fun error(message: String) = buildJsonObject { put("error", message) }.toString()

    private suspend fun json(call: RoutingCall, status: HttpStatusCode, body: String) =
        call.respondText(body, ContentType.Application.Json.withCharset(Charsets.UTF_8), status)

    companion object {
        /** A random token for the Authorization header: "rr_" and 24 hex characters. */
        fun newToken(): String {
            val bytes = ByteArray(12).also { SecureRandom().nextBytes(it) }
            return "rr_" + bytes.joinToString("") { "%02x".format(it) }
        }
    }
}

/** The request body as UTF-8, whatever charset the client declared (or didn't): non-ASCII text stays intact. */
private suspend fun utf8Body(call: RoutingCall): String = call.receive<ByteArray>().decodeToString()
