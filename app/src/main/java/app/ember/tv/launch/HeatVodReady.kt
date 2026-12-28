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
    /**
     * Heat VOD can be left open on its home screen for hours, with no
     * foreground event since it opened. Looking wider (cached) tells us it is
     * still the app in front instead of calling it Unknown.
     */
    private const val WIDE_MS = 24 * 60 * 60_000L
    private var wideAt = 0L
    private var wide: Foreground? = null

    /** Heat VOD's activities, as its manifest declares them (7.0.2-7.0.5). */
    private val READY = setOf(
        "MainActivity",
        "VodActivity",
        "DetailActivity",
        "PlayActivity",
        "FavHistoryActivity",
        "VodSearchActivity",
        "LoginActivity",
        "PreferencesActivity",
        "TextAppearanceActivity",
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

    private class Foreground(val pkg: String, val activity: String, val at: Long)

    fun statusSince(context: Context, sinceMs: Long): Status {
        val look = UltraAutopilot.heatVodLook(readSplashText = true)
        // The autopilot's look is the window in front now; its class may have
        // been captured before this launch began (an older splash already up).
        val lookEvidence =
            if (look.inFront) look.activity?.let { it to look.at } else null
        val usage = if (hasAccess(context)) heatVodForeground(context, sinceMs) else null
        val newest = listOfNotNull(lookEvidence, usage)
            .maxByOrNull { it.second }
        return Status(stateOf(newest?.first), look.splashText)
    }

    /**
     * Where Heat VOD is now, before Ember starts its splash. The window in
     * front *now* counts (the autopilot's look, or Usage access's latest
     * foreground activity across packages): a Heat VOD event from minutes ago
     * could be an app that has since quit. Usage access fills in when the
     * autopilot is off or has no window event yet.
     */
    fun stateNow(context: Context): Start {
        val now = System.currentTimeMillis()
        val look = UltraAutopilot.heatVodLook()
        val lookEvidence =
            if (look.inFront) look.activity?.let { it to look.at } else null
        val usage = if (hasAccess(context)) {
            (lastForegroundSince(context, now - FRONT_MS) ?: lastForegroundWide(context))
                ?.takeIf { it.pkg == WatchLauncher.HEAT_VOD }
                ?.let { it.activity to it.at }
        } else null
        val newest = listOfNotNull(lookEvidence, usage)
            .maxByOrNull { it.second } ?: return Start.Unknown
        return stateOf(newest.first)
    }

    /**
     * Heat VOD's activity as Usage access saw it since [sinceMs], if it is
     * still the app in front; or as it currently is, when an earlier screen
     * (a stuck splash) was already up before [sinceMs].
     */
    private fun heatVodForeground(context: Context, sinceMs: Long): Pair<String, Long>? {
        val since = lastForegroundSince(context, sinceMs)
        if (since != null) {
            // Our own invisible launch activity can log a resume after Heat VOD's
            // splash starts; ignore it and look at the latest other app instead.
            val heat = if (since.pkg == context.packageName) {
                lastForegroundSince(context, sinceMs, ignorePackage = context.packageName)
            } else {
                since
            }
            return if (heat?.pkg == WatchLauncher.HEAT_VOD) {
                heat.activity to heat.at
            } else null
        }
        val recent = lastForegroundSince(context, System.currentTimeMillis() - FRONT_MS)
        val current = recent ?: lastForegroundWide(context)
        return if (current?.pkg == WatchLauncher.HEAT_VOD) {
            current.activity to current.at
        } else null
    }

    /** The latest foreground activity across a wide window, cached for a moment. */
    private fun lastForegroundWide(context: Context): Foreground? {
        val now = System.currentTimeMillis()
        if (now - wideAt < 2_000L) return wide
        wide = lastForegroundSince(context, now - WIDE_MS)
        wideAt = now
        return wide
    }

    private fun stateOf(activity: String?): Start {
        // Usage events name the activity fqcn, but some Android builds write it
        // as "pkg/.Activity" or just ".Activity"; match the simple class name.
        val name = activity?.substringAfterLast('/')?.substringAfterLast('.').orEmpty()
        return when {
            name == "SplashActivity" -> Start.Splashing
            name in READY -> Start.Ready
            // A dialog over it (Heat VOD's update prompt), a view, a class we
            // don't know: not evidence that it has started.
            else -> Start.Unknown
        }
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
     * The last activity to come to the front since [sinceMs], whichever app
     * it was, and when: tells whether Heat VOD is still the app on screen.
     */
    private fun lastForegroundSince(
        context: Context,
        sinceMs: Long,
        ignorePackage: String? = null,
    ): Foreground? {
        if (Build.VERSION.SDK_INT < 22) return null
        val usage = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = runCatching {
            usage.queryEvents(sinceMs, System.currentTimeMillis() + 1_000)
        }.getOrNull() ?: return null
        val e = UsageEvents.Event()
        var last: Foreground? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            // MOVE_TO_FOREGROUND, called ACTIVITY_RESUMED from Android 10.
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                val pkg = e.packageName ?: continue
                if (pkg == ignorePackage) continue
                last = Foreground(pkg, e.className ?: "", e.timeStamp)
            }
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
