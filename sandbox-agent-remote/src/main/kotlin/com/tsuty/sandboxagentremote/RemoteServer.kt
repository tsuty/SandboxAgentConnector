package com.tsuty.sandboxagentremote

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.logger
import com.sun.net.httpserver.Headers
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.tsuty.sandboxagent.remote.RemoteControlSession
import com.tsuty.sandboxagent.remote.RemoteProject
import com.tsuty.sandboxagent.remote.RemoteResult
import com.tsuty.sandboxagent.remote.RemoteSubscriptionEnd
import com.tsuty.sandboxagent.remote.RemoteTab
import com.tsuty.sandboxagent.remote.RemoteTabRef
import com.tsuty.sandboxagent.remote.RemoteTranscriptListener
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * Asks the user at the IDE whether [device] may operate the chats; blocks until they answer or
 * [deadline] (epoch milliseconds) passes, which counts as a refusal.
 */
fun interface Approver {
    fun approve(device: PairedDevice, deadline: Long): Boolean
}

/**
 * The HTTP server a phone talks to (docs/development/REMOTE_COMPANION.md §6): it listens on one
 * address of one interface only, checks every request (§6.1), and turns the endpoints (§6.2) into
 * calls of the Remote Control API session [api].
 *
 * [onActivity] is called for what the user does on the phone (pairing, loading the page, opening
 * a chat, a prompt, `Stop`, an answer), not for the lists or an open stream: §8 stops the server
 * after an hour without it.
 */
class RemoteServer(
    private val address: ListenAddress,
    private val api: RemoteControlSession,
    private val pairing: Pairing,
    private val approver: Approver,
    private val onActivity: () -> Unit = {},
    /** A device was paired (after [approver] allowed it). */
    private val onPaired: (PairedDevice) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val keepAliveMs: Long = KEEP_ALIVE_MS,
) : Disposable {

    private val server: HttpServer = HttpServer.create(InetSocketAddress(address.address, 0), 0)
    private val executor: ExecutorService = Executors.newFixedThreadPool(HANDLER_THREADS, daemonThreads("handler"))
    private val keepAlive: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(daemonThreads("keep-alive"))
    private val streams = CopyOnWriteArraySet<EventStream>()
    private val random = SecureRandom()

    @Volatile
    private var disposed = false

    /** The port picked for this run. */
    val port: Int get() = server.address.port

    /**
     * The name of the session cookie. Browsers keep cookies per host, not per port, so two IDEs on
     * the same computer (each with its own server) would overwrite each other's cookie under one
     * name; with the port in it, a phone stays paired with both.
     */
    val cookieName: String get() = "${COOKIE_PREFIX}_$port"

    /** What the phone puts in `Host` (§6.1), and the origin of its requests. */
    val authority: String get() = "${address.urlHost}:$port"

    /** Where the phone opens the page; the pairing token goes in the fragment. */
    fun pairingUrl(token: String): String = "http://$authority/pair#$token"

    init {
        server.executor = executor
        server.createContext("/") { exchange ->
            try {
                handle(exchange)
            } catch (e: IOException) {
                LOG.debug("Request failed: ${e.message}")
                exchange.close()
            } catch (e: Exception) {
                LOG.warn("Request failed", e)
                runCatching { respond(exchange, 500, error("internal")) }
                exchange.close()
            }
        }
        server.start()
        keepAlive.scheduleWithFixedDelay(
            { streams.forEach { it.comment("keep-alive") } },
            keepAliveMs,
            keepAliveMs,
            TimeUnit.MILLISECONDS,
        )
    }

    /** The tabs changed (the API said so): every open stream gets the tabs of its project. */
    fun tabsChanged() {
        if (disposed) return
        streams.forEach { stream ->
            // Stopping may shut the executor (or close the API session) in between: nothing to tell then.
            runCatching {
                executor.execute {
                    runCatching { stream.event("tabs", tabsJson(api.tabs(stream.projectId)).toString()) }
                }
            }
        }
    }

    /** The paired device lost its session (revoked, or another one was paired): its streams end. */
    fun disconnectStreams() {
        streams.forEach { it.close() }
    }

    override fun dispose() {
        disposed = true
        keepAlive.shutdownNow()
        disconnectStreams()
        server.stop(0)
        executor.shutdownNow()
    }

    // ---- requests ----

    private fun handle(exchange: HttpExchange) {
        exchange.requestBody.use { body ->
            if (exchange.requestHeaders.getFirst("Host") != authority) {
                return respond(exchange, 421, error("wrong host"))
            }
            val path = exchange.requestURI.rawPath
            val method = exchange.requestMethod
            if (method == "POST" && exchange.requestHeaders.getFirst("Origin") != "http://$authority") {
                return respond(exchange, 403, error("wrong origin"))
            }
            when {
                path == "/" || path == "/pair" -> {
                    if (method != "GET") return respond(exchange, 405, error("method not allowed"))
                    onActivity()
                    respondPage(exchange)
                }
                path == "/api/pair" -> {
                    if (method != "POST") return respond(exchange, 405, error("method not allowed"))
                    pair(exchange, readJson(exchange, body) ?: return)
                }
                path.startsWith("/api/") -> {
                    if (!pairing.isSession(sessionCookie(exchange))) return respond(exchange, 401, error("not paired"))
                    api(exchange, path, method, body)
                }
                else -> respond(exchange, 404, error("not found"))
            }
        }
    }

    private fun api(exchange: HttpExchange, path: String, method: String, body: InputStream) {
        val expected = if (path in POST_PATHS) "POST" else "GET"
        if (path !in POST_PATHS && path !in GET_PATHS) return respond(exchange, 404, error("not found"))
        if (method != expected) return respond(exchange, 405, error("method not allowed"))
        when (path) {
            "/api/projects" -> respond(exchange, 200, projectsJson(api.projects()))
            "/api/tabs" -> {
                val project = query(exchange)["project"] ?: return respond(exchange, 400, error("project missing"))
                respond(exchange, 200, tabsJson(api.tabs(project)))
            }
            "/api/stream" -> stream(exchange)
            else -> {
                val request = readJson(exchange, body) ?: return
                val tab = tabRef(request) ?: return respond(exchange, 400, error("project or tab missing"))
                val call: () -> RemoteResult = when (path) {
                    "/api/prompt" -> {
                        val text = (request["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                            ?: return respond(exchange, 400, error("text missing"))
                        fun() = api.sendPrompt(tab, text)
                    }
                    "/api/stop" -> fun() = api.cancelTurn(tab)
                    else -> {
                        val action = request["action"] ?: return respond(exchange, 400, error("action missing"))
                        val json = (action as? JsonPrimitive)?.takeIf { it.isString }?.content ?: action.toString()
                        fun() = api.perform(tab, json)
                    }
                }
                onActivity()
                val result = call()
                respond(exchange, 200, resultJson(result))
            }
        }
    }

    // ---- pairing ----

    private fun pair(exchange: HttpExchange, request: JsonObject) {
        val token = (request["token"] as? JsonPrimitive)?.contentOrNull
        val deadline = token?.let { pairing.claim(it) } ?: return respond(exchange, 403, error("invalid token"))
        onActivity()
        val device = PairedDevice(
            userAgent = exchange.requestHeaders.getFirst("User-Agent").orEmpty().take(MAX_USER_AGENT),
            address = exchange.remoteAddress.address.hostAddress,
            pairedAt = clock(),
        )
        if (!approver.approve(device, deadline) || disposed) return respond(exchange, 403, error("not allowed"))
        // Approving this device disconnects the one paired before (§5).
        disconnectStreams()
        val cookie = pairing.approve(device)
        onPaired(device)
        exchange.responseHeaders.add("Set-Cookie", "$cookieName=$cookie; HttpOnly; SameSite=Strict; Path=/")
        respond(exchange, 200, buildJsonObject { put("paired", true) })
    }

    // ---- the stream ----

    private fun stream(exchange: HttpExchange) {
        val query = query(exchange)
        val project = query["project"]
        val tab = query["tab"]?.toIntOrNull()
        if (project == null || tab == null) return respond(exchange, 400, error("project or tab missing"))
        val ref = RemoteTabRef(project, tab)
        if (api.tabs(project).none { it.ref == ref }) return respond(exchange, 404, error("no such tab"))
        onActivity()
        exchange.responseHeaders.apply {
            securityHeaders(this)
            set("Content-Type", "text/event-stream; charset=utf-8")
        }
        exchange.sendResponseHeaders(200, 0)
        val stream = EventStream(exchange, project)
        streams.add(stream)
        if (disposed) return stream.close()
        val subscription = api.subscribe(ref, object : RemoteTranscriptListener {
            override fun onEvents(json: String) {
                stream.event("transcript", json)
            }

            override fun onClosed(reason: RemoteSubscriptionEnd) {
                stream.event("closed", buildJsonObject { put("reason", reason.name) }.toString())
                stream.close()
            }
        })
        if (subscription == null) {
            stream.event("closed", buildJsonObject { put("reason", "TAB_CLOSED") }.toString())
            stream.close()
        } else {
            stream.subscription = subscription
            if (stream.closed) subscription.dispose()
        }
    }

    /** One Server-Sent Events response; it stays open after the handler returns. */
    private inner class EventStream(private val exchange: HttpExchange, val projectId: String) {
        @Volatile
        var subscription: Disposable? = null

        @Volatile
        var closed = false
            private set

        fun event(name: String, data: String) = write(buildString {
            append("event: ").append(name).append('\n')
            data.lineSequence().forEach { append("data: ").append(it).append('\n') }
            append('\n')
        })

        fun comment(text: String) = write(": $text\n\n")

        @Synchronized
        private fun write(text: String) {
            if (closed) return
            try {
                exchange.responseBody.write(text.toByteArray(Charsets.UTF_8))
                exchange.responseBody.flush()
            } catch (_: IOException) {
                close()
            }
        }

        fun close() {
            synchronized(this) {
                if (closed) return
                closed = true
            }
            streams.remove(this)
            subscription?.dispose()
            runCatching { exchange.close() }
        }
    }

    // ---- helpers ----

    private fun respondPage(exchange: HttpExchange) {
        val nonce = Base64.getEncoder().encodeToString(ByteArray(NONCE_BYTES).also(random::nextBytes))
        exchange.responseHeaders.apply {
            set("Content-Security-Policy", PhonePage.contentSecurityPolicy(nonce))
            set("X-Frame-Options", "DENY")
        }
        respond(exchange, 200, PhonePage.html(nonce, api.transcriptAssets()), "text/html; charset=utf-8")
    }

    private fun respond(exchange: HttpExchange, status: Int, json: JsonElement) =
        respond(exchange, status, json.toString(), "application/json; charset=utf-8")

    private fun respond(exchange: HttpExchange, status: Int, body: String, contentType: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.apply {
            securityHeaders(this)
            set("Content-Type", contentType)
        }
        exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) } else exchange.close()
    }

    private fun securityHeaders(headers: Headers) {
        headers.set("Cache-Control", "no-store")
        headers.set("X-Content-Type-Options", "nosniff")
        headers.set("Referrer-Policy", "no-referrer")
    }

    /** The JSON object of a `POST`, at most [MAX_BODY_BYTES]; `null` after answering a bad one. */
    private fun readJson(exchange: HttpExchange, body: InputStream): JsonObject? {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = body.read(buffer)
            if (read < 0) break
            bytes.write(buffer, 0, read)
            if (bytes.size() > MAX_BODY_BYTES) {
                respond(exchange, 413, error("too large"))
                return null
            }
        }
        val parsed = runCatching { Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) }.getOrNull()
        if (parsed !is JsonObject) {
            respond(exchange, 400, error("not a JSON object"))
            return null
        }
        return parsed
    }

    private fun tabRef(request: JsonObject): RemoteTabRef? {
        val project = (request["project"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val tab = (request["tab"] as? JsonPrimitive)?.intOrNull ?: return null
        return RemoteTabRef(project, tab)
    }

    /** The query parameters; a malformed one is left out (and the request then misses it). */
    private fun query(exchange: HttpExchange): Map<String, String> =
        exchange.requestURI.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.mapNotNull { pair ->
            runCatching {
                URLDecoder.decode(pair.substringBefore('='), Charsets.UTF_8) to
                    URLDecoder.decode(pair.substringAfter('=', ""), Charsets.UTF_8)
            }.getOrNull()
        }.toMap()

    private fun sessionCookie(exchange: HttpExchange): String? =
        exchange.requestHeaders["Cookie"].orEmpty()
            .flatMap { it.split(';') }
            .map { it.trim() }
            .firstOrNull { it.startsWith("$cookieName=") }
            ?.substringAfter('=')

    private fun daemonThreads(name: String): ThreadFactory {
        val count = AtomicInteger()
        return ThreadFactory { runnable ->
            Thread(runnable, "Sandbox Agent Remote $name ${count.incrementAndGet()}").apply { isDaemon = true }
        }
    }

    companion object {
        private val LOG = logger<RemoteServer>()

        const val COOKIE_PREFIX = "sandbox_agent_remote"
        const val MAX_BODY_BYTES = 256 * 1024
        const val KEEP_ALIVE_MS = 20_000L
        private const val HANDLER_THREADS = 8
        private const val NONCE_BYTES = 18
        private const val MAX_USER_AGENT = 300

        private val GET_PATHS = setOf("/api/projects", "/api/tabs", "/api/stream")
        private val POST_PATHS = setOf("/api/prompt", "/api/stop", "/api/action")

        private fun error(message: String) = buildJsonObject { put("error", message) }

        fun projectsJson(projects: List<RemoteProject>) = buildJsonObject {
            put("projects", buildJsonArray {
                projects.forEach { project ->
                    add(buildJsonObject {
                        put("id", project.id)
                        put("name", project.name)
                        put("hasConnectedTab", project.hasConnectedTab)
                    })
                }
            })
        }

        fun tabsJson(tabs: List<RemoteTab>) = buildJsonObject {
            put("tabs", buildJsonArray {
                tabs.forEach { tab ->
                    add(buildJsonObject {
                        put("project", tab.ref.projectId)
                        put("tab", tab.ref.tabId)
                        put("title", tab.title)
                        put("agentName", tab.agentName)
                        put("state", tab.state.name)
                        put("turnRunning", tab.turnRunning)
                        put("awaitingAnswer", tab.awaitingAnswer)
                    })
                }
            })
        }

        fun resultJson(result: RemoteResult) = buildJsonObject { put("result", result.name) }
    }
}
