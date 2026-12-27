package app.ember.tv.data

import android.content.Context
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import app.ember.tv.BuildConfig
import app.ember.tv.launch.AutopilotSetup
import app.ember.tv.launch.HeatVodReady
import app.ember.tv.launch.PlayListenerService
import app.ember.tv.launch.UltraAutopilot
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.Locale
import java.util.TimeZone

/**
 * Settings → Report a problem: what the person picked, plus what we'd
 * otherwise have to ask them for (the box, Android, how the app was
 * installed, the autopilot's state and what might be turning it off, the
 * other apps' versions) and the app's own recent log. Sent once, when they
 * press it (server/app_reports.gleam); the privacy page lists what's in it.
 */
object Diagnostics {
    /** What can go wrong, as the choices on the screen (no typing on a remote). */
    val problems = listOf(
        "Autopilot won't stay on",
        "A movie or show won't open or play",
        "Live TV won't change to the channel",
        "Play on TV from the website doesn't reach the TV",
        "Something else",
    )

    /** The apps we care about, by the name people know them by. */
    private val apps = listOf(
        "Heat VOD" to "com.google.heatvod",
        "VOD Ultra" to "com.google.heatvodultra",
        "Heat Live" to "com.google.heatlive",
        "Heat Live (backup)" to "com.google.heatlivebackup",
        "Live Ultra" to "com.google.liveultra",
        "Live Ultra+" to "com.google.liveultraplus",
        "Installer" to "app.ember.installer",
        "Downloader" to "com.esaba.downloader",
    )

    class Report(val info: JsonObject, val summary: String, val logs: String)

    fun collect(context: Context, problem: String, signedIn: Boolean): Report {
        val pm = context.packageManager
        val me = context.packageName
        val autopilotOn = runCatching { UltraAutopilot.isEnabled(context) }.getOrDefault(false)
        val restricted = runCatching { AutopilotSetup.restricted(context) }.getOrNull()
        // False: the box's Android has no Accessibility screen an app can open
        // (its settings Intents land on Android TV's stub), so the autopilot
        // can't be turned on there.
        val hasAccessibilityScreen = runCatching { AutopilotSetup.hasAccessibilityScreen(context) }.getOrNull()
        val services = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val install = installSource(pm, me)
        val versions = apps.associate { (name, pkg) -> name to versionOf(pm, pkg) }
        val info = buildJsonObject {
            put("problem", problem)
            putJsonObject("app") {
                put("version", BuildConfig.VERSION_NAME)
                put("version_code", BuildConfig.VERSION_CODE)
                put("store", BuildConfig.STORE)
                put("signed_in", signedIn)
                runCatching { pm.getPackageInfo(me, 0) }.getOrNull()?.let {
                    put("first_installed", it.firstInstallTime)
                    put("last_updated", it.lastUpdateTime)
                }
            }
            putJsonObject("install") { install.forEach { (k, v) -> put(k, v) } }
            putJsonObject("box") {
                put("manufacturer", Build.MANUFACTURER)
                put("brand", Build.BRAND)
                put("model", Build.MODEL)
                put("device", Build.DEVICE)
                put("android", Build.VERSION.RELEASE)
                put("sdk", Build.VERSION.SDK_INT)
                put("fingerprint", Build.FINGERPRINT)
                put("time_zone", TimeZone.getDefault().id)
                put("locale", Locale.getDefault().toLanguageTag())
            }
            putJsonObject("autopilot") {
                put("in_this_build", BuildConfig.AUTOPILOT)
                put("on", autopilotOn)
                // On but not connected: the switch is on, yet nothing can act.
                put("running", UltraAutopilot.isRunning())
                // Android's "restricted settings": null where it doesn't apply.
                put("restricted", restricted?.toString() ?: "n/a")
                put("accessibility_screen", hasAccessibilityScreen?.toString() ?: "n/a")
                put("accessibility_enabled", Settings.Secure.getString(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED).orEmpty())
                // Every switched-on accessibility service: another one (a
                // "cleaner") can be what turns ours off.
                put("enabled_services", services)
                put("display_over_apps", runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false))
                put("usage_access", runCatching { HeatVodReady.hasAccess(context) }.getOrDefault(false))
                put("can_open_from_background", runCatching { PlayListenerService.canOpenFromBackground(context) }.getOrDefault(false))
                // When it last came on and last went off (0: never, since this
                // was added): tells "never turned on" from "turned off again".
                val life = context.getSharedPreferences(UltraAutopilot.LIFECYCLE_PREFS, Context.MODE_PRIVATE)
                put("last_connected", life.getLong(UltraAutopilot.KEY_CONNECTED_AT, 0L))
                put("last_unbound", life.getLong(UltraAutopilot.KEY_UNBOUND_AT, 0L))
            }
            putJsonObject("apps") { versions.forEach { (k, v) -> put(k, v) } }
        }
        val summary = listOf(
            "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
            "app ${BuildConfig.VERSION_NAME} (${BuildConfig.STORE})" + if (signedIn) ", signed in" else ", not signed in",
            "installed by ${install["installer"] ?: "?"}" + (install["source"]?.let { " ($it)" } ?: ""),
            "autopilot " + (if (autopilotOn) "on" else "off") +
                (if (restricted == true) ", RESTRICTED" else "") +
                (if (hasAccessibilityScreen == false) ", no accessibility screen" else "") +
                ", other services: " + services.split(':').filter { it.isNotBlank() && !it.startsWith(me) }
                    .joinToString(", ") { it.substringBefore('/') }.ifEmpty { "none" },
            versions.entries.filter { it.value != "not installed" }.joinToString(", ") { "${it.key} ${it.value}" },
        ).joinToString("\n")
        return Report(info, summary, ownLog())
    }

    private fun versionOf(pm: PackageManager, pkg: String): String =
        runCatching { pm.getPackageInfo(pkg, 0).versionName ?: "?" }.getOrDefault("not installed")

    /** Who installed us, and how (Android 11+ says more; 13+ the source). */
    private fun installSource(pm: PackageManager, pkg: String): Map<String, String> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val s = pm.getInstallSourceInfo(pkg)
            buildMap {
                put("installer", s.installingPackageName ?: "unknown (adb or a file)")
                s.initiatingPackageName?.let { put("initiated_by", it) }
                s.originatingPackageName?.let { put("originated_from", it) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    // A local or downloaded file puts the autopilot under
                    // "restricted settings"; the Installer sets neither.
                    put("source", when (s.packageSource) {
                        PackageInstaller.PACKAGE_SOURCE_STORE -> "store"
                        PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE -> "local file"
                        PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE -> "downloaded file"
                        PackageInstaller.PACKAGE_SOURCE_OTHER -> "other"
                        else -> "unspecified"
                    })
                }
            }
        } else {
            @Suppress("DEPRECATION")
            mapOf("installer" to (pm.getInstallerPackageName(pkg) ?: "unknown (adb or a file)"))
        }
    }.getOrDefault(mapOf("installer" to "?"))

    /** The app's own recent log (Android lets an app read its own), newest last. */
    private fun ownLog(): String = runCatching {
        val proc = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "3000", "--pid=${Process.myPid()}")
            .redirectErrorStream(true).start()
        // Without the renderer's "Davey!" slow-frame lines: on some boxes
        // they were nearly every line, crowding out the app's own.
        val text = proc.inputStream.bufferedReader().useLines { lines ->
            lines.filterNot { "Davey!" in it }.joinToString("\n")
        }
        proc.waitFor()
        // The server takes ~48 KB; send the newest 40.
        if (text.length > MAX_LOG) text.takeLast(MAX_LOG) else text
    }.getOrDefault("")

    private const val MAX_LOG = 40_000
}
