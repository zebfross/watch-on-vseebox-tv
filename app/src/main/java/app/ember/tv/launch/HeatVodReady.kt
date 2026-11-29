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
 * Tells when Heat VOD has finished starting, with Android's Usage access
 * (granted by the person in Settings).
 *
 * Heat VOD's splash signs it in, then opens its home screen. A title opened
 * before that is covered by the home screen (or, if Heat VOD isn't signed in
 * yet, never loads). The splash usually takes about 2 s on a vSeeBox, but on
 * a cold start we've seen 15 s and more (2026-11-20), so a fixed wait loses.
 * With Usage access, Ember sees Heat VOD's home screen come up and opens the
 * title right after, once ([HeatVodLaunchActivity]).
 */
object HeatVodReady {
    private const val HOME = "com.chuangkevideo.MainActivity"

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

    private const val SPLASH = "com.chuangkevideo.SplashActivity"

    /**
     * The last Heat VOD activity to come to the front since [sinceMs]: its
     * splash, its home screen, or null when it hasn't shown anything.
     */
    fun lastActivitySince(context: Context, sinceMs: Long): String? {
        if (Build.VERSION.SDK_INT < 22) return null
        val usage = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = runCatching {
            usage.queryEvents(sinceMs, System.currentTimeMillis() + 1_000)
        }.getOrNull() ?: return null
        val e = UsageEvents.Event()
        var last: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            // MOVE_TO_FOREGROUND, called ACTIVITY_RESUMED from Android 10.
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND &&
                e.packageName == WatchLauncher.HEAT_VOD
            ) last = e.className
        }
        return last
    }

    /**
     * Heat VOD started but is still on its splash. Its startup reaches its
     * backend, so on a cold box it can sit there for 45 s and more; opening a
     * title before it finishes is what makes its player error out.
     */
    fun stillSplashing(context: Context, sinceMs: Long): Boolean =
        lastActivitySince(context, sinceMs) == SPLASH

    /** Whether Heat VOD's home screen came on screen since [sinceMs]. */
    fun homeShownSince(context: Context, sinceMs: Long): Boolean {
        if (Build.VERSION.SDK_INT < 22) return false
        val usage = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = runCatching { usage.queryEvents(sinceMs, System.currentTimeMillis() + 1_000) }.getOrNull() ?: return false
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            // MOVE_TO_FOREGROUND, called ACTIVITY_RESUMED from Android 10.
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND &&
                e.packageName == WatchLauncher.HEAT_VOD && e.className == HOME
            ) return true
        }
        return false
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
