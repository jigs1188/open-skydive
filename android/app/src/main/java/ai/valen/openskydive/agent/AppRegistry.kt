package ai.valen.openskydive.agent

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings

data class InstalledApp(
    val label: String,
    val packageName: String
)

object AppRegistry {
    @Volatile
    private var cached: List<InstalledApp> = emptyList()

    fun listInstalledApps(context: Context, forceRefresh: Boolean = false): List<InstalledApp> {
        if (!forceRefresh && cached.isNotEmpty()) return cached
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        val selfPkg = context.packageName
        val map = linkedMapOf<String, InstalledApp>()
        for (ri in activities) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == selfPkg) continue
            val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty()
            if (label.isNotEmpty() && !map.containsKey(pkg)) {
                map[pkg] = InstalledApp(label = label, packageName = pkg)
            }
        }
        val sorted = map.values.sortedBy { it.label.lowercase() }
        cached = sorted
        return sorted
    }

    fun findBestMatch(context: Context, query: String): InstalledApp? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return null
        val apps = listInstalledApps(context)
        return apps.firstOrNull { it.label.equals(q, ignoreCase = true) }
            ?: apps.firstOrNull { it.packageName.equals(q, ignoreCase = true) }
            ?: apps.firstOrNull { it.label.lowercase().startsWith(q) }
            ?: apps.firstOrNull { it.label.lowercase().contains(q) }
            ?: apps.firstOrNull { it.packageName.lowercase().contains(q) }
    }

    fun launchApp(context: Context, appQuery: String): Result<InstalledApp> {
        val match = findBestMatch(context, appQuery)
            ?: return Result.failure(IllegalStateException("App \"$appQuery\" is not installed on this device."))
        val launchIntent = context.packageManager.getLaunchIntentForPackage(match.packageName)
            ?: return Result.failure(IllegalStateException("No launch activity found for ${match.label}."))
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        context.startActivity(launchIntent)
        return Result.success(match)
    }

    fun openUrl(context: Context, rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        val url = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun openSystemPanel(context: Context, panel: String): Boolean {
        val action = when (panel.trim().lowercase()) {
            "wifi", "wi-fi", "internet" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth", "bt" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "volume" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "location", "gps" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    // Fast local intent matcher for instant zero-API app opening & navigation.
    fun tryLocalShortcut(command: String): LocalShortcut? {
        val clean = command.trim()
        val lower = clean.lowercase()
        when (lower) {
            "go home", "home", "home screen" -> return LocalShortcut.Key("home")
            "go back", "back" -> return LocalShortcut.Key("back")
            "recents", "recent apps", "switch app" -> return LocalShortcut.Key("recents")
            "notifications", "open notifications", "show notifications" -> return LocalShortcut.Key("notifications")
            "quick settings", "open quick settings" -> return LocalShortcut.Key("quick_settings")
        }
        val openMatch = Regex("^(?:open|launch|start)\\s+(.+)$", RegexOption.IGNORE_CASE).find(clean)
        if (openMatch != null) {
            val target = openMatch.groupValues[1].trim().trimEnd('.', '!', '?')
            // Only shortcut simple "open <app>" requests without extra multi-step clauses.
            if (!Regex("\\b(?:and|then|search|send|message|call|type|click)\\b", RegexOption.IGNORE_CASE).containsMatchIn(target)) {
                if (target.startsWith("http://") || target.startsWith("https://") || Regex("^[a-z0-9-]+\\.[a-z]{2,}$", RegexOption.IGNORE_CASE).matches(target)) {
                    return LocalShortcut.Url(target)
                }
                return LocalShortcut.App(target)
            }
        }
        return null
    }

    sealed class LocalShortcut {
        data class App(val name: String) : LocalShortcut()
        data class Url(val url: String) : LocalShortcut()
        data class Key(val key: String) : LocalShortcut()
    }
}
