package app.ember.tv.launch

import app.ember.tv.BuildConfig

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.ember.tv.EmberApp
import app.ember.tv.R
import app.ember.tv.data.PlayRequest
import app.ember.tv.ui.WatchApp
import app.ember.tv.ui.watch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select

/**
 * Play on TV: while signed in, asks the site for a title sent from the
 * website (server/tv_play.gleam) and opens it, whatever is on screen. Each
 * request is held by the site up to [WAIT_S] until a title is sent (long
 * polling), then Ember asks again: titles arrive at once, with a request
 * every 25 s instead of every 3. A foreground service, so Android keeps it running with Ember
 * closed; started when Ember opens and when the box boots.
 *
 * Opening another app from the background needs "Display over other apps"
 * ([canOpenFromBackground]); without it, titles still open while Ember is
 * on screen.
 */
class PlayListenerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var loop: Job? = null
    /** Followed games and shows about to start, on screen ([LiveReminders]). */
    private var reminders: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        if (loop?.isActive != true) loop = scope.launch { listen() }
        if (reminders?.isActive != true) reminders = scope.launch { LiveReminders.run(application as EmberApp, this) }
        return START_STICKY
    }

    /** Whether a title can be opened now (said with each request). */
    private fun ready() = emberInFront || canOpenFromBackground(this)

    private suspend fun listen() {
        val app = application as EmberApp
        while (scope.isActive) {
            if (!app.session.signedIn.value) { stopSelf(); return }
            val ready = ready()
            val started = System.currentTimeMillis()
            // The held request, dropped if whether we can open titles changes
            // meanwhile (Ember came on screen, or left it): the site has to
            // know at once, so ask again.
            val outcome = coroutineScope {
                val ask = async { runCatching { app.api.nextPlay(ready, WAIT_S) } }
                val changed = async { while (ready() == ready) delay(500); null }
                select<Result<PlayRequest?>?> {
                    ask.onAwait { it }
                    changed.onAwait { it }
                }.also { ask.cancel(); changed.cancel() }
            } ?: continue
            outcome
                .onSuccess { p -> lastReached.value = System.currentTimeMillis(); lastProblem.value = null; if (p != null) open(app, p) }
                .onFailure { Log.d(TAG, "next play: ${it.message}"); lastProblem.value = it.message ?: "No connection." }
            // Ask again at once after a held request; a quick answer with
            // nothing (an error, or a site that doesn't hold) waits a little.
            if (outcome.isFailure || (outcome.getOrNull() == null && System.currentTimeMillis() - started < 2_000)) {
                delay(if (outcome.isFailure) RETRY_MS else POLL_MS)
            }
        }
    }

    private suspend fun open(app: EmberApp, p: PlayRequest) {
        p.channel?.let { tuneIn(it); return }
        val title = p.title ?: return
        openTitle(app, p, title)
    }

    /**
     * A live channel from the site's Play on TV: open the Live app (the one
     * used last, Heat Live otherwise) and say which number to press: the
     * Live apps can't be told a channel (launch/LiveLauncher.kt).
     */
    private fun tuneIn(channel: app.ember.tv.data.LiveChannel) {
        if (!emberInFront && !canOpenFromBackground(this)) {
            Log.w(TAG, "Play on TV: can't open ${channel.name} (Ember isn't allowed over other apps)")
            Toast.makeText(
                this,
                "${BuildConfig.APP_NAME} couldn't open ${channel.name}: it needs permission to open apps while another app is on screen. " +
                    "Open ${BuildConfig.APP_NAME} to allow it (Settings → Play on TV).",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        // Its own app: Heat Live (or Backup), or the Live Ultra app it's on.
        // With the autopilot running, prefer an app it can tune: Heat Live
        // over Backup by Heat, whose channel list has no Search. Backup is
        // only used when Heat Live isn't installed (or the autopilot is off).
        val apps = LiveLauncher.appsFor(this, channel.app)
        val liveApp =
            (if (LiveTuner.supported() && UltraAutopilot.isRunning()) {
                apps.firstOrNull { it.pkg in LiveTuner.TUNABLE }
            } else null) ?: apps.firstOrNull()
        if (liveApp == null) {
            Toast.makeText(this, "Install ${LiveLauncher.needed(channel.app)} to watch ${channel.name}.", Toast.LENGTH_LONG).show()
            return
        }
        // LiveLauncher tunes it (the autopilot) or shows "Press 3 7 on your remote" over the app.
        LiveLauncher.open(this, liveApp, channel.number, channel.name, via = "phone")
    }

    private suspend fun openTitle(app: EmberApp, p: PlayRequest, title: app.ember.tv.data.Card) {
        val target = WatchApp.entries.firstOrNull { it.key == p.app } ?: WatchApp.HeatVod
        // One episode: Heat VOD's ids for the season come with the show's episodes.
        val episode = if (target == WatchApp.HeatVod && p.season != null && p.episode != null) {
            runCatching { app.api.episodes(title) }.getOrNull()
                ?.let { EpisodeLaunch.of(it, p.season, p.episode) }
        } else null
        // VOD Ultra: the autopilot looks for it on the title page.
        val ultraEpisode = if (target == WatchApp.VodUltra && p.season != null && p.episode != null) p.season to p.episode else null
        val what = if (episode != null || ultraEpisode != null) "${title.title} · S${p.season} E${p.episode}" else title.title
        // Without "Display over other apps", Android quietly blocks opening
        // anything while Ember isn't on screen: say so, and how to fix it.
        if (!emberInFront && !canOpenFromBackground(this)) {
            Log.w(TAG, "Play on TV: can't open “$what” (Ember isn't allowed over other apps)")
            Toast.makeText(
                this,
                "${BuildConfig.APP_NAME} couldn't open “$what”: it needs permission to open titles while another app is on screen. " +
                    "Open ${BuildConfig.APP_NAME} to allow it (Settings → Play on TV).",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        Toast.makeText(this, "Opening “$what” in ${target.label}", Toast.LENGTH_LONG).show()
        Log.i(TAG, "Play on TV: opening “$what” in ${target.label}")
        watch(this, title, target, episode, ultraEpisode, via = "phone",
              servers = p.servers.ifEmpty { listOfNotNull(p.server) },
              // The site only sends a server when they picked one there:
              // give that one time to arrive in Heat VOD's list.
              chosenServer = p.server != null,
              audio = p.audio,
              subtitle = p.subtitle)
            ?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Play on TV", NotificationManager.IMPORTANCE_MIN))
        }
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.icon)
            .setContentTitle(BuildConfig.APP_NAME)
            .setContentText("Ready for titles sent from the website")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification,
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Ember"
        private const val CHANNEL = "play_on_tv"
        private const val NOTIFICATION_ID = 1
        private const val POLL_MS = 3_000L
        /** How long the site holds each request (its tv_play.max_wait). */
        private const val WAIT_S = 25
        /** After a failed request (no connection, box waking up). */
        private const val RETRY_MS = 5_000L

        /** When the site last answered (ms), and what went wrong since, for Settings. */
        val lastReached = kotlinx.coroutines.flow.MutableStateFlow<Long?>(null)
        val lastProblem = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

        /** This TV's name on the website's Play on TV list: Ember TV (model). */
        val tvName: String get() = Build.MODEL

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, PlayListenerService::class.java))
            }.onFailure { Log.w(TAG, "Couldn't start Play on TV", it) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PlayListenerService::class.java))
        }

        /** Ember's own screen is showing (MainActivity resumed). */
        @Volatile var emberInFront = false

        /** Whether titles can open while another app is on screen. */
        /**
         * Whether Android lets Ember open a title while another app is on
         * screen: with "Display over other apps", or with the autopilot (an
         * accessibility service) on, which Android exempts from the limit on
         * opening screens from the background, so then nothing more is asked.
         */
        fun canOpenFromBackground(context: Context): Boolean =
            Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context) ||
                (BuildConfig.AUTOPILOT && UltraAutopilot.isRunning())

        /**
         * Android's "Display over other apps" screen for Ember. False if this
         * box doesn't have one (some TV builds hide it).
         */
        fun askToOpenFromBackground(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < 23) return true
            val attempts = listOf(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
            )
            return attempts.any { intent ->
                runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
            }
        }
    }
}

/** After the box restarts: listen again without opening Ember. */
/**
 * Starts Play on TV (and the Live TV reminders) when the box boots, and
 * right after the app is updated: an update stops the service, and without
 * this it stayed stopped until someone opened the app.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as EmberApp
        if (app.session.signedIn.value) PlayListenerService.start(context)
    }
}
