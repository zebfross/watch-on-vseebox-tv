package app.ember.tv.launch

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

/**
 * Heat Live autopilot (the website build, with the accessibility service on):
 * tunes to a channel the way the person would with the remote.
 *
 * Heat Live takes a channel only from the remote's number keys, which no app
 * can press for another. Instead (Heat Live 6.0.2, tried on the box
 * 2026-11-21):
 *
 * 1. player (`focus_catcher`): press OK (Android 13's DPAD accessibility
 *    action), which opens the channel list;
 * 2. channel list: move to Search (`tv_item_tag`, the first tab: scroll
 *    `rv_fragment_channel_tag` up to it) and press OK;
 * 3. search: click the on-screen keyboard's keys
 *    (`tv_item_fragment_menu_search_key`; space, `.` and `'` have their own
 *    ids) to type the start of the channel's name: Heat Live matches names
 *    only, not numbers;
 * 4. click the result (`ll_item_channel_root`) whose number
 *    (`tv_item_channel_no`) is the channel's, as soon as one shows. The
 *    number decides, so East/West and similar names can't be mixed up.
 *
 * Anything unexpected ends it, and Ember says which number to press
 * ([fallback]), as without the autopilot.
 */
object LiveTuner {
    const val HEAT_LIVE = "com.google.heatlive"
    const val LIVE_ULTRA = "com.google.liveultra"
    const val LIVE_ULTRA_PLUS = "com.google.liveultraplus"

    /**
     * The apps it can tune. Live Ultra and Live Ultra+ (5.8.1, tried
     * 2026-11-23) are the same app as Heat Live 6.0.2 underneath: the same
     * channel list, Search tab, search screen and keys, with the player as
     * `playerMain` rather than `focus_catcher`.
     *
     * Backup by Heat is NOT here: it's a different, older build (4.7.8) whose
     * channel list has no Search tab at all (its tags are `tv_tag`, not
     * `tv_item_tag`), so there's nothing for the autopilot to type into.
     * PlayListener opens Heat Live instead when the autopilot is on.
     */
    val TUNABLE = setOf(HEAT_LIVE, LIVE_ULTRA, LIVE_ULTRA_PLUS)
    const val TIMEOUT_MS = 40_000L

    enum class Result { Tuned, NotFound, TimedOut, Unsupported }

    internal enum class Stage { Start, Search, Picked }

    class Tune(val number: Int, val name: String, val deadline: Long, val pkg: String = HEAT_LIVE) {
        internal var stage = Stage.Start
        /** What we've typed into Heat Live's search. */
        internal var typed = ""
        internal var lastActionAt = 0L
        internal var playerSeenAt = 0L
        internal var menuPresses = 0
        internal var scrolls = 0
        internal var tagScrolls = 0
        internal var pickedAt = 0L
    }

    /** Whether this box can tune for the person (Android 13+: the DPAD actions). */
    fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** One move; null to carry on, or how it ended. */
    fun step(service: AccessibilityService, root: AccessibilityNodeInfo?, t: Tune): Result? {
        val now = SystemClock.elapsedRealtime()
        if (now > t.deadline) return Result.TimedOut
        if (!supported()) return Result.Unsupported
        if (root?.packageName?.toString() != t.pkg) return null
        val node = { id: String -> node(root, t.pkg, id) }
        val all = { id: String -> all(root, t.pkg, id) }
        val since = now - t.lastActionAt

        // Search screen.
        node("tv_activity_channel_search_count")?.let { count ->
            t.stage = if (t.stage == Stage.Picked) Stage.Picked else Stage.Search
            val results = node("rv_activity_channel_search_result")
            val match = results?.let { channelRow(it, t.number, t.pkg) }
            if (t.stage == Stage.Picked) {
                // Picked but still here: the click didn't take; try OK on it.
                if (now - t.pickedAt > 5_000) return Result.NotFound
                if (now - t.pickedAt > 2_000 && match != null && since > 1_500) {
                    match.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_CENTER)
                    t.lastActionAt = now
                }
                return null
            }
            if (match != null) {
                click(match)
                t.stage = Stage.Picked
                t.pickedAt = now
                t.lastActionAt = now
                return null
            }
            if (since < KEY_GAP_MS) return null
            // Start from an empty box (Heat Live keeps the last search).
            val shown = Regex("""^(\d+)/""").find(count.text?.toString().orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 0
            if (shown != t.typed.length) {
                if (shown > 0) {
                    node("iv_activity_channel_search_clear")?.let { click(it) } ?: return Result.NotFound
                    t.lastActionAt = now
                    return null
                }
                t.typed = ""
            }
            val query = query(t.name)
            val next = query.getOrNull(t.typed.length)
            val key = next?.let { keyFor(root, t.pkg, it) }
            if (key == null) {
                // Typed all we can: the channel may be further down the results.
                if (results != null && t.scrolls < MAX_SCROLLS && results.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                    t.scrolls++
                    t.lastActionAt = now
                    return null
                }
                return if (since > 2_500) Result.NotFound else null
            }
            click(key)
            t.typed += next
            Log.d(TAG, "live autopilot: typed \"${t.typed}\"")
            t.lastActionAt = now
            return null
        }

        // Back on the player after picking it: done.
        if (t.stage == Stage.Picked) return Result.Tuned

        // Channel list: its Search tab. The tabs are picked by focus, like
        // the remote does; OK then opens the search screen.
        val tags = all("tv_item_tag")
        if (tags.isNotEmpty()) {
            if (since < MENU_GAP_MS) return null
            val search = tags.firstOrNull { it.text?.toString()?.trim().equals("Search", ignoreCase = true) }
            if (search == null) {
                // Search is the first tab, above Add Group and All; the list
                // opens scrolled to the current category, so it's often out
                // of view. Scroll the tabs back up to it.
                val list = node("rv_fragment_channel_tag")
                if (list != null && t.tagScrolls < MAX_TAG_SCROLLS &&
                    list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                ) {
                    t.tagScrolls++
                    Log.d(TAG, "live autopilot: scrolling the tabs up to Search")
                    t.lastActionAt = now
                    return null
                }
                return Result.NotFound
            }
            if (!search.isFocused) {
                search.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            } else {
                Log.d(TAG, "live autopilot: opening Search")
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_CENTER)
            }
            t.lastActionAt = now
            return null
        }

        // Player: OK opens the channel list, once it's settled in. Also over
        // the banner a channel shows as it starts (dialog.a: its number, name,
        // now and next): it hands the remote's keys to the player, so OK there
        // does the same. Waiting for it to go (it stays ~10 s) was the pause.
        val player = node("focus_catcher") ?: node("playerMain") ?: node("tv_dialog_action_bar_channel_no")
        if (player != null) {
            if (t.playerSeenAt == 0L) t.playerSeenAt = now
            if (now - t.playerSeenAt < PLAYER_SETTLE_MS || since < MENU_GAP_MS * 2) return null
            if (t.menuPresses >= 3) return Result.NotFound
            Log.d(TAG, "live autopilot: OK for the channel list")
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_CENTER)
            t.menuPresses++
            t.lastActionAt = now
        }
        return null
    }

    /** "Press 6 1 on your remote", as without the autopilot. */
    fun fallback(context: Context, t: Tune) {
        Toast.makeText(
            context.applicationContext,
            "Press ${LiveLauncher.spaced(t.number)} on your remote for ${t.name}",
            Toast.LENGTH_LONG,
        ).show()
    }

    /**
     * What to type: Heat Live finds names containing what's typed, accents
     * and all, so it must be a stretch of the name as written. The longest
     * stretch the keyboard can type in one go (letters, digits, space and
     * / : & - ' .), in capitals, at most [MAX_TYPED] keys: "¡HOLA! TV" →
     * HOLA, "Telemundo Pacífico" → TELEMUNDO PA. Results are checked after
     * each key, so it usually stops sooner.
     */
    internal fun query(name: String): String {
        val runs = mutableListOf<String>()
        val run = StringBuilder()
        for (c in name.uppercase()) {
            val ok = c in 'A'..'Z' || c in '0'..'9' || c in " /:&-'."
            if (ok) run.append(c) else { runs += run.toString(); run.clear() }
        }
        runs += run.toString()
        // Spaces count for nothing at the ends; the first of the longest wins.
        val best = runs.map { it.trim().replace(Regex(" +"), " ") }.maxByOrNull { it.length }.orEmpty()
        return best.take(MAX_TYPED).trimEnd()
    }

    /** The row for channel [number] among the search results, if it's showing. */
    private fun channelRow(results: AccessibilityNodeInfo, number: Int, pkg: String): AccessibilityNodeInfo? {
        val no = results.findAccessibilityNodeInfosByViewId("$pkg:id/tv_item_channel_no")
            .firstOrNull { it.isVisibleToUser && it.text?.toString()?.trim() == number.toString() } ?: return null
        var n: AccessibilityNodeInfo = no
        while (n.viewIdResourceName?.endsWith("ll_item_channel_root") != true) n = n.parent ?: return null
        return n
    }

    private fun keyFor(root: AccessibilityNodeInfo, pkg: String, c: Char): AccessibilityNodeInfo? = when (c) {
        ' ' -> node(root, pkg, "tv_activity_channel_search_space")
        '.' -> node(root, pkg, "tv_activity_channel_search_dot")
        '\'' -> node(root, pkg, "tv_activity_channel_search_0")
        else -> all(root, pkg, "tv_item_fragment_menu_search_key").firstOrNull { it.text?.toString()?.trim() == c.toString() }
    }

    private fun all(root: AccessibilityNodeInfo, pkg: String, id: String): List<AccessibilityNodeInfo> =
        root.findAccessibilityNodeInfosByViewId("$pkg:id/$id").filter { it.isVisibleToUser }

    private fun node(root: AccessibilityNodeInfo, pkg: String, id: String): AccessibilityNodeInfo? = all(root, pkg, id).firstOrNull()

    private fun click(n: AccessibilityNodeInfo) {
        var target: AccessibilityNodeInfo? = n
        while (target != null && !target.isClickable) target = target.parent
        (target ?: n).performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private const val MAX_TYPED = 12
    private const val MAX_SCROLLS = 6
    /** Up the category tabs to Search (there are ~70). */
    private const val MAX_TAG_SCROLLS = 12
    /**
     * Between keys (about 0.7 s each until 0.1.14). Heat Live takes keys this
     * fast; a dropped one shows in its count ("3/40") and the search starts
     * over, and the results are checked for the channel after every key.
     */
    private const val KEY_GAP_MS = 150L
    private const val MENU_GAP_MS = 700L
    /** After the player first shows: Heat Live is still starting the stream. */
    private const val PLAYER_SETTLE_MS = 1_000L
    private const val TAG = "Ember"
}
