package app.ember.tv.launch

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Opens a title in Heat VOD: starts Heat VOD's splash (which signs it in),
 * then its title page a few seconds later.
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
        val detail = WatchLauncher.heatVodDetail(id, title, intent.getBooleanExtra(EXTRA_SHOW, false), intent.getIntExtra(EXTRA_YEAR, 0))
        try {
            startActivity(WatchLauncher.heatVodSplash())
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't start Heat VOD", e)
            finish()
            return
        }
        handler.postDelayed({
            try {
                startActivity(detail)
            } catch (e: Exception) {
                Log.w(TAG, "Heat VOD title page refused; searching instead", e)
                WatchLauncher.searchInHeatVod(this, title)
            }
            finish()
        }, WatchLauncher.SPLASH_WAIT_MS)
    }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SHOW = "show"
        const val EXTRA_YEAR = "year"
        private const val TAG = "Ember"
    }
}
