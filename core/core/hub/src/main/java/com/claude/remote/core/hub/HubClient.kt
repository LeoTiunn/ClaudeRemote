package com.claude.remote.core.hub

import com.claude.remote.core.ui.components.ConnectionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The hub answered, and said no. */
open class HubException(message: String) : IOException(message)

/** No session, or it expired. */
class SignInRequired : HubException("Sign in to the hub")

/** Claude is still working in that session; closing it needs an explicit yes. */
class SessionBusy : HubException("Claude is still working")

/**
 * The app's only connection: the webmux hub on the NAS. The hub reaches the Macs, so
 * the app never needs to know where they are or how to get to them.
 */
@Singleton
class HubClient internal constructor(private val store: HubStore, private val http: OkHttpClient) {

    @Inject constructor(store: HubStore) : this(store, defaultHttp())

    private val slowHttp = http.newBuilder().readTimeout(10, TimeUnit.MINUTES)
        .writeTimeout(2, TimeUnit.MINUTES).build()
    // Pings find a dead mobile connection that TCP alone would leave hanging.
    private val socketHttp = http.newBuilder().pingInterval(15, TimeUnit.SECONDS).build()

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    /** Whether the hub answered the last request. */
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _signedIn = MutableStateFlow(store.session.isNotEmpty())
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    val url: String get() = store.url
    val username: String get() = store.username

    /** Session chosen in the list, for the terminal screen to open. */
    @Volatile var currentSession: String = ""

    suspend fun signIn(url: String, username: String, password: String, code: String) {
        val base = hubBase(url) ?: throw HubException("The address must start with https://")
        val request = Request.Builder().url(base.resolve("/login")!!)
            .post(
                FormBody.Builder().add("username", username.trim()).add("password", password)
                    .add("code", code.filter { it.isDigit() }).build()
            ).build()
        val cookie = send(http, request) { r ->
            when {
                r.code == 429 -> throw HubException("Too many attempts. Wait 5 minutes.")
                r.code == 403 -> throw HubException("The hub does not accept this network")
                r.code == 302 -> r.headers("Set-Cookie")
                    .firstOrNull { it.startsWith("$COOKIE=") }
                    ?.substringAfter('=')?.substringBefore(';')
                    ?: throw HubException("This address is not a webmux hub")
                r.code == 200 -> throw HubException("Wrong username, password or code")
                else -> throw HubException("Hub error ${r.code}")
            }
        }
        store.url = base.toString().trimEnd('/')
        store.username = username.trim()
        store.session = cookie
        _signedIn.value = true
    }

    fun signOut() {
        store.session = ""
        _signedIn.value = false
    }

    suspend fun devices(): List<HubDevice> = array(get("/api/devices")) {
        HubDevice(it.getString("id"), it.optString("name"), it.optBoolean("online"), it.optLong("last_seen"))
    }

    suspend fun sessions(): List<HubSession> = array(get("/api/sessions")) {
        HubSession(
            name = it.getString("name"),
            project = it.text("cwd"),
            claudeName = it.text("claude_name"),
            status = it.text("claude_status"),
            branch = it.text("branch"),
            device = it.text("device"),
            deviceName = it.text("device_name"),
            online = it.optBoolean("online")
        )
    }

    suspend fun projects(): List<HubProject> = array(get("/api/projects")) {
        HubProject(it.getString("path"), it.text("name"), it.text("device"), it.text("device_name"))
    }

    /** Opens [project] on [device]. [fresh] starts a new conversation; otherwise the
     *  latest one continues, or its session is reused if it is already running. */
    suspend fun createSession(project: String, device: String, fresh: Boolean): String {
        val body = JSONObject().put("directory", project).put("device", device).put("fresh", fresh)
        return checked(post("/api/sessions/create", body)).getString("name")
    }

    suspend fun closeSession(session: String, force: Boolean) {
        val res = post("/api/sessions/close", JSONObject().put("session", session).put("force", force))
        if (!res.optBoolean("ok") && res.optBoolean("busy")) throw SessionBusy()
        checked(res)
    }

    /** Sends a file to the Mac that runs [session]; returns its path there. */
    suspend fun upload(session: String, fileName: String, content: RequestBody): String {
        val url = path("/api/upload").newBuilder()
            .addQueryParameter("device", session.substringBefore('/')).build()
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("files", fileName, content).build()
        val res = checked(json(slowHttp, authed(url).post(body).build()))
        return res.getJSONArray("paths").getString(0)
    }

    /**
     * Attach to [session]. [onBytes] runs on the socket's reader thread and may block:
     * that stops reading, which slows the Mac instead of filling the phone's memory.
     */
    suspend fun openTerminal(
        session: String, cols: Int, rows: Int,
        onBytes: (ByteArray) -> Unit, onClosed: (TerminalEnd) -> Unit
    ): HubTerminal {
        val url = path("/ws/terminal").newBuilder().addQueryParameter("session", session)
            .addQueryParameter("cols", "$cols").addQueryParameter("rows", "$rows").build()
        val opened = CompletableDeferred<Unit>()
        val socket = socketHttp.newWebSocket(authed(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _connectionState.value = ConnectionState.CONNECTED
                opened.complete(Unit)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onBytes(bytes.toByteArray())

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                onClosed(TerminalEnd(reason.ifEmpty { "Session ended" }, retry = code == 1001 || code == 1012))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val error = if (response?.code == 401) { signOut(); SignInRequired() } else t
                if (!opened.completeExceptionally(error)) {
                    onClosed(TerminalEnd("Connection lost", retry = true))
                }
            }
        })
        try {
            opened.await()
        } catch (e: Throwable) {
            socket.cancel()
            throw e
        }
        return HubTerminal(socket)
    }

    // --- plumbing ---

    private fun path(p: String): HttpUrl =
        (hubBase(store.url) ?: throw HubException("Set the hub address")).resolve(p)!!

    private fun authed(url: HttpUrl): Request.Builder {
        val session = store.session
        if (session.isEmpty()) throw SignInRequired()
        return Request.Builder().url(url).header("Cookie", "$COOKIE=$session")
    }

    private suspend fun get(p: String): String = text(http, authed(path(p)).build())

    private suspend fun post(p: String, body: JSONObject): JSONObject =
        json(http, authed(path(p)).post(body.toString().toRequestBody(JSON)).build())

    private suspend fun json(client: OkHttpClient, request: Request): JSONObject = try {
        JSONObject(text(client, request))
    } catch (_: JSONException) {
        throw HubException("Unexpected answer from the hub")
    }

    private suspend fun text(client: OkHttpClient, request: Request): String = send(client, request) { r ->
        val body = r.body?.string().orEmpty()
        when {
            r.code == 401 -> { signOut(); throw SignInRequired() }
            // Refusals carry their reason as {"ok": false, "error": …}.
            r.isSuccessful || body.startsWith("{") -> body
            r.code == 403 -> throw HubException("The hub does not accept this network")
            else -> throw HubException("Hub error ${r.code}")
        }
    }

    private suspend fun <T> send(client: OkHttpClient, request: Request, read: (Response) -> T): T {
        val call = client.newCall(request)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!call.isCanceled()) {
                        DebugLog.log("HUB", "${request.url.encodedPath}: ${e.javaClass.simpleName}: ${e.message}")
                        _connectionState.value = ConnectionState.DISCONNECTED
                    }
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    _connectionState.value = ConnectionState.CONNECTED
                    val result = runCatching { response.use(read) }
                    if (cont.isActive) result.fold({ cont.resume(it) }, { cont.resumeWithException(it) })
                }
            })
        }
    }

    private fun checked(res: JSONObject): JSONObject {
        if (!res.optBoolean("ok")) throw HubException(res.text("error").ifEmpty { "The hub refused" })
        return res
    }

    private fun <T> array(text: String, item: (JSONObject) -> T): List<T> = try {
        JSONArray(text).let { a -> (0 until a.length()).map { item(a.getJSONObject(it)) } }
    } catch (_: JSONException) {
        throw HubException("Unexpected answer from the hub")
    }

    /** optString turns a JSON null into the word "null". */
    private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)

    companion object {
        private const val COOKIE = "webmux_session"
        private val JSON = "application/json".toMediaType()

        // Redirects are never followed, so the cookie only ever goes to the hub.
        internal fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)   // closing a session waits for claude to exit
            .build()

        /** `host:port` or an https URL → its origin; null for anything else. */
        fun hubBase(input: String): HttpUrl? {
            val s = input.trim()
            val url = (if ("://" in s) s else "https://$s").toHttpUrlOrNull() ?: return null
            if (!url.isHttps) return null
            return HttpUrl.Builder().scheme("https").host(url.host).port(url.port).build()
        }
    }
}

/** Why a terminal stopped. [retry]: the connection broke, the session did not end. */
data class TerminalEnd(val reason: String, val retry: Boolean)

class HubTerminal internal constructor(private val socket: WebSocket) {
    fun send(bytes: ByteArray, count: Int) {
        socket.send(bytes.toByteString(0, count))
    }

    fun resize(cols: Int, rows: Int) {
        socket.send("""{"type":"resize","cols":$cols,"rows":$rows}""")
    }

    /** Back to the live bottom: while scrolled up, tmux swallows typed text. */
    fun leaveScrollback() {
        socket.send("""{"type":"live"}""")
    }

    fun close() {
        if (!socket.close(1000, null)) socket.cancel()
    }
}
