package app.ember.tv.launch

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings

/**
 * Tells where Heat VOD is in its start: on its splash, past it, or unknown.
 * Calls come from [HeatVodLaunchActivity], which must never open a title into
 * the splash: Heat VOD's splash finishes by starting its home screen, which
 * lands on top of a title opened too early.
 *
 * Two ways to see it, newest evidence first:
 *
 * 1. the autopilot's accessibility service, which has Heat VOD's activity in
 *    front as its window events named it ([UltraAutopilot.heatVodLook]);
 * 2. Android's Usage access ([hasAccess]), which records Heat VOD's activities
 *    as they come to the front ([lastActivityEventSince]).
 *
 * "Unknown" means no evidence — silence is never taken for "ready" (a title
 * opened on a guess is what made the splash land on it). Only Heat VOD's own
 * known activities count as ready; anything else (a dialog, a view) is
 * unknown and keeps us waiting.
 *
 * The splash usually takes about 2 s on a vSeeBox, but on a cold start we've
 * seen 15 s and more (2026-11-20, and 13 s on 2026-11-29).
 */
object HeatVodReady {
    private const val PKG = "com.chuangkevideo."

    /** How old a Usage access event may be to name the screen Heat VOD has in front. */
    private const val FRONT_MS = 60_000L

    /** Heat VOD's activities, as its manifest declares them (7.0.2). */
    private val READY = setOf(
        PKG + "MainActivity",
        PKG + "VodActivity",
        PKG + "DetailActivity",
        PKG + "PlayActivity",
        PKG + "FavHistoryActivity",
        PKG + "VodSearchActivity",
        PKG + "LoginActivity",
        PKG + "PreferencesActivity",
        PKG + "TextAppearanceActivity",
    )

    /** Where Heat VOD is in its start. */
    enum class Start {
        /** Its splash is up: its sign-in and startup are still running. */
        Splashing,

        /** Past the splash: its home screen (or a page opened from it) is up. */
        Ready,

        /** No evidence either way. Wait; don't open. */
        Unknown,
    }

    /**
     * Where Heat VOD is in its start, from the newest evidence since
     * [sinceMs], and—on its splash—what the splash last said it was doing
     * ("Iterative Transmission"; null when the autopilot can't read it).
     */
    class Status(val start: Start, val splashText: String?)

    fun statusSince(context: Context, sinceMs: Long): Status {
        val look = UltraAutopilot.heatVodLook(readSplashText = true)
        val evidence = listOfNotNull(
            look.activity?.let { it to look.at }?.takeIf { it.second >= sinceMs },
            if (hasAccess(context)) lastActivityEventSince(context, sinceMs) else null,
        )
        return Status(stateOf(evidence.maxByOrNull { it.second }?.first), look.splashText)
    }

    /**
     * Where Heat VOD is now, before Ember starts its splash. It must be the
     * window in front *now* (the autopilot's look): a Usage access event from
     * minutes ago could be an app that has since quit. Usage access fills in
     * its activity when the autopilot has no window event yet (it reconnected,
     * or the screen has been still since boot).
     */
    fun stateNow(context: Context): Start {
        val look = UltraAutopilot.heatVodLook()
        if (!look.inFront) return Start.Unknown
        val usage = if (hasAccess(context)) lastActivityEventSince(context, System.currentTimeMillis() - FRONT_MS) else null
        val newest = listOfNotNull(look.activity?.let { it to look.at }, usage)
            .maxByOrNull { it.second } ?: return Start.Unknown
        return stateOf(newest.first)
    }

    private fun stateOf(activity: String?): Start = when {
        activity == null -> Start.Unknown
        activity.endsWith(".SplashActivity") -> Start.Splashing
        activity in READY -> Start.Ready
        // A dialog over it (Heat VOD's update prompt), a view, a class we
        // don't know: not evidence that it has started.
        else -> Start.Unknown
    }

    /** Whether Ember may read which app is on screen (Usage access). */
    fun hasAccess(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 22) return false
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return when (mode) {
            AppOpsManager.MODE_ALLOWED -> true
            AppOpsManager.MODE_DEFAULT -> Build.VERSION.SDK_INT >= 23 &&
                context.checkSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
            else -> false
        }
    }

    /**
     * The last Heat VOD activity to come to the front since [sinceMs], and
     * when: its splash, a page after it, or null when it hasn't shown anything.
     */
    fun lastActivityEventSince(context: Context, sinceMs: Long): Pair<String, Long>? {
        if (Build.VERSION.SDK_INT < 22) return null
        val usage = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = runCatching {
            usage.queryEvents(sinceMs, System.currentTimeMillis() + 1_000)
        }.getOrNull() ?: return null
        val e = UsageEvents.Event()
        var last: Pair<String, Long>? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            // MOVE_TO_FOREGROUND, called ACTIVITY_RESUMED from Android 10.
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND &&
                e.packageName == WatchLauncher.HEAT_VOD
            ) last = (e.className ?: "") to e.timeStamp
        }
        return last
    }

    /** Android's Usage access screen (for Ember, where the box allows it). False if there's none. */
    fun askForAccess(context: Context): Boolean {
        val attempts = listOf(
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}")),
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
        )
        return attempts.any { intent ->
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        }
    }
}
