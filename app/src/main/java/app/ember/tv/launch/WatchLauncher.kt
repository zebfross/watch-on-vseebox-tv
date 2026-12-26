package app.ember.tv.launch

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import app.ember.tv.data.Card
import app.ember.tv.data.Episode
import app.ember.tv.data.Season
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
/**
 * One episode for Heat VOD's player: the season's episodes Heat VOD can play
 * (their ids and titles, in order) and which of them to start, as Heat VOD's
 * own title page sends them, so the player goes on to the next episode.
 */
data class EpisodeLaunch(
    val season: Int,
    val episode: Int,
    val index: Int,
    val ids: ArrayList<String>,
    val titles: ArrayList<String>,
) {
    companion object {
        /** Null when Heat VOD's id for it isn't known (captured nightly). */
        fun of(season: Season, e: Episode): EpisodeLaunch? {
            val playable = season.episodes.filter { it.heatId.isNotBlank() }
            val i = playable.indexOfFirst { it.episode == e.episode }
            if (i < 0) return null
            return EpisodeLaunch(
                season.number, e.episode, i,
                ArrayList(playable.map { it.heatId }),
                ArrayList(playable.map { "${it.episode}. ${it.title}" }),
            )
        }

        fun of(seasons: List<Season>, season: Int, episode: Int): EpisodeLaunch? {
            val s = seasons.firstOrNull { it.number == season } ?: return null
            return s.episodes.firstOrNull { it.episode == episode }?.let { of(s, it) }
        }
    }
}

object WatchLauncher {
    const val HEAT_VOD = "com.google.heatvod"
    const val VOD_ULTRA = "com.google.heatvodultra"
    // Only for a box where nothing can watch Heat VOD start (no autopilot, no
    // Usage access, HeatVodLaunchActivity): its splash takes about 2 s on a
    // vSeeBox, and this waits 4.5 s (build.gradle.kts) before the title, so
    // its home screen usually doesn't land on top of it. Everywhere we can
    // see the splash, the title waits for it instead. (It was 7 s; then 2 s
    // with "nudges", which made the movie jump.)
    // (Testing: -PemberSplashWaitMs=300 forces the race with its splash.)
    private val SPLASH_TO_DETAIL_MS = app.ember.tv.BuildConfig.HEAT_SPLASH_WAIT_MS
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
    fun openInHeatVod(
        context: Context,
        card: Card,
        episode: EpisodeLaunch? = null,
        /** Heat VOD's own server numbers, best first, plus an audio track
         *  and a subtitle language code, to select once the player is up
         *  (see [HeatVodTuner]). */
        servers: List<Int> = emptyList(),
        /** [servers]'s first is a server the person picked: wait for it. */
        chosenServer: Boolean = false,
        audio: String? = null,
        subtitle: String? = null,
    ): Boolean {
        if (!isInstalled(context, HEAT_VOD)) return false
        val intent = Intent(context, HeatVodLaunchActivity::class.java)
            // Also from the Play on TV service, which has no task of its own.
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(HeatVodLaunchActivity.EXTRA_ID, card.contentId)
            .putExtra(HeatVodLaunchActivity.EXTRA_TITLE, card.title)
            .putExtra(HeatVodLaunchActivity.EXTRA_SHOW, card.isShow)
            .putExtra(HeatVodLaunchActivity.EXTRA_YEAR, card.year ?: 0)
            .putExtra(HeatVodLaunchActivity.EXTRA_SERVERS, servers.toIntArray())
            .putExtra(HeatVodLaunchActivity.EXTRA_CHOSEN, chosenServer)
            .putExtra(HeatVodLaunchActivity.EXTRA_AUDIO, audio)
            .putExtra(HeatVodLaunchActivity.EXTRA_SUBTITLE, subtitle)
        if (episode != null) {
            intent.putExtra(HeatVodLaunchActivity.EXTRA_SEASON, episode.season)
                .putExtra(HeatVodLaunchActivity.EXTRA_EPISODE, episode.episode)
                .putExtra(HeatVodLaunchActivity.EXTRA_EP_INDEX, episode.index)
                .putStringArrayListExtra(HeatVodLaunchActivity.EXTRA_EP_IDS, episode.ids)
                .putStringArrayListExtra(HeatVodLaunchActivity.EXTRA_EP_TITLES, episode.titles)
        }
        context.startActivity(intent)
        return true
    }

    internal fun heatVodSplash(clearTask: Boolean = false) = Intent().apply {
        component = ComponentName(HEAT_VOD, "com.chuangkevideo.SplashActivity")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or if (clearTask) Intent.FLAG_ACTIVITY_CLEAR_TASK else 0)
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

    /**
     * Heat VOD's player, for one episode of show [showId]: the episode's own
     * id in the Movie parcel, plus the season's episode ids and titles and
     * where this one is in them (PlayActivity: movieContentId, episodeList,
     * episodeTitleList, episodeIndex), as its title page sends them.
     */
    internal fun heatVodEpisode(
        showId: String,
        showTitle: String,
        season: Int,
        episode: Int,
        index: Int,
        ids: ArrayList<String>,
        titles: ArrayList<String>,
    ) = Intent().apply {
        component = ComponentName(HEAT_VOD, "com.chuangkevideo.PlayActivity")
        putExtra("load_datas", Movie().apply {
            contentId = ids[index]
            titleEn = showTitle
            type = 1
            seriesId = showId
            seasonIndex = season
            episodeIndex = episode
        })
        putExtra("movieContentId", showId)
        putExtra("episodeIndex", index)
        putStringArrayListExtra("episodeList", ids)
        putStringArrayListExtra("episodeTitleList", titles)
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

    internal val SPLASH_WAIT_MS = SPLASH_TO_DETAIL_MS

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
