package com.claude.remote.features.chat

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.claude.remote.core.hub.DebugLog
import com.claude.remote.core.hub.HubClient
import com.claude.remote.core.hub.HubException
import com.claude.remote.core.hub.SessionBusy
import com.claude.remote.core.ui.components.ConnectionState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The terminal screen: one session on one Mac, reached through the hub and drawn by
 * Termux's TerminalEmulator + TerminalView (native Canvas).
 */
@HiltViewModel
class ChatViewModel @Inject constructor(
    private val hub: HubClient,
    val terminalHolder: NativeTerminalHolder,
    private val fileUploadManager: FileUploadManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var attachJob: Job? = null
    private var pausedAt = 0L

    init {
        viewModelScope.launch {
            terminalHolder.ended.collect { end ->
                if (end.retry) attach(_uiState.value.sessionName, retrying = true)
                else _uiState.update {
                    it.copy(connectionState = ConnectionState.DISCONNECTED, statusMessage = end.reason)
                }
            }
        }

        val sessionName = hub.currentSession
        if (terminalHolder.isSessionRunning() && terminalHolder.attachedSessionName == sessionName) {
            // Same session — reattach existing terminal view
            _uiState.update { it.copy(
                isTerminalMode = true,
                isStreaming = true,
                sessionName = sessionName,
                connectionState = ConnectionState.CONNECTED
            ) }
            terminalHolder.attachExistingSession()
            loadAvailableSessions()
        } else if (sessionName.isNotEmpty()) {
            attach(sessionName)
        }
    }

    /** Open [sessionName]. After a broken connection ([retrying]) keep trying for a
     *  while: a phone changing networks is back within seconds. */
    private fun attach(sessionName: String, retrying: Boolean = false) {
        if (sessionName.isEmpty()) return
        attachJob?.cancel()
        terminalHolder.destroySession()
        hub.currentSession = sessionName
        _uiState.update { it.copy(
            isTerminalMode = true,
            isStreaming = true,
            isReconnecting = true,
            sessionName = sessionName,
            connectionState = if (retrying) ConnectionState.RECONNECTING else ConnectionState.CONNECTING,
            statusMessage = if (retrying) "Reconnecting..." else "Connecting..."
        ) }
        attachJob = viewModelScope.launch {
            var failure: Exception? = null
            for (wait in if (retrying) RETRY_WAITS else listOf(0L)) {
                delay(wait)
                try {
                    terminalHolder.openSession(sessionName)
                    _uiState.update { it.copy(
                        isReconnecting = false, statusMessage = null,
                        connectionState = ConnectionState.CONNECTED
                    ) }
                    loadAvailableSessions()
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HubException) {
                    failure = e   // an answer, not an outage: asking again changes nothing
                    break
                } catch (e: Exception) {
                    DebugLog.log("CHAT", "Open failed: ${e.javaClass.simpleName}: ${e.message}")
                    failure = e
                }
            }
            _uiState.update { it.copy(
                isReconnecting = false,
                connectionState = ConnectionState.DISCONNECTED,
                statusMessage = if (failure is HubException) failure.message else "Cannot reach the hub"
            ) }
        }
    }

    fun reconnect() = attach(_uiState.value.sessionName)

    fun onPaused() {
        pausedAt = SystemClock.elapsedRealtime()
    }

    /** Android may freeze the app in the background, so after a while the socket can be
     *  dead without either end knowing. Attaching anew is quick and always right. */
    fun onResumed() {
        val away = SystemClock.elapsedRealtime() - pausedAt
        if (_uiState.value.isUploading || attachJob?.isActive == true) return
        if (!terminalHolder.isSessionRunning() || away > MAX_AWAY_MS) reconnect()
    }

    fun loadAvailableSessions() {
        _uiState.update { it.copy(isLoadingSessions = true) }
        viewModelScope.launch {
            try {
                var sessions = hub.sessions()
                if (sessions.none { it.name == _uiState.value.sessionName }) {
                    delay(4_000)   // just opened: Macs report every 3 seconds
                    sessions = hub.sessions()
                }
                _uiState.update { it.copy(availableSessions = sessions) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.log("CHAT", "Failed to load sessions: ${e.message}")
            } finally {
                _uiState.update { it.copy(isLoadingSessions = false) }
            }
        }
    }

    fun switchSession(sessionName: String) {
        if (sessionName != _uiState.value.sessionName) attach(sessionName)
    }

    /** Leave claude, then run [command] in the shell it leaves behind. */
    private fun restartWith(command: String) {
        viewModelScope.launch {
            terminalHolder.leaveScrollback()
            terminalHolder.writeToSession("/exit\r")
            delay(2000)
            terminalHolder.writeToSession("$command\r")
        }
    }

    fun restartCli() = restartWith("ccx")

    fun refreshToken() = restartWith("ca refresh && ccx")

    fun closeSession(sessionName: String) {
        viewModelScope.launch {
            try {
                hub.closeSession(sessionName, force = false)
                loadAvailableSessions()
            } catch (e: CancellationException) {
                throw e
            } catch (_: SessionBusy) {
                _uiState.update { it.copy(error = "Claude is still working there. Close it from the session list.") }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "Close failed: ${e.message}") }
            }
        }
    }

    fun sendRawEscape(sequence: String) {
        terminalHolder.writeBytes(sequence.toByteArray(Charsets.UTF_8))
    }

    /** Type into the session, first snapping tmux back to the live bottom: while
     *  scrolled up it is in copy-mode and would eat the keystrokes as commands. */
    fun sendInput(text: String) {
        terminalHolder.leaveScrollback()
        terminalHolder.writeBytes(text.toByteArray(Charsets.UTF_8))
    }

    fun sendMessage() {
        val text = _uiState.value.inputText.trim()
        if (text.isEmpty()) return
        _uiState.update { it.copy(inputText = "") }

        if (_uiState.value.isTerminalMode) {
            terminalHolder.writeToSession(text + "\r")
        }
    }

    fun onInputChanged(text: String) {
        _uiState.update { it.copy(inputText = text) }
    }

    fun uploadAndAttachFile(uri: Uri) {
        val sessionName = _uiState.value.sessionName
        viewModelScope.launch {
            _uiState.update { it.copy(isUploading = true, uploadFileName = "uploading...") }
            try {
                val path = fileUploadManager.upload(uri, sessionName)
                // Type the path (trailing space, no newline) so the user can write their
                // prompt around it — unless they moved to another session meanwhile.
                if (_uiState.value.sessionName == sessionName) {
                    terminalHolder.leaveScrollback()
                    terminalHolder.writeBytes("$path ".toByteArray(Charsets.UTF_8))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "Upload failed: ${e.message}") }
            } finally {
                _uiState.update { it.copy(isUploading = false, uploadFileName = null) }
            }
        }
    }

    fun stopStreaming() {
        _uiState.update { it.copy(isStreaming = false) }
    }

    fun copyMessageContent(messageId: String): String? {
        return _uiState.value.messages.find { it.id == messageId }?.content
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    // Voice input

    private var voiceInputManager: VoiceInputManager? = null

    fun initVoiceInput(context: Context) {
        if (voiceInputManager == null) {
            voiceInputManager = VoiceInputManager(context)
            viewModelScope.launch {
                voiceInputManager?.state?.collect { voiceState ->
                    _uiState.update {
                        it.copy(
                            isVoiceListening = voiceState.isListening,
                            voicePartialResult = voiceState.partialResult
                        )
                    }
                }
            }
        }
    }

    fun toggleVoiceInput() {
        if (_uiState.value.isVoiceListening) {
            voiceInputManager?.stopListening()
        } else {
            voiceInputManager?.startListening { recognizedText ->
                if (_uiState.value.isTerminalMode) {
                    terminalHolder.writeBytes(recognizedText.toByteArray(Charsets.UTF_8))
                } else {
                    _uiState.update {
                        it.copy(inputText = it.inputText + recognizedText)
                    }
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        voiceInputManager?.destroy()
    }

    private companion object {
        val RETRY_WAITS = listOf(0L, 1_000L, 2_000L, 4_000L, 8_000L, 15_000L)
        const val MAX_AWAY_MS = 60_000L
    }
}
