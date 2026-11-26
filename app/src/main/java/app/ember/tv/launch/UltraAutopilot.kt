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
 * 3. title page: click Play (`play_text_v`), and Confirm if VOD Ultra asks
 *    whether to restore the last playback progress; or, for one episode of a show,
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
        if (event?.packageName?.toString() in LiveTuner.TUNABLE) {
            val t = tune ?: return
            handler.removeCallbacks(tuneTick)
            // Typing: each key's results come quickly, so look sooner.
            handler.postDelayed(tuneTick, if (t.stage == LiveTuner.Stage.Search) 80 else 300)
            return
        }
        if (pending == null) {
            if (SystemClock.elapsedRealtime() < resumeUntil) {
                handler.removeCallbacks(resumeTick)
                handler.postDelayed(resumeTick, 200)
            }
            return
        }
        // Screens settle over several events: act once they've quietened
        // (sooner while scrolling to an episode: see EPISODE_STEP_MS).
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, if (scrollingToEpisode()) 200 else 350)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        hideTuning()
        removeReminder()
        if (instance === this) instance = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    /** Called when a request arrives: VOD Ultra may already be on screen. */
    internal fun kick() {
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 500)
    }

    private val tuneTick = Runnable { tuneStep() }

    /** The Live app has been on screen during this tune (see [tuneStep]). */
    private var tuneSeen = false

    internal fun kickTune() {
        tuneSeen = false
        handler.removeCallbacks(tuneTick)
        handler.postDelayed(tuneTick, 500)
        tune?.let { t -> handler.post { showTuning(t.name) } }
    }

    // "Switching to Comedy Central West…" over Heat Live while the
    // autopilot works (a few seconds), so it's clear something's happening.
    private var overlay: android.view.View? = null

    private fun showTuning(name: String) {
        hideTuning()
        val wm = getSystemService(WINDOW_SERVICE) as android.view.WindowManager
        val dp = resources.displayMetrics.density
        val label = android.widget.TextView(this).apply {
            text = "Switching to $name…"
            setTextColor(android.graphics.Color.WHITE)
            textSize = 20f
            setPadding((24 * dp).toInt(), (12 * dp).toInt(), (24 * dp).toInt(), (12 * dp).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 24 * dp
                setColor(android.graphics.Color.parseColor("#E60A0E16"))
                setStroke((2 * dp).toInt(), android.graphics.Color.parseColor("#06B6D4"))
            }
        }
        val params = android.view.WindowManager.LayoutParams(
            android.view.WindowManager.LayoutParams.WRAP_CONTENT,
            android.view.WindowManager.LayoutParams.WRAP_CONTENT,
            android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
            y = (48 * dp).toInt()
        }
        runCatching { wm.addView(label, params); overlay = label }
            .onFailure { Log.w(TAG, "live autopilot: no overlay", it) }
    }

    // A followed game or show about to start (launch/LiveReminders.kt):
    // a card in the corner over whatever's on, for a while, then gone.
    private var reminder: android.view.View? = null
    private val hideReminder = Runnable { removeReminder() }

    /** Where OK goes while the reminder is up. */
    private var reminderChannel: app.ember.tv.data.LiveChannel? = null

    /**
     * The remote's buttons: OK while a reminder with a channel is on screen
     * switches to it (and BACK just closes the card); everything else goes
     * to the app on screen as usual.
     */
    override fun onKeyEvent(event: android.view.KeyEvent): Boolean {
        val channel = reminderChannel
        if (reminder == null || channel == null) return false
        return when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER,
            android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.action == android.view.KeyEvent.ACTION_UP) {
                    removeReminder()
                    handler.post { watchChannel(channel) }
                }
                true
            }
            android.view.KeyEvent.KEYCODE_BACK -> {
                if (event.action == android.view.KeyEvent.ACTION_UP) removeReminder()
                true
            }
            else -> false
        }
    }

    private fun watchChannel(channel: app.ember.tv.data.LiveChannel) {
        val app = LiveLauncher.appsFor(this, channel.app).firstOrNull()
        if (app == null) {
            android.widget.Toast.makeText(this, "Install ${LiveLauncher.needed(channel.app)} to watch ${channel.name}.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        Log.i(TAG, "reminder: OK, to ${channel.name}")
        LiveLauncher.open(this, app, channel.number, channel.name, via = "reminder")
    }

    internal fun showReminder(heading: String, title: String, detail: String, channel: app.ember.tv.data.LiveChannel? = null) {
        removeReminder()
        reminderChannel = channel
        val wm = getSystemService(WINDOW_SERVICE) as android.view.WindowManager
        val dp = resources.displayMetrics.density
        fun text(t: String, size: Float, color: String, bold: Boolean = false) =
            android.widget.TextView(this).apply {
                text = t
                textSize = size
                setTextColor(android.graphics.Color.parseColor(color))
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        val card = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((22 * dp).toInt(), (16 * dp).toInt(), (22 * dp).toInt(), (16 * dp).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 18 * dp
                setColor(android.graphics.Color.parseColor("#F00A0E16"))
                setStroke((2 * dp).toInt(), android.graphics.Color.parseColor("#06B6D4"))
            }
            addView(text(heading.uppercase(), 13f, "#4CD7F6", bold = true))
            addView(text(title, 22f, "#DFE2EE", bold = true))
            if (detail.isNotBlank()) addView(text(detail, 15f, "#BCC9CD"))
            if (channel != null) {
                addView(text("OK: watch on ${channel.name} · BACK: close", 14f, "#4CD7F6", bold = true).apply {
                    setPadding(0, (8 * dp).toInt(), 0, 0)
                })
            }
        }
        val params = android.view.WindowManager.LayoutParams(
            (440 * dp).toInt(),
            android.view.WindowManager.LayoutParams.WRAP_CONTENT,
            android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // With a channel, the card takes the remote while it's up (OK
            // watches, anything else closes it): on the vSeeBox, the
            // remote's buttons are re-sent by its Remote Setup service and
            // never reach onKeyEvent. Without one, it leaves the remote alone.
            (if (channel != null) 0 else android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or
                android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.END
            x = (40 * dp).toInt()
            y = (32 * dp).toInt()
        }
        if (channel != null) {
            card.isFocusable = true
            card.isFocusableInTouchMode = true
            card.setOnKeyListener { _, keyCode, event ->
                if (event.action != android.view.KeyEvent.ACTION_UP) return@setOnKeyListener true
                removeReminder()
                when (keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER,
                    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER, android.view.KeyEvent.KEYCODE_BUTTON_A ->
                        handler.post { watchChannel(channel) }
                }
                true
            }
        }
        runCatching { wm.addView(card, params); reminder = card; if (channel != null) card.requestFocus() }
            .onFailure { Log.w(TAG, "reminder: no overlay", it) }
        handler.removeCallbacks(hideReminder)
        handler.postDelayed(hideReminder, REMINDER_MS)
    }

    private fun removeReminder() {
        val v = reminder ?: return
        reminder = null
        reminderChannel = null
        runCatching { (getSystemService(WINDOW_SERVICE) as android.view.WindowManager).removeView(v) }
    }

    private fun hideTuning() {
        val v = overlay ?: return
        overlay = null
        runCatching { (getSystemService(WINDOW_SERVICE) as android.view.WindowManager).removeView(v) }
    }

    /** One move towards the channel in [tune] (see [LiveTuner]). */
    private fun tuneStep() {
        val t = tune ?: return
        // Keep checking: Heat Live's player sends few events once it's still.
        // While typing, often: that's what paces the keys (LiveTuner.KEY_GAP_MS).
        handler.removeCallbacks(tuneTick)
        handler.postDelayed(tuneTick, if (t.stage == LiveTuner.Stage.Search) 120 else 700)
        val root = rootInActiveWindow
        // They left the Live app (BACK, Home) while we were switching: they
        // changed their mind. Stop, and take "Switching to…" down with it
        // (it stayed up until the 40 s timeout).
        val onScreen = root?.packageName?.toString()
        if (onScreen == t.pkg) tuneSeen = true
        else if (tuneSeen && onScreen != null) {
            tune = null
            handler.removeCallbacks(tuneTick)
            hideTuning()
            Log.i(TAG, "live autopilot: ${t.number} ${t.name}: left for $onScreen, stopped")
            return
        }
        val result = LiveTuner.step(this, root, t)
        if (result != null) {
            tune = null
            handler.removeCallbacks(tuneTick)
            hideTuning()
            Log.i(TAG, "live autopilot: ${t.number} ${t.name}: $result")
            if (result != LiveTuner.Result.Tuned) LiveTuner.fallback(this, t)
        }
    }

    // After Play: VOD Ultra may ask "Whether to restore the last playback
    // progress?" (DetailActivity: Confirm resumes, Cancel starts over). The
    // autopilot answers Confirm, as people want to carry on watching, if it
    // shows within a few seconds.
    private var resumeUntil = 0L
    private val resumeTick = Runnable { resumeStep() }

    private fun watchForResume() {
        resumeUntil = SystemClock.elapsedRealtime() + RESUME_WATCH_MS
        handler.removeCallbacks(resumeTick)
        handler.postDelayed(resumeTick, 500)
    }

    private fun resumeStep() {
        if (SystemClock.elapsedRealtime() > resumeUntil) return
        // Events may be few while the player starts: look again shortly.
        handler.removeCallbacks(resumeTick)
        handler.postDelayed(resumeTick, 700)
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != WatchLauncher.VOD_ULTRA) return
        if (root.findAccessibilityNodeInfosByText("restore the last playback progress").isEmpty()) return
        val confirm = root.findAccessibilityNodeInfosByText("Confirm")
            .firstOrNull { it.text?.toString()?.trim().equals("Confirm", ignoreCase = true) } ?: return
        click(confirm)
        Log.i(TAG, "autopilot: resumed from where it was left")
        resumeUntil = 0L
        handler.removeCallbacks(resumeTick)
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
        handler.postDelayed(tick, if (scrollingToEpisode()) EPISODE_STEP_MS else 1_000)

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
                watchForResume()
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
                watchForResume()
                return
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
        // Where the season headers are now: to tell when the list has stopped
        // moving.
        val layout = headers.joinToString(",") { (n, h) ->
            "$n@" + Rect().also { h.getBoundsInScreen(it) }.top
        }
        if (header == null) {
            val shown = headers.map { it.first }
            // Seasons run newest first, down the page; one between two shown
            // ones isn't there.
            val down = season < shown.min()
            if (!down && season < shown.max()) { give(p, "no season $season"); return false }
            scrollSeasons(p, seasons, layout, down, "no season $season")
            return false
        }
        // Its row: the episode list just below the header.
        val hb = Rect().also { header.getBoundsInScreen(it) }
        val sb = Rect().also { seasons.getBoundsInScreen(it) }
        // The header at the bottom of the screen, its row below the edge
        // (Yu-Gi-Oh! season 1, 2026-11-22): scroll the seasons up to it.
        val scrollUp = {
            scrollSeasons(p, seasons, layout, true, "season $season's episodes are out of reach")
            false
        }
        val row = all(root, "row_content")
            .map { it to Rect().also { r -> it.getBoundsInScreen(r) } }
            .filter { it.second.top >= hb.top }
            .minByOrNull { it.second.top }?.first ?: return scrollUp()
        val rb = Rect().also { row.getBoundsInScreen(it) }
        // Its row only partly on screen: focus an episode in it, as the
        // remote would, and VOD Ultra brings the row up. (Scrolling the
        // season list here could leave it put: Yu-Gi-Oh! season 3,
        // 2026-11-25, the row's top 54 px showing.)
        val bringUp = {
            val card = all(root, "movie_item_root_v").firstOrNull { c ->
                val b = Rect().also { c.getBoundsInScreen(it) }
                b.top >= rb.top && b.top < rb.bottom
            }
            if (card != null && p.focused < FOCUS_TRIES) {
                p.focused++
                p.scrolls++
                if (!card.performAction(AccessibilityNodeInfo.ACTION_FOCUS)) scrollUp()
                false
            } else scrollUp()
        }
        val eps = all(root, "tv_item_series_episode").mapNotNull { t ->
            val b = Rect().also { t.getBoundsInScreen(it) }
            if (b.top < rb.top || b.bottom > rb.bottom + 2) return@mapNotNull null
            EPISODE.find(t.text?.toString().orEmpty())?.groupValues?.get(1)?.toIntOrNull()?.let { Triple(it, t, b.left) }
        }.sortedBy { it.third }
        if (eps.isEmpty()) {
            // Cut off by the bottom of the list: up it comes. Otherwise it's
            // still loading.
            return if (rb.bottom >= sb.bottom - 4) bringUp() else false
        }
        eps.firstOrNull { it.first == episode }?.let { click(it.second); return true }
        // Which way the row runs (newest first, as a rule).
        val descending = eps.size < 2 || eps.first().first > eps.last().first
        val numbers = eps.map { it.first }
        val forward = if (descending) episode < numbers.min() else episode > numbers.max()
        val inside = episode > numbers.min() && episode < numbers.max()
        if (inside) { give(p, "no episode $episode in season $season"); return false }
        p.scrolls++
        // A TV row: one scroll moves it one episode. So as many as the
        // episode is away (up to ROW_MOVES a step), then look again.
        val away = if (forward == descending) numbers.min() - episode else episode - numbers.max()
        val moves = kotlin.math.abs(away).coerceIn(1, ROW_MOVES)
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        var moved = 0
        while (moved < moves && row.performAction(action)) moved++
        if (moved == 0) give(p, "no episode $episode in season $season")
        return false
    }

    /**
     * One scroll of the season list, down ([down]) or up. Down goes a scroll
     * a step, without waiting for the last one to finish: quick, but it can
     * run past the season (Yu-Gi-Oh! season 3, 2026-11-25: each step looked
     * while the list was still moving, so it went past, then past again on
     * the way back). So once it has turned back, it waits each time for the
     * list to stop ([layout], the headers' places, the same two looks
     * running) and moves one season at a time.
     */
    private fun scrollSeasons(p: Pending, seasons: AccessibilityNodeInfo, layout: String, down: Boolean, why: String) {
        p.lastDown?.let { if (it != down) p.careful = true }
        p.lastDown = down
        if (p.careful) {
            val settled = layout == p.layout && layout != p.scrolledAt
            p.layout = layout
            // Still moving, or not started yet: look again (but not forever,
            // if a scroll did nothing visible).
            if (!settled && p.waits++ < SETTLE_LOOKS) return
            p.waits = 0
            p.scrolledAt = layout
        }
        p.scrolls++
        val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (!seasons.performAction(action)) give(p, why)
    }

    /** On the title page, scrolling to one episode: steps come quicker. */
    private fun scrollingToEpisode(): Boolean = pending?.let { it.episode != null && it.stage == Stage.Opened } ?: false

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
        /** The season list's last scroll: down (true) or up. */
        var lastDown: Boolean? = null
        /** It turned back: from now on, wait for the list to stop. */
        var careful = false
        var layout: String? = null
        var scrolledAt: String? = null
        var waits = 0
        /** Times it focused an episode to bring its row up. */
        var focused = 0
    }

    companion object {
        private const val TAG = "Ember"
        private const val MAX_SCROLLS = 40
        /**
         * Between steps while scrolling to an episode: time for a scroll to
         * settle before the next look (it was 1 s a step: Yu-Gi-Oh! S1 E15
         * took ~18 s, 2026-11-22).
         */
        private const val EPISODE_STEP_MS = 450L
        /** Most scrolls of an episode row at once (each moves it one episode). */
        private const val ROW_MOVES = 12
        /** Looks to wait for the season list to stop, at most, before scrolling anyway. */
        private const val SETTLE_LOOKS = 6
        /** Focusing an episode to bring its row up: this many times, then scroll instead. */
        private const val FOCUS_TRIES = 4
        /** How long after Play to look for VOD Ultra's resume question. */
        private const val RESUME_WATCH_MS = 15_000L
        private val SEASON = Regex("""^\s*Season\s+(\d+)""", RegexOption.IGNORE_CASE)
        private val EPISODE = Regex("""^\s*(\d+)\s*\.""")

        @Volatile private var pending: Pending? = null
        @Volatile private var instance: UltraAutopilot? = null
        @Volatile private var tune: LiveTuner.Tune? = null

        /**
         * Tune Heat Live to channel [number] ([name], as in our guide) once
         * it's on screen: call, then open Heat Live. False when the autopilot
         * isn't running (the person presses the number instead).
         */
        fun requestTune(number: Int, name: String, pkg: String = LiveTuner.HEAT_LIVE): Boolean {
            val service = instance ?: return false
            tune = LiveTuner.Tune(number, name, SystemClock.elapsedRealtime() + LiveTuner.TIMEOUT_MS, pkg)
            service.kickTune()
            return true
        }

        /** How long a reminder card stays on screen. */
        private const val REMINDER_MS = 15_000L

        /**
         * A card over whatever's on screen ([LiveReminders]): false when the
         * autopilot isn't running, so the caller says it another way.
         */
        fun remind(heading: String, title: String, detail: String, channel: app.ember.tv.data.LiveChannel? = null): Boolean {
            val service = instance ?: return false
            service.handler.post { service.showReminder(heading, title, detail, channel) }
            return true
        }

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
