package app.ember.tv.launch

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.util.Log
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Heat VOD player autopilot: once a title is playing, puts it on a chosen
 * server and turns on a chosen subtitle, the way the person would.
 *
 * Heat VOD cannot be asked for either when it's opened. `PlayActivity` reads
 * only `load_datas`, `movieContentId`, `episodeList`, `episodeTitleList` and
 * `episodeIndex`; the `Movie` parcel carries no server or subtitle; the app
 * saves neither in its preferences; and none of its exported activities takes
 * a URL. So the only way in is its own menu (measured on the box, Heat VOD
 * 7.0.2, 2026-11-27, and confirmed switching server):
 *
 * 1. player: DPAD up opens the menu bar (OK opens the control bar instead);
 * 2. the tabs are `menu_name` in `menu_gh` — Server, Quality, Subtitle,
 *    Track, Ratio, Speed, feedback — and the selected one is the focused one;
 * 3. that tab's list is `sub_menu_name` in `submenu_gh`, a RecyclerView that
 *    renders only what fits: servers read "Server 4", "Server 60"… sorted by
 *    number, tracks read the language code ("de", "en"; Media3's `language`,
 *    which Heat VOD normalises to two letters), subtitles read "None",
 *    "English AI", "Spanish AI";
 * 4. clicking a row switches to it, keeping the playback position.
 *
 * [Pick.servers] are Heat VOD's own numbers, which the site derives from the
 * server's internal name. The menu hides itself after a few seconds, so a
 * step that finds no menu opens it again. Anything unexpected just leaves the
 * title playing on whatever Heat VOD picked, which is what would have
 * happened without any of this.
 *
 * The order matters: the track and subtitle lists arrive in a moment or two,
 * while Heat VOD's server list can take 30-45 s to fill in, so the tracks go
 * first, then the server, then the tracks again (switching the server reloads
 * the stream, which resets them).
 */
object HeatVodTuner {
    const val HEAT_VOD = WatchLauncher.HEAT_VOD
    /**
     * Long enough for both lists to arrive: Heat VOD keeps adding servers and
     * subtitles for ~45 s after the picture starts, so giving up sooner finds
     * only whatever loaded first.
     */
    const val TIMEOUT_MS = 90_000L

    enum class Result { Done, NotFound, TimedOut, Unsupported }

    internal enum class Stage { Server, Audio, Subtitle, Done }

    /**
     * [servers]: the numbers to try, best first. A title's servers differ
     * between the capture and the box, and from one moment to the next --
     * Server 4 is the best pick on most titles but is often not offered --
     * so the first one actually in the menu wins, rather than giving up and
     * leaving Heat VOD's own choice (which served The Creator at 720p).
     *
     * [chosen]: [servers] starts with a server the person picked (Play on TV,
     * or the site's remembered default), not just our ranking. Heat VOD fills
     * its server list in over ~30-45 s, and the picked one can arrive long
     * after a fallback: wait for it instead of quietly using another server.
     *
     * [audio]: a language code ("de"), matched against the Track tab ("de",
     * the code Media3 reports); null to leave the player's own track.
     * [subtitle]: a language code ("es"), matched against the Subtitle tab's
     * own wording ("Spanish AI"); null, or "off" for its "None" row, to
     * leave subtitles alone.
     *
     * The tracks go first: their lists arrive in a second or two, while Heat
     * VOD's server list can take ~30-45 s to fill in. Then the server, and
     * only then the tracks again: switching the server reloads the stream,
     * which resets them.
     */
    class Pick(
        val servers: List<Int>,
        /** Audio track language code ("de"), matched on the Track tab's own
         *  wording; null to leave the player's default track alone. */
        val audio: String?,
        val subtitle: String?,
        val deadline: Long,
        /** [servers]'s first is a server the person picked: wait for it. */
        val chosen: Boolean = false,
    ) {
        internal var stage = when {
            audio != null -> Stage.Audio
            subtitle != null -> Stage.Subtitle
            servers.isNotEmpty() -> Stage.Server
            else -> Stage.Done
        }
        /** The server has been switched (the tracks after it are the second pass). */
        internal var serverDone = false
        /** The subtitle was set in this pass (audio runs before it). */
        internal var subtitleDone = false
        internal var lastActionAt = 0L
        internal var opens = 0
        internal var scrolls = 0
        /** When the player itself first showed; 0 until then. */
        internal var playerAt = 0L
        /** When the Server tab first showed its list; 0 until then. */
        internal var serverAt = 0L
        /** When the current pass's track list was first shown; 0 until then. */
        internal var tracksAt = 0L
        /** Whether waiting for a chosen server has been logged. */
        internal var waitingLogged = false
    }

    /** Whether this box can drive the menu (Android 13+: the DPAD actions). */
    fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    private const val TAG = "EmberTuner"

    /** One move; null to carry on, or how it ended. */
    fun step(service: AccessibilityService, root: AccessibilityNodeInfo?, p: Pick): Result? {
        val now = SystemClock.elapsedRealtime()
        if (p.stage == Stage.Done) return Result.Done
        if (now > p.deadline) return Result.TimedOut
        if (!supported()) return Result.Unsupported
        if (root?.packageName?.toString() != HEAT_VOD) return null

        // Heat VOD opens on its splash and takes a while to reach the player.
        // Wait for the player itself: counting menu-open attempts before it
        // exists just burns them (the first try, 2026-11-27, gave up during
        // the splash), and the menu only lists servers once it's playing.
        val tabsNow = all(root, "menu_name")
        if (tabsNow.isEmpty() && node(root, "play_root_v") == null) {
            p.playerAt = 0L
            return null
        }
        if (p.playerAt == 0L) p.playerAt = now
        if (now - p.playerAt < SETTLE_MS) return null
        if (now - p.lastActionAt < STEP_GAP_MS) return null

        val tabs = tabsNow
        if (tabs.isEmpty()) {
            // The menu takes itself down after a few seconds: open it again.
            if (p.opens >= MAX_OPENS) return Result.NotFound
            p.opens++
            p.lastActionAt = now
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_UP)
            return null
        }

        val wanted = when (p.stage) {
            Stage.Server -> TAB_SERVER
            Stage.Audio -> TAB_TRACK
            else -> TAB_SUBTITLE
        }
        val tab = tabs.firstOrNull { norm(it.text) == wanted } ?: return Result.NotFound
        // The list on show belongs to whichever tab is focused, so move first.
        if (!tab.isFocused) {
            click(tab)
            p.scrolls = 0
            p.lastActionAt = now
            return null
        }
        // From here the Server tab's list is on show and filling in.
        if (p.stage == Stage.Server && p.serverAt == 0L) p.serverAt = now
        // The track lists can take a while to fill in too, but not forever:
        // the server (the slow one, and the reason for this order) must still
        // get its turn. After the server switch the lists are already up, so
        // a shorter cap there; the first pass leaves the tracks as they are
        // and moves on.
        if (p.stage != Stage.Server) {
            if (p.tracksAt == 0L) p.tracksAt = now
            val cap = if (p.serverDone) REPICK_MS else TRACKS_PASS_MS
            if (now - p.tracksAt >= cap) {
                Log.i(TAG, "${p.stage} not offered after ${cap / 1000}s: moving on")
                p.tracksAt = 0L
                p.stage = when {
                    // First pass: the server (the slow part) still gets its turn.
                    !p.serverDone && p.servers.isNotEmpty() -> Stage.Server
                    // After the switch: the audio may be gone but the subtitle
                    // may still be there; try that before leaving both.
                    p.serverDone && p.stage == Stage.Audio && p.subtitle != null -> Stage.Subtitle
                    else -> Stage.Done
                }
                if (p.stage == Stage.Done) return Result.Done
                return null
            }
        }

        val rows = all(root, "sub_menu_name")
        val match = if (p.stage == Stage.Server) {
            val chosen = p.servers.firstOrNull()
            val chosenRow = if (chosen != null) rows.firstOrNull { norm(it.text) == "server $chosen" } else null
            // Rank order decides, not menu order: take the best candidate
            // that is actually showing -- but a server the person picked
            // gets time to arrive first. Heat VOD fills its list in over
            // ~30-45 s (Server 60, 2026-11-29: 30 s), and taking a fallback
            // early silently plays another server than the one they chose.
            val canFallBack = !p.chosen || p.serverAt == 0L || now - p.serverAt >= CHOSEN_WAIT_MS
            when {
                chosenRow != null -> chosenRow
                canFallBack -> p.servers.firstNotNullOfOrNull { want ->
                    rows.firstOrNull { norm(it.text) == "server $want" }
                }
                else -> {
                    if (!p.waitingLogged) {
                        p.waitingLogged = true
                        Log.i(TAG, "Server $chosen not in the list yet: waiting for it")
                    }
                    null
                }
            }
        } else {
            rows.firstOrNull { wants(it.text, p) }
        }
        if (match != null) {
            // Logged: which of the three stages actually landed, so "did it
            // pick my server / my audio / my subtitles" is answerable from
            // logcat rather than by watching the screen.
            Log.i(TAG, "picked ${p.stage}: \"${match.text}\"")
            if (!click(match)) {
                // The row went away (a list still loading), or wasn't ready:
                // look again rather than moving on as if it had switched.
                Log.w(TAG, "couldn't click \"${match.text}\": looking again")
                p.lastActionAt = now
                return null
            }
            p.lastActionAt = now
            p.scrolls = 0
            p.stage = after(p)
            if (p.stage == Stage.Done) {
                Log.i(TAG, "done: through every stage")
                return Result.Done
            }
            return null
        }
        // Only part of a long server list is rendered: wind it on and look again.
        val list = node(root, "submenu_gh")
        if (list != null && p.scrolls < MAX_SCROLLS &&
            list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        ) {
            p.scrolls++
            p.lastActionAt = now
            return null
        }
        // Not there yet. Both lists fill in long after the picture starts --
        // Oppenheimer went from one server to nine, and from no subtitles to
        // five, around 45 s in (measured on the box 2026-11-27) -- so don't
        // call it missing while there's still time: wind back and look again.
        if (list != null && p.scrolls >= MAX_SCROLLS) {
            repeat(MAX_SCROLLS) { list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) }
            p.scrolls = 0
            p.lastActionAt = now
            return null
        }
        p.lastActionAt = now
        return null
    }

    /** What's left once the current stage is picked. */
    private fun after(p: Pick): Stage = when (p.stage) {
        // Audio, then the subtitle, then the server (or Done when there's no
        // server to switch to).
        Stage.Audio -> if (p.subtitle != null && !p.subtitleDone) Stage.Subtitle else next(p)
        Stage.Subtitle -> {
            p.subtitleDone = true
            next(p)
        }
        // Switching the server reloads the stream, which resets the tracks:
        // put them back on the new one.
        Stage.Server -> {
            p.serverDone = true
            p.subtitleDone = false
            // The new stream's track lists: time them from their own start.
            p.tracksAt = 0L
            when {
                p.audio != null -> Stage.Audio
                p.subtitle != null -> Stage.Subtitle
                else -> Stage.Done
            }
        }
        Stage.Done -> Stage.Done
    }

    /** The server, once per pass, then done. */
    private fun next(p: Pick): Stage =
        if (p.servers.isNotEmpty() && !p.serverDone) Stage.Server else Stage.Done

    /** Whether this row is the one wanted at the stage we're at. */
    private fun wants(text: CharSequence?, p: Pick): Boolean {
        val t = norm(text)
        if (t.isEmpty()) return false
        if (p.stage == Stage.Server) return p.servers.any { t == "server $it" }
        val code = (if (p.stage == Stage.Audio) p.audio else p.subtitle).orEmpty().lowercase()
        // "off" is a subtitle answer only: the Track tab has no None row.
        if (p.stage == Stage.Subtitle && (code == "off" || code == "none")) return t == "none"
        // The Track tab lists Media3's `language`, which Heat VOD normalises
        // to the two-letter code ("de", "en"). Subtitles list the manifests'
        // own wording ("English AI", "Spanish AI"), so accept either: the
        // code itself, or the language's English name.
        if (t == code) return true
        val name = LANGUAGES[code] ?: code
        return t == name || t.startsWith("$name ") || t.startsWith("$name(")
    }

    private fun all(root: AccessibilityNodeInfo, id: String): List<AccessibilityNodeInfo> =
        root.findAccessibilityNodeInfosByViewId("$HEAT_VOD:id/$id").filter { it.isVisibleToUser }

    private fun node(root: AccessibilityNodeInfo, id: String): AccessibilityNodeInfo? =
        root.findAccessibilityNodeInfosByViewId("$HEAT_VOD:id/$id").firstOrNull()

    private fun click(n: AccessibilityNodeInfo): Boolean {
        var target: AccessibilityNodeInfo? = n
        while (target != null && !target.isClickable) target = target.parent
        return (target ?: n).performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun norm(s: CharSequence?): String = s?.toString()?.trim()?.lowercase().orEmpty()

    /** Codes the site can send, in Heat VOD's own wording. */
    private val LANGUAGES = mapOf(
        "en" to "english", "es" to "spanish", "fr" to "french", "de" to "german",
        "it" to "italian", "pt" to "portuguese", "nl" to "dutch", "sv" to "swedish",
        "da" to "danish", "no" to "norwegian", "fi" to "finnish", "pl" to "polish",
        "ru" to "russian", "tr" to "turkish", "ar" to "arabic", "he" to "hebrew",
        "hi" to "hindi", "ta" to "tamil", "te" to "telugu", "ml" to "malayalam",
        "kn" to "kannada", "bn" to "bengali", "ur" to "urdu", "fa" to "persian",
        "th" to "thai", "vi" to "vietnamese", "id" to "indonesian", "ms" to "malay",
        "tl" to "tagalog", "ja" to "japanese", "ko" to "korean", "zh" to "chinese",
        "el" to "greek", "cs" to "czech", "sk" to "slovak", "hu" to "hungarian",
        "ro" to "romanian", "bg" to "bulgarian", "hr" to "croatian", "sr" to "serbian",
        "sl" to "slovenian", "uk" to "ukrainian", "ca" to "catalan", "eu" to "basque",
        "gl" to "galician", "et" to "estonian", "lv" to "latvian", "lt" to "lithuanian",
    )

    /** Between moves: the menu redraws, and a click needs time to take. */
    private const val STEP_GAP_MS = 500L
    /**
     * How long a server the person picked gets to show up before a fallback
     * is used: Heat VOD fills its list in over ~30-45 s (Server 60 arrived
     * at 30 s on 2026-11-29).
     */
    private const val CHOSEN_WAIT_MS = 45_000L
    /** How long the first track pass may take before the server gets its turn. */
    private const val TRACKS_PASS_MS = 30_000L
    /** After the server switch, how long to put the tracks back on it. */
    private const val REPICK_MS = 15_000L
    /** It hides itself after a few seconds; each stage may need it back. */
    private const val MAX_OPENS = 20
    /** After the player appears: it is still starting the stream. */
    private const val SETTLE_MS = 4_000L
    /** A title had 19 servers, ~9 on screen at a time. */
    private const val MAX_SCROLLS = 8
    private const val TAB_SERVER = "server"
    private const val TAB_TRACK = "track"
    private const val TAB_SUBTITLE = "subtitle"
}
