package app.ember.tv.launch

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Opens a title in Heat VOD: starts Heat VOD's splash (which signs it in),
 * then a few seconds later its player (a movie) or title page (a show).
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
        try {
            startActivity(WatchLauncher.heatVodSplash())
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't start Heat VOD", e)
            finish()
            return
        }
        handler.postDelayed({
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
        }, WatchLauncher.SPLASH_WAIT_MS)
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
        private const val TAG = "Ember"
    }
}
