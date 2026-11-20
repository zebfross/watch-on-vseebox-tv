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
            handler.postDelayed({ open(first, detail, title) }, WatchLauncher.SPLASH_WAIT_MS)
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
        private const val TAG = "Ember"
    }
}
