package app.ember.tv.launch

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo

/**
 * VOD Ultra player autopilot: once a title is playing, turns on a chosen
 * subtitle and switches to a chosen audio track, the way the person would.
 *
 * VOD Ultra can't be told either when it's opened: only its splash screen is
 * exported, and the autopilot gets to the title by working its screens. Its
 * player's menu is laid out like Heat VOD's (`menu_gh` tabs, `submenu_gh`
 * rows), with the tabs Quality, Subtitle, Track, Ratio, Speed, Feedback and
 * Autoplay -- there is no Server tab (VOD Ultra 3.8.2, `activity_play`). Up
 * on the remote opens it, and the list on show belongs to the focused tab:
 *
 * 1. player: DPAD up opens the menu;
 * 2. the tabs are `menu_name`; the selected one is the focused one;
 * 3. that tab's list is `sub_menu_name` in `submenu_gh`, a RecyclerView that
 *    renders only what fits: subtitles read "None" and the language codes
 *    ("en", "es"; Media3's `Format.language`), tracks read the codes;
 * 4. clicking a row switches to it, keeping the playback position.
 *
 * The menu hides itself after a few seconds, so a step that finds no menu
 * opens it again. Anything unexpected just leaves the title playing on
 * whatever VOD Ultra picked, which is what would have happened without any
 * of this.
 *
 * Subtitles go before audio, as in Heat VOD: subtitle lists arrive with the
 * tracks, while many titles ship only the default audio, so audio is
 * attempted last and given up on quickly when it isn't offered.
 */
object VodUltraTuner {
    const val VOD_ULTRA = WatchLauncher.VOD_ULTRA

    /** Long enough for the player and its track lists to arrive. */
    const val TIMEOUT_MS = 90_000L

    enum class Result { Done, NotFound, TimedOut, Unsupported }

    internal enum class Stage { Subtitle, Audio, Done }

    /**
     * [audio]: a language code ("de"), matched against the Track tab's own
     * wording; null to leave the player's default track alone.
     * [subtitle]: a language code ("es"), matched against the Subtitle tab's
     * own wording; null, or "off" for its "None" row, to leave subtitles
     * alone.
     */
    class Pick(
        val audio: String?,
        val subtitle: String?,
        val deadline: Long,
    ) {
        internal var stage = when {
            subtitle != null -> Stage.Subtitle
            audio != null -> Stage.Audio
            else -> Stage.Done
        }
        internal var lastActionAt = 0L
        internal var opens = 0
        internal var scrolls = 0
        /** When the player itself first showed; 0 until then. */
        internal var playerAt = 0L
        /** When the current stage's list was first shown; 0 until then. */
        internal var tracksAt = 0L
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
        if (root?.packageName?.toString() != VOD_ULTRA) return null

        // The player appears after VOD Ultra's splash and title page: wait for
        // it, not for the app's first window (there is no menu before it).
        val tabsNow = all(root, "menu_name")
        if (tabsNow.isEmpty() && node(root, "play_root_v") == null) {
            p.playerAt = 0L
            return null
        }
        if (p.playerAt == 0L) p.playerAt = now
        if (now - p.playerAt < SETTLE_MS) return null
        if (now - p.lastActionAt < STEP_GAP_MS) return null

        if (tabsNow.isEmpty()) {
            // The menu takes itself down after a few seconds: open it again.
            if (p.opens >= MAX_OPENS) return Result.NotFound
            p.opens++
            p.lastActionAt = now
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_UP)
            return null
        }

        val wanted = if (p.stage == Stage.Subtitle) TAB_SUBTITLE else TAB_TRACK
        val tab = tabsNow.firstOrNull { norm(it.text) == wanted } ?: return Result.NotFound
        // The list on show belongs to whichever tab is focused, so move first.
        if (!tab.isFocused) {
            // Focus, not just click: the tab's list appears when it gains
            // focus, and a click alone doesn't always move it here.
            tab.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            click(tab)
            p.tracksAt = 0L
            p.scrolls = 0
            p.lastActionAt = now
            return null
        }
        if (p.tracksAt == 0L) p.tracksAt = now
        val rowsNow = all(root, "sub_menu_name")
        // Once the tab's list has loaded, a code that isn't there won't
        // appear by waiting: many titles ship only the default track, and a
        // subtitle list can be complete without their language. A moment
        // first: right after moving tabs the rows on show can still be the
        // last tab's.
        if (now - p.tracksAt >= LIST_SETTLE_MS &&
            rowsNow.isNotEmpty() && rowsNow.none { wants(it.text, p) }
        ) {
            Log.i(TAG, "VOD Ultra ${p.stage} not offered on this stream: moving on")
            p.tracksAt = 0L
            p.stage = if (p.stage == Stage.Subtitle && p.audio != null) Stage.Audio else Stage.Done
            if (p.stage == Stage.Done) {
                Log.i(TAG, "done: through every stage")
                return Result.Done
            }
            return null
        }
        val cap = if (p.stage == Stage.Audio) AUDIO_CAP_MS else SUBTITLE_CAP_MS
        if (now - p.tracksAt >= cap) {
            Log.i(TAG, "VOD Ultra ${p.stage} not offered after ${cap / 1000}s: moving on")
            p.tracksAt = 0L
            p.stage = if (p.stage == Stage.Subtitle && p.audio != null) Stage.Audio else Stage.Done
            if (p.stage == Stage.Done) return Result.Done
            return null
        }

        val match = rowsNow.firstOrNull { wants(it.text, p) }
        if (match != null) {
            // Logged: which stage landed, so "did it pick my audio / my
            // subtitles" is answerable from logcat rather than by watching.
            Log.i(TAG, "VOD Ultra picked ${p.stage}: \"${match.text}\"")
            if (!click(match)) {
                // The row went away (a list still loading), or wasn't ready:
                // look again rather than moving on as if it had switched.
                Log.w(TAG, "couldn't click \"${match.text}\": looking again")
                p.lastActionAt = now
                return null
            }
            p.lastActionAt = now
            p.scrolls = 0
            p.tracksAt = 0L
            p.stage = if (p.stage == Stage.Subtitle && p.audio != null) Stage.Audio else Stage.Done
            if (p.stage == Stage.Done) {
                Log.i(TAG, "done: through every stage")
                return Result.Done
            }
            return null
        }
        // Only part of a long language list is rendered: wind it on and look
        // again.
        val list = node(root, "submenu_gh")
        if (list != null && p.scrolls < MAX_SCROLLS &&
            list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        ) {
            p.scrolls++
            p.lastActionAt = now
            return null
        }
        // Not there yet: a track list can still be filling in. Wind back and
        // look again until the cap.
        if (list != null && p.scrolls >= MAX_SCROLLS) {
            repeat(MAX_SCROLLS) { list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) }
            p.scrolls = 0
            p.lastActionAt = now
            return null
        }
        p.lastActionAt = now
        return null
    }

    /** Whether this row is the one wanted at the stage we're at. */
    private fun wants(text: CharSequence?, p: Pick): Boolean {
        val t = norm(text)
        if (t.isEmpty()) return false
        val code = (if (p.stage == Stage.Audio) p.audio else p.subtitle).orEmpty().lowercase()
        // "off" is a subtitle answer only: the Track tab has no None row.
        if (p.stage == Stage.Subtitle && (code == "off" || code == "none")) return t == "none"
        // VOD Ultra lists Media3's `language` as the manifest spells it: the
        // site's two-letter code ("de"), or with a region ("pt-BR"). Accept
        // either, and the three-letter form some manifests use ("deu").
        return t == code || t.startsWith("$code-") || t.startsWith("${code}_") || t == iso3(code)
    }

    /** A language's ISO 639-3 code ("de" -> "deu"), or "" if it has none. */
    private fun iso3(code: String): String {
        val iso = runCatching {
            java.util.Locale.forLanguageTag(code).getISO3Language().lowercase()
        }.getOrDefault("")
        // "und" is what an empty or unknown tag gives: not a language a
        // title would offer, so never match it.
        return if (iso == "und") "" else iso
    }

    private fun all(root: AccessibilityNodeInfo, id: String): List<AccessibilityNodeInfo> =
        root.findAccessibilityNodeInfosByViewId("$VOD_ULTRA:id/$id").filter { it.isVisibleToUser }

    private fun node(root: AccessibilityNodeInfo, id: String): AccessibilityNodeInfo? =
        root.findAccessibilityNodeInfosByViewId("$VOD_ULTRA:id/$id").firstOrNull()

    private fun click(n: AccessibilityNodeInfo): Boolean {
        var target: AccessibilityNodeInfo? = n
        while (target != null && !target.isClickable) target = target.parent
        return (target ?: n).performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun norm(s: CharSequence?): String = s?.toString()?.trim()?.lowercase().orEmpty()

    /** Between moves: the menu redraws, and a click needs time to take. */
    private const val STEP_GAP_MS = 500L
    /**
     * After focusing a tab, give its rows this long before deciding a code
     * isn't there: the list on show can still be the last tab's for a moment.
     */
    private const val LIST_SETTLE_MS = 1_500L
    /**
     * A subtitle list gets this long after its tab is focused: its list is
     * either up by then or that stream doesn't offer it. Kept short: while
     * the tuner waits it keeps opening the menu, and the person can't use it.
     */
    private const val SUBTITLE_CAP_MS = 8_000L
    /** Many titles ship only the default audio; the Track tab gets less. */
    private const val AUDIO_CAP_MS = 5_000L
    /** It hides itself after a few seconds; each stage may need it back. */
    private const val MAX_OPENS = 20
    /** After the player appears: it is still starting the stream. */
    private const val SETTLE_MS = 4_000L
    /** A long language list renders only what fits. */
    private const val MAX_SCROLLS = 8
    private const val TAB_SUBTITLE = "subtitle"
    private const val TAB_TRACK = "track"
}
