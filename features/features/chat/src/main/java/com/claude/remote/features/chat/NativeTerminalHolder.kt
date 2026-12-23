package com.claude.remote.features.chat

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.util.TypedValue
import com.claude.remote.core.hub.DebugLog
import com.claude.remote.core.hub.HubClient
import com.claude.remote.core.hub.HubTerminal
import com.claude.remote.core.hub.TerminalEnd
import com.termux.terminal.RemoteTerminalSession
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalViewClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Holds the native Termux TerminalView and the session it shows (singleton). The
 * session's bytes come from the hub over a WebSocket, straight into the emulator.
 */
@Singleton
class NativeTerminalHolder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val hub: HubClient
) {
    companion object {
        private const val DEFAULT_COLS = 52
        private const val DEFAULT_ROWS = 40
        private const val MIN_TERMINAL_SIZE = 4
    }

    var terminalView: com.termux.view.TerminalView? = null
        private set

    var termSession: TerminalSession? = null
        private set

    /** Incremented on every session change — Compose observes this to trigger recomposition */
    private val _sessionGeneration = MutableStateFlow(0)
    val sessionGeneration: StateFlow<Int> = _sessionGeneration.asStateFlow()

    var attachedSessionName: String = ""

    @Volatile private var remote: HubTerminal? = null

    /** The current terminal stopped by itself, not by [destroySession]. */
    private val _ended = MutableSharedFlow<TerminalEnd>(extraBufferCapacity = 4)
    val ended: SharedFlow<TerminalEnd> = _ended.asSharedFlow()

    var fontSize: Float = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        .getFloat("font_size", 16f)

    private fun spToPx(sp: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, context.resources.displayMetrics).toInt()

    private val sessionClient = object : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) {
            terminalView?.onScreenUpdated()
        }
        override fun onTitleChanged(changedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {
            DebugLog.log("TERM", "Session finished")
        }
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {}
        override fun onPasteTextFromClipboard(session: TerminalSession?) {}
        override fun onBell(session: TerminalSession) {}
        override fun onColorsChanged(session: TerminalSession) {
            terminalView?.invalidate()
        }
        override fun onTerminalCursorStateChange(state: Boolean) {
            terminalView?.invalidate()
        }
        override fun setTerminalShellPid(session: TerminalSession, pid: Int) {
            DebugLog.log("TERM", "Session initialized")
        }
        override fun getTerminalCursorStyle(): Int = 0
        override fun logError(tag: String?, message: String?) {
            DebugLog.log(tag ?: "TERM", message ?: "")
        }
        override fun logWarn(tag: String?, message: String?) {
            DebugLog.log(tag ?: "TERM", message ?: "")
        }
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }

    private val viewClient = object : TerminalViewClient {
        override fun onScale(scale: Float): Float = 1.0f
        override fun onSingleTapUp(e: MotionEvent?) {}
        override fun onLinkTapped(url: String): Boolean = try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (e: ActivityNotFoundException) {
            DebugLog.log("TERM", "No app can open links")
            false
        }
        override fun shouldBackButtonBeMappedToEscape(): Boolean = false
        override fun shouldEnforceCharBasedInput(): Boolean = false
        override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
        override fun isTerminalViewSelected(): Boolean = false
        override fun copyModeChanged(copyMode: Boolean) {}
        override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?): Boolean = false
        override fun onKeyUp(keyCode: Int, e: KeyEvent?): Boolean = false
        override fun onLongPress(event: MotionEvent?): Boolean = false
        override fun readControlKey(): Boolean = false
        override fun readAltKey(): Boolean = false
        override fun readShiftKey(): Boolean = false
        override fun readFnKey(): Boolean = false
        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean = false
        override fun onEmulatorSet() {}
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }

    private var terminalTypeface: android.graphics.Typeface? = null

    private fun getTerminalTypeface(context: Context): android.graphics.Typeface {
        return terminalTypeface ?: buildTerminalTypeface(context).also { terminalTypeface = it }
    }

    private fun buildTerminalTypeface(context: Context): android.graphics.Typeface {
        try {
            // Full Sarasa Mono SC: Iosevka Latin + Source Han Sans CJK
            // Bundled font ensures consistent rendering across all devices
            return android.graphics.Typeface.createFromAsset(
                context.assets, "fonts/SarasaMonoSC-Regular.ttf"
            )
        } catch (e: Exception) {
            DebugLog.log("TERM", "Failed to load terminal font: ${e.message}")
            return android.graphics.Typeface.MONOSPACE
        }
    }

    fun getOrCreateView(context: Context): com.termux.view.TerminalView {
        // Always create a fresh view with the current Activity context
        // Old view may hold stale Activity reference after rotation
        val existing = terminalView
        if (existing != null && existing.context === context) {
            return existing
        }

        return com.termux.view.TerminalView(context, null).also { tv ->
            tv.setTerminalViewClient(viewClient)
            // Peer is always tmux with `mouse on`: scroll must be wheel events, never
            // arrow keys (see TerminalView.mAlwaysSendMouseWheel).
            tv.mAlwaysSendMouseWheel = true
            tv.setTextSize(spToPx(fontSize))
            tv.setTypeface(getTerminalTypeface(context))
            tv.setBackgroundColor(0xFF1C1917.toInt())
            tv.isFocusable = false
            tv.isFocusableInTouchMode = false
            terminalView = tv
            termSession?.let { tv.attachSession(it) }
        }
    }

    /** Attach to [name] through the hub and show it. */
    suspend fun openSession(name: String) {
        // Compute initial size from actual view dimensions if available
        val tv = terminalView
        val renderer = tv?.mRenderer
        val cols: Int
        val rows: Int
        if (tv != null && renderer != null && tv.width > 0 && tv.height > 0) {
            val fontW = renderer.fontWidth
            val fontH = renderer.fontLineSpacing
            cols = Math.max(MIN_TERMINAL_SIZE, (tv.width / fontW).toInt())
            rows = Math.max(MIN_TERMINAL_SIZE, (tv.height - fontH) / fontH)
        } else {
            cols = DEFAULT_COLS
            rows = DEFAULT_ROWS
        }
        DebugLog.log("TERM", "Opening $name at ${cols}x${rows}")

        // The emulator is built on Main (its Handler needs a Looper) and before the
        // socket, so the first bytes already have somewhere to go.
        val session = withContext(Dispatchers.Main) {
            RemoteTerminalSession(sessionClient).also { it.initializeEmulator(cols, rows) }
        }
        val terminal = hub.openTerminal(name, cols, rows, session::receive) { end ->
            DebugLog.log("TERM", "$name: ${end.reason}")
            val current = termSession === session
            session.finishIfRunning()
            if (current) _ended.tryEmit(end)
        }
        try {
            withContext(Dispatchers.Main) {
                // start() before attachSession(): attaching resizes, and that must reach
                // the far end.
                session.start(object : RemoteTerminalSession.Remote {
                    override fun send(bytes: ByteArray, count: Int) = terminal.send(bytes, count)
                    override fun resize(columns: Int, rows: Int) = terminal.resize(columns, rows)
                    override fun close() = terminal.close()
                })
                remote = terminal
                termSession = session
                attachedSessionName = name
                _sessionGeneration.value++
                terminalView?.attachSession(session)
            }
        } catch (e: Throwable) {
            terminal.close()
            throw e
        }
    }

    fun attachExistingSession() {
        val session = termSession ?: return
        val tv = terminalView ?: return
        session.updateTerminalSessionClient(sessionClient)
        tv.attachSession(session)
    }

    fun writeToSession(text: String) {
        termSession?.write(text)
    }

    fun writeBytes(data: ByteArray) {
        termSession?.write(data, 0, data.size)
    }

    /** Snap tmux back to the live bottom, so typed text is not taken as scroll commands. */
    fun leaveScrollback() {
        remote?.leaveScrollback()
    }

    fun isSessionRunning(): Boolean = termSession?.isRunning == true

    fun detachFromParent() {
        (terminalView?.parent as? ViewGroup)?.removeView(terminalView)
    }

    fun setTextSize(size: Float) {
        fontSize = size
        terminalView?.setTextSize(spToPx(size))
    }

    fun destroySession() {
        val session = termSession
        termSession = null   // first, so its end is not reported as a lost connection
        remote = null
        attachedSessionName = ""
        session?.finishIfRunning()
        _sessionGeneration.value++
    }
}
