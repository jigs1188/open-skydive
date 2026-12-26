package ai.valen.openskydive.ui

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Assistant
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.valen.openskydive.agent.ActionParser
import ai.valen.openskydive.agent.AgentCoordinator
import ai.valen.openskydive.agent.AppRegistry
import ai.valen.openskydive.agent.LocalGgufEngine
import ai.valen.openskydive.model.AgentAction
import ai.valen.openskydive.model.AgentMode
import ai.valen.openskydive.model.AgentPhase
import ai.valen.openskydive.model.ConnectionConfig
import ai.valen.openskydive.model.LogEntry
import ai.valen.openskydive.model.ModelOption
import ai.valen.openskydive.model.PersonalProfile
import ai.valen.openskydive.model.ProbeResult
import ai.valen.openskydive.model.VisionProvider
import ai.valen.openskydive.network.VisionClient
import ai.valen.openskydive.ui.theme.SkydiveColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    initialConfig: ConnectionConfig,
    initialProfile: PersonalProfile,
    loadKeyForProvider: (VisionProvider) -> String,
    onSaveConfig: (ConnectionConfig) -> Unit,
    onSaveProfile: (PersonalProfile) -> Unit,
    onPickResumeFile: ((String) -> Unit) -> Unit,
    onPickGgufFile: ((Uri) -> Unit) -> Unit,
    accessibilityReady: Boolean,
    captureReady: Boolean,
    overlayReady: Boolean,
    micReady: Boolean,
    hudRunning: Boolean,
    liveMicActive: Boolean,
    phase: AgentPhase,
    statusText: String,
    pendingAction: AgentAction?,
    logs: List<LogEntry>,
    onRunCommand: (String) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestScreenCapture: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onToggleHud: () -> Unit,
    onToggleLiveMic: () -> Unit,
    onClearLogs: () -> Unit
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var config by remember { mutableStateOf(initialConfig) }
    var profile by remember { mutableStateOf(initialProfile) }
    var profileSavedBanner by remember { mutableStateOf<String?>(null) }
    var commandDraft by remember { mutableStateOf("") }
    var showPermissions by remember { mutableStateOf(!(accessibilityReady && captureReady && overlayReady && micReady)) }

    var showKey by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var importingGguf by remember { mutableStateOf(false) }
    var loadingModels by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }
    var fetchedModels by remember { mutableStateOf<List<ModelOption>>(emptyList()) }
    var modelSearch by remember { mutableStateOf("") }
    var visionOnlyFilter by remember { mutableStateOf(false) }
    var probe by remember { mutableStateOf<ProbeResult?>(null) }
    var savedBanner by remember { mutableStateOf<String?>(null) }

    val localGgufStatus by LocalGgufEngine.status.collectAsState()
    val localGgufLoadedPath by LocalGgufEngine.loadedPath.collectAsState()
    val scope = rememberCoroutineScope()
    val visionClient = remember(context) { VisionClient(context.applicationContext) }
    val installedApps = remember { AppRegistry.listInstalledApps(context).take(12) }
    val readyCount = listOf(accessibilityReady, captureReady, overlayReady, micReady).count { it }

    Scaffold(
        containerColor = SkydiveColors.BgCanvas,
        topBar = {
            Surface(
                color = SkydiveColors.SurfaceCard,
                border = BorderStroke(1.dp, SkydiveColors.BorderHairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Open Skydive",
                            style = MaterialTheme.typography.titleLarge,
                            color = SkydiveColors.InkPrimary
                        )
                        Text(
                            "${config.agentMode.label} · ${config.provider.shortLabel} · ${config.model.ifBlank { "auto" }}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = SkydiveColors.InkSecondary
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (liveMicActive) {
                            Surface(shape = RoundedCornerShape(99.dp), color = SkydiveColors.StatusOkSoft) {
                                Text(
                                    "Live Mic",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = SkydiveColors.StatusOk,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = if (hudRunning) SkydiveColors.AccentCobaltSoft else SkydiveColors.SurfaceSubtle
                        ) {
                            Text(
                                if (hudRunning) "HUD On" else "Standby",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (hudRunning) SkydiveColors.AccentCobalt else SkydiveColors.InkSecondary,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            Column(modifier = Modifier.navigationBarsPadding()) {
                if (selectedTab == 0) {
                    Surface(
                        color = SkydiveColors.SurfaceCard,
                        border = BorderStroke(1.dp, SkydiveColors.BorderHairline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = commandDraft,
                                    onValueChange = { commandDraft = it },
                                    placeholder = { Text("Command agent (apply job, chat, open app…)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        val cmd = commandDraft.trim()
                                        if (cmd.isNotEmpty()) {
                                            commandDraft = ""
                                            onSaveConfig(config)
                                            onRunCommand(cmd)
                                        }
                                    },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(SkydiveColors.AccentCobalt)
                                ) {
                                    Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Run command", tint = Color.White)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onToggleLiveMic,
                                    border = BorderStroke(
                                        1.dp,
                                        if (liveMicActive) SkydiveColors.StatusOk else SkydiveColors.BorderHairline
                                    ),
                                    modifier = Modifier.height(44.dp)
                                ) {
                                    Icon(
                                        imageVector = if (liveMicActive) Icons.Outlined.Mic else Icons.Outlined.MicOff,
                                        contentDescription = "Live Mic",
                                        tint = if (liveMicActive) SkydiveColors.StatusOk else SkydiveColors.InkPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.size(6.dp))
                                    Text(if (liveMicActive) "Live Mic On" else "Live Mic")
                                }
                                Button(
                                    onClick = {
                                        onSaveConfig(config)
                                        onToggleHud()
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (hudRunning) SkydiveColors.StatusDanger else SkydiveColors.AccentCobalt
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                ) {
                                    Icon(
                                        imageVector = if (hudRunning) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.size(6.dp))
                                    Text(if (hudRunning) "Stop Floating HUD" else "Start Floating HUD")
                                }
                            }
                        }
                    }
                }
                NavigationBar(containerColor = SkydiveColors.SurfaceCard) {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Icon(Icons.Outlined.Assistant, contentDescription = null) },
                        label = { Text("Assistant") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Icon(Icons.Outlined.Person, contentDescription = null) },
                        label = { Text("Profile") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = { Icon(Icons.Outlined.Palette, contentDescription = null) },
                        label = { Text("Lab") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        icon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                        label = { Text("Settings") }
                    )
                }
            }
        }
    ) { padding ->
        when (selectedTab) {
            0 -> AssistantTab(
                padding = padding,
                agentMode = config.agentMode,
                onAgentModeChange = { mode ->
                    config = config.copy(agentMode = mode)
                    onSaveConfig(config)
                },
                readyCount = readyCount,
                showPermissions = showPermissions,
                onTogglePermissions = { showPermissions = !showPermissions },
                accessibilityReady = accessibilityReady,
                captureReady = captureReady,
                overlayReady = overlayReady,
                micReady = micReady,
                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                onRequestScreenCapture = onRequestScreenCapture,
                onOpenOverlaySettings = onOpenOverlaySettings,
                onRequestMicPermission = onRequestMicPermission,
                installedApps = installedApps.map { it.label },
                onQuickCommand = { cmd ->
                    onSaveConfig(config)
                    onRunCommand(cmd)
                },
                phase = phase,
                statusText = statusText,
                pendingAction = pendingAction,
                logs = logs,
                onClearLogs = onClearLogs
            )
            1 -> ProfileTab(
                padding = padding,
                profile = profile,
                savedBanner = profileSavedBanner,
                onProfileChange = {
                    profile = it
                    profileSavedBanner = null
                },
                onPickResumeFile = {
                    onPickResumeFile { pickedName ->
                        val updated = profile.copy(resumeFileName = pickedName)
                        profile = updated
                        onSaveProfile(updated)
                        profileSavedBanner = "Saved resume file: $pickedName"
                    }
                },
                onSaveProfile = {
                    onSaveProfile(profile)
                    profileSavedBanner = "Personal profile & chat guidelines saved (encrypted)."
                }
            )
            2 -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { PracticeCanvasCard() }
            }
            3 -> SettingsTab(
                padding = padding,
                config = config,
                onConfigChange = { next ->
                    config = next
                    onSaveConfig(next)
                },
                loadKeyForProvider = loadKeyForProvider,
                showKey = showKey,
                onToggleShowKey = { showKey = !showKey },
                testing = testing,
                importingGguf = importingGguf,
                localGgufStatus = localGgufStatus,
                localGgufLoaded = localGgufLoadedPath != null,
                loadingModels = loadingModels,
                probe = probe,
                savedBanner = savedBanner,
                onImportGguf = {
                    probe = null
                    savedBanner = null
                    onPickGgufFile { uri ->
                        importingGguf = true
                        scope.launch {
                            runCatching { LocalGgufEngine.importFromUri(context, uri) }
                                .onSuccess { file ->
                                    val updated = config.copy(model = file.name)
                                    config = updated
                                    onSaveConfig(updated)
                                    savedBanner = "Imported ${file.name} (${file.length() / (1024L * 1024L)} MB)"
                                }.onFailure { err ->
                                    probe = ProbeResult(false, err.message ?: "Failed to import .gguf file")
                                }
                            importingGguf = false
                        }
                    }
                },
                onUnloadGguf = {
                    scope.launch {
                        LocalGgufEngine.unloadNow()
                        savedBanner = "Unloaded in-app GGUF model."
                    }
                },
                onTestVision = {
                    testing = true
                    probe = null
                    savedBanner = null
                    onSaveConfig(config)
                    scope.launch {
                        var activeConfig = config
                        if (activeConfig.model.isBlank() || activeConfig.model == "local-model") {
                            visionClient.listModels(activeConfig).onSuccess { list ->
                                val picked = list.firstOrNull { !it.isUtilityOnly } ?: list.firstOrNull()
                                if (picked != null) {
                                    activeConfig = activeConfig.copy(model = picked.id)
                                    config = activeConfig
                                    onSaveConfig(activeConfig)
                                }
                            }
                        }
                        val res = visionClient.testConnection(activeConfig)
                        probe = res
                        testing = false
                    }
                },
                onBrowseModels = {
                    loadingModels = true
                    probe = null
                    savedBanner = null
                    scope.launch {
                        val res = visionClient.listModels(config)
                        loadingModels = false
                        res.onSuccess { list ->
                            if (list.size == 1) {
                                val only = list.first()
                                config = config.copy(model = only.id)
                                onSaveConfig(config)
                                savedBanner = "Selected active model: ${only.id}"
                            } else {
                                fetchedModels = list
                                modelSearch = ""
                                visionOnlyFilter = false
                                showModelSheet = true
                            }
                        }.onFailure { err ->
                            probe = ProbeResult(false, err.message ?: "Failed to fetch models")
                        }
                    }
                },
                onSaveExplicit = {
                    onSaveConfig(config)
                    savedBanner = "Saved encrypted settings for ${config.provider.shortLabel}."
                },
                onClearProbe = {
                    probe = null
                    savedBanner = null
                }
            )
        }
    }

    if (showModelSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val filtered = remember(fetchedModels, modelSearch, visionOnlyFilter) {
            val q = modelSearch.trim().lowercase()
            fetchedModels.filter { m ->
                (!visionOnlyFilter || m.visionLikely) &&
                    (q.isEmpty() || m.id.lowercase().contains(q) || m.displayName.lowercase().contains(q))
            }
        }
        ModalBottomSheet(
            onDismissRequest = { showModelSheet = false },
            sheetState = sheetState,
            containerColor = SkydiveColors.SurfaceCard
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.75f)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Choose ${config.provider.shortLabel} Model (${filtered.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (fetchedModels.any { it.visionLikely }) {
                        FilterChip(
                            selected = visionOnlyFilter,
                            onClick = { visionOnlyFilter = !visionOnlyFilter },
                            label = { Text("Vision-likely") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = SkydiveColors.AccentCobaltSoft,
                                selectedLabelColor = SkydiveColors.AccentCobalt
                            )
                        )
                    }
                }
                OutlinedTextField(
                    value = modelSearch,
                    onValueChange = { modelSearch = it },
                    placeholder = { Text("Filter by model name or ID…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(filtered, key = { it.id }) { option ->
                        val selected = option.id == config.model
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) SkydiveColors.AccentCobaltSoft else SkydiveColors.BgCanvas,
                            border = BorderStroke(
                                1.dp,
                                if (selected) SkydiveColors.AccentCobalt else SkydiveColors.BorderHairline
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    config = config.copy(model = option.id)
                                    onSaveConfig(config)
                                    probe = null
                                    savedBanner = "Selected ${option.id}"
                                    showModelSheet = false
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        option.id,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.5.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = SkydiveColors.InkPrimary
                                    )
                                    if (option.displayName.isNotEmpty()) {
                                        Text(
                                            option.displayName,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = SkydiveColors.InkSecondary
                                        )
                                    }
                                }
                                if (option.visionLikely) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = SkydiveColors.AccentCobaltSoft
                                    ) {
                                        Text(
                                            "Vision",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = SkydiveColors.AccentCobalt,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                } else if (option.isUtilityOnly) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = SkydiveColors.StatusWarnSoft
                                    ) {
                                        Text(
                                            "Utility",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = SkydiveColors.StatusWarn,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantTab(
    padding: PaddingValues,
    agentMode: AgentMode,
    onAgentModeChange: (AgentMode) -> Unit,
    readyCount: Int,
    showPermissions: Boolean,
    onTogglePermissions: () -> Unit,
    accessibilityReady: Boolean,
    captureReady: Boolean,
    overlayReady: Boolean,
    micReady: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestScreenCapture: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestMicPermission: () -> Unit,
    installedApps: List<String>,
    onQuickCommand: (String) -> Unit,
    phase: AgentPhase,
    statusText: String,
    pendingAction: AgentAction?,
    logs: List<LogEntry>,
    onClearLogs: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SkydiveColors.SurfaceCard,
                border = BorderStroke(1.dp, SkydiveColors.BorderHairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Agent Loop Mode", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AgentMode.entries.forEach { mode ->
                            FilterChip(
                                selected = agentMode == mode,
                                onClick = { onAgentModeChange(mode) },
                                label = { Text(mode.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = SkydiveColors.AccentCobaltSoft,
                                    selectedLabelColor = SkydiveColors.AccentCobalt
                                )
                            )
                        }
                    }
                    Text(
                        when (agentMode) {
                            AgentMode.GUIDED -> "Asks confirmation before taps and typing."
                            AgentMode.AUTO_AGENT -> "Runs multi-step workflows (job forms, resume picker, search) continuously until finished or stopped."
                            AgentMode.WATCH_CHAT -> "Watches active chat continuously and replies based on your Profile rules until stopped."
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = SkydiveColors.InkSecondary
                    )
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SkydiveColors.SurfaceCard,
                border = BorderStroke(1.dp, SkydiveColors.BorderHairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onTogglePermissions() },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(if (readyCount == 4) SkydiveColors.StatusOk else SkydiveColors.StatusWarn)
                            )
                            Text(
                                if (readyCount == 4) "Phone Control Ready (4/4)" else "Permissions Setup ($readyCount/4)",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Text(
                            if (showPermissions) "Hide" else "Manage",
                            style = MaterialTheme.typography.labelMedium,
                            color = SkydiveColors.AccentCobalt
                        )
                    }
                    if (showPermissions) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PermissionChip("Accessibility", accessibilityReady, onOpenAccessibilitySettings, Modifier.weight(1f))
                            PermissionChip("Screen", captureReady, onRequestScreenCapture, Modifier.weight(1f))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PermissionChip("Overlay", overlayReady, onOpenOverlaySettings, Modifier.weight(1f))
                            PermissionChip("Microphone", micReady, onRequestMicPermission, Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        if (pendingAction != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = SkydiveColors.StatusWarnSoft,
                    border = BorderStroke(1.dp, SkydiveColors.StatusWarn),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Confirm Action: ${ActionParser.describe(pendingAction)}",
                            style = MaterialTheme.typography.titleMedium,
                            color = SkydiveColors.InkPrimary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { AgentCoordinator.skipPending() }, modifier = Modifier.weight(1f)) {
                                Text("Skip")
                            }
                            Button(
                                onClick = { AgentCoordinator.approvePending() },
                                colors = ButtonDefaults.buttonColors(containerColor = SkydiveColors.StatusOk),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Approve")
                            }
                        }
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SkydiveColors.SurfaceCard,
                border = BorderStroke(1.dp, SkydiveColors.BorderHairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Apps,
                            contentDescription = null,
                            tint = SkydiveColors.AccentCobalt,
                            modifier = Modifier.size(18.dp)
                        )
                        Text("Quick Launch & Device Tools", style = MaterialTheme.typography.titleMedium)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("Quick Settings", "Notifications", "Go Home").forEach { action ->
                            FilterChip(
                                selected = false,
                                onClick = { onQuickCommand(action) },
                                label = { Text(action) }
                            )
                        }
                        installedApps.forEach { appName ->
                            FilterChip(
                                selected = false,
                                onClick = { onQuickCommand("Open $appName") },
                                label = { Text("Open $appName") }
                            )
                        }
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SkydiveColors.SurfaceCard,
                border = BorderStroke(1.dp, SkydiveColors.BorderHairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Assistant Activity", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${phase.name.lowercase().replace('_', ' ')} · $statusText",
                                style = MaterialTheme.typography.labelMedium,
                                color = SkydiveColors.InkSecondary
                            )
                        }
                        if (logs.isNotEmpty()) {
                            TextButton(onClick = onClearLogs) { Text("Clear") }
                        }
                    }
                    if (logs.isEmpty()) {
                        Text(
                            "Fill your details in Profile, switch to Auto Agent or Watch & Reply, then tap Start Floating HUD to run tasks in a loop.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SkydiveColors.InkSecondary
                        )
                    } else {
                        logs.take(15).forEach { entry ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    entry.timestamp,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = SkydiveColors.InkMuted
                                )
                                Text(
                                    entry.summary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (entry.isError) SkydiveColors.StatusDanger else SkydiveColors.InkPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileTab(
    padding: PaddingValues,
    profile: PersonalProfile,
    savedBanner: String?,
    onProfileChange: (PersonalProfile) -> Unit,
    onPickResumeFile: () -> Unit,
    onSaveProfile: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SkydiveColors.SurfaceCard,
                border = BorderStroke(1.dp, SkydiveColors.BorderHairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Job Application & Personal Info", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Stored encrypted on-device. Used automatically when Auto Agent fills job forms or attaches your resume.",
                        style = MaterialTheme.typography.labelMedium,
                        color = SkydiveColors.InkSecondary
                    )
                    OutlinedTextField(
                        value = profile.fullName,
                        onValueChange = { onProfileChange(profile.copy(fullName = it)) },
                        label = { Text("Full Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = profile.email,
                        onValueChange = { onProfileChange(profile.copy(email = it)) },
                        label = { Text("Email Address") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = profile.phone,
                        onValueChange = { onProfileChange(profile.copy(phone = it)) },
                        label = { Text("Phone Number") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = profile.location,
                        onValueChange = { onProfileChange(profile.copy(location = it)) },
                        label = { Text("City / Preferred Location") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = profile.portfolioUrl,
                        onValueChange = { onProfileChange(profile.copy(portfolioUrl = it)) },
                        label = { Text("LinkedIn / GitHub / Portfolio URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = profile.resumeFileName,
                            onValueChange = { onProfileChange(profile.copy(resumeFileName = it)) },
                            label = { Text("Resume File Name / Path Hint") },
                            placeholder = { Text("e.g. Resume.pdf") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = onPickResumeFile,
                            modifier = Modifier.height(54.dp)
                        ) {
                            Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(4.dp))
                            Text("Pick")
                        }
                    }
                    OutlinedTextField(
                        value = profile.jobDetails,
                        onValueChange = { onProfileChange(profile.copy(jobDetails = it)) },
                        label = { Text("Experience, Skills, Notice Period & Salary") },
                        placeholder = { Text("e.g. 2 yrs Android/Kotlin, immediate joiner, open to remote") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SkydiveColors.SurfaceCard,
                border = BorderStroke(1.dp, SkydiveColors.BorderHairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Chat Auto-Reply Persona & Rules", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = profile.chatGuidelines,
                        onValueChange = { onProfileChange(profile.copy(chatGuidelines = it)) },
                        label = { Text("How should the agent reply in chats?") },
                        placeholder = { Text("e.g. Friendly, concise 1-2 lines, reply in English, never agree to payments") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = onSaveProfile,
                        colors = ButtonDefaults.buttonColors(containerColor = SkydiveColors.AccentCobalt),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text("Save Profile & Rules")
                    }
                    savedBanner?.let { StatusBanner(ok = true, text = it) }
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(
    padding: PaddingValues,
    config: ConnectionConfig,
    onConfigChange: (ConnectionConfig) -> Unit,
    loadKeyForProvider: (VisionProvider) -> String,
    showKey: Boolean,
    onToggleShowKey: () -> Unit,
    testing: Boolean,
    importingGguf: Boolean,
    localGgufStatus: String,
    localGgufLoaded: Boolean,
    loadingModels: Boolean,
    probe: ProbeResult?,
    savedBanner: String?,
    onImportGguf: () -> Unit,
    onUnloadGguf: () -> Unit,
    onTestVision: () -> Unit,
    onBrowseModels: () -> Unit,
    onSaveExplicit: () -> Unit,
    onClearProbe: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SkydiveColors.SurfaceCard,
                border = BorderStroke(1.dp, SkydiveColors.BorderHairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Vision Model Connection", style = MaterialTheme.typography.titleMedium)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VisionProvider.entries.forEach { provider ->
                            val selected = config.provider == provider
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val loadedKey = loadKeyForProvider(provider)
                                    onConfigChange(
                                        config.copy(
                                            provider = provider,
                                            baseUrl = provider.defaultBaseUrl,
                                            model = provider.defaultModel,
                                            apiKey = loadedKey
                                        )
                                    )
                                    onClearProbe()
                                },
                                label = { Text(provider.shortLabel) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = SkydiveColors.AccentCobaltSoft,
                                    selectedLabelColor = SkydiveColors.AccentCobalt
                                )
                            )
                        }
                    }

                    if (config.provider.usesInAppGguf) {
                        Text(
                            "Runs .gguf directly inside Open Skydive (foreground-protected; auto-unloads after 15 min idle). Status: $localGgufStatus",
                            style = MaterialTheme.typography.bodySmall,
                            color = SkydiveColors.InkSecondary
                        )
                    } else if (config.provider.requiresBaseUrl) {
                        OutlinedTextField(
                            value = config.baseUrl,
                            onValueChange = { onConfigChange(config.copy(baseUrl = it)) },
                            label = { Text("Base URL") },
                            placeholder = { Text(config.provider.defaultBaseUrl) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (config.provider == VisionProvider.POCKETPAL) {
                            Text(
                                "In PocketPal AI: enable Local API Server (port 8080), turn OFF Auto Offload/Load, then tap Browse.",
                                style = MaterialTheme.typography.bodySmall,
                                color = SkydiveColors.InkSecondary
                            )
                        }
                    } else {
                        Text(
                            "Endpoint: ${config.baseUrl}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            color = SkydiveColors.InkSecondary
                        )
                    }

                    if (config.provider.presetModels.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            config.provider.presetModels.forEach { preset ->
                                FilterChip(
                                    selected = config.model == preset,
                                    onClick = { onConfigChange(config.copy(model = preset)) },
                                    label = {
                                        Text(preset, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp)
                                    }
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = config.model,
                            onValueChange = { onConfigChange(config.copy(model = it)) },
                            label = { Text("Model ID") },
                            placeholder = {
                                Text(
                                    when {
                                        config.provider.usesInAppGguf -> "Imported .gguf filename"
                                        config.provider.allowsEmptyKey -> "Auto-detected from endpoint"
                                        else -> "Model ID"
                                    }
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            enabled = !loadingModels,
                            onClick = onBrowseModels,
                            modifier = Modifier.height(54.dp)
                        ) {
                            if (loadingModels) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Outlined.Search, contentDescription = "Browse models", modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Browse")
                            }
                        }
                    }

                    if (config.provider.usesInAppGguf) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                enabled = !importingGguf,
                                onClick = onImportGguf,
                                modifier = Modifier.weight(1f)
                            ) {
                                if (importingGguf) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.size(6.dp))
                                    Text("Importing…")
                                } else {
                                    Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Import .gguf")
                                }
                            }
                            if (localGgufLoaded) {
                                OutlinedButton(
                                    onClick = onUnloadGguf,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Unload Model")
                                }
                            }
                        }
                    }

                    if (!config.provider.usesInAppGguf) {
                        OutlinedTextField(
                            value = config.apiKey,
                            onValueChange = { onConfigChange(config.copy(apiKey = it)) },
                            label = { Text("API Key") },
                            placeholder = { Text(config.provider.keyHint) },
                            singleLine = true,
                            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = onToggleShowKey) {
                                    Icon(
                                        imageVector = if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = "Toggle key visibility"
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            enabled = !testing,
                            onClick = onTestVision,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (testing) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.size(6.dp))
                                Text("Testing…")
                            } else {
                                Text(if (config.provider.usesInAppGguf) "Load & Test" else "Test Vision")
                            }
                        }
                        Button(
                            onClick = onSaveExplicit,
                            colors = ButtonDefaults.buttonColors(containerColor = SkydiveColors.AccentCobalt),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Save Settings")
                        }
                    }

                    probe?.let { StatusBanner(ok = it.ok, text = it.message) }
                    savedBanner?.let { StatusBanner(ok = true, text = it) }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SkydiveColors.SurfaceCard,
                border = BorderStroke(1.dp, SkydiveColors.BorderHairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Voice, Loop & Safety Preferences", style = MaterialTheme.typography.titleMedium)

                    ToggleRow(
                        title = "Confirm before final Submit / Send",
                        subtitle = "Pauses on final Submit Application or Send Message even in Auto Agent / Watch & Reply mode.",
                        checked = config.confirmBeforeSubmit,
                        onCheckedChange = { onConfigChange(config.copy(confirmBeforeSubmit = it)) }
                    )
                    HorizontalDivider(color = SkydiveColors.BorderHairline)
                    ToggleRow(
                        title = "Start Floating HUD with Always-On Mic",
                        subtitle = "Continuously listens like Gemini Voice Assistant until paused or stopped.",
                        checked = config.alwaysOnMic,
                        onCheckedChange = { onConfigChange(config.copy(alwaysOnMic = it)) }
                    )
                    HorizontalDivider(color = SkydiveColors.BorderHairline)
                    ToggleRow(
                        title = "Speak assistant replies aloud (TTS)",
                        subtitle = "Reads back completed steps and answers hands-free.",
                        checked = config.speakReplies,
                        onCheckedChange = { onConfigChange(config.copy(speakReplies = it)) }
                    )
                    HorizontalDivider(color = SkydiveColors.BorderHairline)
                    ToggleRow(
                        title = "Guide only (mark without tapping)",
                        subtitle = "Draws rings and arrows only; blocks taps, app opens, and typing.",
                        checked = config.guideOnly,
                        onCheckedChange = { onConfigChange(config.copy(guideOnly = it)) }
                    )
                    HorizontalDivider(color = SkydiveColors.BorderHairline)
                    ToggleRow(
                        title = "Auto-confirm ordinary steps (Step Review mode)",
                        subtitle = "Skips per-tap prompts when running in Step Review mode.",
                        checked = config.autoApproveSafe,
                        onCheckedChange = { onConfigChange(config.copy(autoApproveSafe = it)) }
                    )

                    OutlinedTextField(
                        value = config.customInstructions,
                        onValueChange = { onConfigChange(config.copy(customInstructions = it)) },
                        label = { Text("Custom assistant instructions (optional)") },
                        placeholder = { Text("Example: Reply concisely and prefer Easy Apply jobs") },
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = SkydiveColors.InkSecondary)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun PermissionChip(
    label: String,
    ready: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (ready) SkydiveColors.StatusOk else SkydiveColors.BorderHairline),
        modifier = modifier.height(48.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (ready) SkydiveColors.StatusOk else SkydiveColors.StatusWarn)
        )
        Spacer(Modifier.size(8.dp))
        Text(
            text = if (ready) "$label OK" else "Enable $label",
            fontSize = 13.sp,
            color = if (ready) SkydiveColors.StatusOk else SkydiveColors.InkPrimary
        )
    }
}

@Composable
private fun StatusBanner(ok: Boolean, text: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (ok) SkydiveColors.StatusOkSoft else SkydiveColors.StatusDangerSoft,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = if (ok) SkydiveColors.StatusOk else SkydiveColors.StatusDanger,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                color = if (ok) SkydiveColors.StatusOk else SkydiveColors.StatusDanger
            )
        }
    }
}
