package app.ember.tv.launch

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import app.ember.tv.ui.account.HeatVodStartDialog
import app.ember.tv.ui.account.HeatVodStartPrompt
import app.ember.tv.ui.theme.EmberTheme

/**
 * Opens a title in Heat VOD: starts Heat VOD's splash (which signs it in),
 * then, once Heat VOD is ready, its player (a movie) or title page (a show).
 *
 * When is it ready? Heat VOD quits when it leaves the screen, and its pages
 * only load once its splash has signed it in and handed over to its home
 * screen (about 2 s on a vSeeBox); one opened before that is replaced by the
 * home screen. With Ember's accessibility service on (the VOD Ultra
 * autopilot), we know: if Heat VOD is already on screen, the title opens at
 * once, no splash; otherwise as soon as its home screen appears. Without it
 * but with Usage access ([HeatVodReady]), also as soon as its home screen
 * appears. With neither, after a fixed [WatchLauncher.SPLASH_WAIT_MS].
 *
 * Why a separate, invisible activity: by the time the title page opens, Heat
 * VOD is in front and Ember is in the background, and Android 10+ blocks
 * activity starts from the background. It makes an exception for about 10
 * seconds after an app's own activity starts. Starting this activity fresh
 * for each launch puts the delayed start inside that window, whereas the
 * main screen started long ago.
 */
class HeatVodLaunchActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private var servers: List<Int> = emptyList()
    private var subtitle: String? = null
    /** The audio track to switch to ("de"), when the site sent one. */
    private var audio: String? = null
    private var playing = false


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) { finish(); return }
        val id = intent.getStringExtra(EXTRA_ID)
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        if (id == null) { finish(); return }
        val show = intent.getBooleanExtra(EXTRA_SHOW, false)
        val year = intent.getIntExtra(EXTRA_YEAR, 0)
        val detail = WatchLauncher.heatVodDetail(id, title, show, year)
        val ids = intent.getStringArrayListExtra(EXTRA_EP_IDS)
        val titles = intent.getStringArrayListExtra(EXTRA_EP_TITLES)
        val index = intent.getIntExtra(EXTRA_EP_INDEX, -1)
        // A movie starts playing; so does an episode we were given; a show
        // otherwise opens on its page (episodes).
        val first = when {
            ids != null && titles != null && index in ids.indices && titles.size == ids.size ->
                WatchLauncher.heatVodEpisode(
                    id, title, intent.getIntExtra(EXTRA_SEASON, 0), intent.getIntExtra(EXTRA_EPISODE, 0),
                    index, ids, titles,
                )
            show -> detail
            else -> WatchLauncher.heatVodPlayer(id, title, year)
        }
        // A chosen server, audio track and subtitle, put right once the
        // player is up (HeatVodTuner). Only worth it when a player is what
        // opens: a show without an episode lands on its title page instead.
        servers = intent.getIntArrayExtra(EXTRA_SERVERS)?.toList().orEmpty()
        subtitle = intent.getStringExtra(EXTRA_SUBTITLE)
        audio = intent.getStringExtra(EXTRA_AUDIO)
        playing = first !== detail
        val inFront = UltraAutopilot.heatVodInFront()
        // Without Usage access, ask for it first, unless they've said Not now
        // before (then never again) or pressed Allow in the last day (see
        // HeatVodStartPrompt). The title opens after Not now, or on coming
        // back from Android's switch.
        if (inFront == null && HeatVodStartPrompt.due(this)) {
            setContent {
                EmberTheme {
                    HeatVodStartDialog(
                        onAllowing = { allowing = true },
                        onLater = { setContent {}; start(inFront, first, detail, title) },
                    )
                }
            }
            pending = { start(inFront, first, detail, title) }
            return
        }
        start(inFront, first, detail, title)
    }

    /** While Android's Usage access screen is open: the title, once we're back. */
    private var allowing = false
    private var pending: (() -> Unit)? = null

    override fun onResume() {
        super.onResume()
        if (allowing) {
            allowing = false
            setContent {}
            pending?.invoke()
        }
    }

    private fun start(inFront: Boolean?, first: android.content.Intent, detail: android.content.Intent, title: String) {
        pending = null
        if (inFront == true) {
            Log.i(TAG, "Heat VOD is on screen: opening the title directly")
            open(first, detail, title)
            return
        }
        try {
            startActivity(WatchLauncher.heatVodSplash())
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't start Heat VOD", e)
            finish()
            return
        }
        if (inFront == null && HeatVodReady.hasAccess(this)) {
            // Usage access: watch for Heat VOD's home screen, however long its
            // splash takes. With "Display over other apps", Android lets us
            // open it any time; without, only about 10 s from our start.
            val since = System.currentTimeMillis() - 1_000
            val poll = object : Runnable {
                override fun run() {
                    if (HeatVodReady.homeShownSince(this@HeatVodLaunchActivity, since)) {
                        Log.i(TAG, "Heat VOD's home screen is up: opening the title")
                        handler.postDelayed({ open(first, detail, title) }, READY_DELAY_MS)
                    } else {
                        handler.postDelayed(this, POLL_MS)
                    }
                }
            }
            handler.postDelayed(poll, POLL_MS)
            val maxWait = if (PlayListenerService.canOpenFromBackground(this)) USAGE_MAX_WAIT_MS else WATCHED_MAX_WAIT_MS
            handler.postDelayed({ openWhenReady(first, detail, title, since) }, maxWait)
        } else if (inFront == null) {
            handler.postDelayed({ openWhenReady(first, detail, title, System.currentTimeMillis() - 1_000) }, WatchLauncher.SPLASH_WAIT_MS)
        } else {
            // As soon as Heat VOD's home screen shows; or, if we never see
            // it, while Android still lets us (about 10 s from our start).
            UltraAutopilot.onHeatVodHome = { handler.postDelayed({ open(first, detail, title) }, READY_DELAY_MS) }
            handler.postDelayed({ openWhenReady(first, detail, title, System.currentTimeMillis() - 1_000) }, WATCHED_MAX_WAIT_MS)
        }
    }

    /**
     * Heat VOD's splash runs its own startup, which reaches its backend and can
     * take 45 s and more on a cold box ("Iterative Transmission"). Opening the
     * player while it is still on that splash is what made Heat VOD error out,
     * so at the deadline: open if it has moved on, wait for it if it hasn't,
     * and say so rather than poking a half-started app if it never does.
     */
    private fun openWhenReady(first: android.content.Intent, detail: android.content.Intent, title: String, since: Long) {
        if (!stillSplashing(since)) {
            Log.w(TAG, "Heat VOD never showed its home screen: opening the title anyway")
            return open(first, detail, title)
        }
        Log.w(TAG, "Heat VOD is still on its splash: waiting for it")
        val started = System.currentTimeMillis()
        val poll = object : Runnable {
            override fun run() {
                val ready = if (HeatVodReady.hasAccess(this@HeatVodLaunchActivity)) {
                    HeatVodReady.homeShownSince(this@HeatVodLaunchActivity, since)
                } else {
                    !stillSplashing(since)
                }
                if (ready) {
                    Log.i(TAG, "Heat VOD left its splash: opening the title")
                    handler.postDelayed({ open(first, detail, title) }, READY_DELAY_MS)
                } else if (System.currentTimeMillis() - started > SPLASH_GRACE_MS) {
                    Log.w(TAG, "Heat VOD never left its splash: not opening the player")
                    android.widget.Toast.makeText(
                        this@HeatVodLaunchActivity,
                        "Heat VOD is taking a long time to start. Try again in a moment.",
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                    finish()
                } else {
                    handler.postDelayed(this, POLL_MS)
                }
            }
        }
        handler.postDelayed(poll, POLL_MS)
    }

    /** Whether Heat VOD is on its splash, by whichever way this box can see. */
    private fun stillSplashing(since: Long): Boolean =
        if (HeatVodReady.hasAccess(this)) HeatVodReady.stillSplashing(this, since)
        else UltraAutopilot.heatVodSplashing()

    private var opened = false

    /**
     * Opens [first] (once), falling back to the title page, then search.
     *
     * No "nudging" afterwards (0.1.1-0.1.5 asked for the player again to
     * bring it back if Heat VOD's home screen covered it): a repeat request
     * makes Heat VOD's player pause and rebuild itself, so the movie jumped
     * or restarted whenever it was already in front. Instead we wait long
     * enough for Heat VOD's splash ([WatchLauncher.SPLASH_WAIT_MS]); a very
     * slow first start can still put its home screen on top.
     */
    private fun open(first: android.content.Intent, detail: android.content.Intent, title: String) {
        if (opened) return
        opened = true
        UltraAutopilot.onHeatVodHome = null
        handler.removeCallbacksAndMessages(null)
        try {
            startActivity(first)
            if (playing && (servers.isNotEmpty() || subtitle != null || audio != null)) {
                val asked = UltraAutopilot.requestPick(servers, audio, subtitle)
                Log.i(TAG, "servers=$servers audio=$audio subtitle=$subtitle: autopilot ${if (asked) "asked" else "not available"}")
            }
        } catch (e: Exception) {
            UltraAutopilot.clearPick()
            Log.w(TAG, "Heat VOD refused ${first.component?.shortClassName}; trying its title page", e)
            try {
                startActivity(detail)
            } catch (e2: Exception) {
                Log.w(TAG, "Heat VOD title page refused; searching instead", e2)
                WatchLauncher.searchInHeatVod(this, title)
            }
        }
        finish()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (!opened) UltraAutopilot.onHeatVodHome = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SHOW = "show"
        const val EXTRA_YEAR = "year"
        const val EXTRA_SEASON = "season"
        const val EXTRA_EPISODE = "episode"
        const val EXTRA_EP_INDEX = "ep_index"
        const val EXTRA_EP_IDS = "ep_ids"
        const val EXTRA_EP_TITLES = "ep_titles"
        /** Heat VOD's own server numbers, best first, as its menu writes
         *  them; empty = leave Heat VOD's own choice. */
        const val EXTRA_SERVERS = "servers"
        /** Subtitle language code to turn on ("es"), or "off"; null = leave it. */
        const val EXTRA_SUBTITLE = "subtitle"
        const val EXTRA_AUDIO = "audio"
        /** After Heat VOD's home screen appears: let it settle. */
        private const val READY_DELAY_MS = 400L
        /** Watching for it, the longest we wait (within Android's ~10 s). */
        private const val WATCHED_MAX_WAIT_MS = 8_000L
        /** With Usage access: how often we look, and the longest we wait. */
        private const val POLL_MS = 250L
        private const val USAGE_MAX_WAIT_MS = 45_000L
        /** How much longer we'll wait, once it's clear the splash is up. */
        private const val SPLASH_GRACE_MS = 60_000L
        private const val TAG = "Ember"
    }
}
