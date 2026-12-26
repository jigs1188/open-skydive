package ai.valen.openskydive.agent

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * In-process GGUF inference engine backed by llama.cpp JNI.
 * Keeps the active model loaded inside Open Skydive's foreground-capable process
 * until unloaded manually or after 15 minutes of inactivity.
 */
object LocalGgufEngine {
    const val IDLE_TIMEOUT_MS = 15L * 60L * 1000L

    private val mutex = Mutex()
    private val timerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var idleJob: Job? = null
    private var backendReady = false

    private val _loadedPath = MutableStateFlow<String?>(null)
    val loadedPath: StateFlow<String?> = _loadedPath

    private val _status = MutableStateFlow("Idle (no GGUF loaded)")
    val status: StateFlow<String> = _status

    fun modelsDir(context: Context): File =
        File(context.applicationContext.filesDir, "models").apply { mkdirs() }

    fun listAvailableModels(context: Context): List<File> {
        val out = linkedMapOf<String, File>()
        val internal = modelsDir(context).listFiles()
            ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) && it.canRead() }
            .orEmpty()
            .sortedBy { it.length() }
        for (f in internal) {
            out[f.absolutePath] = f
        }

        val downloads = runCatching {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        }.getOrNull()
        val external = downloads?.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) && it.canRead() }
            .orEmpty()
            .sortedBy { it.length() }
        for (f in external) {
            out[f.absolutePath] = f
        }
        return out.values.toList()
    }

    suspend fun importFromUri(context: Context, uri: Uri): File = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val displayName = resolveDisplayName(appCtx, uri)
            .let { if (it.endsWith(".gguf", ignoreCase = true)) it else "$it.gguf" }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val dest = File(modelsDir(appCtx), displayName)
        val tmp = File(modelsDir(appCtx), "$displayName.part")
        _status.value = "Importing $displayName…"
        appCtx.contentResolver.openInputStream(uri)?.use { input ->
            tmp.outputStream().use { output ->
                input.copyTo(output, bufferSize = 1024 * 256)
            }
        } ?: throw IllegalStateException("Could not open selected .gguf file")
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
        }
        _status.value = "Imported ${dest.name} (${dest.length() / (1024 * 1024)} MB)"
        dest
    }

    fun resolveModelFile(context: Context, modelRef: String): File {
        val trimmed = modelRef.trim()
        if (trimmed.isNotEmpty()) {
            val direct = File(trimmed)
            if (direct.isFile && direct.canRead()) return direct
            val inInternal = File(modelsDir(context), trimmed)
            if (inInternal.isFile && inInternal.canRead()) return inInternal
            val inDownloads = runCatching {
                File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    trimmed
                )
            }.getOrNull()
            if (inDownloads != null && inDownloads.isFile && inDownloads.canRead()) return inDownloads
        }
        val available = listAvailableModels(context)
        return available.firstOrNull()
            ?: throw IllegalStateException(
                "No readable .gguf model found. Tap 'Import .gguf' in Settings -> On-Device to pick your .gguf file from Downloads."
            )
    }

    suspend fun generate(
        context: Context,
        modelRef: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 128,
        enforceActionsJson: Boolean = true
    ): String = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        mutex.withLock {
            cancelIdleTimer()
            val file = resolveModelFile(appCtx, modelRef)
            ensureLoadedLocked(appCtx, file)
            _status.value = "Running ${file.name}…"
            val raw = LlamaNative.nativeGenerate(systemPrompt, userPrompt, maxTokens, enforceActionsJson)
            if (raw.startsWith("ERR:")) {
                throw IllegalStateException(raw.removePrefix("ERR:").trim())
            }
            val cleaned = raw.trim()
            Log.d("SkydiveLlama", "Reply (${cleaned.length} chars): ${cleaned.take(320)}")
            if (cleaned.isEmpty()) {
                throw IllegalStateException("Local GGUF returned empty output")
            }
            scheduleIdleUnloadLocked()
            _status.value = "Loaded ${file.name} (auto-unload in 15m idle)"
            cleaned
        }
    }

    suspend fun unloadNow(): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            cancelIdleTimer()
            if (_loadedPath.value != null) {
                LlamaNative.nativeUnload()
                _loadedPath.value = null
            }
            _status.value = "Idle (unloaded)"
        }
    }

    private fun ensureLoadedLocked(context: Context, file: File) {
        if (!backendReady) {
            LlamaNative.nativeInit(context.applicationInfo.nativeLibraryDir)
            backendReady = true
        }
        if (_loadedPath.value == file.absolutePath) return

        _status.value = "Loading ${file.name}…"
        val rc = LlamaNative.nativeLoad(file.absolutePath, 1024)
        if (rc != 0) {
            _loadedPath.value = null
            _status.value = "Load failed (code $rc)"
            throw IllegalStateException("Failed to load GGUF ${file.name} (error $rc)")
        }
        _loadedPath.value = file.absolutePath
        _status.value = "Loaded ${file.name} (auto-unload in 15m idle)"
    }

    private fun cancelIdleTimer() {
        idleJob?.cancel()
        idleJob = null
    }

    private fun scheduleIdleUnloadLocked() {
        cancelIdleTimer()
        idleJob = timerScope.launch {
            delay(IDLE_TIMEOUT_MS)
            mutex.withLock {
                if (_loadedPath.value != null) {
                    LlamaNative.nativeUnload()
                    _loadedPath.value = null
                    _status.value = "Unloaded after 15m inactivity"
                }
            }
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)?.trim().orEmpty()
                        if (name.isNotEmpty()) return name
                    }
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "local-model.gguf"
    }
}
