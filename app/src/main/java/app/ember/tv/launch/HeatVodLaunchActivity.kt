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
 * screen (about 2 s on a vSeeBox, 15 s and more on a cold start). A title
 * opened before that is covered when the splash finishes: it starts its home
 * screen, on top of the title. So this waits for evidence from [HeatVodReady]
 * (the autopilot's live window, or Usage access's activity events) that the
 * splash is over, and only then opens the title. Silence and deadlines never
 * count as ready.
 *
 * With neither the autopilot nor Usage access there is no way to see it, so
 * that case falls back to a fixed [WatchLauncher.SPLASH_WAIT_MS] (and a slow
 * cold start can still lose).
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
    /** [servers]'s first is a server the person picked (HeatVodTuner waits for it). */
    private var chosenServer = false
    private var subtitle: String? = null
    /** The audio track to switch to ("de"), when the site sent one. */
    private var audio: String? = null
    private var playing = false


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) { finish(); return }
        // A new request replaces one still waiting on the splash: its title is
        // no longer what the person asked for, and it must not open it later.
        active?.let { it.handler.removeCallbacksAndMessages(null); it.finish() }
        active = this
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
        chosenServer = intent.getBooleanExtra(EXTRA_CHOSEN, false)
        subtitle = intent.getStringExtra(EXTRA_SUBTITLE)
        audio = intent.getStringExtra(EXTRA_AUDIO)
        playing = first !== detail
        val state = HeatVodReady.stateNow(this)
        // Without Usage access, ask for it first, unless they've said Not now
        // before (then never again) or pressed Allow in the last day (see
        // HeatVodStartPrompt). The title opens after Not now, or on coming
        // back from Android's switch.
        if (state == HeatVodReady.Start.Unknown && HeatVodStartPrompt.due(this)) {
            setContent {
                EmberTheme {
                    HeatVodStartDialog(
                        onAllowing = { allowing = true },
                        onLater = { setContent {}; start(state, first, detail, title) },
                    )
                }
            }
            pending = { start(state, first, detail, title) }
            return
        }
        start(state, first, detail, title)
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

    private fun start(state: HeatVodReady.Start, first: android.content.Intent, detail: android.content.Intent, title: String) {
        pending = null
        Log.i(TAG, "Heat VOD launch: state=$state usage=${HeatVodReady.hasAccess(this)} autopilot=${UltraAutopilot.isRunning()}")
        if (state == HeatVodReady.Start.Ready) {
            splashAt = System.currentTimeMillis()
            Log.i(TAG, "Heat VOD is past its splash: opening the title directly")
            open(first, detail, title)
            return
        }
        if (state == HeatVodReady.Start.Splashing) {
            // Someone (Play on TV, an earlier press) is already starting it:
            // don't start it over, just wait for this one to finish.
            Log.i(TAG, "Heat VOD is on its splash already: waiting for it")
        } else {
            try {
                startActivity(WatchLauncher.heatVodSplash())
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't start Heat VOD", e)
                finish()
                return
            }
        }
        // From here the title opens once [HeatVodReady] sees that the splash is
        // over. If nothing can see it (or it never reports Heat VOD at all),
        // fall back to a conservative fixed wait: Heat VOD's splash finishes by
        // starting its home screen, which lands on top of a title opened early
        // — the movie then disappears into its menu.
        splashAt = System.currentTimeMillis()
        if (!canObserve()) {
            // Neither the autopilot nor Usage access: nothing can tell us when
            // the splash ends, so this is the old best-effort fixed wait.
            val wait = blindWaitMs()
            Log.w(TAG, "Can't watch Heat VOD start: opening the title after $wait ms")
            handler.postDelayed({ open(first, detail, title) }, wait)
            return
        }
        // With "Display over other apps" (or the autopilot) Android lets us
        // open it at any time, so wait out a slow cold start. Otherwise the
        // window closes about 10 s after this activity started: don't open a
        // half-started app then; say so instead.
        val deadline = System.currentTimeMillis() +
            if (PlayListenerService.canOpenFromBackground(this)) LONG_WAIT_MS else WATCHED_MAX_WAIT_MS
        // Looking at Heat VOD's window can block for seconds while it is busy
        // starting (the autopilot sees the same), so the polling runs off the
        // main thread; only opening the title comes back to it.
        val thread = android.os.HandlerThread("heat-vod-start").apply { start() }
        watchThread = thread
        val work = Handler(thread.looper)
        val blindWait = blindWaitMs()
        var last: HeatVodReady.Start? = null
        var seenHeatVod = state == HeatVodReady.Start.Splashing
        var splashText: String? = null
        var splashTextAt = 0L
        var splashStartAt = 0L
        var restarts = 0
        val poll = object : Runnable {
            override fun run() {
                val status = HeatVodReady.statusSince(this@HeatVodLaunchActivity, splashAt)
                val now = status.start
                handler.post {
                    if (this@HeatVodLaunchActivity.isFinishing || active !== this@HeatVodLaunchActivity) return@post
                    if (UltraAutopilot.lastBackAt >= splashAt) {
                        Log.i(TAG, "BACK pressed: not opening the title")
                        finish()
                        return@post
                    }
                    if (now != last) {
                        Log.i(TAG, "Heat VOD's start: $now")
                        last = now
                    }
                    if (now != HeatVodReady.Start.Unknown) seenHeatVod = true
                    // A splash that stops saying what it's doing is the hang
                    // seen on the box (2026-11-29: "Iterative Transmission"
                    // for minutes), and it needs restarting. With the autopilot
                    // it can read the line and press BACK; with only Usage
                    // access, restart the task after it has sat on the splash
                    // too long (no text is visible from usage events alone).
                    val text = status.splashText
                    if (now == HeatVodReady.Start.Splashing) {
                        val at = System.currentTimeMillis()
                        if (splashStartAt == 0L) splashStartAt = at
                        val hangMs = if (text != null && text.startsWith("Iterative Transmission")) {
                            SPLASH_HANG_FAST_MS
                        } else SPLASH_HANG_MS
                        var shouldRestart = false
                        var hangFor = 0L
                        if (text != null) {
                            if (text != splashText) {
                                splashText = text
                                splashTextAt = at
                                Log.i(TAG, "Heat VOD's splash: \"$text\"")
                            } else if (splashTextAt > 0 && at - splashTextAt >= hangMs) {
                                shouldRestart = true
                                hangFor = at - splashTextAt
                            }
                        } else if (splashStartAt > 0 && at - splashStartAt >= SPLASH_HANG_FALLBACK_MS) {
                            shouldRestart = true
                            hangFor = at - splashStartAt
                        }
                        if (shouldRestart && restarts < MAX_SPLASH_RESTARTS) {
                            if (UltraAutopilot.canAbort()) {
                                Log.w(TAG, "Heat VOD has sat on \"${text ?: "its splash"}\" for ${hangFor / 1000}s: restarting it")
                                val stopped = UltraAutopilot.abortHeatVod()
                                Log.i(TAG, "stopped the stuck splash: $stopped")
                                if (stopped) {
                                    restarts++
                                    splashText = null
                                    splashTextAt = 0
                                    splashStartAt = 0
                                    handler.postDelayed({
                                        if (this@HeatVodLaunchActivity.isFinishing ||
                                            active !== this@HeatVodLaunchActivity
                                        ) return@postDelayed
                                        try {
                                            startActivity(WatchLauncher.heatVodSplash())
                                            splashAt = System.currentTimeMillis()
                                            last = null
                                            Log.i(TAG, "Heat VOD started again")
                                        } catch (e: Exception) {
                                            Log.w(TAG, "Couldn't start Heat VOD again", e)
                                            finish()
                                        }
                                    }, RESTART_PAUSE_MS)
                                } else {
                                    // Not delivered: don't hammer BACK; wait another
                                    // hang period before trying once more.
                                    splashTextAt = at
                                }
                            } else if (PlayListenerService.canOpenFromBackground(this@HeatVodLaunchActivity)) {
                                Log.w(TAG, "Heat VOD has sat on its splash for ${hangFor / 1000}s: restarting it")
                                restarts++
                                splashText = null
                                splashTextAt = 0
                                splashStartAt = 0
                                try {
                                    startActivity(WatchLauncher.heatVodSplash(clearTask = true))
                                    splashAt = System.currentTimeMillis()
                                    last = null
                                    Log.i(TAG, "Heat VOD started again")
                                } catch (e: Exception) {
                                    Log.w(TAG, "Couldn't start Heat VOD again", e)
                                    finish()
                                }
                            }
                        }
                    } else {
                        splashStartAt = 0
                        splashText = null
                        splashTextAt = 0
                    }
                    when {
                        now == HeatVodReady.Start.Ready -> {
                            Log.i(TAG, "Heat VOD is past its splash: opening the title")
                            handler.postDelayed({ open(first, detail, title) }, READY_DELAY_MS)
                        }
                        // The observer never saw Heat VOD at all: it may already
                        // be sitting on its home screen (open for a long time),
                        // or Usage access is not reporting on this box. Wait
                        // past a slow splash (measured 6 s on Heat VOD 7.0.5,
                        // reports show it still Splashing at 8+ s) rather than
                        // opening the title into the splash to be covered by
                        // its home screen.
                        !seenHeatVod && System.currentTimeMillis() - splashAt >= blindWait -> {
                            Log.w(TAG, "Heat VOD never showed up to the observer: opening the title after $blindWait ms")
                            open(first, detail, title)
                        }
                        System.currentTimeMillis() >= deadline -> {
                            Log.w(TAG, "Heat VOD is taking a long time to start ($now): not opening the title")
                            android.widget.Toast.makeText(
                                this@HeatVodLaunchActivity,
                                "Heat VOD is taking a long time to start. Try again in a moment.",
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                            finish()
                        }
                        else -> work.postDelayed(this, POLL_MS)
                    }
                }
            }
        }
        work.postDelayed(poll, POLL_MS)
    }

    /** The thread that watches Heat VOD's start (see [start]); stopped in [onDestroy]. */
    private var watchThread: android.os.HandlerThread? = null

    /** When this launch asked for Heat VOD's splash (wall clock). */
    private var splashAt = 0L

    /** Whether anything on this box can tell where Heat VOD is in its start. */
    private fun canObserve(): Boolean = HeatVodReady.hasAccess(this) || UltraAutopilot.isRunning()

    /**
     * When no observer reports Heat VOD's splash, how long to wait before
     * opening the title anyway. With "Display over other apps" Android lets us
     * open it at any time, so wait past a slow cold start; without it, stay
     * inside the ~10 s window for starting from the background.
     */
    private fun blindWaitMs(): Long =
        if (PlayListenerService.canOpenFromBackground(this)) BLIND_WAIT_MS
        else WatchLauncher.SPLASH_WAIT_MS

    private var opened = false

    /**
     * Opens [first] (once), falling back to the title page, then search.
     *
     * No "nudging" afterwards (0.1.1-0.1.5 asked for the player again to
     * bring it back if Heat VOD's home screen covered it): a repeat request
     * makes Heat VOD's player pause and rebuild itself, so the movie jumped
     * or restarted whenever it was already in front. Instead the title only
     * opens once Heat VOD's splash is over ([start]).
     */
    private fun open(first: android.content.Intent, detail: android.content.Intent, title: String) {
        if (opened || active !== this) return
        if (UltraAutopilot.lastBackAt >= splashAt) {
            Log.i(TAG, "BACK pressed: not opening the title")
            finish()
            return
        }
        opened = true
        handler.removeCallbacksAndMessages(null)
        try {
            startActivity(first)
            if (playing && (servers.isNotEmpty() || subtitle != null || audio != null)) {
                val asked = UltraAutopilot.requestPick(servers, audio, subtitle, chosenServer)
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
        watchThread?.quitSafely()
        watchThread = null
        if (active === this) active = null
        super.onDestroy()
    }

    companion object {
        /** The launch in progress: the newest request wins ([onCreate]). */
        @Volatile private var active: HeatVodLaunchActivity? = null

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
        /** [EXTRA_SERVERS]'s first is a server the person picked (Play on TV). */
        const val EXTRA_CHOSEN = "server_chosen"
        /** Subtitle language code to turn on ("es"), or "off"; null = leave it. */
        const val EXTRA_SUBTITLE = "subtitle"
        const val EXTRA_AUDIO = "audio"
        /** After Heat VOD's splash is over: let its home screen settle. */
        private const val READY_DELAY_MS = 400L
        /**
         * When nothing reports Heat VOD's splash ending (and Android lets us
         * open a title late): long enough for a slow start. Heat VOD 7.0.5
         * took 6 s on the test emulator, and reports have shown its splash
         * still up after 8 s; opening at 4.5 s let its home screen cover the
         * title (report #30, 2026-12-27).
         */
        private const val BLIND_WAIT_MS = 15_000L
        /** How often we look at where Heat VOD is. */
        private const val POLL_MS = 250L
        /**
         * The longest we wait when Android lets us open the title late
         * ("Display over other apps", or the autopilot): a cold start has sat
         * on the splash for 45 s and more (2026-11-20, 13 s on 2026-11-29).
         */
        private const val LONG_WAIT_MS = 90_000L
        /**
         * Without that, Android stops Ember opening a title about 10 s after
         * this activity started. Rather than open one into the splash, give up
         * just before that and ask them to try again.
         */
        private const val WATCHED_MAX_WAIT_MS = 8_500L
        /** A splash that hasn't changed its status line for this long has hung. */
        private const val SPLASH_HANG_MS = 10_000L
        private const val SPLASH_HANG_FAST_MS = 5_000L
        private const val SPLASH_HANG_FALLBACK_MS = 20_000L
        /** After BACK stops it: time for its process to go before starting it again. */
        private const val RESTART_PAUSE_MS = 1_500L
        /** Automatic restarts per launch: a second hang is the person's to retry. */
        private const val MAX_SPLASH_RESTARTS = 1
        private const val TAG = "Ember"
    }
}
