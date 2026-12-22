package com.claude.remote.core.hub

import com.claude.remote.core.ui.components.ConnectionState
import kotlinx.coroutines.runBlocking
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class HubClientTest {
    private class FakeStore : HubStore {
        override var url = ""
        override var username = ""
        override var session = ""
    }

    private val store = FakeStore()
    private val server = MockWebServer()
    private lateinit var hub: HubClient

    @Before fun setUp() {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
        server.start()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        store.url = "https://localhost:${server.port}"
        store.session = "s1"
        hub = HubClient(
            store, HubClient.defaultHttp().newBuilder()
                .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
        )
    }

    @After fun tearDown() = server.shutdown()

    private fun reply(body: String, code: Int = 200) =
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    @Test fun `address keeps only an https origin`() {
        assertEquals("https://nas.example:9487/", HubClient.hubBase(" nas.example:9487 ").toString())
        assertEquals("https://nas.example/", HubClient.hubBase("https://nas.example/devices?x=1").toString())
        assertNull(HubClient.hubBase("http://nas.example"))
        assertNull(HubClient.hubBase(""))
    }

    @Test fun `sign in keeps the cookie, not the password`() = runBlocking {
        store.session = ""
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/")
            .setHeader("Set-Cookie", "webmux_session=abc; HttpOnly; Secure; Path=/"))
        hub.signIn(store.url, "leo ", "p&w", "123 456")
        val sent = server.takeRequest()
        assertEquals("username=leo&password=p%26w&code=123456", sent.body.readUtf8())
        assertNull(sent.getHeader("Origin"))
        assertEquals("abc", store.session)
        assertTrue(hub.signedIn.value)
        assertEquals("the redirect must not be followed", 1, server.requestCount)
    }

    @Test fun `wrong password leaves the old address alone`() {
        val before = store.url
        reply("<html>Invalid</html>")
        assertThrows(HubException::class.java) {
            runBlocking { hub.signIn("localhost:${server.port}/x", "leo", "no", "") }
        }
        assertEquals(before, store.url)
        assertEquals("s1", store.session)
    }

    @Test fun `sessions carry their device and survive nulls`() = runBlocking {
        reply("""[{"name":"mac-mini/webmux","cwd":"github.com/L/webmux","claude_name":"多裝置",
            "claude_status":"busy","branch":null,"device":"mac-mini","device_name":"Mac mini","online":true},
            {"name":"air/webmux","cwd":"github.com/L/webmux","claude_name":"","claude_status":"",
            "branch":"main","device":"air","device_name":"Air","online":false}]""")
        val groups = hub.sessions().groupedByProject()
        assertEquals("webmux_session=s1", server.takeRequest().getHeader("Cookie"))
        assertEquals(listOf("webmux"), groups.map { it.name })
        assertEquals(listOf("多裝置", "webmux"), groups[0].sessions.map { it.displayName })
        assertEquals(listOf("Mac mini · busy", "Air · offline · main"), groups[0].sessions.map { it.detail })
        assertEquals(ConnectionState.CONNECTED, hub.connectionState.value)
    }

    @Test fun `an expired session asks to sign in again`() {
        reply("""{"error":"unauthorized"}""", 401)
        assertThrows(SignInRequired::class.java) { runBlocking { hub.devices() } }
        assertFalse(hub.signedIn.value)
        assertThrows(SignInRequired::class.java) { runBlocking { hub.devices() } }
        assertEquals("no request without a session", 1, server.requestCount)
    }

    @Test fun `closing a busy session needs a second yes`() = runBlocking {
        reply("""{"ok":false,"busy":true,"error":"busy"}""")
        assertThrows(SessionBusy::class.java) { runBlocking { hub.closeSession("a/x", false) } }
        reply("""{"ok":true}""")
        hub.closeSession("a/x", true)
        server.takeRequest()
        assertEquals("""{"session":"a/x","force":true}""", server.takeRequest().body.readUtf8())
    }

    @Test fun `the hub's own reason is shown`() {
        reply("""{"ok":false,"error":"that device is offline"}""", 502)
        val e = assertThrows(HubException::class.java) {
            runBlocking { hub.createSession("k", "air", true) }
        }
        assertEquals("that device is offline", e.message)
    }

    @Test fun `upload goes to the session's device`() = runBlocking {
        reply("""{"ok":true,"paths":["/up/圖.png"]}""")
        assertEquals("/up/圖.png", hub.upload("air/webmux", "圖.png", ByteArray(9).toRequestBody()))
        assertEquals("/api/upload?device=air", server.takeRequest().path)
    }

    @Test fun `terminal passes bytes both ways and reports why it ended`() = runBlocking {
        val atServer = LinkedBlockingQueue<String>()
        val atPhone = LinkedBlockingQueue<Any>()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("畫面".encodeUtf8())
            }
            override fun onMessage(webSocket: WebSocket, text: String) { atServer.add(text) }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                atServer.add(bytes.utf8())
                webSocket.close(4004, "device offline")
            }
        }))
        val term = hub.openTerminal("air/webmux", 80, 24, { atPhone.add(String(it)) }, { atPhone.add(it) })
        assertEquals("/ws/terminal?session=air/webmux&cols=80&rows=24", server.takeRequest().path?.replace("%2F", "/"))
        assertEquals("畫面", atPhone.poll(5, TimeUnit.SECONDS))
        term.resize(90, 30)
        term.leaveScrollback()
        term.send("你好xx".toByteArray(), 6)
        assertEquals("""{"type":"resize","cols":90,"rows":30}""", atServer.poll(5, TimeUnit.SECONDS))
        assertEquals("""{"type":"live"}""", atServer.poll(5, TimeUnit.SECONDS))
        assertEquals("你好", atServer.poll(5, TimeUnit.SECONDS))
        assertEquals(TerminalEnd("device offline", retry = false), atPhone.poll(5, TimeUnit.SECONDS))
    }

    @Test fun `a refused terminal means sign in`() {
        reply("""{"error":"unauthorized"}""", 401)
        assertThrows(SignInRequired::class.java) {
            runBlocking { hub.openTerminal("a/x", 80, 24, {}, {}) }
        }
    }
}
