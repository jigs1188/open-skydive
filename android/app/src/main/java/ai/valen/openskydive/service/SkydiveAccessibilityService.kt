package ai.valen.openskydive.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import ai.valen.openskydive.agent.ActionParser
import ai.valen.openskydive.agent.AppRegistry
import ai.valen.openskydive.model.AgentAction
import ai.valen.openskydive.model.UiControlHint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.roundToInt

class SkydiveAccessibilityService : AccessibilityService() {

    private var annotationView: AnnotationOverlayView? = null
    private val screenshotExecutor = Executors.newSingleThreadExecutor()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _connected.value = true
        Log.i(TAG, "Accessibility connected (instance=$instance, connected=${_connected.value})")
        attachAnnotationOverlay()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Active observation is pulled on demand when planning a turn.
    }

    override fun onInterrupt() {
        annotationView?.clearAll()
    }

    override fun onDestroy() {
        detachAnnotationOverlay()
        screenshotExecutor.shutdownNow()
        if (instance === this) {
            _connected.value = false
            instance = null
        }
        super.onDestroy()
    }

    private fun attachAnnotationOverlay() {
        if (annotationView != null) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = AnnotationOverlayView(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        try {
            wm.addView(view, params)
            annotationView = view
        } catch (_: Throwable) {
            // Overlay attach is best-effort.
        }
    }

    private fun detachAnnotationOverlay() {
        val view = annotationView ?: return
        annotationView = null
        try {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            wm.removeView(view)
        } catch (_: Throwable) {
        }
    }

    fun showPendingTarget(normX: Int?, normY: Int?) {
        annotationView?.setPendingTarget(normX, normY)
    }

    fun addAnnotation(action: AgentAction) {
        annotationView?.addAnnotation(action)
    }

    fun clearAnnotations() {
        annotationView?.clearAll()
    }

    fun foregroundPackageName(): String? = rootInActiveWindow?.packageName?.toString()

    fun screenBounds(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    suspend fun takeLiveScreenshotBase64(): Triple<String, Int, Int>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        takeScreenshotApi30()?.let { return it }
        kotlinx.coroutines.delay(650)
        return takeScreenshotApi30()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun takeScreenshotApi30(): Triple<String, Int, Int>? =
        suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    screenshotExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            try {
                                val hwBitmap = Bitmap.wrapHardwareBuffer(
                                    screenshot.hardwareBuffer,
                                    screenshot.colorSpace
                                )
                                screenshot.hardwareBuffer.close()
                                if (hwBitmap == null) {
                                    if (cont.isActive) cont.resume(null)
                                    return
                                }
                                val soft = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                                hwBitmap.recycle()
                                val targetW = if (soft.width > 720) 720 else soft.width
                                val targetH = ((soft.height.toFloat() / soft.width.toFloat()) * targetW).roundToInt()
                                val scaled = if (targetW != soft.width) {
                                    Bitmap.createScaledBitmap(soft, targetW, targetH, true).also { soft.recycle() }
                                } else {
                                    soft
                                }
                                val out = ByteArrayOutputStream()
                                scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
                                val w = scaled.width
                                val h = scaled.height
                                scaled.recycle()
                                val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                                if (cont.isActive) cont.resume(Triple(b64, w, h))
                            } catch (t: Throwable) {
                                Log.w(TAG, "Screenshot encode failed", t)
                                if (cont.isActive) cont.resume(null)
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            Log.w(TAG, "Accessibility takeScreenshot failed: $errorCode")
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                )
            } catch (t: Throwable) {
                Log.w(TAG, "Accessibility takeScreenshot threw", t)
                if (cont.isActive) cont.resume(null)
            }
        }

    fun collectVisibleControls(): List<UiControlHint> {
        val root = rootInActiveWindow ?: return emptyList()
        if (root.packageName?.toString() == packageName) return emptyList()
        val (w, h) = screenBounds()
        if (w <= 0 || h <= 0) return emptyList()

        val collected = mutableListOf<UiControlHint>()
        val seen = HashSet<String>()
        val rect = Rect()

        fun nodeDirectLabel(node: AccessibilityNodeInfo): String? =
            sequenceOf(node.text, node.contentDescription, node.hintText)
                .mapNotNull { it?.toString()?.replace(Regex("\\s+"), " ")?.trim() }
                .firstOrNull { it.isNotEmpty() }

        fun descendantLabel(node: AccessibilityNodeInfo, maxDepth: Int = 6): String? {
            if (maxDepth < 0 || node.isPassword) return null
            nodeDirectLabel(node)?.let { return it }
            // Prefer visible child text nodes (e.g. contact name inside row) before generic photo descriptions.
            val fallbackDescs = mutableListOf<String>()
            fun collectDescendant(cur: AccessibilityNodeInfo, depthLeft: Int): String? {
                if (depthLeft < 0 || cur.isPassword) return null
                val txt = sequenceOf(cur.text, cur.hintText)
                    .mapNotNull { it?.toString()?.replace(Regex("\\s+"), " ")?.trim() }
                    .firstOrNull { it.isNotEmpty() }
                if (txt != null) return txt
                val cd = cur.contentDescription?.toString()?.replace(Regex("\\s+"), " ")?.trim()
                if (!cd.isNullOrEmpty() && !cd.endsWith(" picture", ignoreCase = true)) {
                    fallbackDescs.add(cd)
                }
                for (i in 0 until cur.childCount) {
                    val child = cur.getChild(i) ?: continue
                    if (!child.isVisibleToUser || child.isPassword) continue
                    collectDescendant(child, depthLeft - 1)?.let { return it }
                }
                return null
            }
            return collectDescendant(node, maxDepth) ?: fallbackDescs.firstOrNull()
        }

        fun hasSetTextAction(node: AccessibilityNodeInfo): Boolean =
            node.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT.id }

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 96 || collected.size >= 80) return
            if (!node.isVisibleToUser || node.isPassword) return

            val editable = node.isEditable || hasSetTextAction(node)
            val clickable = node.isClickable
            if (clickable || editable) {
                node.getBoundsInScreen(rect)
                if (rect.width() > 6 && rect.height() > 6 && rect.bottom > 0 && rect.top < h) {
                    val label = nodeDirectLabel(node)
                        ?: (if (clickable) descendantLabel(node) else null)
                        ?: (if (editable) "Text input" else null)
                    if (!label.isNullOrEmpty()) {
                        val childIsInput = (0 until node.childCount).any { idx ->
                            val ch = node.getChild(idx)
                            ch != null && (ch.isEditable || hasSetTextAction(ch))
                        }
                        val isComposeMessageInput = label.equals("Message", ignoreCase = true) ||
                            label.startsWith("Ask ", ignoreCase = true) ||
                            label.contains("type a message", ignoreCase = true)
                        val cx = ((rect.centerX().toFloat() / w) * 1000f).roundToInt().coerceIn(0, 1000)
                        val cy = ((rect.centerY().toFloat() / h) * 1000f).roundToInt().coerceIn(0, 1000)
                        val nw = ((rect.width().toFloat() / w) * 1000f).roundToInt().coerceIn(1, 1000)
                        val nh = ((rect.height().toFloat() / h) * 1000f).roundToInt().coerceIn(1, 1000)
                        val dedupKey = "$label@$cx,$cy"
                        if (seen.add(dedupKey)) {
                            collected.add(
                                UiControlHint(
                                    id = "c${collected.size + 1}",
                                    role = if (editable || childIsInput || isComposeMessageInput) "input" else "button",
                                    label = label.take(64),
                                    x = cx,
                                    y = cy,
                                    width = nw,
                                    height = nh
                                )
                            )
                        }
                    }
                }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }

        walk(root, 0)
        return collected
    }

    fun collectVisibleScreenText(): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        if (root.packageName?.toString() == packageName) return emptyList()
        val lines = LinkedHashSet<String>()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 96 || lines.size >= 80) return
            if (!node.isVisibleToUser || node.isPassword) return
            val txt = sequenceOf(node.text, node.contentDescription)
                .mapNotNull { it?.toString()?.replace(Regex("\\s+"), " ")?.trim() }
                .firstOrNull { it.isNotEmpty() }
            if (txt != null) lines.add(txt.take(120))
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }

        walk(root, 0)
        return lines.toList()
    }

    suspend fun execute(action: AgentAction): Boolean {
        val (w, h) = screenBounds()
        return when (action) {
            is AgentAction.Tap -> dispatchTap(
                ActionParser.toScreenPx(action.x, w),
                ActionParser.toScreenPx(action.y, h),
                durationMs = 80L
            )
            is AgentAction.DoubleTap -> {
                val px = ActionParser.toScreenPx(action.x, w)
                val py = ActionParser.toScreenPx(action.y, h)
                dispatchTap(px, py, 50L) && dispatchTap(px, py, 50L)
            }
            is AgentAction.LongPress -> dispatchTap(
                ActionParser.toScreenPx(action.x, w),
                ActionParser.toScreenPx(action.y, h),
                durationMs = 650L
            )
            is AgentAction.Drag -> dispatchSwipe(
                ActionParser.toScreenPx(action.x, w),
                ActionParser.toScreenPx(action.y, h),
                ActionParser.toScreenPx(action.x2, w),
                ActionParser.toScreenPx(action.y2, h),
                durationMs = 340L
            )
            is AgentAction.Scroll -> {
                val cx = ActionParser.toScreenPx(action.x, w)
                val cy = ActionParser.toScreenPx(action.y, h)
                val delta = action.dy.toFloat().coerceIn(-h * 0.65f, h * 0.65f)
                val targetY = (cy - delta).coerceIn(40f, h - 40f)
                dispatchSwipe(cx, cy, cx, targetY, durationMs = 280L)
            }
            is AgentAction.TypeText -> typeIntoFocusedField(action.text)
            is AgentAction.KeyPress -> performKey(action.key)
            is AgentAction.Mark, is AgentAction.Arrow, is AgentAction.ClearMarks -> {
                addAnnotation(action)
                true
            }
            is AgentAction.OpenApp -> AppRegistry.launchApp(this, action.app).isSuccess
            is AgentAction.OpenUrl -> AppRegistry.openUrl(this, action.url)
            is AgentAction.OpenSettings -> AppRegistry.openSystemPanel(this, action.panel)
            is AgentAction.WaitMs, is AgentAction.Done -> true
        }
    }

    private suspend fun typeIntoFocusedField(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() == packageName) return false
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findEditableNode(root)
            ?: return false
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val rect = Rect()
        target.getBoundsInScreen(rect)
        if (!target.isFocused && rect.width() > 4 && rect.height() > 4) {
            dispatchTap(rect.centerX().toFloat(), rect.centerY().toFloat(), 60L)
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return true
        }
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("OpenSkydive", text))
        return target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    private fun findEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val found = findEditableNode(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun performKey(key: String): Boolean = when (key) {
        "back", "escape" -> performGlobalAction(GLOBAL_ACTION_BACK)
        "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
        "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        "enter" -> {
            val root = rootInActiveWindow
            val target = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findEditableNode(root)
            if (target != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            } else {
                false
            }
        }
        else -> false
    }

    private suspend fun dispatchTap(x: Float, y: Float, durationMs: Long): Boolean {
        val path = Path().apply { moveTo(x.coerceAtLeast(1f), y.coerceAtLeast(1f)) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        return dispatchGestureAwait(GestureDescription.Builder().addStroke(stroke).build())
    }

    private suspend fun dispatchSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val path = Path().apply {
            moveTo(x1.coerceAtLeast(1f), y1.coerceAtLeast(1f))
            lineTo(x2.coerceAtLeast(1f), y2.coerceAtLeast(1f))
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        return dispatchGestureAwait(GestureDescription.Builder().addStroke(stroke).build())
    }

    private suspend fun dispatchGestureAwait(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val ok = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!ok && cont.isActive) cont.resume(false)
        }

    companion object {
        private const val TAG = "SkydiveA11y"

        @Volatile
        var instance: SkydiveAccessibilityService? = null
            private set

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected

        fun syncConnectionState() {
            _connected.value = instance != null
        }
    }
}
