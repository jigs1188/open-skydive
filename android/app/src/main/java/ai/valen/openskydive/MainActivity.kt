package ai.valen.openskydive

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import ai.valen.openskydive.agent.AgentCoordinator
import ai.valen.openskydive.data.ConfigStore
import ai.valen.openskydive.service.OverlayControllerService
import ai.valen.openskydive.service.ScreenCaptureService
import ai.valen.openskydive.service.SkydiveAccessibilityService
import ai.valen.openskydive.ui.MainScreen
import ai.valen.openskydive.ui.theme.OpenSkydiveTheme

class MainActivity : ComponentActivity() {
    private lateinit var store: ConfigStore
    private var overlayGranted by mutableStateOf(false)
    private var micGranted by mutableStateOf(false)
    private var onResumePicked: ((String) -> Unit)? = null
    private var onGgufPicked: ((Uri) -> Unit)? = null

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            ScreenCaptureService.start(this, result.resultCode, result.data!!)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissions()
    }

    private val resumePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val name = queryDisplayName(uri) ?: uri.lastPathSegment.orEmpty()
            if (name.isNotBlank()) {
                onResumePicked?.invoke(name)
            }
        }
    }

    private val ggufPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onGgufPicked?.invoke(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ConfigStore(this)
        AgentCoordinator.initTts(this)
        refreshPermissions()

        setContent {
            val a11yConnected by SkydiveAccessibilityService.connected.collectAsState()
            val a11yReady = a11yConnected || SkydiveAccessibilityService.instance != null
            val projectionReady by ScreenCaptureService.ready.collectAsState()
            val captureReady = projectionReady || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && a11yReady)
            val hudRunning by OverlayControllerService.running.collectAsState()
            val liveMicActive by OverlayControllerService.liveMic.collectAsState()
            val phase by AgentCoordinator.phase.collectAsState()
            val statusText by AgentCoordinator.statusText.collectAsState()
            val pendingAction by AgentCoordinator.pendingAction.collectAsState()
            val logs by AgentCoordinator.logs.collectAsState()

            OpenSkydiveTheme {
                MainScreen(
                    initialConfig = store.load(),
                    initialProfile = store.loadProfile(),
                    loadKeyForProvider = { provider -> store.loadKeyFor(provider) },
                    onSaveConfig = { cfg -> store.save(cfg) },
                    onSaveProfile = { prof -> store.saveProfile(prof) },
                    onPickResumeFile = { callback ->
                        onResumePicked = callback
                        resumePickerLauncher.launch(
                            arrayOf(
                                "application/pdf",
                                "application/msword",
                                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                            )
                        )
                    },
                    onPickGgufFile = { callback ->
                        onGgufPicked = callback
                        ggufPickerLauncher.launch(arrayOf("*/*"))
                    },
                    accessibilityReady = a11yReady,
                    captureReady = captureReady,
                    overlayReady = overlayGranted,
                    micReady = micGranted,
                    hudRunning = hudRunning,
                    liveMicActive = liveMicActive,
                    phase = phase,
                    statusText = statusText,
                    pendingAction = pendingAction,
                    logs = logs,
                    onRunCommand = { cmd ->
                        AgentCoordinator.submitCommand(cmd, this, store)
                    },
                    onOpenAccessibilitySettings = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onRequestScreenCapture = {
                        requestNotificationPermissionIfNeeded()
                        val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        captureLauncher.launch(mgr.createScreenCaptureIntent())
                    },
                    onOpenOverlaySettings = {
                        val uri = Uri.parse("package:$packageName")
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri))
                    },
                    onRequestMicPermission = {
                        val perms = buildList {
                            add(Manifest.permission.RECORD_AUDIO)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        permissionLauncher.launch(perms.toTypedArray())
                    },
                    onToggleHud = {
                        if (hudRunning) {
                            AgentCoordinator.abort()
                            OverlayControllerService.stop(this)
                        } else if (!Settings.canDrawOverlays(this)) {
                            val uri = Uri.parse("package:$packageName")
                            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri))
                        } else {
                            requestNotificationPermissionIfNeeded()
                            OverlayControllerService.start(this)
                        }
                    },
                    onToggleLiveMic = {
                        if (!micGranted) {
                            permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                        } else if (!Settings.canDrawOverlays(this)) {
                            val uri = Uri.parse("package:$packageName")
                            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri))
                        } else {
                            requestNotificationPermissionIfNeeded()
                            if (!hudRunning) {
                                val cfg = store.load()
                                if (!cfg.alwaysOnMic) store.save(cfg.copy(alwaysOnMic = true))
                                OverlayControllerService.start(this)
                            } else {
                                val toggleIntent = Intent(this, OverlayControllerService::class.java).apply {
                                    action = OverlayControllerService.ACTION_TOGGLE_LIVE_MIC
                                }
                                startService(toggleIntent)
                            }
                        }
                    },
                    onClearLogs = { AgentCoordinator.clearLogs() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
    }

    private fun refreshPermissions() {
        SkydiveAccessibilityService.syncConnectionState()
        overlayGranted = Settings.canDrawOverlays(this)
        micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return null
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
        }
    }
}
