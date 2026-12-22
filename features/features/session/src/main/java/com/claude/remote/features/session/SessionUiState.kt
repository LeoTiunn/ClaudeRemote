package com.claude.remote.features.session

import com.claude.remote.core.hub.HubDevice
import com.claude.remote.core.hub.HubProject
import com.claude.remote.core.hub.HubSession
import com.claude.remote.core.ui.components.ConnectionState

data class SessionUiState(
    val devices: List<HubDevice> = emptyList(),
    /** Device id the list is narrowed to; null shows every Mac. */
    val deviceFilter: String? = null,
    val sessions: List<HubSession> = emptyList(),
    /** Repos on the Macs that are online. */
    val projects: List<HubProject> = emptyList(),
    /** Recently opened, newest first, as [HubProject.recentKey]. */
    val recent: List<String> = emptyList(),
    val query: String = "",
    val isLoading: Boolean = false,
    /** Session or project being opened or closed. */
    val isWorking: Boolean = false,
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val error: String? = null,
    val signedIn: Boolean = true,
    val confirmClose: CloseRequest? = null,
    val navigateToSession: String? = null
) {
    val visibleSessions: List<HubSession>
        get() = sessions.filter { deviceFilter == null || it.device == deviceFilter }

    private val visibleProjects: List<HubProject>
        get() = projects.filter { deviceFilter == null || it.device == deviceFilter }

    val searchResults: List<HubProject>
        get() = query.trim().let { q ->
            if (q.isEmpty()) emptyList()
            else visibleProjects.filter { it.key.contains(q, ignoreCase = true) }.take(20)
        }

    /** Recent ones that can be opened now: their Mac is online and still has the repo. */
    val recentProjects: List<HubProject>
        get() = visibleProjects.associateBy { it.recentKey }.let { all -> recent.mapNotNull { all[it] } }
}

/** [busy]: Claude was found working, so this is the second question. */
data class CloseRequest(val session: HubSession, val busy: Boolean = false)

val HubProject.recentKey: String get() = "$device\t$key"
