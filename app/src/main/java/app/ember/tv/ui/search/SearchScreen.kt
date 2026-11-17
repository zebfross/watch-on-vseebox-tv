package app.ember.tv.ui.search

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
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
    val message: String? = null,
)

class SearchViewModel(private val api: Api) : ViewModel() {
    private val _state = MutableStateFlow(SearchState())
    val state: StateFlow<SearchState> = _state
    private var job: Job? = null

    init {
        // An empty search shows what's trending, so the screen is never blank.
        run("", immediate = true)
        loadLists()
    }

    fun loadLists() {
        viewModelScope.launch { runCatching { api.lists() }.onSuccess { l -> _state.update { it.copy(lists = l) } } }
    }

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        run(q, immediate = false)
    }

    /** New filters: search again at once (the pickers apply each change as it's made). */
    fun setFilters(f: Filters) {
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
fun SearchScreen(vm: SearchViewModel, contentFocus: FocusRequester) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    var picked by remember { mutableStateOf<Card?>(null) }
    var picker by remember { mutableStateOf<FilterPicker?>(null) }
    val firstResult = remember { FocusRequester() }
    val firstChip = remember { FocusRequester() }

    LaunchedEffect(state.message) {
        state.message?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show(); vm.messageShown() }
    }

    Column(Modifier.fillMaxSize().padding(start = 32.dp, end = 40.dp, top = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Search", style = EmberType.headlineXl, color = Ember.onSurface)
        EmberTextField(
            value = state.query,
            onValueChange = vm::setQuery,
            placeholder = "Titles or cast, e.g. dune, denzel",
            imeAction = ImeAction.Search,
            modifier = Modifier.fillMaxWidth().focusRequester(contentFocus)
                // DOWN goes to the first result, not whichever is below the middle of the box.
                .focusProperties { down = firstChip },
        )
        FilterBar(state.filters, hasQuery = state.query.isNotBlank(), firstChip = firstChip, onOpen = { picker = it }, onChange = vm::setFilters)
        SectionLabel(
            when {
                state.loading && state.results.isEmpty() -> "Searching…"
                state.query.isBlank() && state.filters.count == 0 && state.filters.sort == null -> "Trending now"
                state.total == 1 -> "1 title"
                else -> "%,d titles".format(state.total)
            },
            icon = Icons.SEARCH,
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(124.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(state.results, key = { _, c -> c.key }) { i, card ->
                TitleCard(card, onClick = { picked = card }, modifier = if (i == 0) Modifier.focusRequester(firstResult) else Modifier)
                // Near the end of what's loaded: fetch the next page.
                if (i >= state.results.size - 12) LaunchedEffect(state.results.size) { vm.loadMore() }
            }
        }
    }

    picker?.let { p ->
        FilterPickerDialog(p, state.filters, state.query.isNotBlank(), state.facets, onChange = vm::setFilters, onDismiss = { picker = null })
    }

    picked?.let { card ->
        TitleOptions(
            card = card,
            lists = state.lists,
            onToggle = { vm.toggle(it, card) },
            onWatch = { watch(context, card, WatchApp.HeatVod)?.let(vm::say); picked = null },
            onDismiss = { picked = null },
        )
    }
}

/** Watch a title, or tick the lists it should be in. */
@Composable
fun TitleOptions(card: Card, lists: List<WatchList>, onToggle: (WatchList) -> Unit, onWatch: () -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    EmberDialog(card.title, onDismiss) {
        Text(metaLine(card), style = EmberType.bodyMd, color = Ember.onSurfaceVariant)
        EmberButton("Watch on Heat VOD", onWatch, Modifier.focusRequester(first), icon = Icons.PLAY, kind = ButtonKind.Primary)
        SectionLabel("Save to a list", icon = Icons.SAVE)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            lists.forEach { list ->
                val inList = card.key in list.items
                EmberSurface(onClick = { onToggle(list) }, modifier = Modifier.fillMaxWidth(), scale = 1.02f) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(if (inList) Ember.primary else Ember.surfaceHighest),
                            contentAlignment = Alignment.Center,
                        ) { if (inList) Text("✓", style = EmberType.labelMd, color = Ember.onPrimary) }
                        Text(list.name, style = EmberType.titleMd, color = Ember.onSurface, modifier = Modifier.weight(1f))
                        Text("${list.items.size}", style = EmberType.labelMd, color = Ember.outline)
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { first.requestFocus() }
}
