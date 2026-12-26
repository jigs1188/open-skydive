package ai.valen.openskydive.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import ai.valen.openskydive.agent.ActionParser
import ai.valen.openskydive.agent.AgentCoordinator
import ai.valen.openskydive.data.ConfigStore
import ai.valen.openskydive.model.AgentPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class OverlayControllerService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var store: ConfigStore
    private lateinit var wm: WindowManager
    private lateinit var params: WindowManager.LayoutParams

    private var rootView: LinearLayout? = null
    private var statusView: TextView? = null
    private var inputField: EditText? = null
    private var commandRow: LinearLayout? = null
    private var approvalRow: LinearLayout? = null
    private var approvalLabel: TextView? = null
    private var micButton: Button? = null
    private var toggleButton: Button? = null

    private var recognizer: SpeechRecognizer? = null
    private var restartJob: Job? = null
    private var listening = false
    private var continuousMode = false
    private var expanded = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        store = ConfigStore(this)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        ensureChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, buildNotification())
        }
        continuousMode = store.load().alwaysOnMic
        _liveMic.value = continuousMode
        attachHud()
        observeCoordinator()
        _running.value = true

        if (continuousMode) {
            scheduleRestartListening(300L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_TOGGLE_LIVE_MIC) {
            toggleLiveMic()
        }
        return START_STICKY
    }

    private fun attachHud() {
        val density = resources.displayMetrics.density
        val pad = (12 * density).toInt()

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(Color.argb(244, 17, 24, 39))
                cornerRadius = 18f * density
                setStroke((1 * density).toInt(), Color.parseColor("#334155"))
            }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dragBadge = TextView(this).apply {
            text = if (continuousMode) "Skydive · Live" else "Open Skydive"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val mic = pillButton(if (continuousMode) "Live" else "Mic", if (continuousMode) "#15803D" else "#1E293B", "#F8FAFC") {
            toggleLiveMic()
        }
        val toggleBtn = pillButton("Fold", "#1E293B", "#CBD5E1") {
            expanded = !expanded
            updateExpandedVisibility()
        }
        val stopBtn = pillButton("Stop", "#7F1D1D", "#FECACA") {
            continuousMode = false
            _liveMic.value = false
            stopListening()
            AgentCoordinator.abort()
            updateMicAppearance()
        }
        val closeBtn = pillButton("Exit", "#1E293B", "#94A3B8") {
            stopSelf()
        }

        header.addView(dragBadge)
        header.addView(mic)
        header.addView(toggleBtn)
        header.addView(stopBtn)
        header.addView(closeBtn)

        val status = TextView(this).apply {
            text = "Ready"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, (6 * density).toInt(), 0, (6 * density).toInt())
        }

        val cmdRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val edit = EditText(this).apply {
            hint = "Ask or command phone…"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding((10 * density).toInt(), (8 * density).toInt(), (10 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                cornerRadius = 10f * density
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val runBtn = pillButton("Go", "#205DE8", "#FFFFFF") {
            val cmd = inputField?.text?.toString().orEmpty().trim()
            if (cmd.isNotEmpty()) {
                inputField?.setText("")
                setOverlayFocusable(false)
                AgentCoordinator.submitCommand(cmd, this, store)
            }
        }

        cmdRow.addView(edit)
        cmdRow.addView(runBtn)

        val reviewPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        val reviewText = TextView(this).apply {
            setTextColor(Color.parseColor("#FDE68A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, 0, (6 * density).toInt())
        }
        val reviewActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val skipBtn = pillButton("Skip", "#334155", "#E2E8F0") {
            AgentCoordinator.skipPending()
        }
        val approveBtn = pillButton("Approve", "#15803D", "#FFFFFF") {
            AgentCoordinator.approvePending()
        }
        reviewActions.addView(skipBtn)
        reviewActions.addView(approveBtn)
        reviewPanel.addView(reviewText)
        reviewPanel.addView(reviewActions)

        card.addView(header)
        card.addView(status)
        card.addView(cmdRow)
        card.addView(reviewPanel)

        params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.94f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (28 * density).toInt()
        }

        edit.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                setOverlayFocusable(true)
            }
            false
        }
        card.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                setOverlayFocusable(false)
            }
            false
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        dragBadge.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (initialX + (event.rawX - initialTouchX)).toInt()
                    params.y = (initialY - (event.rawY - initialTouchY)).toInt().coerceAtLeast(12)
                    wm.updateViewLayout(card, params)
                    true
                }
                else -> false
            }
        }

        wm.addView(card, params)
        rootView = card
        statusView = status
        inputField = edit
        commandRow = cmdRow
        approvalRow = reviewPanel
        approvalLabel = reviewText
        micButton = mic
        toggleButton = toggleBtn
    }

    private fun toggleLiveMic() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            statusView?.text = "Grant Microphone permission in Settings tab first."
            continuousMode = false
            _liveMic.value = false
            updateMicAppearance()
            return
        }
        if (continuousMode || listening) {
            continuousMode = false
            _liveMic.value = false
            stopListening()
        } else {
            continuousMode = true
            _liveMic.value = true
            startListening()
        }
        val cfg = store.load()
        if (cfg.alwaysOnMic != continuousMode) {
            store.save(cfg.copy(alwaysOnMic = continuousMode))
        }
        updateMicAppearance()
    }

    private fun updateMicAppearance() {
        val density = resources.displayMetrics.density
        val active = continuousMode || listening
        micButton?.apply {
            text = if (continuousMode) "Live" else if (listening) "…" else "Mic"
            background = GradientDrawable().apply {
                setColor(Color.parseColor(if (active) "#15803D" else "#1E293B"))
                cornerRadius = 10f * density
            }
        }
    }

    private fun updateExpandedVisibility() {
        val v = if (expanded) View.VISIBLE else View.GONE
        statusView?.visibility = v
        commandRow?.visibility = v
        toggleButton?.text = if (expanded) "Fold" else "Open"
        if (!expanded) setOverlayFocusable(false)
    }

    private fun setOverlayFocusable(focusable: Boolean) {
        val view = rootView ?: return
        val newFlags = if (focusable) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (newFlags != params.flags) {
            params.flags = newFlags
            try {
                wm.updateViewLayout(view, params)
            } catch (_: Throwable) {
            }
        }
        if (!focusable) inputField?.clearFocus()
    }

    private fun pillButton(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): Button {
        val density = resources.displayMetrics.density
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.parseColor(fgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            minWidth = 0
            minimumWidth = 0
            minHeight = (36 * density).toInt()
            minimumHeight = (36 * density).toInt()
            setPadding((10 * density).toInt(), (4 * density).toInt(), (10 * density).toInt(), (4 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = 10f * density
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = (6 * density).toInt()
            }
            setOnClickListener { onClick() }
        }
    }

    private fun observeCoordinator() {
        serviceScope.launch {
            AgentCoordinator.statusText.collectLatest { text ->
                statusView?.text = text
            }
        }
        serviceScope.launch {
            AgentCoordinator.pendingAction.collectLatest { action ->
                if (action != null) {
                    expanded = true
                    updateExpandedVisibility()
                    approvalRow?.visibility = View.VISIBLE
                    approvalLabel?.text = action.review?.let { "Confirm ($it): ${ActionParser.describe(action)}" }
                        ?: "Confirm: ${ActionParser.describe(action)}"
                } else {
                    approvalRow?.visibility = View.GONE
                }
            }
        }
        serviceScope.launch {
            AgentCoordinator.phase.collectLatest { phase ->
                val color = when (phase) {
                    AgentPhase.THINKING, AgentPhase.CAPTURING -> "#93C5FD"
                    AgentPhase.ERROR -> "#FCA5A5"
                    else -> "#CBD5E1"
                }
                statusView?.setTextColor(Color.parseColor(color))
                val busy = phase == AgentPhase.CAPTURING || phase == AgentPhase.THINKING || phase == AgentPhase.EXECUTING
                if (busy) {
                    if (listening) stopListening()
                } else if (continuousMode && (phase == AgentPhase.DONE || phase == AgentPhase.IDLE || phase == AgentPhase.AWAITING_APPROVAL)) {
                    if (!AgentCoordinator.isSpeaking.value && !listening) {
                        scheduleRestartListening(500L)
                    }
                }
            }
        }
        serviceScope.launch {
            AgentCoordinator.isSpeaking.collectLatest { speaking ->
                if (!speaking && continuousMode && !listening) {
                    scheduleRestartListening(350L)
                }
            }
        }
    }

    private fun scheduleRestartListening(delayMs: Long) {
        restartJob?.cancel()
        restartJob = serviceScope.launch {
            delay(delayMs)
            val phase = AgentCoordinator.phase.value
            val busy = phase == AgentPhase.CAPTURING || phase == AgentPhase.THINKING || phase == AgentPhase.EXECUTING
            if (continuousMode && !listening && !busy && !AgentCoordinator.isSpeaking.value) {
                startListening()
            }
        }
    }

    private fun startListening() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted || !SpeechRecognizer.isRecognitionAvailable(this)) {
            continuousMode = false
            _liveMic.value = false
            updateMicAppearance()
            return
        }
        restartJob?.cancel()
        recognizer?.destroy()
        recognizer = null
        listening = true
        updateMicAppearance()

        val rec = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = rec
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
                listening = false
                updateMicAppearance()
                if (continuousMode) {
                    val waitMs = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 900L else 450L
                    scheduleRestartListening(waitMs)
                }
            }

            override fun onResults(results: Bundle?) {
                listening = false
                updateMicAppearance()
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                if (!spoken.isNullOrEmpty()) {
                    handleSpokenUtterance(spoken)
                } else if (continuousMode) {
                    scheduleRestartListening(350L)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!partial.isNullOrBlank()) {
                    inputField?.setText(partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
        }
        rec.startListening(intent)
    }

    private fun handleSpokenUtterance(spoken: String) {
        val lower = spoken.lowercase()
        if (lower in setOf("stop listening", "mic off", "mute mic")) {
            continuousMode = false
            _liveMic.value = false
            updateMicAppearance()
            statusView?.text = "Live mic paused"
            return
        }
        if (lower in setOf("stop", "cancel", "abort")) {
            AgentCoordinator.abort()
            if (continuousMode) scheduleRestartListening(450L)
            return
        }
        if (AgentCoordinator.pendingAction.value != null) {
            if (lower in setOf("approve", "yes", "ok", "okay", "confirm", "do it", "go ahead")) {
                AgentCoordinator.approvePending()
                return
            }
            if (lower in setOf("skip", "no", "reject")) {
                AgentCoordinator.skipPending()
                return
            }
            if (continuousMode) scheduleRestartListening(450L)
            return
        }
        val activePhase = AgentCoordinator.phase.value
        val activeLoop = activePhase == AgentPhase.CAPTURING || activePhase == AgentPhase.THINKING || activePhase == AgentPhase.EXECUTING
        if (activeLoop || spoken.length < 3) {
            if (continuousMode) scheduleRestartListening(450L)
            return
        }
        inputField?.setText(spoken)
        AgentCoordinator.submitCommand(spoken, this, store)
    }

    private fun stopListening() {
        restartJob?.cancel()
        listening = false
        recognizer?.destroy()
        recognizer = null
        updateMicAppearance()
    }

    override fun onDestroy() {
        instance = null
        _running.value = false
        _liveMic.value = false
        stopListening()
        serviceScope.cancel()
        rootView?.let {
            try {
                wm.removeView(it)
            } catch (_: Throwable) {
            }
        }
        rootView = null
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Floating Controller", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Open Skydive Assistant active")
            .setContentText("Tap Exit on the floating bar to close.")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

    companion object {
        private const val CHANNEL_ID = "open_skydive_hud"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_TOGGLE_LIVE_MIC = "ai.valen.openskydive.TOGGLE_LIVE_MIC"

        @Volatile
        var instance: OverlayControllerService? = null
            private set

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        fun setTemporarilyHidden(hidden: Boolean) {
            val view = instance?.rootView ?: return
            view.post {
                view.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
            }
        }

        private val _liveMic = MutableStateFlow(false)
        val liveMic: StateFlow<Boolean> = _liveMic

        fun start(context: Context) {
            val intent = Intent(context, OverlayControllerService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayControllerService::class.java))
        }
    }
}
