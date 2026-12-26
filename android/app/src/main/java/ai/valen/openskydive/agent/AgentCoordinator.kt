package ai.valen.openskydive.agent

import android.content.Context
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import ai.valen.openskydive.data.ConfigStore
import ai.valen.openskydive.model.AgentAction
import ai.valen.openskydive.model.AgentMode
import ai.valen.openskydive.model.AgentPhase
import ai.valen.openskydive.model.LogEntry
import ai.valen.openskydive.network.VisionClient
import ai.valen.openskydive.service.OverlayControllerService
import ai.valen.openskydive.service.ScreenCaptureService
import ai.valen.openskydive.service.SkydiveAccessibilityService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AgentCoordinator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @Volatile
    private var vision: VisionClient? = null
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private fun visionFor(context: Context): VisionClient =
        vision ?: synchronized(this) {
            vision ?: VisionClient(context.applicationContext).also { vision = it }
        }

    private var activeJob: Job? = null
    private var approvalSignal: CompletableDeferred<Boolean>? = null
    private var nextLogId = 1L
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val _phase = MutableStateFlow(AgentPhase.IDLE)
    val phase: StateFlow<AgentPhase> = _phase

    private val _statusText = MutableStateFlow("Ready")
    val statusText: StateFlow<String> = _statusText

    private val _pendingAction = MutableStateFlow<AgentAction?>(null)
    val pendingAction: StateFlow<AgentAction?> = _pendingAction

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking

    fun initTts(context: Context) {
        if (tts != null) return
        val appCtx = context.applicationContext
        tts = TextToSpeech(appCtx) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.getDefault()
                ttsReady = true
            }
        }.apply {
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    _isSpeaking.value = true
                }

                override fun onDone(utteranceId: String?) {
                    _isSpeaking.value = false
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    _isSpeaking.value = false
                }
            })
        }
    }

    private fun speakIfEnabled(context: Context, store: ConfigStore, text: String) {
        if (!store.load().speakReplies || text.isBlank()) return
        initTts(context)
        if (ttsReady) {
            tts?.speak(text.take(200), TextToSpeech.QUEUE_FLUSH, null, "skydive_reply")
        }
    }

    fun submitCommand(goal: String, context: Context, store: ConfigStore) {
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) return
        val appCtx = context.applicationContext
        initTts(appCtx)
        abort(silent = true)

        val config = store.load()

        // Instant zero-API local shortcut for direct app launching & navigation
        if (!config.guideOnly) {
            when (val shortcut = AppRegistry.tryLocalShortcut(cleanGoal)) {
                is AppRegistry.LocalShortcut.App -> {
                    addLog("You: $cleanGoal")
                    val res = AppRegistry.launchApp(appCtx, shortcut.name)
                    res.onSuccess { app ->
                        val msg = "Opened ${app.label}"
                        _phase.value = AgentPhase.DONE
                        _statusText.value = msg
                        addLog(msg)
                        speakIfEnabled(appCtx, store, msg)
                    }.onFailure { err ->
                        setError(err.message ?: "App not found")
                    }
                    return
                }
                is AppRegistry.LocalShortcut.Url -> {
                    addLog("You: $cleanGoal")
                    if (AppRegistry.openUrl(appCtx, shortcut.url)) {
                        val msg = "Opened ${shortcut.url}"
                        _phase.value = AgentPhase.DONE
                        _statusText.value = msg
                        addLog(msg)
                        speakIfEnabled(appCtx, store, msg)
                    } else {
                        setError("Could not open ${shortcut.url}")
                    }
                    return
                }
                is AppRegistry.LocalShortcut.Key -> {
                    val a11y = SkydiveAccessibilityService.instance
                    if (a11y != null) {
                        addLog("You: $cleanGoal")
                        activeJob = scope.launch {
                            val ok = a11y.execute(AgentAction.KeyPress(shortcut.key))
                            val msg = if (ok) "Executed ${shortcut.key}" else "Could not execute ${shortcut.key}"
                            _phase.value = if (ok) AgentPhase.DONE else AgentPhase.ERROR
                            _statusText.value = msg
                            addLog(msg, isError = !ok)
                        }
                        return
                    }
                }
                null -> {}
            }
        }

        val a11y = SkydiveAccessibilityService.instance
        val capture = ScreenCaptureService.instance

        if (a11y == null) {
            setError("Enable 'Open Skydive Control' in Accessibility settings first.")
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && capture == null) {
            setError("Tap 'Enable Screen' in Permissions to let the assistant see your screen.")
            return
        }

        val profile = store.loadProfile()

        val goalLower = cleanGoal.lowercase()
        val allApps = AppRegistry.listInstalledApps(appCtx).map { it.label }
        val mentioned = allApps.filter { goalLower.contains(it.lowercase()) }
        val others = allApps.filterNot { it in mentioned }
        val installedAppNames = (mentioned + others).take(120)

        activeJob = scope.launch {
            val history = mutableListOf<String>()
            val recentActionKeys = ArrayDeque<String>()
            var stepFeedback: String? = null
            addLog("You (${config.agentMode.label}): $cleanGoal")
            try {
                var round = 0
                while (isActive) {
                    round++
                    var planned: List<AgentAction>? = null
                    var lastErr: Throwable? = null
                    for (attempt in 1..3) {
                        _phase.value = AgentPhase.CAPTURING
                        _statusText.value = "Seeing screen (step $round)…"
                        a11y.showPendingTarget(null, null)
                        OverlayControllerService.setTemporarilyHidden(true)
                        delay(140)

                        val frame = try {
                            a11y.takeLiveScreenshotBase64() ?: capture?.captureJpegBase64()
                        } finally {
                            OverlayControllerService.setTemporarilyHidden(false)
                        } ?: throw IllegalStateException(
                            "Could not capture screen. Enable Screen permission or re-toggle Accessibility."
                        )
                        val (b64, widthPx, heightPx) = frame
                        val controls = a11y.collectVisibleControls()
                        val screenText = a11y.collectVisibleScreenText()
                        val fgPkg = a11y.foregroundPackageName()
                        Log.d("OpenSkydive", "Round $round.$attempt mode=${config.agentMode.id} fg=$fgPkg controls=${controls.size}")

                        _phase.value = AgentPhase.THINKING
                        _statusText.value = "Thinking (${config.provider.shortLabel} · step $round)…"
                        try {
                            planned = visionFor(appCtx).planActions(
                                config = config,
                                profile = profile,
                                goal = cleanGoal,
                                screenshotBase64Jpeg = b64,
                                screenWidthPx = widthPx,
                                screenHeightPx = heightPx,
                                controls = controls,
                                screenText = screenText,
                                installedApps = installedAppNames,
                                foregroundPackage = fgPkg,
                                history = history,
                                stepFeedback = stepFeedback,
                                round = round
                            )
                            stepFeedback = null
                            break
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            lastErr = e
                            val msg = e.message.orEmpty()
                            Log.w("OpenSkydive", "Round $round attempt $attempt failed: $msg")
                            if (msg.contains("401") || msg.contains("403") || msg.contains("API key") || msg.contains("Nothing listening")) {
                                throw e
                            }
                            stepFeedback = "Previous reply failed (${msg.take(120)}). Return ONLY valid minified JSON with coordinates 0..1000."
                            if (attempt < 3) {
                                val isSlowOrBusy = msg.contains("timeout", ignoreCase = true) ||
                                    msg.contains("busy", ignoreCase = true) ||
                                    msg.contains("503")
                                addLog("Retrying step $round (${msg.take(60)})…")
                                delay(if (isSlowOrBusy) 6000L else 1200L)
                            }
                        }
                    }

                    val actions = planned ?: throw (lastErr ?: IllegalStateException("Planning failed"))
                    Log.d("OpenSkydive", "Round $round planned=${actions.map { it.name }}")

                    var finished = false
                    for (idx in actions.indices) {
                        val action = actions[idx]
                        val nextAction = actions.getOrNull(idx + 1)
                        if (action is AgentAction.Done) {
                            _phase.value = AgentPhase.DONE
                            _statusText.value = action.text
                            addLog("Assistant: ${action.text}")
                            speakIfEnabled(appCtx, store, action.text)
                            finished = true
                            break
                        }

                        if (action.isVisibleOnly) {
                            a11y.execute(action)
                            if (action is AgentAction.WaitMs) {
                                _statusText.value = "Watching (${action.ms}ms)…"
                                delay(action.ms.toLong())
                            } else {
                                val desc = ActionParser.describe(action)
                                history.add(desc)
                                addLog(desc)
                            }
                            continue
                        }

                        showPreviewMarker(a11y, action)
                        val autoLoop = config.agentMode != AgentMode.GUIDED || config.autoApproveSafe
                        val needsConfirm = !autoLoop || (config.confirmBeforeSubmit && action.review != null)
                        if (needsConfirm) {
                            _phase.value = AgentPhase.AWAITING_APPROVAL
                            _pendingAction.value = action
                            val desc = ActionParser.describe(action)
                            _statusText.value = action.review?.let { "Review ($it): $desc" } ?: "Approve: $desc"

                            val deferred = CompletableDeferred<Boolean>()
                            approvalSignal = deferred
                            val approved = deferred.await()
                            approvalSignal = null
                            _pendingAction.value = null
                            a11y.showPendingTarget(null, null)

                            if (!approved) {
                                addLog("Skipped: $desc")
                                _phase.value = AgentPhase.IDLE
                                _statusText.value = "Cancelled"
                                return@launch
                            }
                        } else {
                            a11y.showPendingTarget(null, null)
                        }

                        _phase.value = AgentPhase.EXECUTING
                        val desc = ActionParser.describe(action)
                        val actionKey = desc.replace(Regex("\\s*\\[c\\d+]"), "")
                        recentActionKeys.addLast(actionKey)
                        if (recentActionKeys.size > 6) recentActionKeys.removeFirst()
                        val recentSameCount = recentActionKeys.count { it == actionKey }
                        if (recentSameCount >= 3) {
                            stepFeedback = "Loop detected on '$desc'. Do NOT repeat it. Choose a role=input field, scroll, or pick another control."
                            addLog("Loop guard: skipping repeated $desc")
                            delay(300L)
                            break
                        }
                        _statusText.value = desc
                        val ok = a11y.execute(action)
                        Log.d("OpenSkydive", "Executed $desc ok=$ok")
                        history.add(if (ok) desc else "$desc (failed)")
                        addLog(if (ok) desc else "Failed: $desc", isError = !ok)
                        if (!ok) {
                            stepFeedback = "Action '$desc' failed. Inspect uiControls and try a valid control ID or openApp."
                        }
                        val settleMs = if (action is AgentAction.OpenApp || action is AgentAction.OpenUrl || action is AgentAction.OpenSettings) 1200L else 450L
                        delay(settleMs)
                        val allowSameScreenFollowUp =
                            ((action is AgentAction.Tap || action is AgentAction.DoubleTap || action is AgentAction.LongPress) && nextAction is AgentAction.TypeText) ||
                                (action is AgentAction.TypeText && (nextAction is AgentAction.KeyPress || nextAction is AgentAction.Tap)) ||
                                (nextAction != null && nextAction.isVisibleOnly)
                        if (!allowSameScreenFollowUp) {
                            break
                        }
                    }
                    if (finished) return@launch
                }
            } catch (_: CancellationException) {
                _phase.value = AgentPhase.IDLE
                _statusText.value = "Stopped"
            } catch (t: Throwable) {
                setError(t.message ?: "Command failed")
            } finally {
                _pendingAction.value = null
                approvalSignal = null
                SkydiveAccessibilityService.instance?.showPendingTarget(null, null)
            }
        }
    }

    fun approvePending() {
        approvalSignal?.complete(true)
    }

    fun skipPending() {
        approvalSignal?.complete(false)
    }

    fun abort(silent: Boolean = false) {
        val hadWork = activeJob?.isActive == true || _pendingAction.value != null || approvalSignal != null
        approvalSignal?.cancel()
        approvalSignal = null
        activeJob?.cancel()
        activeJob = null
        _pendingAction.value = null
        tts?.stop()
        _isSpeaking.value = false
        SkydiveAccessibilityService.instance?.clearAnnotations()
        if (!silent) {
            _phase.value = AgentPhase.IDLE
            _statusText.value = "Stopped"
            if (hadWork) addLog("Stopped by user")
        }
    }

    private fun showPreviewMarker(a11y: SkydiveAccessibilityService, action: AgentAction) {
        when (action) {
            is AgentAction.Tap -> a11y.showPendingTarget(action.x, action.y)
            is AgentAction.DoubleTap -> a11y.showPendingTarget(action.x, action.y)
            is AgentAction.LongPress -> a11y.showPendingTarget(action.x, action.y)
            is AgentAction.Drag -> a11y.showPendingTarget(action.x, action.y)
            is AgentAction.Scroll -> a11y.showPendingTarget(action.x, action.y)
            else -> a11y.showPendingTarget(null, null)
        }
    }

    private fun setError(msg: String) {
        _phase.value = AgentPhase.ERROR
        _statusText.value = msg
        addLog(msg, isError = true)
    }

    fun addLog(summary: String, detail: String = "", isError: Boolean = false) {
        val entry = LogEntry(
            id = nextLogId++,
            timestamp = timeFmt.format(Date()),
            summary = summary,
            detail = detail,
            isError = isError
        )
        _logs.value = (listOf(entry) + _logs.value).take(40)
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }
}
