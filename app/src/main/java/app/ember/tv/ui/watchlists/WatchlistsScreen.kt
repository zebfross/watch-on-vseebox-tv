package app.ember.tv.ui.watchlists

import kotlinx.coroutines.launch
import androidx.activity.compose.BackHandler
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.ember.tv.data.Api
import app.ember.tv.data.Card
import app.ember.tv.data.TitleDetail
import app.ember.tv.data.WatchList
import app.ember.tv.data.WatchedEpisodes
import app.ember.tv.launch.EpisodeLaunch
import app.ember.tv.launch.UltraAutopilot
import app.ember.tv.ui.WatchApp
import app.ember.tv.ui.components.ButtonKind
import app.ember.tv.ui.components.Chip
import app.ember.tv.ui.components.ConfirmDialog
import app.ember.tv.ui.components.Dot
import app.ember.tv.ui.components.EmberButton
import app.ember.tv.ui.components.EmberDialog
import app.ember.tv.ui.components.EmberSurface
import app.ember.tv.ui.components.Icon
import app.ember.tv.ui.components.Icons
import app.ember.tv.ui.components.Kbd
import app.ember.tv.ui.components.Poster
import app.ember.tv.ui.components.Rounded
import app.ember.tv.ui.components.ScoreBadges
import app.ember.tv.ui.components.SectionLabel
import app.ember.tv.ui.components.TextInputDialog
import app.ember.tv.ui.components.TitleCard
import app.ember.tv.ui.components.TopPill
import app.ember.tv.ui.components.metaLine
import app.ember.tv.ui.components.runtimeText
import app.ember.tv.ui.theme.Ember
import app.ember.tv.ui.theme.EmberType
import app.ember.tv.ui.watch
import app.ember.tv.ui.watchApps
import app.ember.tv.ui.missingApps
import coil.compose.AsyncImage
import kotlin.math.roundToInt

private sealed interface Prompt {
    data object NewList : Prompt
    data object Manage : Prompt
    data object Rename : Prompt
    data object DeleteList : Prompt
    data class Remove(val card: Card) : Prompt
}

/** Watchlists & My Lists: switch lists, see what's in one, and watch from it. */
@Composable
fun WatchlistsScreen(vm: WatchlistsViewModel, api: Api, onAddTitles: () -> Unit, contentFocus: FocusRequester, onOpen: (Card) -> Unit) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var prompt by remember { mutableStateOf<Prompt?>(null) }

    LaunchedEffect(state.message) {
        state.message?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show(); vm.messageShown() }
    }

    Box(Modifier.fillMaxSize()) {
        Backdrop(state.spotlight)
        when {
            state.loading -> Centered("Loading your lists…")
            state.error != null -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(state.error!!, style = EmberType.bodyMd, color = Ember.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                EmberButton("Try again", vm::refresh, Modifier.focusRequester(contentFocus), kind = ButtonKind.Primary)
            }
            else -> Content(
                state = state,
                contentFocus = contentFocus,
                onSelectList = vm::select,
                onFocusTitle = vm::focus,
                onWatch = { card, app ->
                    // A show resumes at the episode after the last one started,
                    // as its title page's Watch button does.
                    scope.launch {
                        val seasons =
                            if (card.isShow) runCatching { api.episodes(card) }.getOrDefault(emptyList())
                            else emptyList()
                        val watched =
                            if (card.isShow) WatchedEpisodes.load(context, api, card, signedIn = true)
                            else emptyMap()
                        val pair = WatchedEpisodes.upNext(seasons, watched)
                        val season = pair?.let { (s, _) -> seasons.firstOrNull { it.number == s } }
                        val episode = pair?.let { (_, e) -> season?.episodes?.firstOrNull { it.episode == e } }
                        val launch =
                            if (app == WatchApp.HeatVod && season != null && episode != null && "heatvod" in season.sources)
                                EpisodeLaunch.of(season, episode)
                            else null
                        val ultra =
                            if (app == WatchApp.VodUltra && pair != null && season != null &&
                                season.sources.any { it != "heatvod" } && UltraAutopilot.isEnabled(context)
                            ) pair else null
                        if (season != null && episode != null) {
                            WatchedEpisodes.mark(context, api, card, season.number, episode.episode, signedIn = true)
                        }
                        watch(context, card, app, episode = launch, ultraEpisode = ultra)?.let(vm::say)
                    }
                },
                onOpen = onOpen,
                onPrompt = { prompt = it },
                onAddTitles = onAddTitles,
            )
        }
    }

    when (val p = prompt) {
        Prompt.NewList -> TextInputDialog(
            title = "New list", placeholder = "Name, e.g. Weekend movie night", confirm = "Create",
            onConfirm = { vm.createList(it); prompt = null }, onDismiss = { prompt = null },
        )
        Prompt.Manage -> state.active?.let { list ->
            EmberDialog(list.name, onDismiss = { prompt = null }) {
                val first = remember { FocusRequester() }
                Text("${list.items.size} titles", style = EmberType.bodyMd, color = Ember.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    EmberButton("Rename", { prompt = Prompt.Rename }, Modifier.focusRequester(first), icon = Icons.RENAME)
                    EmberButton("Delete list", { prompt = Prompt.DeleteList }, icon = Icons.DELETE, kind = ButtonKind.Danger)
                }
                Text(
                    "Lists are sorted with the newest additions first.",
                    style = EmberType.bodySm, color = Ember.outline,
                )
                LaunchedEffect(Unit) { first.requestFocus() }
            }
        }
        Prompt.Rename -> TextInputDialog(
            title = "Rename list", initial = state.active?.name.orEmpty(), placeholder = "List name", confirm = "Save",
            onConfirm = { vm.renameActive(it); prompt = null }, onDismiss = { prompt = null },
        )
        Prompt.DeleteList -> ConfirmDialog(
            title = "Delete \"${state.active?.name}\"?",
            body = "The list and its ${state.active?.items?.size ?: 0} titles go for good. The titles stay in the catalog.",
            confirm = "Delete", onConfirm = { vm.deleteActive(); prompt = null }, onDismiss = { prompt = null },
        )
        is Prompt.Remove -> ConfirmDialog(
            title = "Remove \"${p.card.title}\"?",
            body = "From ${state.active?.name}.",
            confirm = "Remove", onConfirm = { vm.remove(p.card); prompt = null }, onDismiss = { prompt = null },
        )
        null -> {}
    }
}

@Composable
private fun Content(
    state: WatchlistsState,
    contentFocus: FocusRequester,
    onSelectList: (Int) -> Unit,
    onFocusTitle: (Card) -> Unit,
    onWatch: (Card, WatchApp) -> Unit,
    onOpen: (Card) -> Unit,
    onPrompt: (Prompt) -> Unit,
    onAddTitles: () -> Unit,
) {
    // The page scrolls; moving focus keeps the focused item on screen (the
    // default). It used to jump between two fixed scroll positions and
    // scroll each card into view itself, which fought the default and
    // sometimes threw the page back to the top.
    val scroll = rememberScrollState()
    // Back to the top, as on Home and Live TV: BACK while scrolled down the
    // page jumps to the first title (a second BACK goes Home, as before).
    val firstTitle = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val scrolledDown by remember { derivedStateOf { scroll.value > 400 } }
    BackHandler(enabled = scrolledDown) {
        scope.launch {
            scroll.scrollTo(0)
            repeat(10) {
                withFrameNanos { }
                if (runCatching { firstTitle.requestFocus() }.isSuccess) return@launch
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 32.dp, end = 40.dp, top = 24.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Header(state, onNewList = { onPrompt(Prompt.NewList) }, onManage = { onPrompt(Prompt.Manage) })
            ListSwitcher(state.lists, state.activeId, contentFocus, onSelectList, onNewList = { onPrompt(Prompt.NewList) })
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val spot = state.spotlight
            if (spot != null) {
                Spotlight(
                    card = spot,
                    detail = state.detail,
                    rank = state.titles.indexOfFirst { it.key == spot.key } + 1,
                    onWatch = { app -> onWatch(spot, app) },
                    onRemove = { onPrompt(Prompt.Remove(spot)) },
                )
            }
            TitlesRail(state, onFocusTitle, onWatch = onOpen, onRemove = { onPrompt(Prompt.Remove(it)) }, onAddTitles = onAddTitles, firstTitle = firstTitle)
        }
    }
    if (scrolledDown) TopPill(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 24.dp))
    }
}

@Composable
private fun Header(state: WatchlistsState, onNewList: () -> Unit, onManage: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Dot()
                Text("YOUR LIBRARY", style = EmberType.labelSm, color = Ember.primary)
                Text(
                    "${plural(state.lists.size, "list")} • ${plural(state.totalTitles, "title")}",
                    style = EmberType.labelSm, color = Ember.onSurfaceVariant,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Ember.surfaceHigh.copy(alpha = 0.8f)).padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            Text("Watchlists & My Lists", style = EmberType.headlineXl, color = Ember.onSurface)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            EmberButton("New list", onNewList, icon = Icons.ADD)
            EmberButton("Manage list", onManage, icon = Icons.SETTINGS)
        }
    }
}

@Composable
private fun ListSwitcher(
    lists: List<WatchList>,
    activeId: Int?,
    contentFocus: FocusRequester,
    onSelect: (Int) -> Unit,
    onNewList: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionLabel("Switch list", icon = Icons.LIBRARY)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 6.dp, horizontal = 6.dp),
        ) {
            items(lists, key = { it.id }) { list ->
                val active = list.id == activeId
                EmberSurface(
                    onClick = { onSelect(list.id) },
                    modifier = if (active) Modifier.focusRequester(contentFocus) else Modifier,
                    color = if (active) Ember.primaryContainer else Ember.surfaceContainer.copy(alpha = 0.85f),
                    focusedColor = if (active) Ember.primary else Ember.surfaceHigh,
                ) {
                    val fg = if (active) Ember.onPrimary else Ember.onSurface
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(if (active) Icons.LIST_ACTIVE else Icons.LIST, size = 20.dp, tint = if (active) Ember.onPrimary else Ember.outline)
                        Column {
                            Text(list.name, style = EmberType.titleMd, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
                            Text(
                                plural(list.items.size, "title") + if (active) " • Showing" else "",
                                style = EmberType.labelSm, color = if (active) Ember.onPrimaryContainer else Ember.outline,
                            )
                        }
                    }
                }
            }
            item {
                EmberSurface(onClick = onNewList, color = Ember.surfaceLow.copy(alpha = 0.6f)) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 17.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.NEW_LIST, size = 18.dp, tint = Ember.onSurfaceVariant)
                        Text("New", style = EmberType.titleMd, color = Ember.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun Spotlight(card: Card, detail: TitleDetail?, rank: Int, onWatch: (WatchApp) -> Unit, onRemove: () -> Unit) {
    Box(
        // No drop shadow (costly on box GPUs): a hairline border instead.
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .border(1.dp, Ember.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
            .background(Brush.horizontalGradient(listOf(Ember.surfaceLow, Ember.surfaceContainer, Ember.surfaceLow)))
            // The design's cyan glow behind the focused poster.
            .background(Brush.radialGradient(listOf(Ember.primary.copy(alpha = 0.16f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(120f, 80f), radius = 420f))
            .padding(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(96.dp).aspectRatio(2f / 3f)
                    .clip(Rounded).border(2.dp, Ember.primary, Rounded),
            ) {
                Poster(card, 342, Modifier.fillMaxSize())
                if (rank > 0) {
                    Text(
                        "#$rank",
                        style = EmberType.metric, color = Ember.surfaceLowest,
                        modifier = Modifier.padding(6.dp).clip(RoundedCornerShape(4.dp)).background(Ember.primary).padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Chip(if (card.isShow) "Series" else "Movie", color = Ember.primary)
                    card.quality?.let { Chip(it) }
                    detail?.rated?.let { Chip(it) }
                    val meta = listOfNotNull(metaLine(card).ifEmpty { null }, card.genres.take(2).joinToString(" / ").ifEmpty { null })
                    Text(meta.joinToString("  •  "), style = EmberType.bodySm, color = Ember.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(card.title, style = EmberType.headlineLg, color = Ember.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val overview = detail?.overview ?: detail?.blurb
                Text(
                    overview ?: if (detail == null) " " else "No synopsis yet.",
                    style = EmberType.bodySm.copy(fontSize = androidx.compose.ui.unit.TextUnit(13f, androidx.compose.ui.unit.TextUnitType.Sp), lineHeight = androidx.compose.ui.unit.TextUnit(18f, androidx.compose.ui.unit.TextUnitType.Sp)),
                    color = Ember.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.height(36.dp),
                )
                // The same height whatever the title, so the titles below don't
                // move as focus does: with or without scores, and before its
                // details load (no Watch buttons yet). The Watch buttons are
                // all one size (one app's used to be bigger).
                Box(Modifier.height(20.dp), contentAlignment = Alignment.CenterStart) { ScoreBadges(card) }
                val context = androidx.compose.ui.platform.LocalContext.current
                val apps = watchApps(detail, context)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp).height(40.dp)) {
                    apps.forEachIndexed { i, (app, quality) ->
                        EmberButton(
                            label = (if (i == 0 && apps.size == 1) "Watch on " else "") + app.label + (quality?.let { " · $it" } ?: ""),
                            onClick = { onWatch(app) },
                            icon = if (i == 0) Icons.PLAY else Icons.OPEN,
                            kind = if (i == 0) ButtonKind.Primary else ButtonKind.Secondary,
                        )
                    }
                    if (detail != null && apps.isEmpty()) {
                        Text(
                            missingApps(detail, context)?.let { "In $it, which isn't on this box." }
                                ?: "Not in Heat VOD or VOD Ultra right now.",
                            style = EmberType.bodySm, color = Ember.outline,
                        )
                    }
                    EmberButton("Remove", onRemove, icon = Icons.REMOVE, kind = ButtonKind.Danger)
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TitlesRail(
    state: WatchlistsState,
    onFocus: (Card) -> Unit,
    onWatch: (Card) -> Unit,
    onRemove: (Card) -> Unit,
    onAddTitles: () -> Unit,
    /** The first title's focus: where BACK lands after jumping to the top. */
    firstTitle: FocusRequester,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                Text(state.active?.name ?: "Titles", style = EmberType.headlineSm, color = Ember.onSurface)
                Text("(${plural(state.titles.size, "title")})", style = EmberType.labelMd, color = Ember.onSurfaceVariant)
            }
            if (state.titles.isNotEmpty()) Stats(state.titles)
        }
        // Loading, not "This list is empty", until this list's titles have
        // come back (before they're even asked for, too: just after the
        // lists arrive).
        if (state.titles.isEmpty() && (state.titlesLoading || state.titlesFor != state.activeId)) {
            Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                Text("Loading…", style = EmberType.bodyMd, color = Ember.onSurfaceVariant)
            }
            return@Column
        }
        // A grid: as many columns as fit, wrapping onto new rows (it was one
        // long row to scroll through). Plain rows, not a lazy grid: the page
        // itself scrolls, and lists are small. Up/Down move between rows; the
        // page scrolls to keep the focused card in view.
        BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 7.dp, horizontal = 4.dp)) {
            val cardWidth = 102.dp
            val gap = 14.dp
            val columns = maxOf(1, ((maxWidth + gap) / (cardWidth + gap)).toInt())
            // The titles, then the "Add title" card in the next free cell.
            val cells: List<Card?> = state.titles + listOf(null)
            val rows = cells.chunked(columns)
            // Built a few rows at a time: a 158-title list built every card
            // and poster at once (3 s to open on a box). More rows are added
            // as focus nears the last one built.
            var shown by remember(state.activeId) { mutableStateOf(3) }
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                rows.take(shown).forEachIndexed { row, rowCells ->
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        rowCells.forEachIndexed { col, card ->
                            if (card == null) {
                                AddTitleCard(onAddTitles, empty = state.titles.isEmpty())
                            } else {
                                val i = row * columns + col
                                key(card.key) {
                                    var focused by remember { mutableStateOf(false) }
                                    TitleCard(
                                        card = card,
                                        badge = "#${i + 1}",
                                        focused = focused,
                                        onClick = { onWatch(card) },
                                        onLongClick = { onRemove(card) },
                                        modifier = Modifier
                                            .width(cardWidth)
                                            .then(if (i == 0) Modifier.focusRequester(firstTitle) else Modifier)
                                            .onFocusChanged {
                                                focused = it.isFocused
                                                if (it.isFocused) {
                                                    onFocus(card)
                                                    if (row >= shown - 2) shown = minOf(rows.size, shown + 3)
                                                }
                                            },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddTitleCard(onClick: () -> Unit, empty: Boolean) {
    EmberSurface(onClick = onClick, modifier = Modifier.width(if (empty) 260.dp else 102.dp).height(198.dp), color = Ember.surfaceLow.copy(alpha = 0.8f)) {
        Column(
            Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Ember.surfaceHigh), contentAlignment = Alignment.Center) {
                Icon(Icons.SEARCH, size = 24.dp, tint = Ember.primary)
            }
            Spacer(Modifier.height(10.dp))
            Text("Add titles", style = EmberType.headlineSm, color = Ember.onSurface)
            Text(
                if (empty) "This list is empty. Search the catalog to add something." else "Search the catalog",
                style = EmberType.bodySm, color = Ember.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

/** The design's stats strip, as one line: runtime, average scores, picture quality. */
@Composable
private fun Stats(titles: List<Card>) {
    val movies = titles.filterNot { it.isShow }
    val runtime = movies.mapNotNull { it.runtime }.sum()
    val imdb = titles.mapNotNull { it.imdb }.takeIf { it.isNotEmpty() }?.average()
    val rt = titles.mapNotNull { it.rt }.takeIf { it.isNotEmpty() }?.average()
    val hd = titles.count { it.quality in setOf("4K", "1080p", "HD") }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        if (runtime > 0) Stat(Icons.TIMER, Ember.primary, "${runtime / 60}h ${runtime % 60}m of film")
        if (imdb != null || rt != null) Stat(
            Icons.RATING, Ember.tertiary,
            listOfNotNull(imdb?.let { "%.1f IMDb".format(it) }, rt?.let { "${it.roundToInt()}% RT" }).joinToString(" · ") + " avg",
        )
        Stat(Icons.TV, Ember.secondary, "$hd of ${titles.size} in HD+")
    }
}

@Composable
private fun Stat(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Icon(icon, size = 15.dp, tint = tint)
        Text(text, style = EmberType.labelMd, color = Ember.onSurfaceVariant)
    }
}

/** The focused title's poster, blurred and faded behind everything. */
@Composable
private fun Backdrop(card: Card?) {
    if (card == null) return
    Box(Modifier.fillMaxSize()) {
        app.ember.tv.ui.components.SoftPoster(card, alpha = 0.30f)
        // One fade over it (was two full-screen layers): to the page colour at
        // the left and bottom, the poster showing at the top right.
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(
            listOf(Color.Transparent, Ember.surfaceLowest.copy(alpha = 0.85f), Ember.surfaceLowest),
            start = androidx.compose.ui.geometry.Offset(Float.POSITIVE_INFINITY, 0f),
            end = androidx.compose.ui.geometry.Offset(0f, Float.POSITIVE_INFINITY),
        )))
    }
}

@Composable
private fun Centered(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = EmberType.bodyMd, color = Ember.onSurfaceVariant)
    }
}

fun plural(n: Int, word: String) = "$n $word" + if (n == 1) "" else "s"
