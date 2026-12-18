package com.tsuty.sandboxagentremote

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.tsuty.sandboxagent.remote.RemoteControlSession
import com.tsuty.sandboxagent.remote.RemoteProject
import com.tsuty.sandboxagent.remote.RemoteResult
import com.tsuty.sandboxagent.remote.RemoteSubscriptionEnd
import com.tsuty.sandboxagent.remote.RemoteTab
import com.tsuty.sandboxagent.remote.RemoteTabRef
import com.tsuty.sandboxagent.remote.RemoteTabState
import com.tsuty.sandboxagent.remote.RemoteTranscriptAssets
import com.tsuty.sandboxagent.remote.RemoteTranscriptListener
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The server driven through HTTP, against a fake Remote Control API session. */
class RemoteServerTest {

    private val api = FakeSession()
    private val pairing = Pairing()
    private val activity = CopyOnWriteArrayList<String>()
    private val approvals = CopyOnWriteArrayList<PairedDevice>()

    @Volatile
    private var approve = true

    private val server = RemoteServer(
        address = ListenAddress("lo", "loopback", InetAddress.getLoopbackAddress()),
        api = api,
        pairing = pairing,
        approver = { device, _ -> approvals.add(device); approve },
        onActivity = { activity.add("activity") },
        keepAliveMs = 200,
    )

    private val host get() = server.authority
    private val origin get() = "http://${server.authority}"

    @AfterTest
    fun tearDown() = Disposer.dispose(server)

    // ---- §6.1 ----

    @Test
    fun `a request for another host is refused`() {
        assertEquals(421, get("/", host = "evil.example:${server.port}").status)
        assertEquals(421, get("/api/projects", host = "localhost:${server.port}").status)
    }

    @Test
    fun `the page comes with its policy and a fresh nonce`() {
        val first = get("/")
        assertEquals(200, first.status)
        val policy = first.header("content-security-policy")
        assertNotNull(policy)
        assertTrue("connect-src 'self'" in policy && "frame-ancestors 'none'" in policy)
        val nonce = Regex("'nonce-([^']+)'").find(policy)!!.groupValues[1]
        assertTrue("nonce=\"$nonce\"" in first.body)
        assertEquals("DENY", first.header("x-frame-options"))
        assertEquals("no-store", first.header("cache-control"))
        assertEquals("nosniff", first.header("x-content-type-options"))
        assertEquals("no-referrer", first.header("referrer-policy"))
        val second = get("/pair")
        assertTrue(nonce !in second.header("content-security-policy")!!)
    }

    @Test
    fun `the API needs the session cookie`() {
        assertEquals(401, get("/api/projects").status)
        assertEquals(401, get("/api/projects", cookie = "not-the-session").status)
        assertEquals(401, post("/api/stop", """{"project":"p1","tab":1}""").status)
    }

    @Test
    fun `a change needs the origin of the server`() {
        val cookie = pair()
        assertEquals(403, post("/api/stop", """{"project":"p1","tab":1}""", cookie = cookie, origin = null).status)
        assertEquals(403, post("/api/stop", """{"project":"p1","tab":1}""", cookie = cookie, origin = "http://evil.example").status)
        assertEquals(403, post("/api/pair", """{"token":"x"}""", origin = null).status)
        assertTrue(api.stops.isEmpty())
    }

    @Test
    fun `bodies are JSON objects of limited size`() {
        val cookie = pair()
        assertEquals(400, post("/api/prompt", "not json", cookie = cookie).status)
        assertEquals(400, post("/api/prompt", "[1]", cookie = cookie).status)
        val large = """{"project":"p1","tab":1,"text":"${"a".repeat(RemoteServer.MAX_BODY_BYTES)}"}"""
        assertEquals(413, post("/api/prompt", large, cookie = cookie).status)
        assertTrue(api.prompts.isEmpty())
    }

    @Test
    fun `unknown paths and methods`() {
        val cookie = pair()
        assertEquals(404, get("/favicon.ico").status)
        assertEquals(404, get("/api/files", cookie = cookie).status)
        assertEquals(405, post("/api/projects", "{}", cookie = cookie).status)
        assertEquals(405, get("/api/prompt", cookie = cookie).status)
    }

    // ---- pairing ----

    @Test
    fun `pairing with the token of the QR code, approved at the IDE`() {
        val token = pairing.newToken()
        assertEquals("http://$host/pair#${token.value}", server.pairingUrl(token.value))
        val response = post("/api/pair", """{"token":"${token.value}"}""", userAgent = "Test Phone")
        assertEquals(200, response.status)
        val setCookie = response.header("set-cookie")!!
        assertTrue(setCookie.startsWith("${RemoteServer.COOKIE_PREFIX}_${server.port}="))
        assertTrue("HttpOnly" in setCookie && "SameSite=Strict" in setCookie && "Path=/" in setCookie)
        assertEquals("Test Phone", approvals.single().userAgent)
        assertEquals("Test Phone", pairing.device?.userAgent)

        val cookie = setCookie.substringBefore(';').substringAfter('=')
        assertEquals(200, get("/api/projects", cookie = cookie).status)
        assertEquals(403, post("/api/pair", """{"token":"${token.value}"}""").status, "the token is used up")
    }

    @Test
    fun `a phone stays paired with two IDEs on the same computer`() {
        // Another IDE: its own server on the same address, its own pairing.
        val otherPairing = Pairing()
        val other = RemoteServer(
            address = ListenAddress("lo", "loopback", InetAddress.getLoopbackAddress()),
            api = FakeSession(),
            pairing = otherPairing,
            approver = { _, _ -> true },
        )
        try {
            assertTrue(server.cookieName != other.cookieName)
            val mine = pair()
            val theirs = pair(to = other, with = otherPairing)
            // The browser keeps both cookies for the host and sends both to either port.
            val both = "${server.cookieName}=$mine; ${other.cookieName}=$theirs"
            assertEquals(200, get("/api/projects", cookies = both).status)
            assertEquals(200, get("/api/projects", host = other.authority, to = other, cookies = both).status)
            // One server's cookie under the other's name is still refused.
            assertEquals(401, get("/api/projects", cookies = "${server.cookieName}=$theirs").status)
        } finally {
            Disposer.dispose(other)
        }
    }

    @Test
    fun `a wrong token is refused without asking`() {
        pairing.newToken()
        assertEquals(403, post("/api/pair", """{"token":"guess"}""").status)
        assertEquals(403, post("/api/pair", """{}""").status)
        assertTrue(approvals.isEmpty())
    }

    @Test
    fun `a refusal at the IDE uses up the token`() {
        approve = false
        val token = pairing.newToken()
        assertEquals(403, post("/api/pair", """{"token":"${token.value}"}""").status)
        assertNull(pairing.device)
        approve = true
        assertEquals(403, post("/api/pair", """{"token":"${token.value}"}""").status)
    }

    @Test
    fun `pairing another device disconnects the first`() {
        val first = pair()
        val stream = openStream(first)
        assertEquals("transcript", stream.next()?.name)
        val second = pair()
        assertEquals(401, get("/api/projects", cookie = first).status)
        assertEquals(200, get("/api/projects", cookie = second).status)
        assertTrue(stream.ended(), "the stream of the first device ends")
        stream.close()
    }

    // ---- §6.2 ----

    @Test
    fun `projects and tabs`() {
        val cookie = pair()
        assertEquals(
            """{"projects":[{"id":"p1","name":"Project","hasConnectedTab":true}]}""",
            get("/api/projects", cookie = cookie).body,
        )
        assertEquals(
            """{"tabs":[{"project":"p1","tab":1,"title":"Chat","agentName":"Agent","state":"READY",""" +
                """"turnRunning":false,"awaitingAnswer":true}]}""",
            get("/api/tabs?project=p1", cookie = cookie).body,
        )
        assertEquals("""{"tabs":[]}""", get("/api/tabs?project=nope", cookie = cookie).body)
        assertEquals(400, get("/api/tabs", cookie = cookie).status)
    }

    @Test
    fun `prompt, stop and an answer go to the API`() {
        val cookie = pair()
        activity.clear()
        val prompt = post("/api/prompt", """{"project":"p1","tab":1,"text":"hello\nworld"}""", cookie = cookie)
        assertEquals("""{"result":"DONE"}""", prompt.body)
        assertEquals(RemoteTabRef("p1", 1) to "hello\nworld", api.prompts.single())

        assertEquals("""{"result":"NO_TURN"}""", post("/api/stop", """{"project":"p1","tab":1}""", cookie = cookie).body)
        assertEquals(RemoteTabRef("p1", 1), api.stops.single())

        val action = """{"type":"permission","requestId":"7","optionId":"allow"}"""
        post("/api/action", """{"project":"p1","tab":1,"action":$action}""", cookie = cookie)
        post("/api/action", """{"project":"p1","tab":1,"action":${quoted(action)}}""", cookie = cookie)
        assertEquals(listOf(action, action), api.actions)

        assertEquals(400, post("/api/stop", """{"project":"p1"}""", cookie = cookie).status)
        assertEquals(400, post("/api/prompt", """{"project":"p1","tab":1}""", cookie = cookie).status)
        assertEquals(3 + 1, activity.size, "prompt, stop and the two answers; not the refused ones")
    }

    @Test
    fun `the lists do not count as activity`() {
        val cookie = pair()
        activity.clear()
        get("/api/projects", cookie = cookie)
        get("/api/tabs?project=p1", cookie = cookie)
        assertTrue(activity.isEmpty())
    }

    @Test
    fun `a stream carries the transcript, the tabs and its end`() {
        val cookie = pair()
        val stream = openStream(cookie)
        assertEquals("text/event-stream; charset=utf-8", stream.contentType)
        assertEquals(SseEvent("transcript", """[{"type":"reset"}]"""), stream.next())

        api.listener!!.onEvents("""[{"type":"text","text":"a\nb"}]""")
        assertEquals(SseEvent("transcript", """[{"type":"text","text":"a\nb"}]"""), stream.next())

        server.tabsChanged()
        assertEquals("tabs", stream.next()?.name)

        api.listener!!.onClosed(RemoteSubscriptionEnd.FELL_BEHIND)
        assertEquals(SseEvent("closed", """{"reason":"FELL_BEHIND"}"""), stream.next())
        assertTrue(stream.ended())
        assertTrue(api.unsubscribed.await(5, TimeUnit.SECONDS))
        stream.close()
    }

    @Test
    fun `a stream keeps the connection alive and ends with the server`() {
        val cookie = pair()
        val stream = openStream(cookie)
        stream.next()
        assertTrue(stream.sawComment(), "a keep-alive comment")
        Disposer.dispose(server)
        assertTrue(stream.ended())
        assertTrue(api.unsubscribed.await(5, TimeUnit.SECONDS))
        stream.close()
    }

    @Test
    fun `a stream of an unknown tab`() {
        val cookie = pair()
        assertEquals(404, get("/api/stream?project=p1&tab=9", cookie = cookie).status)
        assertEquals(400, get("/api/stream?project=p1", cookie = cookie).status)
        assertEquals(400, get("/api/stream?project=%zz&tab=1", cookie = cookie).status, "a malformed parameter")
    }

    // ---- the client ----

    private fun pair(to: RemoteServer = server, with: Pairing = pairing): String {
        val token = with.newToken()
        val response = post("/api/pair", """{"token":"${token.value}"}""", to = to)
        assertEquals(200, response.status)
        return response.header("set-cookie")!!.substringBefore(';').substringAfter('=')
    }

    private fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private data class Response(val status: Int, val headers: Map<String, String>, val body: String) {
        fun header(name: String) = headers[name]
    }

    /** [cookies]: the whole `Cookie` header, for a phone that carries the cookies of several servers. */
    private fun get(
        path: String,
        host: String = this.host,
        cookie: String? = null,
        to: RemoteServer = server,
        cookies: String? = null,
    ) = exchange(to, "GET", path, host, cookies ?: cookie?.let { "other=1; ${to.cookieName}=$it" }, origin = null, userAgent = null, body = null)

    private fun post(
        path: String,
        body: String,
        cookie: String? = null,
        origin: String? = this.origin,
        userAgent: String? = null,
        to: RemoteServer = server,
    ) = exchange(
        to, "POST", path, to.authority, cookie?.let { "other=1; ${to.cookieName}=$it" },
        if (to === server) origin else origin?.let { "http://${to.authority}" }, userAgent, body,
    )

    private fun exchange(
        to: RemoteServer,
        method: String,
        path: String,
        host: String,
        cookieHeader: String?,
        origin: String?,
        userAgent: String?,
        body: String?,
    ): Response = Socket(InetAddress.getLoopbackAddress(), to.port).use { socket ->
        socket.soTimeout = 10_000
        socket.getOutputStream().write(request(method, path, host, cookieHeader, origin, userAgent, body))
        val input = socket.getInputStream()
        val (status, headers) = readHead(input)
        val length = headers["content-length"]?.toInt()
        val bytes = when {
            length != null -> input.readNBytes(length)
            headers["transfer-encoding"] == "chunked" -> readChunked(input)
            else -> input.readAllBytes()
        }
        Response(status, headers, bytes.toString(Charsets.UTF_8))
    }

    private fun request(
        method: String,
        path: String,
        host: String,
        cookieHeader: String?,
        origin: String?,
        userAgent: String?,
        body: String?,
    ): ByteArray {
        val bytes = body?.toByteArray(Charsets.UTF_8)
        val head = buildString {
            append("$method $path HTTP/1.1\r\nHost: $host\r\nConnection: close\r\n")
            cookieHeader?.let { append("Cookie: $it\r\n") }
            origin?.let { append("Origin: $it\r\n") }
            userAgent?.let { append("User-Agent: $it\r\n") }
            bytes?.let { append("Content-Type: application/json\r\nContent-Length: ${it.size}\r\n") }
            append("\r\n")
        }
        return head.toByteArray(Charsets.UTF_8) + (bytes ?: ByteArray(0))
    }

    private fun readHead(input: InputStream): Pair<Int, Map<String, String>> {
        val lines = generateSequence { readLine(input) }.takeWhile { it.isNotEmpty() }.toList()
        val status = lines.first().split(' ')[1].toInt()
        val headers = lines.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        return status to headers
    }

    private fun readLine(input: InputStream): String? {
        val line = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (line.size() == 0) null else line.toString(Charsets.UTF_8)
            if (b == '\n'.code) return line.toString(Charsets.UTF_8).removeSuffix("\r")
            line.write(b)
        }
    }

    private fun readChunked(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val chunk = readChunk(input) ?: break
            out.write(chunk)
        }
        return out.toByteArray()
    }

    /** The next chunk of a chunked body; `null` at its end. */
    private fun readChunk(input: InputStream): ByteArray? {
        val size = readLine(input)?.substringBefore(';')?.trim()?.toIntOrNull(16) ?: return null
        if (size == 0) return null
        val chunk = input.readNBytes(size)
        readLine(input)
        return chunk
    }

    private data class SseEvent(val name: String, val data: String)

    private fun openStream(cookie: String): Stream {
        val socket = Socket(InetAddress.getLoopbackAddress(), server.port)
        socket.soTimeout = 5_000
        socket.getOutputStream().write(request("GET", "/api/stream?project=p1&tab=1", host, "${server.cookieName}=$cookie", null, null, null))
        val (status, headers) = readHead(socket.getInputStream())
        assertEquals(200, status)
        return Stream(socket, headers["content-type"])
    }

    private inner class Stream(private val socket: Socket, val contentType: String?) {
        private val buffer = StringBuilder()
        private var comments = 0
        private var end = false

        /** The next event, skipping comments; `null` when the stream ended. */
        fun next(): SseEvent? {
            while (true) {
                when (val block = nextBlock()) {
                    null -> return null
                    is SseEvent -> return block
                    else -> Unit
                }
            }
        }

        /** Whether a comment (the keep-alive) comes before the stream ends; events are dropped. */
        fun sawComment(): Boolean {
            while (comments == 0) nextBlock() ?: return false
            return true
        }

        /** Whether the server ended the stream (events still buffered are dropped). */
        fun ended(): Boolean {
            while (true) nextBlock() ?: break
            return end
        }

        fun close() = socket.close()

        /** An [SseEvent], [Unit] for a comment, `null` at the end. */
        private fun nextBlock(): Any? {
            while (true) {
                val blank = buffer.indexOf("\n\n")
                if (blank >= 0) {
                    val block = buffer.substring(0, blank)
                    buffer.delete(0, blank + 2)
                    if (block.startsWith(":")) {
                        comments++
                        return Unit
                    }
                    val lines = block.lines()
                    val name = lines.first { it.startsWith("event: ") }.removePrefix("event: ")
                    val data = lines.filter { it.startsWith("data: ") }.joinToString("\n") { it.removePrefix("data: ") }
                    return SseEvent(name, data)
                }
                if (end) return null
                val chunk = runCatching { readChunk(socket.getInputStream()) }.getOrNull()
                if (chunk == null) end = true else buffer.append(chunk.toString(Charsets.UTF_8))
            }
        }
    }

    private class FakeSession : RemoteControlSession {
        val prompts = CopyOnWriteArrayList<Pair<RemoteTabRef, String>>()
        val stops = CopyOnWriteArrayList<RemoteTabRef>()
        val actions = CopyOnWriteArrayList<String>()
        val unsubscribed = CountDownLatch(1)

        @Volatile
        var listener: RemoteTranscriptListener? = null

        private val tab = RemoteTab(RemoteTabRef("p1", 1), "Chat", "Agent", RemoteTabState.READY, false, true)

        override fun projects() = listOf(RemoteProject("p1", "Project", hasConnectedTab = true))

        override fun tabs(projectId: String) = if (projectId == "p1") listOf(tab) else emptyList()

        override fun subscribe(tab: RemoteTabRef, listener: RemoteTranscriptListener): Disposable? {
            if (tab != this.tab.ref) return null
            this.listener = listener
            listener.onEvents("""[{"type":"reset"}]""")
            return Disposable { unsubscribed.countDown() }
        }

        override fun sendPrompt(tab: RemoteTabRef, text: String): RemoteResult {
            prompts.add(tab to text)
            return RemoteResult.DONE
        }

        override fun cancelTurn(tab: RemoteTabRef): RemoteResult {
            stops.add(tab)
            return RemoteResult.NO_TURN
        }

        override fun perform(tab: RemoteTabRef, actionJson: String): RemoteResult {
            actions.add(actionJson)
            return RemoteResult.DONE
        }

        override fun transcriptAssets() = RemoteTranscriptAssets(1, "", "", "")

        override fun dispose() = Unit
    }
}
