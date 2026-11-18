package app.ember.tv.launch

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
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
 * 3. title page: click Play (`play_text_v`).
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

    private class Pending(val title: String, val deadline: Long) {
        var stage = Stage.Waiting
        var searchedAt = 0L
    }

    companion object {
        private const val TAG = "Ember"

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

        /** Play [title] in VOD Ultra once it's on screen (call, then open VOD Ultra). */
        fun request(title: String) {
            pending = Pending(title, SystemClock.elapsedRealtime() + 60_000)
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
