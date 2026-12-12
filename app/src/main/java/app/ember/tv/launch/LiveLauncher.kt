package app.ember.tv.launch

import app.ember.tv.data.Telemetry

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast

/**
 * Opens a Heat Live app for a channel.
 *
 * Neither Live app can be told which channel to play: their only exported
 * activity is the launcher's SplashActivity, and it throws the incoming
 * intent away (`setIntent(new Intent())`) before starting the player with a
 * bare one. What their player does take is the remote's number keys: digits
 * typed within 3 s of the first are looked up as a channel number
 * (MainActivity → MainViewModel.changeChannelByNumber; up to 4 digits). So
 * Ember opens the app and tells the viewer which number to press.
 * (Decompiled Backup by Heat 4.7.8 and Heat Live 6.0.2, 2026-11-20: both
 * work this way. The numbers in our guide are Heat Live's; Backup's match.)
 * With the website build's autopilot on, Heat Live is tuned for them
 * (LiveTuner); Play on TV picks Heat Live even if Backup was used last,
 * because Backup's channel list has no Search to tune through.
 */
object LiveLauncher {
    /** [splash]: its launcher activity, for when the package manager won't hand us a launch intent. */
    data class LiveApp(val pkg: String, val fallbackName: String, val splash: String)

    /** The default order, before one's been used: Heat Live first. After
     *  that the last one opened is highlighted, so when Heat Live is down
     *  and Backup by Heat works, switching once sticks. */
    val APPS = listOf(
        LiveApp("com.google.heatlive", "Heat Live", "com.huishine.traveler.page.SplashActivity"),
        LiveApp("com.google.heatlivebackup", "Backup by Heat", "com.google.chuangke.page.SplashActivity"),
    )

    /**
     * Live Ultra+ and Live Ultra: their own channels and numbers (US only).
     * Not interchangeable with Heat Live, or with each other: a channel from
     * one opens only in it (the site says which, LiveChannel.app).
     */
    val ULTRA = mapOf(
        "liveultraplus" to LiveApp("com.google.liveultraplus", "Live Ultra+", "com.google.chuangke.page.SplashActivity"),
        "liveultra" to LiveApp("com.google.liveultra", "Live Ultra", "com.google.chuangke.page.SplashActivity"),
    )

    /** The apps that can play a channel of [channelApp] ("heatlive", "liveultraplus", "liveultra"), installed here, the preferred first. */
    fun appsFor(context: Context, channelApp: String): List<LiveApp> {
        ULTRA[channelApp]?.let { return listOf(it).filter { a -> WatchLauncher.isInstalled(context, a.pkg) } }
        val installed = installed(context)
        val preferred = preferred(context, installed)
        return listOfNotNull(preferred) + installed.filter { it != preferred }
    }

    /**
     * The live apps this box has, as the site names them: "heatlive" when
     * Heat Live or Backup is installed (same channels), plus each Live Ultra
     * app. Live TV asks only for their channels. With none, Heat Live's, so
     * the guide still shows (and says what to install).
     */
    fun installedKeys(context: Context): List<String> {
        val keys = buildList {
            if (installed(context).isNotEmpty()) add("heatlive")
            ULTRA.forEach { (key, app) -> if (WatchLauncher.isInstalled(context, app.pkg)) add(key) }
        }
        return keys.ifEmpty { listOf("heatlive") }
    }

    /** "Live Ultra+" for its channels, else "Heat Live or Backup by Heat": what to install. */
    fun needed(channelApp: String): String = ULTRA[channelApp]?.fallbackName ?: "Heat Live or Backup by Heat"

    private const val PREFS = "live"
    private const val KEY_APP = "app"
    private const val TAG = "Ember"

    fun installed(context: Context): List<LiveApp> = APPS.filter { WatchLauncher.isInstalled(context, it.pkg) }

    /** The app's own name on this box ("Backup by Heat"), or ours for it. */
    fun name(context: Context, app: LiveApp): String = runCatching {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        pm.getApplicationLabel(pm.getApplicationInfo(app.pkg, 0)).toString()
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: app.fallbackName

    /** The one highlighted: the one opened last, if it's still installed; otherwise the first installed. */
    fun preferred(context: Context, installed: List<LiveApp> = installed(context)): LiveApp? {
        val last = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_APP, null)
        return installed.firstOrNull { it.pkg == last } ?: installed.firstOrNull()
    }

    /**
     * Opens [app] (where it was, if it's already running: its player is then
     * ready for the digits) and reminds the viewer which [number] to press.
     */
    fun open(context: Context, app: LiveApp, number: Int?, name: String? = null, via: String = "tv"): Boolean {
        val pm = context.packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(app.pkg)
            ?: pm.getLaunchIntentForPackage(app.pkg)
            ?: Intent().setComponent(ComponentName(app.pkg, app.splash))
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            // Remembered only between Heat Live and Backup, which carry the same channels.
            if (app in APPS) context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_APP, app.pkg).apply()
            // The usage counts (data/Telemetry.kt): a channel watched.
            Telemetry.watched(
                context,
                app = app.pkg.removePrefix("com.google."),
                kind = "channel",
                titleKey = number?.let { "channel/$it" } ?: "",
                title = name ?: "",
                via = via,
            )
            // A plain text toast still shows over the other app once it's in front.
            if (number != null) {
                // The website build's autopilot tunes Heat Live itself; for
                // Play on TV, PlayListener picks Heat Live over Backup, which
                // has no Search. Otherwise, or if it can't, the person
                // presses the number.
                val auto = app.pkg in LiveTuner.TUNABLE && name != null && LiveTuner.supported() &&
                    UltraAutopilot.requestTune(number, name, app.pkg)
                // With the autopilot, its own label says what's happening.
                if (!auto) Toast.makeText(context.applicationContext, "Press ${spaced(number)} on your remote", Toast.LENGTH_LONG).show()
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't open ${app.pkg}", e)
            false
        }
    }

    /** "206" → "2 0 6", as the keys to press. */
    fun spaced(number: Int): String = number.toString().toList().joinToString(" ")
}
