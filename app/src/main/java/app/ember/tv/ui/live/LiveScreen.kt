package app.ember.tv.ui.live

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import java.util.Calendar
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Text
import app.ember.tv.data.Api
import app.ember.tv.data.LiveProgram
import app.ember.tv.data.LiveSlot
import app.ember.tv.launch.LiveLauncher
import app.ember.tv.ui.components.ButtonKind
import app.ember.tv.ui.components.EmberButton
import app.ember.tv.ui.components.EmberDialog
import app.ember.tv.ui.components.EmberSurface
import app.ember.tv.ui.components.EmberTextField
import app.ember.tv.ui.components.Icon
import app.ember.tv.ui.components.Icons
import app.ember.tv.ui.components.TopPill
import app.ember.tv.ui.components.Placeholder
import app.ember.tv.ui.components.SectionLabel
import app.ember.tv.ui.theme.Ember
import app.ember.tv.ui.theme.EmberType
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Which channels the list shows: all, or one category. */
sealed interface LiveFilter {
    val label: String
    data object All : LiveFilter { override val label = "All" }
    data class Category(val slug: String, override val label: String) : LiveFilter
}

/** The site's guide categories (server/live.gleam `categories`). */
val LIVE_CATEGORIES = listOf(
    LiveFilter.Category("sports", "Sports"),
    LiveFilter.Category("local", "Local"),
    LiveFilter.Category("news", "News"),
    LiveFilter.Category("movies", "Movies"),
    LiveFilter.Category("entertainment", "Entertainment"),
    LiveFilter.Category("kids", "Kids"),
    LiveFilter.Category("latino", "Latino"),
    LiveFilter.Category("canadian", "Canadian"),
    LiveFilter.Category("uk", "UK"),
)

data class LiveState(
    /** The search: a channel name, number or call sign, or a show on soon. */
    val query: String = "",
    val filter: LiveFilter = LiveFilter.All,
    val signedIn: Boolean = false,
    /** Slugs of the channels starred on the site, in the order they were starred. */
    val starred: List<String> = emptyList(),
    /** "Your channels": the starred ones on now, above the guide (as on the
     *  site's /live/: All, unsearched). Empty otherwise. */
    val yours: List<LiveSlot> = emptyList(),
    val slots: List<LiveSlot> = emptyList(),
    val total: Int = 0,
    /** Pages of [PER_PAGE] loaded so far. */
    val page: Int = 0,
    val loading: Boolean = false,
    val error: String? = null,
    /** When the list was last fetched (ms), to refresh a stale guide. */
    val loadedAt: Long = 0,
    /** A note to show (a toast): starring, or why it didn't work. */
    val message: String? = null,
    /** The grid's window (UTC ISO), from the server: the current half hour on. */
    val windowStart: String? = null,
    val windowEnd: String? = null,
    /** The grid's start, in minutes after the current half hour: 0 is now. */
    val ahead: Int = 0,
) {
    /** "Your channels" goes on the main guide only, as on the site. */
    val showsYours: Boolean get() = filter == LiveFilter.All && query.isBlank()
}

private const val PER_PAGE = 100
/** The grid's width, as on the site's guide ("Next 3 hours"). */
const val GRID_HOURS = 3
/** How far ahead the grid goes: the guide has about 4 days. */
const val MAX_AHEAD_MIN = 4 * 24 * 60 - GRID_HOURS * 60
/** LEFT and RIGHT on a row move the grid by this much. */
const val STEP_MIN = 60
/**
 * The guide is loaded this many hours wide (the server's most), from an hour
 * before the grid: LEFT and RIGHT then move within it at once, and only
 * past its edges does it load again.
 */
private const val LOAD_HOURS = 6
private const val LOAD_BEFORE_MIN = 60

class LiveViewModel(private val api: Api) : ViewModel() {
    private val _state = MutableStateFlow(LiveState())
    val state: StateFlow<LiveState> = _state
    private var job: Job? = null

    init { load(reset = true) }

    /** Signing in or out: fetch (or drop) the starred channels. */
    fun setSignedIn(signedIn: Boolean) {
        _state.update { it.copy(signedIn = signedIn) }
        if (!signedIn) {
            _state.update { it.copy(starred = emptyList(), yours = emptyList()) }
            return
        }
        viewModelScope.launch {
            val starred = runCatching { api.favoriteChannels() }.getOrDefault(emptyList())
            _state.update { it.copy(starred = starred) }
            if (_state.value.showsYours) load(reset = true)
        }
    }

    /**
     * Stars a channel, or unstars it: the same list as the site's (HOLD OK
     * on a channel, or the tune-in dialog). On screen at once, "Your
     * channels" included; then the server's list, which wins.
     */
    fun toggleStar(slot: LiveSlot) {
        val s = _state.value
        if (!s.signedIn) { _state.update { it.copy(message = "Sign in to star channels.") }; return }
        val slug = slot.channel.slug
        val on = slug !in s.starred
        _state.update {
            it.copy(
                starred = if (on) it.starred + slug else it.starred - slug,
                yours = if (on) (if (it.yours.any { y -> y.channel.slug == slug }) it.yours else it.yours + slot)
                else it.yours.filterNot { y -> y.channel.slug == slug },
                message = if (on) "Added ${slot.channel.name} to your channels." else "Removed ${slot.channel.name} from your channels.",
            )
        }
        viewModelScope.launch {
            runCatching { api.starChannel(slug, on) }
                .onSuccess { list ->
                    _state.update {
                        it.copy(
                            starred = list,
                            yours = it.yours.filter { y -> y.channel.slug in list },
                            // The site caps how many can be starred.
                            message = if (on && slug !in list) "Your channels are full: unstar one first." else it.message,
                        )
                    }
                }
                .onFailure { e ->
                    _state.update { it.copy(starred = s.starred, yours = s.yours, message = e.message ?: "Couldn't change your channels.") }
                }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    fun select(filter: LiveFilter) {
        if (filter == _state.value.filter && _state.value.slots.isNotEmpty()) return
        _state.update { it.copy(filter = filter, slots = emptyList(), total = 0, page = 0) }
        load(reset = true)
    }

    /**
     * The grid from a later time: [minutes] after the current half hour (0:
     * now). Picked from the Time list, or LEFT/RIGHT on a row.
     */
    fun setAhead(minutes: Int) {
        val m = minutes.coerceIn(0, MAX_AHEAD_MIN) / 30 * 30
        val s = _state.value
        if (m == s.ahead) return
        _state.update { it.copy(ahead = m) }
        // Still inside what's loaded: the grid just moves (see LOAD_HOURS).
        val now = System.currentTimeMillis()
        val from = now - now % (30 * 60_000) + m * 60_000L
        val to = from + GRID_HOURS * 3_600_000L
        val loadedFrom = s.windowStart?.let(::utcMs)
        val loadedTo = s.windowEnd?.let(::utcMs)
        val covered = loadedFrom != null && loadedTo != null && from >= loadedFrom && to <= loadedTo && !s.loading
        // Past its edge: load once they stop pressing.
        if (!covered) load(reset = true, keepRows = true, delayMs = 250)
    }

    /** Searches within the chosen filter, once typing pauses. */
    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        load(reset = true, debounce = true)
    }

    /** What's on changes every half hour: reload if the guide is a few minutes old. */
    fun refreshIfStale() {
        val s = _state.value
        val now = System.currentTimeMillis()
        // Also once the half hour rolls over, so the grid moves on with it.
        val rolledOver = s.ahead == 0 && (s.windowStart?.let(::utcMs)?.let { now >= it + 30 * 60_000 } ?: false)
        if (now - s.loadedAt > 5 * 60_000 || rolledOver) load(reset = true)
    }

    /** The next page, when focus nears the end of what's loaded. */
    fun loadMore() {
        val s = _state.value
        if (s.loading || s.slots.size >= s.total) return
        load(reset = false)
    }

    private fun load(reset: Boolean, debounce: Boolean = false, keepRows: Boolean = false, delayMs: Long = 0) {
        val s = _state.value
        val filter = s.filter
        val query = s.query.trim().takeIf { it.isNotEmpty() }
        job?.cancel()
        val page = if (reset) 1 else s.page + 1
        // Off the main guide, "Your channels" isn't shown.
        if (reset && !s.showsYours) _state.update { it.copy(yours = emptyList()) }
        _state.update { it.copy(loading = true, error = null) }
        // From an hour before the grid, LOAD_HOURS wide.
        val ahead = (s.ahead - LOAD_BEFORE_MIN).coerceAtLeast(0)
        // Moving in time keeps as many rows as were loaded (up to the
        // server's 200), so a row far down keeps the focus.
        val per = if (keepRows) ((s.slots.size + PER_PAGE - 1) / PER_PAGE * PER_PAGE).coerceIn(PER_PAGE, 200) else PER_PAGE
        job = viewModelScope.launch {
            if (debounce) delay(400)
            if (delayMs > 0) delay(delayMs)
            // Moving in time: the same channels, so the rows stay put while
            // their programs load (keepRows); the list isn't emptied first.
            // "Your channels", refreshed with the guide's first page. Nothing
            // starred: no request (an empty `channels` would mean "all").
            if (reset && s.showsYours) {
                val yours = if (s.starred.isEmpty()) emptyList()
                else runCatching { api.liveNow(channels = s.starred, hours = LOAD_HOURS, ahead = ahead, perPage = 200).results }.getOrDefault(emptyList())
                        // In the order they were starred, as on the site.
                        .sortedBy { slot -> s.starred.indexOf(slot.channel.slug) }
                _state.update { it.copy(yours = yours) }
            }
            runCatching {
                when (filter) {
                    LiveFilter.All -> api.liveNow(query = query, hours = LOAD_HOURS, ahead = ahead, page = page, perPage = if (reset) per else PER_PAGE)
                    is LiveFilter.Category -> api.liveNow(category = filter.slug, query = query, hours = LOAD_HOURS, ahead = ahead, page = page, perPage = if (reset) per else PER_PAGE)
                }
            }.onSuccess { r ->
                _state.update {
                    val slots = if (reset) r.results
                    else it.slots + r.results.filter { n -> it.slots.none { o -> o.channel.slug == n.channel.slug } }
                    it.copy(
                        // A bigger first page counts as that many of PER_PAGE.
                        slots = slots, total = r.total, page = if (reset) per / PER_PAGE else page, loading = false, loadedAt = System.currentTimeMillis(),
                        windowStart = r.windowStart ?: it.windowStart, windowEnd = r.windowEnd ?: it.windowEnd,
                    )
                }
            }.onFailure { e ->
                _state.update { it.copy(loading = false, error = e.message ?: "Couldn't load the guide.") }
            }
        }
    }
}

/**
 * Live TV: what's on now, by channel. OK on a channel opens a Live app and
 * shows the number to press on the remote (launch/LiveLauncher.kt).
 */
@Composable
fun LiveScreen(vm: LiveViewModel, contentFocus: FocusRequester) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    var tuning by remember { mutableStateOf<LiveSlot?>(null) }
    var pickingTime by remember { mutableStateOf(false) }
    var lastFocused by remember { mutableStateOf(0) }
    // "until 9:00 PM" and the progress bars move on with the clock.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        vm.refreshIfStale()
        while (true) {
            delay(30_000)
            nowMs = System.currentTimeMillis()
            vm.refreshIfStale()
        }
    }
    LaunchedEffect(state.message) {
        state.message?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show(); vm.messageShown() }
    }
    // A new filter or search starts at the top.
    LaunchedEffect(state.filter, state.query) { lastFocused = 0 }

    // Back to the top: BACK while scrolled down the guide jumps to its first
    // channel (a second BACK leaves for Home, as before). On a remote a
    // button would need scrolling to; BACK is always to hand. The "Top" pill
    // over the list says so.
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val scrolledDown by remember { derivedStateOf { list.firstVisibleItemIndex > 2 } }
    BackHandler(enabled = scrolledDown && tuning == null) {
        lastFocused = 0
        scope.launch {
            list.scrollToItem(0)
            // The first row takes the focus requester once it's composed again.
            repeat(10) {
                withFrameNanos { }
                if (runCatching { contentFocus.requestFocus() }.isSuccess) return@launch
            }
        }
    }
    val searching = state.query.isNotBlank()

    // The grid's window: the server's (the current half hour on), or the same worked out here.
    // What the grid shows: GRID_HOURS from the current half hour plus `ahead`
    // (the loaded guide is wider: see LOAD_HOURS).
    val windowStart = nowMs - nowMs % (30 * 60_000) + state.ahead * 60_000L
    val windowEnd = windowStart + GRID_HOURS * 3_600_000L
    val filters = listOf(LiveFilter.All) + LIVE_CATEGORIES
    val yours = if (state.showsYours) state.yours else emptyList()
    // As on the site: how to get channels to the top, until there are some.
    val hint = when {
        !state.showsYours || yours.isNotEmpty() -> null
        !state.signedIn -> "Sign in to keep your starred channels at the top of this page."
        state.starred.isEmpty() -> "Star channels on the website's Live TV page to keep them here at the top."
        else -> null
    }

    Column(
        Modifier.fillMaxSize().padding(start = 32.dp, end = 40.dp, top = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Live TV", style = EmberType.headlineXl, color = Ember.onSurface)
        EmberTextField(
            value = state.query,
            onValueChange = vm::setQuery,
            placeholder = "Channel, number or show, e.g. cnn, 206, football",
            imeAction = ImeAction.Search,
            modifier = Modifier.fillMaxWidth(),
        )
        // Every chip is composed (a plain scrolling row, not a lazy one), so
        // focus can always reach them.
        Row(
            // Room for a highlighted chip to grow without being cut off.
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // The time the grid shows: a list of times (also LEFT/RIGHT on a row).
            FilterChip(
                "Time: " + if (state.ahead == 0) "Now" else dayTime(context, windowStart),
                selected = state.ahead > 0,
                onClick = { pickingTime = true },
            )
            filters.forEach { f ->
                FilterChip(f.label, selected = f == state.filter, onClick = { vm.select(f) })
            }
        }
        SectionLabel(
            when {
                state.loading && state.slots.isEmpty() -> if (searching) "Searching…" else "Loading the guide…"
                searching && state.total == 1 -> "1 match"
                searching -> "%,d matches".format(state.total)
                state.ahead > 0 -> "%,d channels · %s · ◀ ▶ to move in time".format(state.total, dayTime(context, windowStart))
                state.total == 1 -> "1 channel on now · ▶ for later"
                else -> "%,d channels on now · ▶ for later".format(state.total)
            },
            icon = Icons.TV,
        )
        when {
            state.error != null && state.slots.isEmpty() -> Placeholder(state.error ?: "", Modifier.fillMaxWidth())
            !state.loading && state.slots.isEmpty() -> Placeholder(
                if (searching) "No channels match “${state.query.trim()}”${if (state.filter == LiveFilter.All) "" else " in ${state.filter.label}"}."
                else "Nothing on in this category right now.",
                Modifier.fillMaxWidth(),
            )
            else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              hint?.let { Text(it, style = EmberType.labelMd, color = Ember.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)) }
              TimeAxis(windowStart, windowEnd, context)
              Box(Modifier.fillMaxSize()) {
              LazyColumn(
                state = list,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 24.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                // Rows are numbered across both sections, for the focus to come back to.
                val rowCount = yours.size + state.slots.size
                val row = @Composable { index: Int, slot: LiveSlot ->
                    GridRow(
                        slot, windowStart, windowEnd, nowMs, context,
                        starred = slot.channel.slug in state.starred,
                        onClick = { tuning = slot },
                        // HOLD OK: star it (or unstar it).
                        onLongClick = { vm.toggleStar(slot) },
                        modifier = Modifier
                            .then(if (index == lastFocused.coerceAtMost(rowCount - 1)) Modifier.focusRequester(contentFocus) else Modifier)
                            .onFocusChanged { if (it.isFocused) lastFocused = index }
                            // RIGHT: an hour later; LEFT: an hour back, and
                            // at now, on to the menu as before.
                            .onPreviewKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when {
                                    e.key == Key.DirectionRight && state.ahead < MAX_AHEAD_MIN -> { vm.setAhead(state.ahead + STEP_MIN); true }
                                    e.key == Key.DirectionLeft && state.ahead > 0 -> { vm.setAhead(state.ahead - STEP_MIN); true }
                                    else -> false
                                }
                            },
                    )
                }
                if (yours.isNotEmpty()) {
                    item(key = "yours") { SectionLabel("Your channels", icon = Icons.STAR) }
                    itemsIndexed(yours, key = { _, s -> "yours:" + s.channel.slug }) { i, slot -> row(i, slot) }
                    item(key = "all") { SectionLabel("All channels", icon = Icons.TV, modifier = Modifier.padding(top = 8.dp)) }
                }
                itemsIndexed(state.slots, key = { _, s -> s.channel.slug }) { i, slot ->
                    row(yours.size + i, slot)
                    if (i >= state.slots.size - 15) LaunchedEffect(state.slots.size) { vm.loadMore() }
                }
              }
              if (scrolledDown) TopPill(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 12.dp))
              }
            }
        }
    }

    if (pickingTime) TimeDialog(
        base = nowMs - nowMs % (30 * 60_000),
        ahead = state.ahead,
        onPick = { vm.setAhead(it); pickingTime = false },
        onDismiss = { pickingTime = false },
    )

    tuning?.let { slot ->
        TuneInDialog(
            slot, nowMs,
            signedIn = state.signedIn,
            starred = slot.channel.slug in state.starred,
            onToggleStar = { vm.toggleStar(slot) },
            onDismiss = { tuning = null },
        )
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    EmberSurface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (selected) Ember.primaryContainer else Ember.surfaceHigh,
        focusedColor = if (selected) Ember.primary else Ember.surfaceHighest,
        scale = 1.06f,
    ) {
        Text(
            label,
            style = EmberType.labelMd,
            color = if (selected) Ember.onPrimary else Ember.onSurface,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

/** The channel column's width: the grid's times start after it (TimeAxis lines up with it). */
private val CHANNEL_COL = 232.dp
/** The row's inner padding plus the list's: where the channel column starts. */
private val ROW_INSET = 16.dp
private val COL_GAP = 14.dp

/** The times along the top of the grid, every half hour. */
@Composable
private fun TimeAxis(start: Long, end: Long, context: Context) {
    Row(Modifier.fillMaxWidth().padding(horizontal = ROW_INSET), horizontalArrangement = Arrangement.spacedBy(COL_GAP)) {
        Box(Modifier.width(CHANNEL_COL))
        BoxWithConstraints(Modifier.weight(1f).height(18.dp)) {
            val w = maxWidth
            val span = (end - start).toFloat()
            var t = start
            while (t < end) {
                Text(
                    clock(context, t), style = EmberType.labelSm, color = Ember.onSurfaceVariant, maxLines = 1,
                    modifier = Modifier.offset(x = w * ((t - start) / span)),
                )
                t += 30 * 60_000
            }
        }
    }
}

/**
 * One channel in the grid: its number and name, then its programs across
 * the window by time (as the site's guide): on air tinted, the airing that
 * matched the search outlined, and a line at the current time.
 */
@Composable
private fun GridRow(
    slot: LiveSlot,
    start: Long,
    end: Long,
    nowMs: Long,
    context: Context,
    starred: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ch = slot.channel
    EmberSurface(onClick = onClick, onLongClick = onLongClick, modifier = modifier.fillMaxWidth().height(84.dp), color = Ember.surfaceContainer, focusedColor = Ember.surfaceHigh, scale = 1.02f) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = ROW_INSET - 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(COL_GAP),
        ) {
            Row(Modifier.width(CHANNEL_COL), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // The number to press: the reason this screen exists.
                Box(
                    Modifier.width(66.dp).clip(RoundedCornerShape(8.dp)).background(Ember.surfaceLowest).padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(ch.number?.toString() ?: "—", style = EmberType.headlineSm, color = Ember.primary, textAlign = TextAlign.Center, maxLines = 1)
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(ch.name, style = EmberType.titleMd, color = Ember.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (starred) Icon(Icons.STAR, size = 15.dp, tint = Ember.imdbYellow)
                    }
                    (ch.market ?: ch.category.takeIf { it.isNotBlank() })?.let {
                        Text(it, style = EmberType.labelSm, color = Ember.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            // An older server sends no schedule: what's on now and next still place.
            val programs = slot.schedule.ifEmpty { listOfNotNull(slot.onNow, slot.next) }
            Track(programs, start, end, nowMs, context, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

@Composable
private fun Track(programs: List<LiveProgram>, start: Long, end: Long, nowMs: Long, context: Context, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val w = maxWidth
        val span = (end - start).toFloat()
        val shape = RoundedCornerShape(6.dp)
        // Each program's place in the window; ones outside it are left out.
        data class Placed(val p: LiveProgram, val ps: Long, val pe: Long, val from: Float, val to: Float) {
            val onAir get() = ps <= nowMs && pe > nowMs
            val past get() = pe <= nowMs
        }
        val placed = programs.mapNotNull { p ->
            val ps = utcMs(p.start) ?: return@mapNotNull null
            val pe = utcMs(p.end) ?: return@mapNotNull null
            val from = ((ps - start) / span).coerceIn(0f, 1f)
            val to = ((pe - start) / span).coerceIn(0f, 1f)
            if (to <= from) null else Placed(p, ps, pe, from, to)
        }
        // 1. The blocks.
        placed.forEach { b ->
            Box(
                Modifier.offset(x = w * b.from).width(w * (b.to - b.from)).fillMaxHeight()
                    .padding(end = 3.dp)
                    .clip(shape)
                    .background(
                        when {
                            b.p.match -> Ember.tertiary.copy(alpha = 0.18f)
                            b.onAir -> Ember.primaryContainer.copy(alpha = 0.32f)
                            b.past -> Ember.surfaceHigh.copy(alpha = 0.5f)
                            else -> Ember.surfaceHighest
                        }
                    )
                    .then(if (b.p.match) Modifier.border(2.dp, Ember.tertiary, shape) else Modifier)
            )
        }
        // No guide for this channel (about 300 have none): say so.
        if (programs.isEmpty()) Text(
            "No guide info for this channel", style = EmberType.labelMd, color = Ember.onSurfaceVariant,
            maxLines = 1, modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = 8.dp),
        )
        // 2. Now: notches at the top and bottom edges, clear of the titles.
        if (nowMs in start until end) {
            val x = (nowMs - start) / span
            Box(Modifier.offset(x = w * x).width(3.dp).height(10.dp).background(Ember.primary))
            Box(Modifier.align(Alignment.BottomStart).offset(x = w * x).width(3.dp).height(10.dp).background(Ember.primary))
        }
        // 3. The words.
        placed.forEach { b ->
            val width = w * (b.to - b.from)
            // Too narrow for words: just the block.
            if (width > 34.dp) Column(
                Modifier.offset(x = w * b.from).width(width).padding(end = 3.dp).padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                Text(
                    b.p.title, style = EmberType.labelMd, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = when {
                        b.p.match -> Ember.tertiary
                        b.past -> Ember.onSurfaceVariant
                        else -> Ember.onSurface
                    },
                )
                if (width > 84.dp) Text(
                    if (b.onAir) "ON AIR · ends ${clock(context, b.pe)}" else clock(context, b.ps),
                    style = EmberType.labelSm, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (b.onAir) Ember.primary else Ember.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Tuning in: the Live apps can't be told a channel, so show the number big,
 * then open the app; the viewer presses the digits (within 3 seconds of the
 * first, the app's limit).
 */
@Composable
private fun TuneInDialog(
    slot: LiveSlot,
    nowMs: Long,
    signedIn: Boolean,
    starred: Boolean,
    onToggleStar: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val ch = slot.channel
    // The apps that carry this channel (Heat Live and Backup, or its Live
    // Ultra app), the preferred first, so it's the button focused.
    val ordered = remember { LiveLauncher.appsFor(context, ch.app) }
    val first = remember { FocusRequester() }
    EmberDialog(ch.name, onDismiss) {
        // What's on and coming up; a search's match starred, and when it starts.
        val upcoming = slot.schedule.filter { p -> (utcMs(p.end) ?: 0) > nowMs }.take(4)
            .ifEmpty { listOfNotNull(slot.onNow, slot.next) }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            upcoming.forEach { p ->
                val ps = utcMs(p.start)
                val onAir = ps != null && ps <= nowMs
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (onAir) "ON NOW" else ps?.let { clock(context, it) } ?: "",
                        style = EmberType.labelSm, color = if (onAir) Ember.primary else Ember.onSurfaceVariant,
                        modifier = Modifier.width(72.dp),
                    )
                    Text(
                        (if (p.match) "★ " else "") + p.title,
                        style = EmberType.bodyMd, color = if (p.match) Ember.tertiary else Ember.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        upcoming.firstOrNull { it.match && (utcMs(it.start) ?: 0) > nowMs }?.let { m ->
            utcMs(m.start)?.let { Text("${m.title} starts at ${clock(context, it)}: tune in then.", style = EmberType.bodySm, color = Ember.onSurfaceVariant) }
        }
        val number = ch.number
        if (number == null) {
            Text("This channel has no number to tune to.", style = EmberType.bodyMd, color = Ember.onSurface)
        } else {
            Text(
                if (ch.app == "heatlive") "On your remote, press" else "In ${LiveLauncher.needed(ch.app)}, on your remote, press",
                style = EmberType.labelMd, color = Ember.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                number.toString().forEach { d ->
                    Box(
                        Modifier.size(width = 56.dp, height = 64.dp).clip(RoundedCornerShape(10.dp)).background(Ember.surfaceHighest),
                        contentAlignment = Alignment.Center,
                    ) { Text(d.toString(), style = EmberType.headlineXl, color = Ember.primary) }
                }
            }
            Text(
                if (number < 10) "The app switches about 3 seconds after you press it."
                else "Press them quickly: the app switches 3 seconds after the first one.",
                style = EmberType.bodySm, color = Ember.onSurfaceVariant,
            )
        }
        if (ordered.isEmpty()) {
            Text(
                if (ch.app == "heatlive") "Install Heat Live or Backup by Heat to watch live TV."
                else "${ch.name} is on ${LiveLauncher.needed(ch.app)}, which isn't on this box (it's for the US only).",
                style = EmberType.bodyMd, color = Ember.onSurface,
            )
            EmberButton("Close", onDismiss, Modifier.focusRequester(first))
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ordered.forEachIndexed { i, app ->
                    EmberButton(
                        "Open ${LiveLauncher.name(context, app)}",
                        onClick = { if (LiveLauncher.open(context, app, number, ch.name)) onDismiss() },
                        modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
                        icon = Icons.OPEN,
                        kind = if (i == 0) ButtonKind.Primary else ButtonKind.Secondary,
                    )
                }
            }
        }
        // Star it: "Your channels" at the top of Live TV (and the site's).
        if (signedIn) EmberButton(
            if (starred) "In your channels" else "Add to your channels",
            onClick = onToggleStar,
            icon = if (starred) Icons.STAR else Icons.STAR_OUTLINE,
        )
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/**
 * The Time list: Now, each hour for the next day, then mornings, afternoons
 * and evenings for the days after, as far as the guide goes. [base]: the
 * current half hour; picks are minutes after it.
 */
@Composable
private fun TimeDialog(base: Long, ahead: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val choices = remember(base) { timeChoices(base) }
    val focus = remember { FocusRequester() }
    // The one showing now, or else the nearest before it.
    val current = choices.indexOfLast { it <= ahead }.coerceAtLeast(0)
    EmberDialog("Show the guide from", onDismiss) {
        Column(
            Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            choices.forEachIndexed { i, m ->
                EmberButton(
                    if (m == 0) "Now" else dayTime(context, base + m * 60_000L),
                    onClick = { onPick(m) },
                    modifier = Modifier.fillMaxWidth().then(if (i == current) Modifier.focusRequester(focus) else Modifier),
                    kind = if (i == current) ButtonKind.Primary else ButtonKind.Secondary,
                )
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

/** Minutes after [base] for the Time list (see [TimeDialog]). */
internal fun timeChoices(base: Long): List<Int> {
    val out = mutableListOf(0)
    val cal = Calendar.getInstance().apply { timeInMillis = base; set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
    // Each hour on the hour, for a day.
    repeat(24) {
        cal.add(Calendar.HOUR_OF_DAY, 1)
        out += ((cal.timeInMillis - base) / 60_000).toInt()
    }
    // Then a few times a day.
    val last = cal.timeInMillis
    val day = Calendar.getInstance().apply { timeInMillis = last; set(Calendar.HOUR_OF_DAY, 0) }
    repeat(4) {
        listOf(8, 12, 16, 18, 20, 22).forEach { h ->
            day.set(Calendar.HOUR_OF_DAY, h)
            val m = ((day.timeInMillis - base) / 60_000).toInt()
            if (day.timeInMillis > last && m <= MAX_AHEAD_MIN) out += m
        }
        day.add(Calendar.DAY_OF_YEAR, 1)
    }
    return out
}

/** "5:00 PM" today, "Tomorrow 8:00 AM", or "Wed 8:00 PM". */
private fun dayTime(context: Context, ms: Long): String {
    val today = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = ms }
    val days = run {
        val a = today.clone() as Calendar; val b = then.clone() as Calendar
        listOf(a, b).forEach { it.set(Calendar.HOUR_OF_DAY, 0); it.set(Calendar.MINUTE, 0); it.set(Calendar.SECOND, 0); it.set(Calendar.MILLISECOND, 0) }
        ((b.timeInMillis - a.timeInMillis) / 86_400_000L).toInt()
    }
    val time = clock(context, ms)
    return when (days) {
        0 -> "Today $time"
        1 -> "Tomorrow $time"
        else -> SimpleDateFormat("EEE", Locale.getDefault()).format(Date(ms)) + " " + time
    }
}

// ---- time ------------------------------------------------------------------

private val isoUtc = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
}

/** The guide's "2026-11-21T00:00:00Z" as epoch ms, or null. */
internal fun utcMs(iso: String): Long? = runCatching { isoUtc.get()!!.parse(iso)?.time }.getOrNull()

/** The box's own clock format ("9:00 PM" or "21:00"). */
private fun clock(context: Context, ms: Long): String = android.text.format.DateFormat.getTimeFormat(context).format(Date(ms))
