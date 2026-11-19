package app.ember.tv.launch

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Opens a title in Heat VOD: starts Heat VOD's splash (which signs it in),
 * then, once Heat VOD is ready, its player (a movie) or title page (a show).
 *
 * When is it ready? Heat VOD quits when it leaves the screen, and its pages
 * only load once its splash has signed it in and handed over to its home
 * screen (about 2 s on a vSeeBox); one opened before that is replaced by the
 * home screen. With Ember's accessibility service on (the VOD Ultra
 * autopilot), we know: if Heat VOD is already on screen, the title opens at
 * once, no splash; otherwise as soon as its home screen appears. Without it,
 * after a fixed [WatchLauncher.SPLASH_WAIT_MS].
 *
 * Why a separate, invisible activity: by the time the title page opens, Heat
 * VOD is in front and Ember is in the background, and Android 10+ blocks
 * activity starts from the background. It makes an exception for about 10
 * seconds after an app's own activity starts. Starting this activity fresh
 * for each launch puts the delayed start inside that window, whereas the
 * main screen started long ago.
 */
class HeatVodLaunchActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())

    /** When this launch started (Android's ~10 s allowance counts from here). */
    private var startedAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startedAt = android.os.SystemClock.uptimeMillis()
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
        val inFront = UltraAutopilot.heatVodInFront()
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
        if (inFront == null) {
            handler.postDelayed({ open(first, detail, title, nudge = true) }, WatchLauncher.SPLASH_WAIT_MS)
        } else {
            // As soon as Heat VOD's home screen shows; or, if we never see
            // it, while Android still lets us (about 10 s from our start).
            UltraAutopilot.onHeatVodHome = { handler.postDelayed({ open(first, detail, title) }, READY_DELAY_MS) }
            handler.postDelayed({ open(first, detail, title) }, WATCHED_MAX_WAIT_MS)
        }
    }

    private var opened = false

    /**
     * Opens [first] (once), falling back to the title page, then search.
     *
     * [nudge]: we opened it after a fixed wait, without knowing whether Heat
     * VOD's splash had finished. When it hadn't (a slow first start), the
     * splash then puts Heat VOD's home screen on top of the title, which goes
     * on loading, even playing, underneath. So, a couple of times before
     * Android stops letting us start activities, we ask for the same screen with
     * REORDER_TO_FRONT: that brings the existing one back to the front
     * (Heat VOD's player ignores the repeat intent), or does nothing visible
     * if it's in front already.
     */
    private fun open(
        first: android.content.Intent,
        detail: android.content.Intent,
        title: String,
        nudge: Boolean = false,
    ) {
        if (opened) return
        opened = true
        UltraAutopilot.onHeatVodHome = null
        handler.removeCallbacksAndMessages(null)
        try {
            startActivity(first)
            if (nudge) {
                val again = android.content.Intent(first)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                val elapsed = android.os.SystemClock.uptimeMillis() - startedAt
                // With "Display over other apps" Android lets us start
                // activities any time, so keep at it for as long as a slow
                // splash takes (22 s seen on a box, 2026-11-19); without it,
                // only within its ~10 s allowance.
                val schedule = if (android.provider.Settings.canDrawOverlays(this)) LONG_NUDGES_AT_MS else NUDGES_AT_MS
                current = java.lang.ref.WeakReference(this)
                schedule.forEachIndexed { i, at ->
                    handler.postDelayed({
                        try {
                            startActivity(again)
                            Log.i(TAG, "Heat VOD: brought the title back to the front (in case its home covered it)")
                        } catch (e: Exception) {
                            Log.w(TAG, "Heat VOD: couldn't bring the title back to the front", e)
                        }
                        if (i == schedule.lastIndex) finish()
                    }, (at - elapsed).coerceAtLeast(300L))
                }
                return
            }
        } catch (e: Exception) {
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
        if (current?.get() === this) current = null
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
        /** After Heat VOD's home screen appears: let it settle. */
        private const val READY_DELAY_MS = 400L
        /** Watching for it, the longest we wait (within Android's ~10 s). */
        private const val WATCHED_MAX_WAIT_MS = 8_000L
        /**
         * Without the autopilot: when we bring the title back to the front
         * (ms from the start). The last is near the end of Android's ~10 s.
         */
        private val NUDGES_AT_MS = listOf(3_500L, 5_000L, 9_000L)
        /**
         * With "Display over other apps" (no ~10 s limit): every 2 s for
         * 30 s, so Heat VOD's home covers the title for 2 s at most, however
         * long its splash takes. A nudge while the player is in front does
         * nothing visible.
         */
        private val LONG_NUDGES_AT_MS = listOf(3_500L, 5_000L) + (7_000L..30_000L step 2_000L).toList()

        /** The launch still nudging, if any. */
        private var current: java.lang.ref.WeakReference<HeatVodLaunchActivity>? = null

        /**
         * Stop nudging: Ember is on screen again (the viewer came back to
         * it), so they're done with that title or chose another.
         */
        fun stopNudging() {
            current?.get()?.let { a ->
                a.handler.removeCallbacksAndMessages(null)
                a.finish()
            }
            current = null
        }
        private const val TAG = "Ember"
    }
}
