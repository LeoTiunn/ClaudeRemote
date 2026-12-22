package com.claude.remote.features.settings

data class SettingsUiState(
    val hubUrl: String = "",
    val username: String = "",
    val signedIn: Boolean = false,
    val showSignIn: Boolean = false,
    val isSigningIn: Boolean = false,
    val signInError: String? = null,
    val theme: AppTheme = AppTheme.SYSTEM,
    val fontSize: Float = 16f
)

enum class AppTheme {
    LIGHT, DARK, SYSTEM
}
