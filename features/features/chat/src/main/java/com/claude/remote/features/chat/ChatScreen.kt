package com.claude.remote.features.chat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.material3.LocalMinimumInteractiveComponentEnforcement
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.claude.remote.core.hub.HubSession
import com.claude.remote.core.hub.groupedByProject
import com.claude.remote.core.hub.onOneDevice
import com.claude.remote.core.ui.components.ConnectionState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.claude.remote.core.ui.components.ConnectionStatusDot

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    onNavigateToSessions: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    // Tablet sidebar hooks. All null on phones, so the phone layout is untouched.
    /** Session picked in the sidebar; switches this terminal in place. */
    requestedSession: String? = null,
    /** Shows the collapse/expand button for the sidebar when set. */
    onToggleSidebar: (() -> Unit)? = null,
    /** Reports switches made from this screen's own dropdown, so the sidebar follows. */
    onSessionChanged: ((String) -> Unit)? = null,
    viewModel: ChatViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val current = uiState.availableSessions.firstOrNull { it.name == uiState.sessionName }
    var showSessionSheet by remember { mutableStateOf(false) }
    var closeConfirm by remember { mutableStateOf<HubSession?>(null) }
    var showRestartCliDialog by remember { mutableStateOf(false) }
    var showRefreshTokenDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? -> uri?.let { viewModel.uploadAndAttachFile(it) } }
    val listState = rememberLazyListState()
    val messages = uiState.messages
    // Keyboard controller at screen scope so tapping the top bar can dismiss it.
    val topKeyboardController = LocalSoftwareKeyboardController.current
    // Focus must be cleared too — hide() alone doesn't stick while the input row still
    // holds focus (the IME is immediately re-shown), which is why the previous
    // "dismiss keyboard on tap" did nothing.
    val topFocusManager = LocalFocusManager.current
    // Projects expanded in the session dropdown (by cwd). Default = all collapsed.
    var expandedProjects by remember { mutableStateOf(emptySet<String>()) }
    // Mac picked in the dropdown; null = the one this session runs on.
    var pickedDevice by remember { mutableStateOf<String?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(Unit) {
        viewModel.initVoiceInput(context)
    }

    // On resume: reattach if the connection died while away
    LaunchedEffect(lifecycleOwner) {
        var firstResume = true
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (firstResume) firstResume = false else viewModel.onResumed()
            try {
                awaitCancellation()
            } finally {
                viewModel.onPaused()
            }
        }
    }

    // Auto-scroll to bottom on new content
    LaunchedEffect(messages.size, messages.lastOrNull()?.content?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(
                index = listState.layoutInfo.totalItemsCount - 1,
                scrollOffset = Int.MAX_VALUE / 2
            )
        }
    }

    LaunchedEffect(requestedSession) {
        requestedSession?.let { viewModel.switchSession(it) }
    }
    LaunchedEffect(uiState.sessionName) {
        if (uiState.sessionName.isNotEmpty()) onSessionChanged?.invoke(uiState.sessionName)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (onToggleSidebar != null) {
                        IconButton(onClick = onToggleSidebar) {
                            Icon(
                                Icons.Default.Menu,
                                contentDescription = "Toggle sidebar",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                title = {
                    Box {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.combinedClickable(
                                onClick = {
                                    if (uiState.isTerminalMode) {
                                        // Clear focus FIRST, then hide — otherwise the
                                        // focused input row instantly re-opens the IME.
                                        topFocusManager.clearFocus(force = true)
                                        topKeyboardController?.hide()
                                        viewModel.loadAvailableSessions()
                                        pickedDevice = null
                                        showSessionSheet = true
                                    }
                                },
                                onLongClick = {}
                            )
                        ) {
                            ConnectionStatusDot(state = uiState.connectionState)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                if (uiState.sessionName.isEmpty()) "Claude Remote"
                                else current?.displayName ?: uiState.sessionName.substringAfter('/'),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            current?.let {
                                Text(
                                    it.deviceName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                            if (uiState.isTerminalMode) {
                                Icon(
                                    Icons.Default.KeyboardArrowDown,
                                    contentDescription = "Switch session",
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // Session dropdown
                        DropdownMenu(
                            expanded = showSessionSheet,
                            onDismissRequest = { showSessionSheet = false }
                        ) {
                            if (uiState.isLoadingSessions && uiState.availableSessions.isEmpty()) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                }
                            } else {
                                // One Mac at a time: pick it here, its sessions follow.
                                val onDevice = uiState.availableSessions
                                    .onOneDevice(pickedDevice, uiState.sessionName)
                                if (onDevice.devices.size > 1) {
                                    onDevice.devices.forEach { (id, name) ->
                                        val isSelected = id == onDevice.selected
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    name,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = if (isSelected) MaterialTheme.colorScheme.primary
                                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            },
                                            leadingIcon = {
                                                RadioButton(
                                                    selected = isSelected,
                                                    onClick = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            onClick = {
                                                pickedDevice = id
                                                expandedProjects = emptySet()
                                            }
                                        )
                                    }
                                    Divider()
                                }
                                // Grouped by project, collapsed by default. Display
                                // uses the Claude Code conversation name; tmux name is the
                                // internal switch/kill id.
                                onDevice.sessions.groupedByProject().forEach { project ->
                                    val isExpanded = expandedProjects.contains(project.key)
                                    // Same structure for every project (matches iOS): a header
                                    // row that expands to its sessions. No single-session
                                    // shortcut — it made project rows and session rows
                                    // indistinguishable.
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                project.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowRight,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        trailingIcon = {
                                            Text(
                                                "${project.sessions.size}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        },
                                        onClick = {
                                            expandedProjects = if (isExpanded)
                                                expandedProjects - project.key
                                            else expandedProjects + project.key
                                        }
                                    )
                                    if (isExpanded) {
                                        project.sessions.forEach { session ->
                                            val isCurrent = session.name == uiState.sessionName
                                            DropdownMenuItem(
                                                modifier = Modifier.padding(start = 16.dp),
                                                text = {
                                                    Row(
                                                        modifier = Modifier.combinedClickable(
                                                            onClick = {
                                                                showSessionSheet = false
                                                                viewModel.switchSession(session.name)
                                                            },
                                                            onLongClick = {
                                                                if (!isCurrent) {
                                                                    showSessionSheet = false
                                                                    closeConfirm = session
                                                                }
                                                            }
                                                        ),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Column {
                                                            Text(
                                                                session.displayName,
                                                                color = if (isCurrent) MaterialTheme.colorScheme.primary
                                                                    else MaterialTheme.colorScheme.onSurface
                                                            )
                                                            Text(
                                                                session.activity,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                    }
                                                },
                                                leadingIcon = {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(8.dp)
                                                            .clip(CircleShape)
                                                            .background(
                                                                if (session.status == "busy" || isCurrent) MaterialTheme.colorScheme.primary
                                                                else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                                                            )
                                                    )
                                                },
                                                trailingIcon = {
                                                    if (isCurrent) {
                                                        Icon(
                                                            Icons.Default.Check,
                                                            contentDescription = "Current",
                                                            tint = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    }
                                                },
                                                onClick = {
                                                    showSessionSheet = false
                                                    viewModel.switchSession(session.name)
                                                }
                                            )
                                        }
                                    }
                                }
                                Divider()
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "+ New Session",
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    },
                                    onClick = {
                                        showSessionSheet = false
                                        onNavigateToSessions()
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "Reconnect",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    onClick = {
                                        showSessionSheet = false
                                        viewModel.reconnect()
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "Restart CLI",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    onClick = {
                                        showSessionSheet = false
                                        showRestartCliDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "Refresh Token",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    onClick = {
                                        showSessionSheet = false
                                        showRefreshTokenDialog = true
                                    }
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                ),
                actions = {
                    // Reconnect button — shown when disconnected
                    if (uiState.connectionState != ConnectionState.CONNECTED && uiState.sessionName.isNotEmpty()) {
                        IconButton(
                            onClick = { viewModel.reconnect() },
                            enabled = !uiState.isReconnecting
                        ) {
                            if (uiState.isReconnecting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = "Reconnect",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }

                    // Attach file button — only when connected
                    if (uiState.connectionState == ConnectionState.CONNECTED) {
                        IconButton(
                            onClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                            enabled = !uiState.isUploading
                        ) {
                            Icon(
                                Icons.Default.AttachFile,
                                contentDescription = "Attach file",
                                tint = if (uiState.isUploading)
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                                else
                                    MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Direct settings button
                    IconButton(onClick = { onNavigateToSettings() }) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = "Settings",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        if (uiState.isTerminalMode) {
            // Box layout: WebView never resizes regardless of keyboard state
            val density = androidx.compose.ui.platform.LocalDensity.current
            var inputContentHeightDp by remember { mutableStateOf(56.dp) }
            val navBarHeightDp = with(density) {
                WindowInsets.navigationBars.getBottom(density).toDp()
            }
            val inputRowHeightDp = inputContentHeightDp + navBarHeightDp

            Box(modifier = Modifier.fillMaxSize().padding(top = paddingValues.calculateTopPadding())) {
                // Terminal + key bar: fixed, never affected by keyboard
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = inputRowHeightDp)
                ) {
                    // Status bar — reconnecting, uploading, etc.
                    uiState.statusMessage?.let { status ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.secondaryContainer)
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (uiState.isReconnecting) CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                status,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }

                    if (uiState.isUploading) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text(
                                "Uploading file...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    TerminalView(
                        holder = viewModel.terminalHolder,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )

                    Divider(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        thickness = 0.5.dp
                    )

                    TerminalKeysBar(
                        onKey = { seq -> viewModel.sendRawEscape(seq) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Only input row moves with keyboard
                var termInput by remember { mutableStateOf("") }
                val focusRequester = remember { FocusRequester() }
                val keyboardController = LocalSoftwareKeyboardController.current
                val scope = rememberCoroutineScope()
                val sendAction = {
                    // sendInput first cancels tmux copy-mode (snaps to live bottom) so
                    // text isn't swallowed when the user has scrolled up.
                    if (termInput.isNotEmpty()) {
                        viewModel.sendInput(termInput + "\r")
                        termInput = ""
                    } else {
                        viewModel.sendInput("\r")
                    }
                    scope.launch {
                        kotlinx.coroutines.delay(100)
                        keyboardController?.hide()
                    }
                }

                LaunchedEffect(Unit) {
                    kotlinx.coroutines.delay(300)
                    focusRequester.requestFocus()
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .onSizeChanged { size ->
                            with(density) { inputContentHeightDp = size.height.toDp() }
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    androidx.compose.material3.OutlinedTextField(
                        value = termInput,
                        onValueChange = { termInput = it },
                        placeholder = { Text("Type here...", fontSize = 15.sp) },
                        maxLines = 4,
                        textStyle = TextStyle(fontSize = 15.sp, fontFamily = FontFamily.Monospace),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            imeAction = androidx.compose.ui.text.input.ImeAction.Send
                        ),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                            onSend = { sendAction() }
                        ),
                        shape = RoundedCornerShape(20.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = { sendAction() },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Send,
                            contentDescription = "Send",
                            modifier = Modifier.size(24.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .imePadding()
            ) {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(uiState.messages, key = { it.id }) { message ->
                        ChatMessageItem(
                            message = message,
                            onCopy = { viewModel.copyMessageContent(message.id) }
                        )
                    }

                    if (uiState.isStreaming && (messages.isEmpty() || messages.last().isUser)) {
                        item(key = "streaming_indicator") {
                            StreamingIndicator()
                        }
                    }
                }

                Divider(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    thickness = 0.5.dp
                )

                TerminalKeysBar(
                    onKey = { seq -> viewModel.sendRawEscape(seq) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (showRestartCliDialog) {
        ConfirmDialog(
            title = "Restart CLI",
            text = "Exit Claude in this session and start it again.",
            confirm = "Restart",
            onDismiss = { showRestartCliDialog = false },
            onConfirm = viewModel::restartCli
        )
    }

    if (showRefreshTokenDialog) {
        ConfirmDialog(
            title = "Refresh Token",
            text = "Exit Claude in this session, refresh the API token, and start it again.",
            confirm = "Refresh",
            onDismiss = { showRefreshTokenDialog = false },
            onConfirm = viewModel::refreshToken
        )
    }

    closeConfirm?.let { session ->
        ConfirmDialog(
            title = "Close session",
            text = "Exit Claude in \"${session.displayName}\" on ${session.deviceName}? The conversation is kept.",
            confirm = "Close",
            onDismiss = { closeConfirm = null },
            onConfirm = { viewModel.closeSession(session.name) }
        )
    }

    uiState.error?.let { error ->
        ConfirmDialog(
            title = "Something went wrong",
            text = error,
            confirm = "OK",
            onDismiss = viewModel::clearError,
            onConfirm = {},
            cancel = null
        )
    }
}

@Composable
private fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    cancel: String? = "Cancel"
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm) }
        },
        dismissButton = cancel?.let {
            { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(it) } }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatMessageItem(
    message: ChatMessage,
    onCopy: () -> String?
) {
    val clipboardManager = LocalClipboardManager.current

    if (message.isUser) {
        // User message — right-aligned warm bubble
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.End
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.widthIn(max = 300.dp)
            ) {
                Text(
                    text = message.content,
                    style = TextStyle(
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        letterSpacing = 0.2.sp
                    ),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
    } else {
        // Assistant message — terminal output, monospace, horizontally scrollable
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .combinedClickable(
                    onClick = {},
                    onLongClick = {
                        onCopy()?.let { content ->
                            clipboardManager.setText(AnnotatedString(content))
                        }
                    }
                )
        ) {
            Text(
                text = message.content,
                style = TextStyle(
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    letterSpacing = 0.sp,
                    fontFamily = FontFamily.Monospace
                ),
                color = MaterialTheme.colorScheme.onBackground,
                softWrap = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            )

            // Action row — always visible, like Claude iOS
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Copy button
                IconButton(
                    onClick = {
                        onCopy()?.let { content ->
                            clipboardManager.setText(AnnotatedString(content))
                        }
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = "Copy",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                }
            }
        }
    }
}

@Composable
fun StreamingIndicator(
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "streaming")
    val dotColor = MaterialTheme.colorScheme.primary

    Row(
        modifier = modifier.padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(3) { index ->
            val alpha by infiniteTransition.animateFloat(
                initialValue = 0.2f,
                targetValue = 0.8f,
                animationSpec = infiniteRepeatable(
                    animation = tween(
                        durationMillis = 500,
                        delayMillis = index * 160,
                        easing = LinearEasing
                    ),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "dot_$index"
            )

            Box(
                modifier = Modifier
                    .size(8.dp)
                    .alpha(alpha)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalKeysBar(
    onKey: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val keys = listOf(
        "Esc" to "\u001b",
        "C-c" to "\u0003",
        "C-b" to "\u0002",
        "Tab" to "\t",
        "⇧Tab" to "\u001b[Z",
        "Ent" to "\r",
        "⌫" to "\u007f",
        "←" to "\u001b[D",
        "↑" to "\u001b[A",
        "↓" to "\u001b[B",
        "→" to "\u001b[C",
    )

    // Surface(onClick) pads every key out to Material's 48dp minimum touch height,
    // but only draws ~26dp — the rest showed as a blank band, about one line tall,
    // between the terminal and the keys (worst on tablets). iOS draws the keys at
    // their natural height; match it.
    CompositionLocalProvider(LocalMinimumInteractiveComponentEnforcement provides false) {
    Row(
        modifier = modifier
            .padding(horizontal = 4.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        keys.forEach { (label, seq) ->
            Surface(
                onClick = { onKey(seq) },
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                tonalElevation = 2.dp,
                modifier = Modifier
                    .weight(1f)
                    .focusable(false)
            ) {
                Text(
                    text = label,
                    style = TextStyle(
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 2.dp, vertical = 6.dp),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
    }
}
