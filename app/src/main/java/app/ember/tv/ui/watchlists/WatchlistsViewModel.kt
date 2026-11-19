package app.ember.tv.ui.watchlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ember.tv.data.Api
import app.ember.tv.data.Card
import app.ember.tv.data.TitleDetail
import app.ember.tv.data.WatchList
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WatchlistsState(
    val loading: Boolean = true,
    val error: String? = null,
    val lists: List<WatchList> = emptyList(),
    val activeId: Int? = null,
    val titles: List<Card> = emptyList(),
    val titlesLoading: Boolean = false,
    /** The list whose titles have come back (or failed to): until it's the
     *  active one, an empty `titles` means "not here yet", not "empty". */
    val titlesFor: Int? = null,
    /** The title shown in the spotlight: the last one focused in the rail. */
    val spotlight: Card? = null,
    val detail: TitleDetail? = null,
    val message: String? = null,
) {
    val active: WatchList? get() = lists.firstOrNull { it.id == activeId }
    val totalTitles: Int get() = lists.sumOf { it.items.size }
}

class WatchlistsViewModel(private val api: Api) : ViewModel() {
    private val _state = MutableStateFlow(WatchlistsState())
    val state: StateFlow<WatchlistsState> = _state

    private var titlesJob: Job? = null
    private var detailJob: Job? = null
    private val details = mutableMapOf<String, TitleDetail>()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = it.lists.isEmpty(), error = null) }
            runCatching { api.lists() }
                .onSuccess { lists ->
                    val keep = _state.value.activeId?.takeIf { id -> lists.any { it.id == id } }
                    _state.update { it.copy(loading = false, lists = lists) }
                    select(keep ?: lists.firstOrNull()?.id, force = true)
                }
                .onFailure { e -> _state.update { it.copy(loading = false, error = e.message ?: "Couldn't load your lists.") } }
        }
    }

    fun select(listId: Int?, force: Boolean = false) {
        if (listId == null) {
            _state.update { it.copy(activeId = null, titles = emptyList(), spotlight = null, detail = null) }
            return
        }
        if (!force && listId == _state.value.activeId) return
        _state.update { it.copy(activeId = listId, titlesLoading = true) }
        titlesJob?.cancel()
        titlesJob = viewModelScope.launch {
            runCatching { api.listTitles(listId) }
                .onSuccess { titles ->
                    val keep = _state.value.spotlight?.takeIf { s -> titles.any { it.key == s.key } }
                    _state.update { it.copy(titles = titles, titlesLoading = false, titlesFor = listId) }
                    focus(keep ?: titles.firstOrNull())
                }
                .onFailure { e -> _state.update { it.copy(titlesLoading = false, titlesFor = listId, message = e.message) } }
        }
    }

    /** Called as focus moves along the rail; details load after a short pause. */
    fun focus(card: Card?) {
        if (card?.key == _state.value.spotlight?.key && _state.value.detail != null) return
        _state.update { it.copy(spotlight = card, detail = card?.let { c -> details[c.key] }) }
        detailJob?.cancel()
        if (card == null || details.containsKey(card.key)) return
        detailJob = viewModelScope.launch {
            delay(250)
            runCatching { api.detail(card) }.onSuccess { d ->
                details[card.key] = d
                if (_state.value.spotlight?.key == card.key) _state.update { it.copy(detail = d) }
            }
        }
    }

    fun createList(name: String) {
        viewModelScope.launch {
            runCatching { api.createList(name.trim()) }
                .onSuccess { list ->
                    _state.update { it.copy(lists = it.lists + list, message = "Made \"${list.name}\".") }
                    select(list.id)
                }
                .onFailure { e -> say(e.message) }
        }
    }

    fun renameActive(name: String) {
        val id = _state.value.activeId ?: return
        viewModelScope.launch {
            runCatching { api.renameList(id, name.trim()) }
                .onSuccess { lists -> _state.update { it.copy(lists = lists) } }
                .onFailure { e -> say(e.message) }
        }
    }

    fun deleteActive() {
        val active = _state.value.active ?: return
        viewModelScope.launch {
            runCatching { api.deleteList(active.id) }
                .onSuccess { lists ->
                    _state.update { it.copy(lists = lists, message = "Deleted \"${active.name}\".") }
                    select(lists.firstOrNull()?.id, force = true)
                }
                .onFailure { e -> say(e.message) }
        }
    }

    fun remove(card: Card) {
        val id = _state.value.activeId ?: return
        viewModelScope.launch {
            runCatching { api.removeFromList(id, card) }
                .onSuccess { lists ->
                    val titles = _state.value.titles
                    val at = titles.indexOfFirst { it.key == card.key }
                    val left = titles.filterNot { it.key == card.key }
                    _state.update { it.copy(lists = lists, titles = left, message = "Removed \"${card.title}\".") }
                    focus(left.getOrNull(at.coerceAtMost(left.lastIndex)))
                }
                .onFailure { e -> say(e.message) }
        }
    }

    fun say(message: String?) = _state.update { it.copy(message = message) }
    fun messageShown() = _state.update { it.copy(message = null) }
}
