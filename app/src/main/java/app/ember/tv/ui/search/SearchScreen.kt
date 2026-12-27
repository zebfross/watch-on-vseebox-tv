package app.ember.tv.ui.search

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Text
import app.ember.tv.data.Api
import app.ember.tv.data.Card
import app.ember.tv.data.Facets
import app.ember.tv.data.Filters
import app.ember.tv.data.WatchList
import app.ember.tv.ui.WatchApp
import app.ember.tv.ui.components.ButtonKind
import app.ember.tv.ui.components.EmberButton
import app.ember.tv.ui.components.EmberDialog
import app.ember.tv.ui.components.EmberSurface
import app.ember.tv.ui.components.EmberTextField
import app.ember.tv.ui.components.Icon
import app.ember.tv.ui.components.Icons
import app.ember.tv.ui.components.SectionLabel
import app.ember.tv.ui.components.TitleCard
import app.ember.tv.ui.components.TopPill
import app.ember.tv.ui.components.metaLine
import app.ember.tv.ui.theme.Ember
import app.ember.tv.ui.theme.EmberType
import app.ember.tv.ui.watch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchState(
    val query: String = "",
    val filters: Filters = Filters(),
    val results: List<Card> = emptyList(),
    val total: Int = 0,
    /** Pages loaded so far (48 titles each). */
    val page: Int = 1,
    val facets: Facets = Facets(),
    val loading: Boolean = false,
    val lists: List<WatchList> = emptyList(),
    /** The homepage strip: Continue first, then Trending, then New (server/home.gleam). */
    val forYou: List<Card> = emptyList(),
    val message: String? = null,
)

/** [initial]: the saved default filters (Session.defaultFilters), Home's start. */
class SearchViewModel(private val api: Api, initial: Filters = Filters()) : ViewModel() {
    private val _state = MutableStateFlow(SearchState(filters = initial))
    val state: StateFlow<SearchState> = _state
    private var job: Job? = null
    /** They've searched or changed a filter: a default arriving late is left alone. */
    private var touched = false

    init {
        // Home opens on the site's homepage list: most popular, and the saved
        // default filters, if any.
        run("", immediate = true)
        loadLists()
        loadForYou()
    }

    /** Search again as it is (after signing in or out, which changes results). */
    fun reload() {
        run(_state.value.query, immediate = true)
        loadLists()
        loadForYou()
    }

    /** One row: Continue watching first, then what's trending and new. */
    fun loadForYou() {
        viewModelScope.launch {
            runCatching { api.home() }.onSuccess { home ->
                val cards =
                    home.shelves
                        .flatMap { shelf -> shelf.items.map { it.card } }
                        .distinctBy { it.key }
                _state.update { it.copy(forYou = cards) }
            }
        }
    }

    fun loadLists() {
        viewModelScope.launch { runCatching { api.lists() }.onSuccess { l -> _state.update { it.copy(lists = l) } } }
    }

    /**
     * The account's default filters, fetched after start: Home switches to
     * them, unless they've already searched or changed a filter.
     */
    fun applyDefault(f: Filters) {
        if (touched || f == _state.value.filters) return
        _state.update { it.copy(filters = f) }
        run(_state.value.query, immediate = true)
    }

    fun setQuery(q: String) {
        touched = true
        _state.update { it.copy(query = q) }
        run(q, immediate = false)
    }

    /** New filters: search again at once (the pickers apply each change as it's made). */
    fun setFilters(f: Filters) {
        touched = true
        _state.update { it.copy(filters = f) }
        run(_state.value.query, immediate = true)
    }

    private fun run(q: String, immediate: Boolean) {
        job?.cancel()
        job = viewModelScope.launch {
            if (!immediate) delay(400)
            _state.update { it.copy(loading = true) }
            runCatching { api.search(q.trim(), _state.value.filters, page = 1) }
                .onSuccess { r ->
                    _state.update { it.copy(results = r.results, total = r.total, page = 1, facets = r.facets, loading = false) }
                }
                .onFailure { e -> _state.update { it.copy(loading = false, message = e.message) } }
        }
    }

    /** The next page, when focus nears the end of what's loaded. */
    fun loadMore() {
        val s = _state.value
        if (s.loading || s.results.size >= s.total) return
        _state.update { it.copy(loading = true) }
        job = viewModelScope.launch {
            runCatching { api.search(s.query.trim(), s.filters, page = s.page + 1) }
                .onSuccess { r ->
                    _state.update { it.copy(results = it.results + r.results.filter { c -> it.results.none { o -> o.key == c.key } }, page = s.page + 1, loading = false) }
                }
                .onFailure { e -> _state.update { it.copy(loading = false, message = e.message) } }
        }
    }

    /** Adds [card] to [list], or takes it out if it's already there. */
    fun toggle(list: WatchList, card: Card) {
        val inList = card.key in list.items
        viewModelScope.launch {
            runCatching { if (inList) api.removeFromList(list.id, card) else api.addToList(list.id, card) }
                .onSuccess { lists ->
                    _state.update {
                        it.copy(lists = lists, message = if (inList) "Removed from ${list.name}." else "Added to ${list.name}.")
                    }
                }
                .onFailure { e -> _state.update { it.copy(message = e.message) } }
        }
    }

    fun say(message: String?) = _state.update { it.copy(message = message) }
    fun messageShown() = _state.update { it.copy(message = null) }
}

/** Search the catalog; OK on a result opens options to watch it or save it to a list. */
@Composable
fun SearchScreen(vm: SearchViewModel, contentFocus: FocusRequester, onOpen: (Card) -> Unit) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    var picker by remember { mutableStateOf<FilterPicker?>(null) }
    val firstResult = remember { FocusRequester() }
    val firstChip = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }

    LaunchedEffect(state.message) {
        state.message?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show(); vm.messageShown() }
    }

    // The title last selected: coming back into Home (OK or Right from the
    // menu) returns to it, not to the search box, whose keyboard is a pain
    // to close with a remote. The first title until one is picked.
    var lastFocused by remember { mutableStateOf(0) }
    // The For you row keeps its own horizontal scroll, and the card the
    // remote last landed on: coming back up from the results returns there.
    val forYouState = rememberLazyListState()
    var forYouFocused by remember { mutableStateOf(0) }
    // Up and Down go to the title straight above or below. Left to Compose,
    // a row that isn't on screen yet has only its first title laid out, so
    // Down always landed on that one. So: scroll it into view first if
    // needed, then focus the title in the same column.
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    // Back to the top, as on Live TV: BACK while scrolled down the results
    // jumps to the first title (a second BACK leaves Ember, as before).
    val scrolledDown by remember { derivedStateOf { grid.firstVisibleItemIndex > 0 } }
    BackHandler(enabled = scrolledDown && picker == null) {
        lastFocused = 0
        scope.launch {
            grid.scrollToItem(0)
            repeat(10) {
                withFrameNanos { }
                if (runCatching { firstResult.requestFocus() }.isSuccess) return@launch
            }
        }
    }
    val requesters = remember { HashMap<String, FocusRequester>() }
    // Browsing Home (no text search): filters narrow the results below, but
    // the personal strip stays on screen. Typing a search hides it.
    val showForYou = state.query.isBlank() && state.forYou.isNotEmpty()
    // Full-width items before the results (the For you strip, then the
    // results label), so the grid's own indices are offset by them.
    val headers = if (showForYou) 2 else 1
    val resultsLabel = when {
        state.loading && state.results.isEmpty() -> "Searching…"
        state.query.isBlank() && state.filters.count == 0 && state.filters.sort == null -> "Most popular"
        state.total == 1 -> "1 title"
        else -> "%,d titles".format(state.total)
    }
    // Down from the For you strip: bring the first result into view and focus
    // it once it exists. This used to be a custom focus target pointing at
    // firstResult; while results were loading or empty (or the first row
    // wasn't composed) that target wasn't attached, and pressing Down threw.
    fun focusFirstResult(): Boolean {
        if (state.results.isEmpty()) return true
        scope.launch {
            repeat(10) {
                withFrameNanos { }
                if (runCatching { firstResult.requestFocus() }.isSuccess) return@launch
            }
            // Not composed yet (the For you strip fills the viewport): bring
            // it in, then focus it once it's there.
            grid.scrollToItem(headers)
            repeat(10) {
                withFrameNanos { }
                if (runCatching { firstResult.requestFocus() }.isSuccess) return@launch
            }
        }
        return true
    }
    fun focusForYou(): Boolean {
        scope.launch {
            grid.scrollToItem(0)
            repeat(10) {
                withFrameNanos { }
                if (runCatching { contentFocus.requestFocus() }.isSuccess) return@launch
            }
            // The row kept its horizontal place but the chosen card may have
            // been recycled while the grid was scrolled down: bring it back.
            forYouState.scrollToItem(forYouFocused.coerceAtMost(state.forYou.size - 1).coerceAtLeast(0))
            repeat(10) {
                withFrameNanos { }
                if (runCatching { contentFocus.requestFocus() }.isSuccess) return@launch
            }
        }
        return true
    }
    fun moveVertically(from: Int, down: Boolean): Boolean {
        val info = grid.layoutInfo
        val here = info.visibleItemsInfo.firstOrNull { it.index == from + headers }
            ?: return false
        val columns = info.visibleItemsInfo.count { it.row == here.row }
            .coerceAtLeast(info.visibleItemsInfo.count { it.row == info.visibleItemsInfo.first().row })
        val target = if (down) {
            // A shorter last row: its last title, if this column has none.
            if (from + columns < state.results.size) from + columns
            else if ((state.results.size - 1) / columns > from / columns) state.results.size - 1
            else return true  // the last row: stay
        } else {
            from - columns
        }
        if (target < 0) {
            // The top row: up to the "For you" strip when it's there,
            // otherwise to the filters, as before. The strip is a header in
            // this same list, so scroll it into view before focusing.
            if (showForYou) return focusForYou()
            return false
        }
        val key = state.results[target].key
        scope.launch {
            if (info.visibleItemsInfo.none { it.index == target }) {
                val step = here.size.height + info.mainAxisItemSpacing
                grid.scrollBy(if (down) step.toFloat() else -step.toFloat())
                withFrameNanos { }
            }
            // Focusing it scrolls the rest of it into view.
            runCatching { requesters[key]?.requestFocus() }
        }
        return true
    }
    Column(
        Modifier.fillMaxSize().padding(start = 32.dp, end = 40.dp, top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Home", style = EmberType.headlineXl, color = Ember.onSurface)
        EmberTextField(
            value = state.query,
            onValueChange = vm::setQuery,
            placeholder = "Titles or cast, e.g. dune, denzel",
            imeAction = ImeAction.Search,
            modifier = Modifier.fillMaxWidth()
                .focusRequester(searchFocus)
                // DOWN goes to the first chip, not whichever is below the middle of the box.
                .focusProperties { down = firstChip },
        )
        FilterBar(state.filters, hasQuery = state.query.isNotBlank(), firstChip = firstChip, searchFocus = searchFocus, onOpen = { picker = it }, onChange = vm::setFilters)
        Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(124.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 24.dp),
            state = grid,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (showForYou) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionLabel("For you", icon = Icons.RATING)
                        LazyRow(
                            state = forYouState,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(start = 4.dp, end = 4.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            itemsIndexed(state.forYou, key = { _, c -> c.key }) { i, card ->
                                val selectedForYou = i == forYouFocused.coerceAtMost(state.forYou.size - 1)
                                TitleCard(
                                    card,
                                    onClick = { onOpen(card) },
                                    modifier = Modifier
                                        .width(96.dp)
                                        .focusProperties { up = firstChip }
                                        .onPreviewKeyEvent { e ->
                                            e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown && focusFirstResult()
                                        }
                                        .then(if (selectedForYou) Modifier.focusRequester(contentFocus) else Modifier)
                                        .onFocusChanged { if (it.isFocused) forYouFocused = i },
                                )
                            }
                        }
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                SectionLabel(resultsLabel, icon = Icons.SEARCH)
            }
            itemsIndexed(state.results, key = { _, c -> c.key }) { i, card ->
                val requester = remember(card.key) { FocusRequester().also { requesters[card.key] = it } }
                TitleCard(card, onClick = { onOpen(card) }, showRt = state.filters.sort == "rt", modifier = Modifier
                    .onPreviewKeyEvent { e ->
                        e.type == KeyEventType.KeyDown && when (e.key) {
                            Key.DirectionDown -> moveVertically(i, down = true)
                            Key.DirectionUp -> moveVertically(i, down = false)
                            else -> false
                        }
                    }
                    .focusRequester(requester)
                    .then(if (i == 0) Modifier.focusRequester(firstResult) else Modifier)
                    .then(if (!showForYou && i == lastFocused.coerceAtMost(state.results.size - 1)) Modifier.focusRequester(contentFocus) else Modifier)
                    .onFocusChanged { if (it.isFocused) lastFocused = i })
                // Near the end of what's loaded: fetch the next page.
                if (i >= state.results.size - 12) LaunchedEffect(state.results.size) { vm.loadMore() }
            }
        }
        if (scrolledDown) TopPill(Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 12.dp))
        }
    }

    picker?.let { p ->
        FilterPickerDialog(p, state.filters, state.query.isNotBlank(), state.facets, onChange = vm::setFilters, onDismiss = { picker = null })
    }

}
