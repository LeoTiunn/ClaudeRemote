package com.claude.remote.features.session

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.claude.remote.core.hub.HubClient
import com.claude.remote.core.hub.HubProject
import com.claude.remote.core.hub.HubSession
import com.claude.remote.core.hub.SessionBusy
import com.claude.remote.core.hub.SignInRequired
import com.claude.remote.features.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SessionSwitcherViewModel @Inject constructor(
    private val hub: HubClient,
    private val settings: SettingsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(SessionUiState(recent = settings.getRecentProjects()))
    val uiState: StateFlow<SessionUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            hub.connectionState.collect { state -> _uiState.update { it.copy(connectionState = state) } }
        }
        viewModelScope.launch {
            hub.signedIn.collect { yes -> _uiState.update { it.copy(signedIn = yes) } }
        }
    }

    /** Runs for as long as the list is on screen. */
    suspend fun keepFresh() {
        while (true) {
            hub.signedIn.first { it }
            refresh()
            delay(REFRESH_MS)
        }
    }

    fun refreshNow() {
        viewModelScope.launch { refresh() }
    }

    private suspend fun refresh() {
        _uiState.update { it.copy(isLoading = it.devices.isEmpty()) }
        try {
            coroutineScope {
                val devices = async { hub.devices() }
                val sessions = async { hub.sessions() }
                val projects = async { hub.projects() }
                val d = devices.await()
                val s = sessions.await()
                val p = projects.await()
                _uiState.update { st ->
                    st.copy(
                        devices = d, sessions = s, projects = p,
                        deviceFilter = st.deviceFilter?.takeIf { id -> d.any { it.id == id } }
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The banner follows connectionState and signedIn; the last list stays up.
        } finally {
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    fun filterDevice(id: String?) = _uiState.update { it.copy(deviceFilter = id) }

    fun search(query: String) = _uiState.update { it.copy(query = query) }

    fun attachSession(session: HubSession) {
        if (session.online) open(session.name)
    }

    private fun open(name: String) {
        hub.currentSession = name
        _uiState.update { it.copy(query = "", navigateToSession = name) }
    }

    fun onNavigated() = _uiState.update { it.copy(navigateToSession = null) }

    /** [fresh]: a new conversation. Otherwise carry on with the latest one there. */
    fun openProject(project: HubProject, fresh: Boolean) = work {
        val name = hub.createSession(project.key, project.device, fresh)
        settings.addRecentProject(project.recentKey)
        _uiState.update { it.copy(recent = settings.getRecentProjects()) }
        open(name)
    }

    fun askToClose(session: HubSession) = _uiState.update { it.copy(confirmClose = CloseRequest(session)) }

    fun cancelClose() = _uiState.update { it.copy(confirmClose = null) }

    fun close() {
        val request = _uiState.value.confirmClose ?: return
        cancelClose()
        work {
            try {
                hub.closeSession(request.session.name, force = request.busy)
            } catch (_: SessionBusy) {
                _uiState.update { it.copy(confirmClose = request.copy(busy = true)) }
            }
            refresh()
        }
    }

    private fun work(block: suspend () -> Unit) {
        if (_uiState.value.isWorking) return
        _uiState.update { it.copy(isWorking = true, error = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: SignInRequired) {
                // The banner already asks.
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message ?: "Failed") }
            } finally {
                _uiState.update { it.copy(isWorking = false) }
            }
        }
    }

    fun clearError() = _uiState.update { it.copy(error = null) }

    private companion object {
        const val REFRESH_MS = 5_000L
    }
}
