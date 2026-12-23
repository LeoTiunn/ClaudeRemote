package com.claude.remote.core.hub

/** A Mac joined to the hub. */
data class HubDevice(
    val id: String,
    val name: String,
    val online: Boolean,
    /** Unix seconds; 0 when it has never connected. */
    val lastSeen: Long = 0
)

/** A repo as one Mac has it. The same repo on two Macs shares [key]. */
data class HubProject(
    val key: String,
    val name: String,
    val device: String,
    val deviceName: String
)

data class HubSession(
    /** `<device>/<tmux session>` — the stable id used to attach and close. */
    val name: String,
    /** Project key, the same on every Mac that has the repo. */
    val project: String,
    /** Claude Code's own conversation name (`/rename` sets it). Empty when no claude runs. */
    val claudeName: String = "",
    /** "busy", "idle", or empty. */
    val status: String = "",
    val branch: String = "",
    val device: String = "",
    val deviceName: String = "",
    val online: Boolean = true
) {
    val displayName: String get() = claudeName.ifEmpty { name.substringAfter('/') }

    /** Second line of a row: which Mac, and what it is doing. */
    val detail: String
        get() = listOf(deviceName, activity).filter { it.isNotEmpty() }.joinToString(" · ")

    /** [detail] without the Mac, for a list that shows one Mac at a time. */
    val activity: String
        get() = listOf(if (online) status else "offline", branch)
            .filter { it.isNotEmpty() }.joinToString(" · ")
}

/** Sessions of one repo, whichever Macs they run on. */
data class ProjectGroup(val key: String, val sessions: List<HubSession>) {
    val name: String get() = key.trimEnd('/').substringAfterLast('/').ifEmpty { key }
}

/** The sessions of one Mac, and the Macs to choose from (id to name, by name). */
data class DeviceSessions(
    val devices: List<Pair<String, String>>,
    val selected: String?,
    val sessions: List<HubSession>
)

/** Narrow to one Mac, never a mix: [picked], else the Mac of [currentSession], else the
 *  first. Only Macs that are online and have sessions count. */
fun List<HubSession>.onOneDevice(picked: String?, currentSession: String): DeviceSessions {
    val online = filter { it.online }
    val devices = online.map { it.device to it.deviceName.ifEmpty { it.device } }
        .distinctBy { it.first }.sortedBy { it.second.lowercase() }
    val ids = devices.map { it.first }
    val selected = listOf(picked, currentSession.substringBefore('/')).firstOrNull { it in ids }
        ?: ids.firstOrNull()
    return DeviceSessions(devices, selected, online.filter { it.device == selected })
}

/** Group by project in first-seen order, like the webmux sidebar. */
fun List<HubSession>.groupedByProject(): List<ProjectGroup> =
    groupBy { it.project }.map { (key, sessions) -> ProjectGroup(key, sessions) }
