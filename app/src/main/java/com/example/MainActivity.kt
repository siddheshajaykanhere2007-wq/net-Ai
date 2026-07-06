package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.data.ChatMessage
import com.example.data.ChatSession
import com.example.ui.ChatViewModel
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                val viewModel: ChatViewModel = viewModel()
                MainDashboardScreen(viewModel = viewModel)
            }
        }
    }
}

// Model for parsed message chunks
sealed class MessagePart {
    data class Text(val content: String) : MessagePart()
    data class Code(val content: String, val language: String) : MessagePart()
}

// Parses standard markdown code blocks (e.g. ```kotlin ... ```)
fun parseMarkdown(text: String): List<MessagePart> {
    val parts = mutableListOf<MessagePart>()
    val regex = Regex("```(\\w*)\\n?([\\s\\S]*?)```")
    var lastIndex = 0

    regex.findAll(text).forEach { match ->
        val before = text.substring(lastIndex, match.range.first)
        if (before.isNotEmpty()) {
            parts.add(MessagePart.Text(before))
        }
        val language = match.groupValues[1]
        val code = match.groupValues[2]
        parts.add(MessagePart.Code(code, language))
        lastIndex = match.range.last + 1
    }

    if (lastIndex < text.length) {
        val remaining = text.substring(lastIndex)
        if (remaining.isNotEmpty()) {
            parts.add(MessagePart.Text(remaining))
        }
    }
    return parts
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainDashboardScreen(viewModel: ChatViewModel) {
    val sessions by viewModel.sessions.collectAsState()
    val activeSessionId by viewModel.activeSessionId.collectAsState()
    val activeSession by viewModel.activeSession.collectAsState()
    val activeMessages by viewModel.activeMessages.collectAsState()
    val inputText by viewModel.inputText.collectAsState()
    val isGenerating by viewModel.isGenerating.collectAsState()
    val isHighIntel by viewModel.isHighIntelligence.collectAsState()
    val isImageMode by viewModel.isImageGenerationMode.collectAsState()
    val attachedUri by viewModel.attachedFileUri.collectAsState()
    val attachedName by viewModel.attachedFileName.collectAsState()
    val attachedMime by viewModel.attachedFileMimeType.collectAsState()
    val errorMsg by viewModel.errorMessage.collectAsState()
    val userKey by viewModel.userApiKey.collectAsState()

    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    var showRenameDialog by remember { mutableStateOf<ChatSession?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var showApiKeySettings by remember { mutableStateOf(false) }

    // Error Toast handling
    val context = LocalContext.current
    LaunchedEffect(errorMsg) {
        errorMsg?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            viewModel.clearError()
        }
    }

    if (showRenameDialog != null) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = null },
            title = { Text("Rename Chat Session") },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    label = { Text("New Title") },
                    modifier = Modifier.fillMaxWidth().testTag("rename_input_field")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRenameDialog?.let {
                            viewModel.renameActiveChat(renameInput)
                        }
                        showRenameDialog = null
                    },
                    modifier = Modifier.testTag("confirm_rename_btn")
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Modal Navigation Drawer for Mobile Layouts
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.width(300.dp),
                drawerShape = RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp)
            ) {
                SidebarContent(
                    sessions = sessions,
                    activeId = activeSessionId,
                    userKey = userKey,
                    isHighIntel = isHighIntel,
                    activeMemory = activeSession?.memory ?: "",
                    onSessionSelected = { id ->
                        viewModel.activeSessionId.value = id
                        scope.launch { drawerState.close() }
                    },
                    onNewChat = {
                        viewModel.startNewChat()
                        scope.launch { drawerState.close() }
                    },
                    onRenameChat = { session ->
                        renameInput = session.title
                        showRenameDialog = session
                    },
                    onDeleteChat = { id ->
                        viewModel.deleteChat(id)
                    },
                    onToggleIntel = { viewModel.toggleHighIntelligence() },
                    onSaveKey = { viewModel.saveUserApiKey(it) },
                    showSettings = showApiKeySettings,
                    onToggleSettings = { showApiKeySettings = !showApiKeySettings }
                )
            }
        }
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            val width = maxWidth

            if (width >= 840.dp) {
                // DESKTOP LAYOUT: Left sidebar, main chat area, sliding right memory/settings side-sheet if opened
                Row(modifier = Modifier.fillMaxSize()) {
                    Card(
                        modifier = Modifier
                            .width(300.dp)
                            .fillMaxHeight()
                            .padding(end = 1.dp),
                        shape = RoundedCornerShape(0.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        SidebarContent(
                            sessions = sessions,
                            activeId = activeSessionId,
                            userKey = userKey,
                            isHighIntel = isHighIntel,
                            activeMemory = activeSession?.memory ?: "",
                            onSessionSelected = { viewModel.activeSessionId.value = it },
                            onNewChat = { viewModel.startNewChat() },
                            onRenameChat = { session ->
                                renameInput = session.title
                                showRenameDialog = session
                            },
                            onDeleteChat = { viewModel.deleteChat(it) },
                            onToggleIntel = { viewModel.toggleHighIntelligence() },
                            onSaveKey = { viewModel.saveUserApiKey(it) },
                            showSettings = showApiKeySettings,
                            onToggleSettings = { showApiKeySettings = !showApiKeySettings }
                        )
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        ChatInterface(
                            viewModel = viewModel,
                            activeSession = activeSession,
                            messages = activeMessages,
                            inputText = inputText,
                            isGenerating = isGenerating,
                            isImageMode = isImageMode,
                            attachedUri = attachedUri,
                            attachedName = attachedName,
                            attachedMime = attachedMime,
                            isHighIntel = isHighIntel,
                            onToggleDrawer = {
                                // Not used in desktop as sidebar is persistent
                            },
                            showDrawerIcon = false,
                            onOpenSettings = { showApiKeySettings = true }
                        )
                    }

                    // Supporting Pane (Memory Bank / Details Panel on PC)
                    AnimatedVisibility(
                        visible = activeSession?.memory?.isNotEmpty() == true,
                        enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
                        exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut()
                    ) {
                        Card(
                            modifier = Modifier
                                .width(280.dp)
                                .fillMaxHeight()
                                .padding(start = 1.dp),
                            shape = RoundedCornerShape(0.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Filled.Psychology,
                                        contentDescription = "Memory Bank",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Session Memory",
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                }
                                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                                Text(
                                    text = "OmniMind extracts facts from your chat dynamically to maintain persistent memory context:",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                    modifier = Modifier.padding(bottom = 12.dp)
                                )
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                ) {
                                    Text(
                                        text = activeSession?.memory ?: "",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontFamily = FontFamily.SansSerif,
                                        modifier = Modifier.padding(12.dp),
                                        lineHeight = 20.sp
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // MOBILE & TABLET LAYOUT: Drawer-based navigation
                ChatInterface(
                    viewModel = viewModel,
                    activeSession = activeSession,
                    messages = activeMessages,
                    inputText = inputText,
                    isGenerating = isGenerating,
                    isImageMode = isImageMode,
                    attachedUri = attachedUri,
                    attachedName = attachedName,
                    attachedMime = attachedMime,
                    isHighIntel = isHighIntel,
                    onToggleDrawer = {
                        scope.launch {
                            if (drawerState.isClosed) drawerState.open() else drawerState.close()
                        }
                    },
                    showDrawerIcon = true,
                    onOpenSettings = {
                        showApiKeySettings = true
                        scope.launch { drawerState.open() }
                    }
                )
            }
        }
    }
}

// Side Navigation Panel used both as persistent on Desktop and drawer on Mobile/Tablet
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SidebarContent(
    sessions: List<ChatSession>,
    activeId: Int?,
    userKey: String,
    isHighIntel: Boolean,
    activeMemory: String,
    onSessionSelected: (Int) -> Unit,
    onNewChat: () -> Unit,
    onRenameChat: (ChatSession) -> Unit,
    onDeleteChat: (Int) -> Unit,
    onToggleIntel: () -> Unit,
    onSaveKey: (String) -> Unit,
    showSettings: Boolean,
    onToggleSettings: () -> Unit
) {
    var apiKeyInput by remember(userKey) { mutableStateOf(userKey) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .padding(vertical = 16.dp, horizontal = 12.dp)
    ) {
        // App Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.tertiary
                            )
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = "OmniMind AI",
                    fontWeight = FontWeight.Black,
                    fontSize = 18.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Adaptive Intelligence",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // New Chat Button
        Button(
            onClick = onNewChat,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag("new_chat_button"),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary
            ),
            shape = RoundedCornerShape(14.dp)
        ) {
            Icon(Icons.Filled.Add, contentDescription = "New Chat")
            Spacer(modifier = Modifier.width(8.dp))
            Text("New Chat Thread", fontWeight = FontWeight.SemiBold)
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Chats Header
        Text(
            text = "CHATS HISTORY",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )

        // Session List
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (sessions.isEmpty()) {
                item {
                    Text(
                        text = "No prior chats yet",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            } else {
                items(sessions, key = { it.id }) { session ->
                    val isActive = session.id == activeId
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSessionSelected(session.id) }
                            .testTag("chat_item_${session.id}"),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isActive) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                Color.Transparent
                            }
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (isActive) Icons.Filled.ChatBubble else Icons.Outlined.ChatBubbleOutline,
                                    contentDescription = null,
                                    tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = session.title,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isActive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                            }

                            // Operations
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onRenameChat(session) },
                                    modifier = Modifier.size(24.dp).testTag("rename_chat_${session.id}")
                                ) {
                                    Icon(
                                        Icons.Filled.Edit,
                                        contentDescription = "Rename",
                                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                IconButton(
                                    onClick = { onDeleteChat(session.id) },
                                    modifier = Modifier.size(24.dp).testTag("delete_chat_${session.id}")
                                ) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = "Delete",
                                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.7f),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

        // AI Memory Display (Only showing if not empty and on Mobile Drawer layout)
        if (activeMemory.isNotEmpty()) {
            Text(
                text = "🧠 MEMORY PROFILE",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    Text(
                        text = activeMemory,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        // Settings Toggle Panel
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            )
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                // Intelligence Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Science,
                            contentDescription = null,
                            tint = if (isHighIntel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "High Intelligence",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Switch(
                        checked = isHighIntel,
                        onCheckedChange = { onToggleIntel() },
                        modifier = Modifier.scale(0.8f).testTag("intel_switch")
                    )
                }

                // API Key Settings
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleSettings() }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Key,
                            contentDescription = null,
                            tint = if (userKey.isNotEmpty()) Color(0xFF10B981) else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (userKey.isNotEmpty()) "API Key Active" else "Setup API Key",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Icon(
                        if (showSettings) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                }

                AnimatedVisibility(visible = showSettings) {
                    Column(modifier = Modifier.padding(top = 8.dp)) {
                        OutlinedTextField(
                            value = apiKeyInput,
                            onValueChange = { apiKeyInput = it },
                            label = { Text("Gemini API Key") },
                            placeholder = { Text("AIzaSy...") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("api_key_field"),
                            textStyle = LocalTextStyle.current.copy(fontSize = 12.sp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = { onSaveKey(apiKeyInput) },
                            modifier = Modifier.fillMaxWidth().height(36.dp).testTag("save_api_key_btn"),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Text("Apply Key", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

// Active Conversation Screen
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatInterface(
    viewModel: ChatViewModel,
    activeSession: ChatSession?,
    messages: List<ChatMessage>,
    inputText: String,
    isGenerating: Boolean,
    isImageMode: Boolean,
    attachedUri: Uri?,
    attachedName: String?,
    attachedMime: String?,
    isHighIntel: Boolean,
    onToggleDrawer: () -> Unit,
    showDrawerIcon: Boolean,
    onOpenSettings: () -> Unit
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    // File picker launcher
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { viewModel.attachFile(it) }
    }

    // Auto-scroll to bottom on new messages
    LaunchedEffect(messages.size, isGenerating) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = activeSession?.title ?: "OmniMind Chat",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isHighIntel) "Running: Gemini Pro (Deep Homework & Coding)" else "Running: Gemini Flash (Fast & Efficient)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                },
                navigationIcon = {
                    if (showDrawerIcon) {
                        IconButton(onClick = onToggleDrawer, modifier = Modifier.testTag("drawer_toggle")) {
                            Icon(Icons.Filled.Menu, contentDescription = "Menu")
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSettings, modifier = Modifier.testTag("top_settings_btn")) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            // Message List
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (messages.isEmpty()) {
                    // Modern Welcome Portal (Onboarding UI)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .background(
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                                            Color.Transparent
                                        )
                                    ),
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(40.dp)
                                    .animateContentSize()
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Text(
                            text = "How can OmniMind help you today?",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )

                        Text(
                            text = "I can generate code, analyze files, solve math homework, generate spectacular artwork, or just talk.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                            modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
                            lineHeight = 20.sp
                        )

                        // Feature Suggestion Cards
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.widthIn(max = 500.dp)
                        ) {
                            SuggestionChipItem(
                                title = "💻 Python Fibonacci code",
                                subtitle = "Generate code and explain its performance",
                                onClick = { viewModel.inputText.value = "Create a fast Fibonacci generator in Python and explain it step by step." }
                            )
                            SuggestionChipItem(
                                title = "🎨 Cyberpunk city sunset",
                                subtitle = "Toggle paintbrush and write details to generate artwork",
                                onClick = {
                                    viewModel.isImageGenerationMode.value = true
                                    viewModel.inputText.value = "A dramatic cyberpunk city sunset with neon holograms and flying cars, high fidelity, 8k"
                                }
                            )
                            SuggestionChipItem(
                                title = "📐 Solve complex calculus",
                                subtitle = "Get step-by-step school homework help",
                                onClick = { viewModel.inputText.value = "Can you help me solve this calculus problem step-by-step: Integrate x * ln(x) dx ?" }
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(messages, key = { it.id }) { message ->
                            ChatBubbleItem(message = message)
                        }

                        if (isGenerating) {
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(8.dp),
                                    horizontalArrangement = Arrangement.Start,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Card(
                                        shape = RoundedCornerShape(12.dp),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = "OmniMind is reasoning...",
                                                fontSize = 13.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Attachment and Action Bar
            Surface(
                modifier = Modifier.fillMaxWidth(),
                tonalElevation = 2.dp,
                shadowElevation = 4.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                ) {
                    // Active file attachment badge preview
                    AnimatedVisibility(visible = attachedUri != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (attachedMime?.startsWith("image/") == true) Icons.Filled.Image else Icons.Filled.Description,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = attachedName ?: "File Uploaded",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 200.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    IconButton(
                                        onClick = { viewModel.clearAttachment() },
                                        modifier = Modifier.size(16.dp).testTag("clear_attachment")
                                    ) {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = "Clear",
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Input Send Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // File paperclip button
                        IconButton(
                            onClick = { filePickerLauncher.launch("*/*") },
                            modifier = Modifier.testTag("attach_file_btn")
                        ) {
                            Icon(
                                Icons.Filled.AttachFile,
                                contentDescription = "Attach File",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }

                        // Painting art brush button for image generation toggle
                        IconButton(
                            onClick = { viewModel.toggleImageGenerationMode() },
                            modifier = Modifier.testTag("toggle_image_btn")
                        ) {
                            Icon(
                                Icons.Filled.Palette,
                                contentDescription = "Generate Image",
                                tint = if (isImageMode) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // Input field
                        OutlinedTextField(
                            value = inputText,
                            onValueChange = { viewModel.inputText.value = it },
                            placeholder = {
                                Text(
                                    text = if (isImageMode) {
                                        "Describe the artwork you want..."
                                    } else {
                                        "Message OmniMind..."
                                    }
                                )
                            },
                            maxLines = 4,
                            shape = RoundedCornerShape(20.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = if (isImageMode) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp)
                                .testTag("message_input_field")
                        )

                        // Send action button
                        IconButton(
                            onClick = {
                                focusManager.clearFocus()
                                viewModel.sendMessage()
                            },
                            enabled = !isGenerating && (inputText.isNotBlank() || attachedUri != null),
                            modifier = Modifier
                                .background(
                                    color = if (inputText.isNotBlank() || attachedUri != null) {
                                        if (isImageMode) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    shape = CircleShape
                                )
                                .size(40.dp)
                                .testTag("send_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.Send,
                                contentDescription = "Send Message",
                                tint = if (inputText.isNotBlank() || attachedUri != null) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

// Clickable welcome suggest chip
@Composable
fun SuggestionChipItem(
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

// Single Chat message bubble
@Composable
fun ChatBubbleItem(message: ChatMessage) {
    val isUser = message.role == "user"
    val clipboardManager = LocalContext.current.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val context = LocalContext.current

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier.widthIn(max = 320.dp),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
        ) {
            // Role Indicator header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 2.dp, start = 4.dp, end = 4.dp)
            ) {
                Icon(
                    imageVector = if (isUser) Icons.Filled.Person else Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(12.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (isUser) "You" else "OmniMind AI",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
                )
            }

            // Attached file card if uploaded by user
            if (message.localFileUri != null) {
                Card(
                    modifier = Modifier.padding(bottom = 4.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (message.localFileMimeType?.startsWith("image/") == true) Icons.Filled.Image else Icons.Filled.Description,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = message.localFileName ?: "Attached document",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        // Thumbnail image if it was an image
                        if (message.localFileMimeType?.startsWith("image/") == true) {
                            Spacer(modifier = Modifier.height(4.dp))
                            AsyncImage(
                                model = message.localFileUri,
                                contentDescription = "Attached image",
                                modifier = Modifier
                                    .size(120.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop
                            )
                        }
                    }
                }
            }

            // Text / Code Message Bubble
            Card(
                shape = RoundedCornerShape(
                    topStart = 16.dp,
                    topEnd = 16.dp,
                    bottomStart = if (isUser) 16.dp else 4.dp,
                    bottomEnd = if (isUser) 4.dp else 16.dp
                ),
                colors = CardDefaults.cardColors(
                    containerColor = if (isUser) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    if (message.text.isNotEmpty()) {
                        val parsedParts = parseMarkdown(message.text)
                        parsedParts.forEach { part ->
                            when (part) {
                                is MessagePart.Text -> {
                                    Text(
                                        text = part.content,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        lineHeight = 20.sp
                                    )
                                }
                                is MessagePart.Code -> {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Card(
                                        shape = RoundedCornerShape(8.dp),
                                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)), // Dark slate background for code
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = part.language.uppercase().ifEmpty { "CODE" },
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFF94A3B8),
                                                    fontFamily = FontFamily.Monospace
                                                )
                                                IconButton(
                                                    onClick = {
                                                        clipboardManager.setPrimaryClip(
                                                            ClipData.newPlainText("Copied Code", part.content)
                                                        )
                                                        Toast.makeText(context, "Code copied to clipboard", Toast.LENGTH_SHORT).show()
                                                    },
                                                    modifier = Modifier.size(24.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Filled.ContentCopy,
                                                        contentDescription = "Copy",
                                                        tint = Color(0xFF94A3B8),
                                                        modifier = Modifier.size(12.dp)
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = part.content,
                                                fontSize = 12.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = Color(0xFFF1F5F9), // Light grey text in code block
                                                lineHeight = 16.sp,
                                                modifier = Modifier.horizontalScroll(rememberScrollState())
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                }
                            }
                        }
                    }

                    // Render Generated Image if present
                    if (message.isImageGeneration && message.generatedImageUrl != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            AsyncImage(
                                model = message.generatedImageUrl,
                                contentDescription = "Generated artwork",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        }
                    }
                }
            }
        }
    }
}
