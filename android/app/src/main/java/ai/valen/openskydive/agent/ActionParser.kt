package ai.valen.openskydive.agent

import ai.valen.openskydive.model.AgentAction
import ai.valen.openskydive.model.UiControlHint
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

object ActionParser {
    private val allowedKeys = setOf(
        "enter", "tab", "space", "escape", "back", "home", "recents",
        "notifications", "quick_settings",
        "backspace", "delete", "left", "right", "up", "down", "pageup", "pagedown"
    )
    private val allowedColors = setOf("blue", "red", "green", "amber", "white", "black")

    fun stripMarkdownFences(raw: String): String {
        val noThink = raw
            .replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<think>[\\s\\S]*$", RegexOption.IGNORE_CASE), "")
        val trimmed = noThink.trim()
        val fenced = Regex("^```(?:json)?\\s*([\\s\\S]*?)\\s*```$", RegexOption.IGNORE_CASE)
            .find(trimmed)
        if (fenced != null) return fenced.groupValues[1].trim()
        val firstBrace = trimmed.indexOf('{')
        val lastBrace = trimmed.lastIndexOf('}')
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            return trimmed.substring(firstBrace, lastBrace + 1)
        }
        return trimmed
    }

    fun repairJson(raw: String): String {
        val base = stripMarkdownFences(raw)
        try {
            JSONObject(base)
            return base
        } catch (_: Throwable) {
        }
        // Balance unclosed quotes, object braces, and array brackets (e.g. {"actions":[{...} missing ])
        val sb = StringBuilder(base)
        var inQuotes = false
        var escaped = false
        val stack = ArrayDeque<Char>()
        for (i in 0 until base.length) {
            val c = base[i]
            if (inQuotes) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inQuotes = false
                }
                continue
            }
            when (c) {
                '"' -> inQuotes = true
                '{' -> stack.addLast('}')
                '[' -> stack.addLast(']')
                '}', ']' -> {
                    if (stack.isNotEmpty()) {
                        val expected = stack.last()
                        if (expected == c) {
                            stack.removeLast()
                        } else if (c == '}' && expected == ']') {
                            // Model wrote '}' instead of ']}': insert missing ']' before this '}'
                            val insertPos = sb.length - (base.length - i)
                            sb.insert(insertPos, ']')
                            stack.removeLast() // popped ']'
                            if (stack.isNotEmpty() && stack.last() == '}') stack.removeLast()
                        }
                    }
                }
            }
        }
        if (inQuotes) sb.append('"')
        while (stack.isNotEmpty()) {
            sb.append(stack.removeLast())
        }
        return sb.toString()
    }

    fun parse(
        raw: String,
        controls: List<UiControlHint> = emptyList(),
        guideOnly: Boolean = false,
        screenWidth: Int = 720,
        screenHeight: Int = 1600
    ): List<AgentAction> {
        val cleaned = repairJson(raw)
        val root = JSONObject(cleaned)
        val arr = root.optJSONArray("actions")
            ?: throw IllegalArgumentException("Model JSON missing 'actions' array")
        if (arr.length() == 0) {
            throw IllegalArgumentException("Model returned empty 'actions' array")
        }
        val controlMap = controls.associateBy { it.id }
        val result = mutableListOf<AgentAction>()
        val limit = minOf(arr.length(), 8)
        for (i in 0 until limit) {
            val obj = arr.optJSONObject(i) ?: continue
            try {
                val action = parseOne(obj, controlMap, controls, screenWidth, screenHeight)
                if (guideOnly && !action.isVisibleOnly) {
                    if (result.isEmpty()) {
                        throw IllegalStateException("Guide-only mode blocked non-marking action: ${action.name}")
                    }
                    break
                }
                result.add(action)
                if (action is AgentAction.Done) break
            } catch (e: Throwable) {
                if (result.isEmpty()) throw e
                break
            }
        }
        return result
    }

    private fun normalizePair(
        rawX: Double,
        rawY: Double,
        screenWidth: Int,
        screenHeight: Int
    ): Pair<Int, Int> {
        val looksLikePixels = (rawX > 1000.0 || rawY > 1000.0) &&
            screenWidth > 100 && screenHeight > 100 &&
            rawX <= screenWidth + 60.0 && rawY <= screenHeight + 60.0
        val nx = if (looksLikePixels) (rawX / screenWidth.toDouble()) * 1000.0 else rawX
        val ny = if (looksLikePixels) (rawY / screenHeight.toDouble()) * 1000.0 else rawY
        return nx.roundToInt().coerceIn(0, 1000) to ny.roundToInt().coerceIn(0, 1000)
    }

    private fun parseOne(
        obj: JSONObject,
        controlMap: Map<String, UiControlHint>,
        controls: List<UiControlHint>,
        screenWidth: Int,
        screenHeight: Int
    ): AgentAction {
        val rawName = obj.optString("name", "").trim()
        val name = when (rawName.lowercase()) {
            "tap", "press_button" -> "click"
            "double_click", "doubletap" -> "doubleClick"
            "long_press", "longpress", "right_click" -> "rightClick"
            "swipe" -> "drag"
            "input", "enter_text", "type_text" -> "type"
            "press", "keypress" -> "key"
            "open_app", "launch", "launch_app" -> "openApp"
            "open_url" -> "openUrl"
            "open_settings" -> "openSettings"
            else -> rawName
        }
        val review = obj.optString("review", "").trim().ifEmpty { null }
        val targetId = obj.optString("target", "").trim().ifEmpty { null }
        val control = targetId?.let { tid ->
            controlMap[tid] ?: controls.firstOrNull { it.label.equals(tid, ignoreCase = true) }
        }

        fun coord(key: String, default: Double? = null): Double {
            if (!obj.has(key) && default != null) return default
            val rawNum = obj.optDouble(key, Double.NaN)
            val v = if (!rawNum.isNaN()) rawNum else obj.optString(key, "").trim().toDoubleOrNull() ?: Double.NaN
            if (v.isNaN()) {
                if (default != null) return default
                throw IllegalArgumentException("Missing numeric coordinate '$key'")
            }
            return v
        }

        fun point(xKey: String = "x", yKey: String = "y", defX: Double? = null, defY: Double? = null): Pair<Int, Int> {
            return normalizePair(coord(xKey, defX), coord(yKey, defY), screenWidth, screenHeight)
        }

        return when (name) {
            "click" -> {
                if (control != null) {
                    AgentAction.Tap(control.x, control.y, targetId = control.id, review = review)
                } else {
                    val (x, y) = point()
                    AgentAction.Tap(x, y, review = review)
                }
            }
            "doubleClick" -> {
                val (x, y) = point()
                AgentAction.DoubleTap(x, y, review = review)
            }
            "rightClick" -> {
                val (x, y) = point()
                AgentAction.LongPress(x, y, review = review)
            }
            "drag" -> {
                val (x, y) = point("x", "y")
                val (x2, y2) = point("x2", "y2")
                AgentAction.Drag(x, y, x2, y2, review = review)
            }
            "scroll" -> {
                val rawDy = obj.optDouble("dy", Double.NaN)
                    .let { if (!it.isNaN()) it.toInt() else obj.optString("dy", "").trim().toIntOrNull() ?: 480 }
                val dy = (if (rawDy == 0) 480 else rawDy).coerceIn(-1200, 1200)
                val (x, y) = point(defX = 500.0, defY = 500.0)
                AgentAction.Scroll(dy, x, y, review = review)
            }
            "type" -> {
                val text = obj.optString("text", "").take(2000)
                if (text.isEmpty()) {
                    throw IllegalArgumentException("Empty text payload for type")
                }
                AgentAction.TypeText(text, review = review)
            }
            "key" -> {
                val rawKey = obj.optString("key", "").trim().lowercase()
                val key = when (rawKey) {
                    "return", "go", "submit", "search", "send" -> "enter"
                    "esc" -> "escape"
                    "del" -> "backspace"
                    else -> rawKey
                }
                if (key !in allowedKeys) throw IllegalArgumentException("Unsupported key: $rawKey")
                AgentAction.KeyPress(key, review = review)
            }
            "back", "home", "recents", "enter" -> AgentAction.KeyPress(name, review = review)
            "wait" -> {
                val ms = obj.optInt("ms", 1000).coerceIn(50, 8000)
                AgentAction.WaitMs(ms, review = review)
            }
            "mark" -> {
                val (x, y) = if (control != null) control.x to control.y else point()
                val w = obj.optInt("width", control?.width ?: 80).coerceIn(16, 1000)
                val h = obj.optInt("height", control?.height ?: 56).coerceIn(16, 1000)
                val shape = obj.optString("shape", "box").let {
                    if (it in setOf("circle", "box", "label")) it else "box"
                }
                val label = obj.optString("label", "").take(64)
                val color = obj.optString("color", "blue").let { if (it in allowedColors) it else "blue" }
                AgentAction.Mark(x, y, w, h, shape, label, color, review = review)
            }
            "arrow" -> {
                val (x, y) = point("x", "y")
                val (x2, y2) = point("x2", "y2")
                val label = obj.optString("label", "").take(64)
                val color = obj.optString("color", "blue").let { if (it in allowedColors) it else "blue" }
                AgentAction.Arrow(x, y, x2, y2, label, color, review = review)
            }
            "clear" -> AgentAction.ClearMarks(review = review)
            "openApp" -> {
                val app = obj.optString("app", "").ifBlank { obj.optString("target", "") }.trim()
                if (app.isEmpty()) throw IllegalArgumentException("openApp requires 'app'")
                AgentAction.OpenApp(app, review = review)
            }
            "openUrl" -> {
                val url = obj.optString("url", "").trim()
                if (url.isEmpty()) throw IllegalArgumentException("openUrl requires 'url'")
                AgentAction.OpenUrl(url, review = review)
            }
            "openSettings" -> {
                val panel = obj.optString("panel", "settings").trim()
                AgentAction.OpenSettings(panel, review = review)
            }
            "done" -> AgentAction.Done(obj.optString("text", "Done").take(280), review = review)
            else -> throw IllegalArgumentException("Unknown action '$rawName'")
        }
    }

    fun toScreenPx(normCoord: Int, totalPx: Int): Float =
        (normCoord.coerceIn(0, 1000) / 1000f) * totalPx.toFloat()

    fun describe(action: AgentAction): String = when (action) {
        is AgentAction.Tap -> if (action.targetId != null) {
            "Tap [${action.targetId}] (${action.x}, ${action.y})"
        } else {
            "Tap (${action.x}, ${action.y})"
        }
        is AgentAction.DoubleTap -> "Double tap (${action.x}, ${action.y})"
        is AgentAction.LongPress -> "Long press (${action.x}, ${action.y})"
        is AgentAction.Drag -> "Swipe (${action.x}, ${action.y}) -> (${action.x2}, ${action.y2})"
        is AgentAction.Scroll -> "Scroll ${if (action.dy > 0) "down" else "up"} (${kotlin.math.abs(action.dy)}px)"
        is AgentAction.TypeText -> "Type \"${action.text.take(36)}\""
        is AgentAction.KeyPress -> "Press ${action.key}"
        is AgentAction.WaitMs -> "Wait ${action.ms}ms"
        is AgentAction.Mark -> "Mark ${action.label.ifEmpty { action.shape }} at (${action.x}, ${action.y})"
        is AgentAction.Arrow -> "Arrow (${action.x}, ${action.y}) -> (${action.x2}, ${action.y2})"
        is AgentAction.ClearMarks -> "Clear marks"
        is AgentAction.OpenApp -> "Open app ${action.app}"
        is AgentAction.OpenUrl -> "Open URL ${action.url.take(40)}"
        is AgentAction.OpenSettings -> "Open ${action.panel} settings"
        is AgentAction.Done -> action.text
    }

    fun formatHistory(history: List<String>): JSONArray = JSONArray(history.takeLast(14))
}
