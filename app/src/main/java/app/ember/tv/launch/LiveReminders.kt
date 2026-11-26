package app.ember.tv.launch

import android.content.Context
import android.util.Log
import android.widget.Toast
import app.ember.tv.EmberApp
import app.ember.tv.data.UpcomingEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Reminders for Live TV: a game or show the person follows on the site
 * (Alerts: "Bears", "UFC", "Jeopardy") comes up on screen [LEAD_MS] (a minute) before
 * it starts, over whatever's on: a card from the autopilot
 * ([UltraAutopilot.remind]), or a toast without it. This box's launcher
 * shows no notifications, so the card is how it's seen.
 *
 * Runs inside the Play on TV service ([PlayListenerService]), which stays
 * up while signed in: every [SYNC_MS] (5 minutes) it asks the site what's coming
 * (GET /api/tv/upcoming, the next 6 hours) and keeps a timer per event.
 * Each event comes up once ([shown], kept a day).
 */
object LiveReminders {
    private const val TAG = "Ember"
    private const val PREFS = "live_reminders"
    /** In PREFS beside the shown keys (a Boolean: they're Longs). */
    private const val KEY_ON = "~on"
    /** How long before the start it comes up. */
    const val LEAD_MS = 60_000L
    /** Often enough that a follow added just now still gets its reminder
     *  (with 30 minutes, The Nun II followed 6 minutes before its start
     *  didn't, 2026-11-25). */
    private const val SYNC_MS = 5 * 60_000L
    private const val RETRY_MS = 5 * 60_000L
    /** One that started this long ago still comes up (the box was asleep, say). */
    private const val LATE_MS = 2 * 60_000L

    private val timers = mutableMapOf<String, Job>()

    /** Off in Settings: nothing comes up (Show one now still works). */
    fun isOn(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, true)

    fun setOn(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
    }

    /** Until [scope] ends: sync, set timers, sleep, again. */
    /** The service's, while it runs: Show one now sets timers in it too. */
    private var runScope: CoroutineScope? = null

    suspend fun run(app: EmberApp, scope: CoroutineScope) {
        runScope = scope
        while (scope.isActive) {
            if (!app.session.signedIn.value) return
            val wait = runCatching { app.api.upcoming() }
                .onSuccess { schedule(app, scope, it) }
                .onFailure { Log.d(TAG, "reminders: ${it.message}") }
                .fold({ SYNC_MS }, { RETRY_MS })
            delay(wait)
        }
    }

    private fun schedule(context: Context, scope: CoroutineScope, events: List<UpcomingEvent>) {
        val now = System.currentTimeMillis()
        // Ones starting together share a card: one timer per start time.
        val groups = events
            .filter { !shown(context, it.key) && it.start * 1000 >= now - LATE_MS }
            .groupBy { it.start }
        val keys = groups.keys.map { it.toString() }.toSet()
        // Gone from the list (unfollowed, or moved): drop its timer.
        timers.keys.filter { it !in keys }.forEach { timers.remove(it)?.cancel() }
        for ((start, group) in groups) {
            val key = start.toString()
            timers[key]?.cancel()
            timers[key] = scope.launch {
                delay((start * 1000 - LEAD_MS - System.currentTimeMillis()).coerceAtLeast(0))
                show(context, group)
                timers.remove(key)
            }
        }
        Log.i(TAG, "reminders: ${events.size} coming, ${timers.size} set")
    }

    /**
     * Settings' "Show one now": the next one coming, or a sample, on screen
     * at once (not counted as shown: it still comes up at its time). Says
     * which, for Settings to show.
     */
    suspend fun showNow(context: Context, api: app.ember.tv.data.Api, signedIn: Boolean): String {
        val coming = if (signedIn) runCatching { api.upcoming() }.getOrDefault(emptyList()) else emptyList()
        // A fresh look at what's coming: set its timers now, not at the next sync.
        runScope?.let { if (coming.isNotEmpty()) schedule(context, it, coming) }
        val group = coming.groupBy { it.start }.minByOrNull { it.key }?.value
            ?: listOf(UpcomingEvent("sample", "NFL: Packers at Bears", System.currentTimeMillis() / 1000 + 60, "CH 772 · FOX 32 Chicago"))
            // A sample has nowhere to go.
        show(context, group, test = true)
        return if (group.first().key == "sample") "A sample: nothing you follow starts in the next 6 hours." else "Your next one: ${group.first().title}."
    }

    private fun show(context: Context, group: List<UpcomingEvent>, test: Boolean = false) {
        if (!test && !isOn(context)) return
        val fresh = if (test) group else group.filter { !shown(context, it.key) }
        val e = fresh.firstOrNull() ?: return
        if (!test) fresh.forEach { markShown(context, it.key) }
        val minutes = Math.round((e.start * 1000 - System.currentTimeMillis()) / 60_000.0).toInt()
        val heading = when {
            minutes >= 1 -> "Starting in $minutes min"
            minutes >= -1 -> "Starting now"
            else -> "Started ${-minutes} min ago"
        }
        val others = fresh.drop(1).map { it.title }
        val detail = listOfNotNull(
            e.channels.ifBlank { null },
            when (others.size) {
                0 -> null
                1 -> "Also: ${others[0]}"
                else -> "Also: ${others[0]} and ${others.size - 1} more"
            },
        ).joinToString("\n")
        Log.i(TAG, "reminders: ${e.title} +${others.size} ($heading)")
        if (!UltraAutopilot.remind(heading, e.title, detail, e.channel)) {
            Toast.makeText(context, "$heading: ${e.title}\n$detail".trim(), Toast.LENGTH_LONG).show()
        }
    }

    private fun shown(context: Context, key: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(key)

    private fun markShown(context: Context, key: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        prefs.edit().apply {
            putLong(key, now)
            // Forget the ones from more than a day ago.
            prefs.all.forEach { (k, v) -> if (v is Long && now - v > 86_400_000L) remove(k) }
        }.apply()
    }
}
