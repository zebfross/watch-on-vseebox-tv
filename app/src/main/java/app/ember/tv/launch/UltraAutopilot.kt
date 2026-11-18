package app.ember.tv.launch

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * VOD Ultra autopilot (experimental, opt-in): VOD Ultra lets other apps open
 * only its splash screen, so to play a title Ember works its screens the way
 * the person would with the remote, as an accessibility service:
 *
 * 1. home (MainActivity): click Search (`iv_activity_main_search`);
 * 2. search: put the title in `tv_activity_vod_search_input` (VOD Ultra
 *    searches as the text changes), then click the first result whose
 *    `movie_name` matches (`movie_item_root_v`);
 * 3. title page: click Play (`play_text_v`); or, for one episode of a show,
 *    scroll the seasons (`vgv_episode`: rows headed "Season N (Total …)",
 *    newest first) to its season, scroll that row (`row_content`) to the
 *    episode ("3. Title", `tv_item_series_episode`) and click it.
 *
 * It acts only on VOD Ultra's windows and only while a request from Ember is
 * pending (a minute at most); otherwise it does nothing. If VOD Ultra's
 * screens change, it gives up and leaves the person where it got to.
 */
class UltraAutopilot : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = Runnable { step() }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Heat VOD: only noting when its home screen comes up (its splash
        // has signed it in), for HeatVodLaunchActivity.
        if (event?.packageName?.toString() == WatchLauncher.HEAT_VOD) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                event.className?.toString()?.endsWith(".MainActivity") == true
            ) onHeatVodHome?.invoke()
            return
        }
        if (pending == null) return
        // Screens settle over several events: act once they've quietened.
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 350)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    /** Called when a request arrives: VOD Ultra may already be on screen. */
    internal fun kick() {
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 500)
    }

    private fun step() {
        val p = pending ?: return
        if (SystemClock.elapsedRealtime() > p.deadline) {
            Log.i(TAG, "autopilot: gave up on \"${p.title}\" at ${p.stage}")
            pending = null
            return
        }
        // Keep checking while waiting (results load without much event traffic).
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 1_000)

        val root = rootInActiveWindow
        Log.d(TAG, "autopilot: ${p.stage}, window ${root?.packageName}")
        if (root == null || root.packageName?.toString() != WatchLauncher.VOD_ULTRA) return

        // Title page, one episode: find it in the season rows.
        val ep = p.episode
        if (ep != null) node(root, "vgv_episode")?.let { seasons ->
            val pageTitle = node(root, "movie_name")?.text
            if (p.stage != Stage.Opened && norm(pageTitle) != norm(p.title)) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                return
            }
            if (episodeStep(root, seasons, p, ep.first, ep.second)) {
                Log.i(TAG, "autopilot: playing \"${p.title}\" S${ep.first} E${ep.second}")
                pending = null
                handler.removeCallbacks(tick)
            }
            return
        }
        // Title page: Play.
        node(root, "play_text_v")?.let { play ->
            // Only this title's page: never press Play on another one.
            val pageTitle = node(root, "movie_name")?.text
            if (p.stage == Stage.Opened || norm(pageTitle) == norm(p.title)) {
                click(play)
                Log.i(TAG, "autopilot: playing \"${p.title}\"")
                pending = null
                handler.removeCallbacks(tick)
            }
            // Another title's page: back towards Search.
            performGlobalAction(GLOBAL_ACTION_BACK)
            return
        }
        // Search screen: type, then pick.
        node(root, "tv_activity_vod_search_input")?.let { input ->
            val wanted = searchText(p.title)
            if (input.text?.toString()?.equals(wanted, ignoreCase = true) != true) {
                input.performAction(
                    AccessibilityNodeInfo.ACTION_SET_TEXT,
                    Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, wanted) },
                )
                p.stage = Stage.Searched
                p.searchedAt = SystemClock.elapsedRealtime()
                return
            }
            val match = bestResult(root, p.title)
            if (match != null) {
                click(match)
                p.stage = Stage.Opened
            } else if (SystemClock.elapsedRealtime() - p.searchedAt > 8_000) {
                // Results are in but none matches: leave them on screen.
                Log.i(TAG, "autopilot: no result matches \"${p.title}\"")
                pending = null
            }
            return
        }
        // Home: Search.
        node(root, "iv_activity_main_search")?.let { search ->
            if (p.stage == Stage.Waiting) click(search)
        }
    }

    /**
     * One move towards episode [episode] of season [season] on a title page:
     * scroll the seasons until its row is on screen, then that row until the
     * episode is, then click it (true). Gives up after [MAX_SCROLLS].
     */
    private fun episodeStep(
        root: AccessibilityNodeInfo,
        seasons: AccessibilityNodeInfo,
        p: Pending,
        season: Int,
        episode: Int,
    ): Boolean {
        if (p.scrolls > MAX_SCROLLS) {
            Log.i(TAG, "autopilot: couldn't reach S$season E$episode of \"${p.title}\"")
            pending = null
            return false
        }
        val headers = all(root, "tv_item_detail_row_header").mapNotNull { h ->
            SEASON.find(h.text?.toString().orEmpty())?.groupValues?.get(1)?.toIntOrNull()?.let { it to h }
        }
        if (headers.isEmpty()) return false // still loading
        val header = headers.firstOrNull { it.first == season }?.second
        if (header == null) {
            val shown = headers.map { it.first }
            // Seasons run newest first, down the page; one between two shown
            // ones isn't there.
            val down = season < shown.min()
            if (!down && season < shown.max()) { give(p, "no season $season"); return false }
            p.scrolls++
            if (!seasons.performAction(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
                give(p, "no season $season")
            }
            return false
        }
        // Its row: the episode list just below the header.
        val hb = Rect().also { header.getBoundsInScreen(it) }
        val row = all(root, "row_content")
            .map { it to Rect().also { r -> it.getBoundsInScreen(r) } }
            .filter { it.second.top >= hb.top }
            .minByOrNull { it.second.top }?.first ?: return false
        val rb = Rect().also { row.getBoundsInScreen(it) }
        val eps = all(root, "tv_item_series_episode").mapNotNull { t ->
            val b = Rect().also { t.getBoundsInScreen(it) }
            if (b.top < rb.top || b.bottom > rb.bottom + 2) return@mapNotNull null
            EPISODE.find(t.text?.toString().orEmpty())?.groupValues?.get(1)?.toIntOrNull()?.let { Triple(it, t, b.left) }
        }.sortedBy { it.third }
        if (eps.isEmpty()) return false
        eps.firstOrNull { it.first == episode }?.let { click(it.second); return true }
        // Which way the row runs (newest first, as a rule).
        val descending = eps.size < 2 || eps.first().first > eps.last().first
        val numbers = eps.map { it.first }
        val forward = if (descending) episode < numbers.min() else episode > numbers.max()
        val inside = episode > numbers.min() && episode < numbers.max()
        if (inside) { give(p, "no episode $episode in season $season"); return false }
        p.scrolls++
        if (!row.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
            give(p, "no episode $episode in season $season")
        }
        return false
    }

    /** Stops, leaving the person on the title page. */
    private fun give(p: Pending, why: String) {
        Log.i(TAG, "autopilot: \"${p.title}\": $why; left on its page")
        if (pending === p) pending = null
    }

    private fun all(root: AccessibilityNodeInfo, id: String): List<AccessibilityNodeInfo> =
        root.findAccessibilityNodeInfosByViewId("${WatchLauncher.VOD_ULTRA}:id/$id").filter { it.isVisibleToUser }

    /** The first result titled like [title]: exact first, then starts-with. */
    private fun bestResult(root: AccessibilityNodeInfo, title: String): AccessibilityNodeInfo? {
        val names = root.findAccessibilityNodeInfosByViewId("${WatchLauncher.VOD_ULTRA}:id/movie_name")
        val want = norm(title)
        val exact = names.firstOrNull { norm(it.text) == want }
        val loose = exact ?: names.firstOrNull { norm(it.text).startsWith(want) || want.startsWith(norm(it.text)) && norm(it.text).length >= 4 }
        var n = loose ?: return null
        // Up to the clickable card around the title.
        while (!n.isClickable) n = n.parent ?: return null
        return n
    }

    private fun node(root: AccessibilityNodeInfo, id: String): AccessibilityNodeInfo? =
        root.findAccessibilityNodeInfosByViewId("${WatchLauncher.VOD_ULTRA}:id/$id").firstOrNull { it.isVisibleToUser }

    private fun click(n: AccessibilityNodeInfo) {
        var target: AccessibilityNodeInfo? = n
        while (target != null && !target.isClickable) target = target.parent
        (target ?: n).performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private enum class Stage { Waiting, Searched, Opened }

    /** [episode]: season and episode number, to play one episode of a show. */
    private class Pending(val title: String, val deadline: Long, val episode: Pair<Int, Int>? = null) {
        var stage = Stage.Waiting
        var searchedAt = 0L
        var scrolls = 0
    }

    companion object {
        private const val TAG = "Ember"
        private const val MAX_SCROLLS = 40
        private val SEASON = Regex("""^\s*Season\s+(\d+)""", RegexOption.IGNORE_CASE)
        private val EPISODE = Regex("""^\s*(\d+)\s*\.""")

        @Volatile private var pending: Pending? = null
        @Volatile private var instance: UltraAutopilot? = null

        /** Called (main thread) when Heat VOD's home screen appears. */
        @Volatile var onHeatVodHome: (() -> Unit)? = null

        /**
         * Whether Heat VOD is on screen now (so it's running and signed in:
         * it quits when it leaves the screen), or null when the service
         * isn't on and we can't tell.
         */
        fun heatVodInFront(): Boolean? {
            val service = instance ?: return null
            val pkg = runCatching { service.rootInActiveWindow?.packageName?.toString() }.getOrNull()
            return pkg == WatchLauncher.HEAT_VOD
        }

        /** Whether the person has turned the autopilot on in Accessibility settings. */
        fun isEnabled(context: Context): Boolean {
            val me = ComponentName(context, UltraAutopilot::class.java).flattenToString()
            val on = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            return on.split(':').any { it.equals(me, ignoreCase = true) }
        }

        /** Play [title] in VOD Ultra once it's on screen (call, then open VOD
         *  Ultra); with [episode] (season to episode), that episode of it. */
        fun request(title: String, episode: Pair<Int, Int>? = null) {
            // An episode can mean scrolling through seasons: more time.
            val ms = if (episode != null) 90_000 else 60_000
            pending = Pending(title, SystemClock.elapsedRealtime() + ms, episode)
            instance?.kick()
        }

        /** VOD Ultra's search box takes letters, digits, space and ' . : & - /, up to 30. */
        internal fun searchText(title: String): String =
            title.uppercase().map { c -> if (c.isLetterOrDigit() || c in " '.:&-/") c else ' ' }
                .joinToString("").replace(Regex(" +"), " ").trim().take(30)

        private fun norm(s: CharSequence?): String =
            s?.toString()?.lowercase()?.filter { it.isLetterOrDigit() }.orEmpty()
    }
}
