package com.claude.remote.features.settings

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Preferences of this phone. The hub address and session live in core.hub.HubStore. */
@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    init {
        // Up to v9 the app logged in to the Mac over SSH and kept that password here.
        context.deleteSharedPreferences("secure_settings")
        prefs.edit().apply {
            listOf("ssh_host", "ssh_port", "ssh_username", "tmux_path", "claude_path", "repo_history")
                .forEach { remove(it) }
        }.apply()
    }

    private val _themeFlow = MutableStateFlow(getTheme())
    val themeFlow: StateFlow<AppTheme> = _themeFlow.asStateFlow()

    fun getTheme(): AppTheme =
        AppTheme.valueOf(prefs.getString("theme", "SYSTEM") ?: "SYSTEM")

    fun setTheme(theme: AppTheme) {
        prefs.edit().putString("theme", theme.name).apply()
        _themeFlow.value = theme
    }

    fun getFontSize(): Float = prefs.getFloat("font_size", 16f)
    fun setFontSize(size: Float) = prefs.edit().putFloat("font_size", size).apply()

    fun getRecentProjects(): List<String> =
        (prefs.getString("recent_projects", "") ?: "").split("\n").filter { it.isNotBlank() }

    fun addRecentProject(key: String) {
        val recent = (listOf(key) + getRecentProjects()).distinct().take(20)
        prefs.edit().putString("recent_projects", recent.joinToString("\n")).apply()
    }
}
