package com.claude.remote.features.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.claude.remote.core.hub.HubClient
import com.claude.remote.features.chat.NativeTerminalHolder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: SettingsRepository,
    val appUpdater: AppUpdater,
    private val terminalHolder: NativeTerminalHolder,
    private val hub: HubClient
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SettingsUiState(
            hubUrl = hub.url,
            username = hub.username,
            theme = repository.getTheme(),
            fontSize = repository.getFontSize()
        )
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            hub.signedIn.collect { yes -> _uiState.update { it.copy(signedIn = yes) } }
        }
    }

    fun showSignIn() = _uiState.update { it.copy(showSignIn = true, signInError = null) }

    fun dismissSignIn() = _uiState.update { it.copy(showSignIn = false) }

    fun signIn(url: String, username: String, password: String, code: String) {
        if (_uiState.value.isSigningIn) return
        _uiState.update { it.copy(isSigningIn = true, signInError = null) }
        viewModelScope.launch {
            try {
                hub.signIn(url, username, password, code)
                _uiState.update { it.copy(showSignIn = false, hubUrl = hub.url, username = hub.username) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(signInError = e.message ?: "Sign-in failed") }
            } finally {
                _uiState.update { it.copy(isSigningIn = false) }
            }
        }
    }

    fun signOut() {
        terminalHolder.destroySession()
        hub.signOut()
    }

    fun onThemeChange(theme: AppTheme) {
        _uiState.update { it.copy(theme = theme) }
        repository.setTheme(theme)
    }

    fun onFontSizeChange(size: Float) {
        _uiState.update { it.copy(fontSize = size) }
        repository.setFontSize(size)
        terminalHolder.setTextSize(size)
    }

    fun checkForUpdate() {
        viewModelScope.launch {
            appUpdater.checkForUpdate()
        }
    }

    fun downloadAndInstallUpdate() {
        appUpdater.downloadAndInstall()
    }
}
