package ai.valen.openskydive.model

enum class VisionProvider(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val presetModels: List<String>,
    val keyHint: String,
    val requiresBaseUrl: Boolean = false
) {
    GEMINI(
        id = "gemini",
        displayName = "Google Gemini (Free Tier)",
        shortLabel = "Gemini Free",
        defaultBaseUrl = "https://generativelanguage.googleapis.com",
        defaultModel = "gemini-2.5-flash",
        presetModels = listOf("gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.0-flash"),
        keyHint = "Google AI Studio key (AIza…)"
    ),
    NVIDIA(
        id = "nvidia",
        displayName = "NVIDIA NIM (Free Endpoint)",
        shortLabel = "NVIDIA NIM",
        defaultBaseUrl = "https://integrate.api.nvidia.com/v1",
        defaultModel = "nvidia/nemotron-3.5-super-vl-120b-a12b",
        presetModels = listOf(
            "nvidia/nemotron-3.5-super-vl-120b-a12b",
            "google/gemma-3-12b-it",
            "nvidia/cosmos-reason2-8b",
            "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning",
            "qwen/qwen4-35b-a3b"
        ),
        keyHint = "NVIDIA API key (nvapi-…)"
    ),
    OPENAI(
        id = "openai",
        displayName = "OpenAI",
        shortLabel = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4.1-mini",
        presetModels = listOf("gpt-4.1-mini", "gpt-4o", "gpt-4o-mini"),
        keyHint = "OpenAI key (sk-…)"
    ),
    DEEPSEEK(
        id = "deepseek",
        displayName = "DeepSeek Vision",
        shortLabel = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com",
        defaultModel = "deepseek-chat",
        presetModels = listOf("deepseek-chat"),
        keyHint = "DeepSeek API key"
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter",
        shortLabel = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "google/gemini-2.0-flash-exp:free",
        presetModels = listOf(
            "google/gemini-2.0-flash-exp:free",
            "qwen/qwen2.5-vl-72b-instruct:free",
            "anthropic/claude-sonnet-4.5"
        ),
        keyHint = "OpenRouter key (sk-or-…)"
    ),
    CUSTOM(
        id = "custom",
        displayName = "Custom OpenAI-Compatible",
        shortLabel = "Custom",
        defaultBaseUrl = "https://api.example.com/v1",
        defaultModel = "qwen2.5vl",
        presetModels = emptyList(),
        keyHint = "Bearer token (optional for local IP)",
        requiresBaseUrl = true
    ),
    POCKETPAL(
        id = "pocketpal",
        displayName = "PocketPal AI (External)",
        shortLabel = "PocketPal",
        defaultBaseUrl = "http://127.0.0.1:8080/v1",
        defaultModel = "",
        presetModels = emptyList(),
        keyHint = "Optional Bearer key (leave blank if off)",
        requiresBaseUrl = true
    ),
    LOCAL_GGUF(
        id = "local_gguf",
        displayName = "On-Device GGUF (Built-in)",
        shortLabel = "On-Device",
        defaultBaseUrl = "",
        defaultModel = "",
        presetModels = emptyList(),
        keyHint = "No API key needed",
        requiresBaseUrl = false
    );

    val allowsEmptyKey: Boolean
        get() = this == CUSTOM || this == POCKETPAL || this == LOCAL_GGUF

    val usesInAppGguf: Boolean
        get() = this == LOCAL_GGUF

    companion object {
        fun fromId(id: String?): VisionProvider =
            entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

enum class AgentMode(val id: String, val label: String) {
    GUIDED("guided", "Step Review"),
    AUTO_AGENT("auto_agent", "Auto Agent"),
    WATCH_CHAT("watch_chat", "Watch & Reply");

    companion object {
        fun fromId(id: String?): AgentMode =
            entries.firstOrNull { it.id == id } ?: GUIDED
    }
}

data class PersonalProfile(
    val fullName: String = "",
    val email: String = "",
    val phone: String = "",
    val location: String = "",
    val portfolioUrl: String = "",
    val resumeFileName: String = "",
    val jobDetails: String = "",
    val chatGuidelines: String = ""
)

data class ConnectionConfig(
    val provider: VisionProvider = VisionProvider.GEMINI,
    val baseUrl: String = VisionProvider.GEMINI.defaultBaseUrl,
    val model: String = VisionProvider.GEMINI.defaultModel,
    val apiKey: String = "",
    val guideOnly: Boolean = false,
    val autoApproveSafe: Boolean = false,
    val agentMode: AgentMode = AgentMode.GUIDED,
    val confirmBeforeSubmit: Boolean = true,
    val alwaysOnMic: Boolean = false,
    val speakReplies: Boolean = true,
    val customInstructions: String = ""
)

data class UiControlHint(
    val id: String,
    val role: String,
    val label: String,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int
)

sealed class AgentAction {
    abstract val name: String
    abstract val review: String?

    data class Tap(
        val x: Int,
        val y: Int,
        val targetId: String? = null,
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "click"
    }

    data class DoubleTap(
        val x: Int,
        val y: Int,
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "doubleClick"
    }

    data class LongPress(
        val x: Int,
        val y: Int,
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "rightClick"
    }

    data class Drag(
        val x: Int,
        val y: Int,
        val x2: Int,
        val y2: Int,
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "drag"
    }

    data class Scroll(
        val dy: Int,
        val x: Int = 500,
        val y: Int = 500,
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "scroll"
    }

    data class TypeText(
        val text: String,
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "type"
    }

    data class KeyPress(
        val key: String,
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "key"
    }

    data class WaitMs(
        val ms: Int,
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "wait"
    }

    data class Mark(
        val x: Int,
        val y: Int,
        val width: Int = 80,
        val height: Int = 56,
        val shape: String = "box",
        val label: String = "",
        val color: String = "blue",
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "mark"
    }

    data class Arrow(
        val x: Int,
        val y: Int,
        val x2: Int,
        val y2: Int,
        val label: String = "",
        val color: String = "blue",
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "arrow"
    }

    data class ClearMarks(
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "clear"
    }

    data class OpenApp(
        val app: String,
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "openApp"
    }

    data class OpenUrl(
        val url: String,
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "openUrl"
    }

    data class OpenSettings(
        val panel: String,
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "openSettings"
    }

    data class Done(
        val text: String,
        override val review: String? = null
    ) : AgentAction() {
        override val name: String = "done"
    }

    val isVisibleOnly: Boolean
        get() = this is Mark || this is Arrow || this is ClearMarks || this is WaitMs || this is Done
}

data class ProbeResult(
    val ok: Boolean,
    val message: String,
    val latencyMs: Long = 0L
)

data class ModelOption(
    val id: String,
    val displayName: String = "",
    val visionLikely: Boolean = false,
    val isUtilityOnly: Boolean = false
)

data class LogEntry(
    val id: Long,
    val timestamp: String,
    val summary: String,
    val detail: String = "",
    val isError: Boolean = false
)

enum class AgentPhase {
    IDLE,
    CAPTURING,
    THINKING,
    AWAITING_APPROVAL,
    EXECUTING,
    DONE,
    ERROR
}
