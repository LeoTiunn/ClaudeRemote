package com.claude.remote.features.session

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.claude.remote.core.hub.HubDevice
import com.claude.remote.core.hub.HubProject
import com.claude.remote.core.hub.groupedByProject
import com.claude.remote.features.settings.SettingsViewModel
import com.claude.remote.features.settings.SignInDialog
import com.claude.remote.core.ui.components.ConnectionState
import com.claude.remote.core.ui.components.ConnectionStatusDot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionSwitcherScreen(
    onSessionSelected: (String) -> Unit,
    onNavigateToSettings: () -> Unit = {},
    onNavigateToDebugLog: () -> Unit = {},
    /** Tablet sidebar only: the session open in the terminal pane — outlined, and
     *  its project kept expanded so you can always see where you are. */
    selectedSession: String? = null,
    viewModel: SessionSwitcherViewModel = hiltViewModel(),
    settingsViewModel: SettingsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val settings by settingsViewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    // Projects the user has expanded (by key). Default empty = all collapsed.
    var expandedProjects by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(selectedSession, uiState.sessions) {
        uiState.sessions.firstOrNull { it.name == selectedSession }?.let {
            expandedProjects = expandedProjects + it.project
        }
    }

    // Follow the hub for as long as this screen is visible
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.keepFresh()
        }
    }

    // Navigate after attach completes (avoids race condition)
    LaunchedEffect(uiState.navigateToSession) {
        uiState.navigateToSession?.let { sessionName ->
            viewModel.onNavigated()
            onSessionSelected(sessionName)
        }
    }

    Scaffold(
        topBar = {
            // Plain row on the page background — NOT Material3 TopAppBar, which brings
            // its own tinted surface colour, taller height and larger title, none of
            // which iOS has. iOS uses a bare HStack with a title3/semibold label.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    // TopAppBar applied the status-bar inset for us; a plain Row must
                    // do it itself or the title draws under the clock (9.9.7 bug).
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ConnectionStatusDot(state = uiState.connectionState)
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    "webmux",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onNavigateToSettings) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = "Settings",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            when {
                !uiState.signedIn -> Banner("Not signed in", "Sign in", settingsViewModel::showSignIn)
                uiState.error != null -> Banner(uiState.error!!, "Dismiss", viewModel::clearError)
                uiState.connectionState == ConnectionState.DISCONNECTED && !uiState.isLoading ->
                    Banner("Cannot reach the hub", "Retry", viewModel::refreshNow)
            }

            if (uiState.devices.isNotEmpty()) {
                DeviceRow(uiState.devices, uiState.deviceFilter, viewModel::filterDevice)
            }

            if (uiState.devices.isNotEmpty()) {
                OutlinedTextField(
                    value = uiState.query,
                    onValueChange = viewModel::search,
                    // placeholder, not label — a Material floating label animates up on
                    // focus and shrinks; iOS shows a static placeholder that just clears.
                    placeholder = { Text("Open a project...") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    trailingIcon = {
                        if (uiState.query.isEmpty()) Icon(Icons.Default.Search, contentDescription = null)
                        else IconButton(onClick = { viewModel.search("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear")
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    // iOS packs rows with 2–4pt insets; 8dp reads noticeably looser.
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Active sessions section — grouped by project across every Mac,
                    // collapsed by default (webmux sidebar parity).
                    if (uiState.query.isBlank() && uiState.visibleSessions.isNotEmpty()) {
                        item {
                            // titleSmall, not titleMedium — iOS renders this as a plain
                            // List section header, which is a size smaller than the
                            // project rows beneath it.
                            Text(
                                "Active Sessions",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                        }
                        uiState.visibleSessions.groupedByProject().forEach { project ->
                            // Identical structure to iOS: EVERY project is a header row that
                            // expands to reveal its indented session cards. No special-casing
                            // single-session projects — mixing project rows and session rows
                            // into one look made it impossible to tell them apart.
                            item(key = "proj-${project.key}") {
                                val isExpanded = expandedProjects.contains(project.key)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            expandedProjects = if (isExpanded)
                                                expandedProjects - project.key
                                            else expandedProjects + project.key
                                        }
                                        .padding(horizontal = 4.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // 18dp Material glyphs sat much heavier than iOS's
                                    // 11pt chevron / 13pt folder. Scaled to match.
                                    Icon(
                                        if (isExpanded) Icons.Default.KeyboardArrowDown
                                        else Icons.Default.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.size(6.dp))
                                    Icon(
                                        Icons.Default.Folder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.size(8.dp))
                                    Text(
                                        text = project.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    // Pill, matching the iOS capsule — a bare number read
                                    // as body text rather than a badge.
                                    Text(
                                        text = "${project.sessions.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(
                                                MaterialTheme.colorScheme.surfaceVariant
                                                    .copy(alpha = 0.5f)
                                            )
                                            .padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            if (expandedProjects.contains(project.key)) {
                                items(project.sessions, key = { "session-${it.name}" }) { session ->
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 24.dp)
                                            // An offline Mac's sessions stay listed, greyed.
                                            .alpha(if (session.online) 1f else 0.45f)
                                            .clickable(enabled = session.online) {
                                                viewModel.attachSession(session)
                                            },
                                        shape = RoundedCornerShape(12.dp),
                                        border = if (session.name == selectedSession)
                                            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                                        else null,
                                        // Flat like iOS — a 2dp shadow made every card
                                        // float off the page.
                                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.primaryContainer
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(16.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            // iOS shows the terminal icon ALWAYS and adds the
                                            // busy dot next to the name. Swapping one for the
                                            // other meant a busy session lost its icon.
                                            Icon(
                                                Icons.Default.Terminal,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                            Spacer(modifier = Modifier.size(12.dp))
                                            if (session.status == "busy") {
                                                Box(
                                                    modifier = Modifier
                                                        .size(6.dp)
                                                        .clip(CircleShape)
                                                        .background(MaterialTheme.colorScheme.primary)
                                                )
                                                Spacer(modifier = Modifier.size(6.dp))
                                            }
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    text = session.displayName,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = session.detail,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (session.online) {
                                                IconButton(onClick = { viewModel.askToClose(session) }) {
                                                    Icon(
                                                        Icons.Default.Close,
                                                        contentDescription = "Close session",
                                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        item { Spacer(modifier = Modifier.height(16.dp)) }
                    }

                    val listed = if (uiState.query.isBlank()) uiState.recentProjects else uiState.searchResults
                    if (listed.isNotEmpty()) {
                        item {
                            Text(
                                if (uiState.query.isBlank()) "Recent" else "Projects",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                        }
                        items(listed, key = { "repo-${it.recentKey}" }) { project ->
                            ProjectCard(
                                project,
                                enabled = !uiState.isWorking,
                                onContinue = { viewModel.openProject(project, fresh = false) },
                                onNew = { viewModel.openProject(project, fresh = true) }
                            )
                        }
                    } else if (uiState.query.isNotBlank()) {
                        item { Hint("No Mac that is online has this project") }
                    }

                    // Loading spinner
                    if (uiState.isLoading || uiState.isWorking) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            }
                        }
                    }

                    if (uiState.visibleSessions.isEmpty() && listed.isEmpty() && uiState.query.isBlank() && !uiState.isLoading) {
                        item { Hint("No sessions. Search for a project to start one.") }
                    }
                }
            } else if (uiState.isLoading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else if (uiState.signedIn && uiState.connectionState == ConnectionState.CONNECTED) {
                Hint("No Macs have joined the hub yet. Add one on its Devices page.")
            }
        }
    }

    if (settings.showSignIn) SignInDialog(settingsViewModel, settings)

    uiState.confirmClose?.let { request ->
        AlertDialog(
            onDismissRequest = viewModel::cancelClose,
            title = { Text(if (request.busy) "Claude is still working" else "Close session") },
            text = {
                Text(
                    if (request.busy) "Stop it and close \"${request.session.displayName}\" anyway?"
                    else "Exit Claude in \"${request.session.displayName}\" on ${request.session.deviceName}? The conversation is kept."
                )
            },
            confirmButton = {
                Button(onClick = viewModel::close) { Text(if (request.busy) "Stop and close" else "Close") }
            },
            dismissButton = { TextButton(onClick = viewModel::cancelClose) { Text("Cancel") } }
        )
    }
}

@Composable
private fun Banner(text: String, action: String, onAction: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}

/** Every joined Mac; the ones not connected are greyed out but still selectable, to see
 *  what was running there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceRow(devices: List<HubDevice>, selected: String?, onSelect: (String?) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text("All") })
        devices.forEach { device ->
            FilterChip(
                selected = selected == device.id,
                onClick = { onSelect(if (selected == device.id) null else device.id) },
                label = { Text(device.name) },
                leadingIcon = {
                    ConnectionStatusDot(
                        if (device.online) ConnectionState.CONNECTED else ConnectionState.OFFLINE,
                        size = 8.dp
                    )
                },
                modifier = Modifier.alpha(if (device.online) 1f else 0.5f)
            )
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(32.dp)
    )
}

/** Tap to carry on with the latest conversation there, + for a new one. */
@Composable
private fun ProjectCard(project: HubProject, enabled: Boolean, onContinue: () -> Unit, onNew: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onContinue),
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        )
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Text(text = project.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = project.deviceName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onNew, enabled = enabled) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = "New conversation",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
