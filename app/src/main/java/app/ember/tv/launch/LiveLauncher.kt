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
 * (LiveTuner).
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
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_APP, app.pkg).apply()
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
                // The website build's autopilot tunes Heat Live itself
                // (LiveTuner); otherwise, or if it can't, the person presses
                // the number.
                val auto = app.pkg == LiveTuner.HEAT_LIVE && name != null && LiveTuner.supported() &&
                    UltraAutopilot.requestTune(number, name)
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
