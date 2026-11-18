package app.ember.tv.launch

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import app.ember.tv.data.Card
import com.chuangkevideo.bean.Movie

/**
 * Opens a title in the box's own apps.
 *
 * Heat VOD: its DetailActivity is exported and reads a `load_datas` parcel of
 * its own `com.chuangkevideo.bean.Movie` class. Heat VOD quits when it leaves
 * the screen and needs its splash screen to sign in first, so we start the
 * splash, then open the title a few seconds later.
 *
 * VOD Ultra exports only its splash screen, so we can just open the app.
 */
object WatchLauncher {
    const val HEAT_VOD = "com.google.heatvod"
    const val VOD_ULTRA = "com.google.heatvodultra"
    // Without the accessibility service to tell us when Heat VOD is ready:
    // its splash takes about 2 s on a vSeeBox; this leaves room for slower
    // connections. (It was 7 s.)
    private const val SPLASH_TO_DETAIL_MS = 4_500L
    private const val TAG = "Ember"

    fun isInstalled(context: Context, pkg: String): Boolean = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * Returns false if Heat VOD isn't installed. The work happens in
     * [HeatVodLaunchActivity]; see there for why.
     */
    fun openInHeatVod(context: Context, card: Card): Boolean {
        if (!isInstalled(context, HEAT_VOD)) return false
        context.startActivity(
            Intent(context, HeatVodLaunchActivity::class.java)
                // Also from the Play on TV service, which has no task of its own.
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(HeatVodLaunchActivity.EXTRA_ID, card.contentId)
                .putExtra(HeatVodLaunchActivity.EXTRA_TITLE, card.title)
                .putExtra(HeatVodLaunchActivity.EXTRA_SHOW, card.isShow)
                .putExtra(HeatVodLaunchActivity.EXTRA_YEAR, card.year ?: 0)
        )
        return true
    }

    internal fun heatVodSplash() = Intent().apply {
        component = ComponentName(HEAT_VOD, "com.chuangkevideo.SplashActivity")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * Heat VOD's player, for a movie: it looks the stream up from the content
     * id itself (PlayActivity: `load_datas`, the same Movie parcel). Shows
     * still go to the title page: playing one needs the episode list the
     * title page builds.
     */
    internal fun heatVodPlayer(id: String, title: String, year: Int) = Intent().apply {
        component = ComponentName(HEAT_VOD, "com.chuangkevideo.PlayActivity")
        putExtra("load_datas", Movie().apply {
            contentId = id
            titleEn = title
            type = 0
            releaseYear = year
        })
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    internal fun heatVodDetail(id: String, title: String, show: Boolean, year: Int) = Intent().apply {
        component = ComponentName(HEAT_VOD, "com.chuangkevideo.DetailActivity")
        putExtra("load_datas", Movie().apply {
            contentId = id
            titleEn = title
            type = if (show) 1 else 0
            releaseYear = year
        })
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    internal const val SPLASH_WAIT_MS = SPLASH_TO_DETAIL_MS

    /** Fallback: Heat VOD's search screen, with the title typed in. */
    fun searchInHeatVod(context: Context, title: String): Boolean = try {
        context.startActivity(Intent().apply {
            component = ComponentName(HEAT_VOD, "com.chuangkevideo.VodSearchActivity")
            putExtra("data", title)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        true
    } catch (e: Exception) {
        Log.w(TAG, "Heat VOD search refused", e)
        false
    }

    /** [fresh]: start over at its home screen, not where it was left (the autopilot). */
    fun openVodUltra(context: Context, fresh: Boolean = false): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(VOD_ULTRA)
            ?: context.packageManager.getLeanbackLaunchIntentForPackage(VOD_ULTRA)
            ?: Intent().setComponent(ComponentName(VOD_ULTRA, "com.google.chuangke.page.SplashActivity"))
        return try {
            context.startActivity(
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or if (fresh) Intent.FLAG_ACTIVITY_CLEAR_TASK else 0)
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't open VOD Ultra", e)
            false
        }
    }
}
