package ai.valen.openskydive.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import ai.valen.openskydive.model.AgentMode
import ai.valen.openskydive.model.ConnectionConfig
import ai.valen.openskydive.model.PersonalProfile
import ai.valen.openskydive.model.VisionProvider

class ConfigStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val securePrefs: SharedPreferences by lazy { createSecurePrefs() }

    private fun createSecurePrefs(): SharedPreferences {
        return try {
            val key = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                SECURE_PREFS_NAME,
                key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Throwable) {
            appContext.getSharedPreferences(FALLBACK_KEY_PREFS, Context.MODE_PRIVATE)
        }
    }

    fun load(): ConnectionConfig {
        val provider = VisionProvider.fromId(prefs.getString(KEY_PROVIDER, VisionProvider.GEMINI.id))
        val baseUrl = prefs.getString(KEY_BASE_URL, null) ?: provider.defaultBaseUrl
        val model = prefs.getString(KEY_MODEL, null) ?: provider.defaultModel
        val apiKey = loadKeyFor(provider)
        val guideOnly = prefs.getBoolean(KEY_GUIDE_ONLY, false)
        val autoApproveSafe = prefs.getBoolean(KEY_AUTO_APPROVE, false)
        val agentMode = AgentMode.fromId(prefs.getString(KEY_AGENT_MODE, AgentMode.GUIDED.id))
        val confirmBeforeSubmit = prefs.getBoolean(KEY_CONFIRM_SUBMIT, true)
        val alwaysOnMic = prefs.getBoolean(KEY_ALWAYS_ON_MIC, false)
        val speakReplies = prefs.getBoolean(KEY_SPEAK_REPLIES, true)
        val customInstructions = prefs.getString(KEY_INSTRUCTIONS, "") ?: ""
        return ConnectionConfig(
            provider = provider,
            baseUrl = baseUrl,
            model = model,
            apiKey = apiKey,
            guideOnly = guideOnly,
            autoApproveSafe = autoApproveSafe,
            agentMode = agentMode,
            confirmBeforeSubmit = confirmBeforeSubmit,
            alwaysOnMic = alwaysOnMic,
            speakReplies = speakReplies,
            customInstructions = customInstructions
        )
    }

    fun loadKeyFor(provider: VisionProvider): String {
        return securePrefs.getString(keyPref(provider), "") ?: ""
    }

    fun save(config: ConnectionConfig) {
        prefs.edit()
            .putString(KEY_PROVIDER, config.provider.id)
            .putString(KEY_BASE_URL, config.baseUrl.trim())
            .putString(KEY_MODEL, config.model.trim())
            .putBoolean(KEY_GUIDE_ONLY, config.guideOnly)
            .putBoolean(KEY_AUTO_APPROVE, config.autoApproveSafe)
            .putString(KEY_AGENT_MODE, config.agentMode.id)
            .putBoolean(KEY_CONFIRM_SUBMIT, config.confirmBeforeSubmit)
            .putBoolean(KEY_ALWAYS_ON_MIC, config.alwaysOnMic)
            .putBoolean(KEY_SPEAK_REPLIES, config.speakReplies)
            .putString(KEY_INSTRUCTIONS, config.customInstructions.trim())
            .apply()
        securePrefs.edit()
            .putString(keyPref(config.provider), config.apiKey.trim())
            .apply()
    }

    fun loadProfile(): PersonalProfile = PersonalProfile(
        fullName = securePrefs.getString(PROF_NAME, "") ?: "",
        email = securePrefs.getString(PROF_EMAIL, "") ?: "",
        phone = securePrefs.getString(PROF_PHONE, "") ?: "",
        location = securePrefs.getString(PROF_LOCATION, "") ?: "",
        portfolioUrl = securePrefs.getString(PROF_URL, "") ?: "",
        resumeFileName = securePrefs.getString(PROF_RESUME, "") ?: "",
        jobDetails = securePrefs.getString(PROF_JOB_DETAILS, "") ?: "",
        chatGuidelines = securePrefs.getString(PROF_CHAT_RULES, "") ?: ""
    )

    fun saveProfile(profile: PersonalProfile) {
        securePrefs.edit()
            .putString(PROF_NAME, profile.fullName.trim())
            .putString(PROF_EMAIL, profile.email.trim())
            .putString(PROF_PHONE, profile.phone.trim())
            .putString(PROF_LOCATION, profile.location.trim())
            .putString(PROF_URL, profile.portfolioUrl.trim())
            .putString(PROF_RESUME, profile.resumeFileName.trim())
            .putString(PROF_JOB_DETAILS, profile.jobDetails.trim())
            .putString(PROF_CHAT_RULES, profile.chatGuidelines.trim())
            .apply()
    }

    fun clearKey(provider: VisionProvider) {
        securePrefs.edit().remove(keyPref(provider)).apply()
    }

    private fun keyPref(provider: VisionProvider) = "api_key_${provider.id}"

    companion object {
        private const val PREFS_NAME = "open_skydive_prefs"
        private const val SECURE_PREFS_NAME = "open_skydive_secure"
        private const val FALLBACK_KEY_PREFS = "open_skydive_keys_fallback"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_MODEL = "model"
        private const val KEY_GUIDE_ONLY = "guide_only"
        private const val KEY_AUTO_APPROVE = "auto_approve_safe"
        private const val KEY_AGENT_MODE = "agent_mode"
        private const val KEY_CONFIRM_SUBMIT = "confirm_before_submit"
        private const val KEY_ALWAYS_ON_MIC = "always_on_mic"
        private const val KEY_SPEAK_REPLIES = "speak_replies"
        private const val KEY_INSTRUCTIONS = "custom_instructions"

        private const val PROF_NAME = "prof_name"
        private const val PROF_EMAIL = "prof_email"
        private const val PROF_PHONE = "prof_phone"
        private const val PROF_LOCATION = "prof_location"
        private const val PROF_URL = "prof_url"
        private const val PROF_RESUME = "prof_resume"
        private const val PROF_JOB_DETAILS = "prof_job_details"
        private const val PROF_CHAT_RULES = "prof_chat_rules"
    }
}
