package ai.valen.openskydive.agent

internal object LlamaNative {
    init {
        System.loadLibrary("skydive_llama")
    }

    external fun nativeInit(nativeLibDir: String)
    external fun nativeLoad(modelPath: String, nCtx: Int): Int
    external fun nativeGenerate(
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        enforceActionsJson: Boolean
    ): String
    external fun nativeUnload()
}
