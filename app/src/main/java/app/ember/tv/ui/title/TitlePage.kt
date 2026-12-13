package app.ember.tv.ui.title

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.composed
import androidx.compose.foundation.focusable
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import app.ember.tv.data.Api
import app.ember.tv.data.Card
import app.ember.tv.data.Season
import app.ember.tv.data.Watched
import app.ember.tv.data.WatchedEpisodes
import app.ember.tv.data.Services
import app.ember.tv.data.TitleDetail
import app.ember.tv.data.WatchList
import app.ember.tv.data.languageName
import app.ember.tv.launch.EpisodeLaunch
import app.ember.tv.launch.UltraAutopilot
import app.ember.tv.ui.WatchApp
import app.ember.tv.ui.playTrailer
import app.ember.tv.ui.components.ButtonKind
import app.ember.tv.ui.components.Chip
import app.ember.tv.ui.components.EmberButton
import app.ember.tv.ui.components.EmberDialog
import app.ember.tv.ui.components.EmberSurface
import app.ember.tv.ui.components.Icon
import app.ember.tv.ui.components.Icons
import app.ember.tv.ui.components.Poster
import app.ember.tv.ui.components.Rounded
import app.ember.tv.ui.components.ScoreBadges
import app.ember.tv.ui.components.SectionLabel
import app.ember.tv.ui.components.runtimeText
import app.ember.tv.ui.theme.Ember
import app.ember.tv.ui.theme.EmberType
import app.ember.tv.ui.watch
import app.ember.tv.ui.watchApps
import app.ember.tv.ui.missingApps
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

/**
 * A title's own page, full screen: what it is, its scores and synopsis,
 * where to watch it, saving it to lists, and for shows the seasons and
 * episodes. Every way into Heat VOD or VOD Ultra from Ember's screens goes
 * through here. BACK closes it, back to where it was opened from.
 *
 * [onListsChanged]: after saving to or removing from a list, so the screen
 * underneath can show it.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun TitlePage(
    api: Api,
    card: Card,
    signedIn: Boolean,
    onSignIn: () -> Unit,
    onDismiss: () -> Unit,
    onListsChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val trailerFocus = remember { FocusRequester() }
    // The trailer playing in Ember's own player (TrailerPlayer), if any.
    var trailer by remember { mutableStateOf<String?>(null) }
    var detail by remember(card.key) { mutableStateOf<TitleDetail?>(null) }
    var seasons by remember(card.key) { mutableStateOf<List<Season>>(emptyList()) }
    // VOD Ultra episodes are played by the autopilot, when it's on.
    val ultraEpisodes = remember(card.key) { UltraAutopilot.isEnabled(context) }
    var lists by remember { mutableStateOf<List<WatchList>>(emptyList()) }
    // Their playback preferences (Settings → Playback, here or on the site):
    // what to start a title on, for plays started from this screen -- the site's
    // Play on TV sends the same things with the request.
    var prefAudio by remember { mutableStateOf("") }
    var prefSubtitle by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var seasonIndex by remember(card.key) { mutableStateOf(0) }
    // Episodes started before (data/WatchedEpisodes.kt): marked, and the
    // page opens on the season of the next one.
    var watched by remember(card.key) { mutableStateOf<Watched>(emptyMap()) }
    var watchedLoaded by remember(card.key) { mutableStateOf(false) }
    var seasonChosen by remember(card.key) { mutableStateOf(false) }
    val upNext = remember(seasons, watched) { WatchedEpisodes.upNext(seasons, watched) }
    val firstButton = remember { FocusRequester() }
    // Down from the last focusable thing must stop there: in this lazy list,
    // a Down with nothing below spun Ember into "isn't responding" (the list
    // kept looking further down while the focused button animated).
    val stopDown = Modifier.focusProperties { down = FocusRequester.Cancel }
    val endOfPage = if (seasons.isEmpty()) stopDown else Modifier

    // Lists only with an account; again after signing in from Save.
    LaunchedEffect(card.key, signedIn) {
        if (signedIn) runCatching { api.lists() }.onSuccess { lists = it } else lists = emptyList()
    }
    LaunchedEffect(card.key) {
        launch { runCatching { api.detail(card) }.onSuccess { detail = it } }
        if (card.isShow) launch { runCatching { api.episodes(card) }.onSuccess { seasons = it } }
    }
    LaunchedEffect(card.key, signedIn) {
        val me = if (signedIn) runCatching { api.me() }.getOrNull() else null
        prefAudio = me?.prefAudio.orEmpty()
        prefSubtitle = me?.prefSubtitle.orEmpty()
    }

    /**
     * Start [card] with their language and their subtitles.
     *
     * No server is chosen from here: Heat VOD opens on its own choice. The
     * site lists the servers it measured for anyone who wants to pick one
     * when sending a title from their phone.
     */
    fun start(app: WatchApp, launch: EpisodeLaunch? = null, ultra: Pair<Int, Int>? = null): String? =
        watch(
            context, card, app,
            episode = launch,
            ultraEpisode = ultra,
            audio = prefAudio.ifEmpty { null },
            subtitle = prefSubtitle.ifEmpty { null },
        )

    /**
     * The page's Watch buttons: for a show, the episode after the last one
     * started (upNext), not the show's page. The episode list below still
     * lets them pick another one. When there's no next episode, or Heat VOD
     * has no id for it yet, this is the old behavior: the show opens.
     */
    fun startShow(app: WatchApp): String? {
        val pair = upNext
        if (!card.isShow || pair == null) return start(app)
        val season = seasons.firstOrNull { it.number == pair.first }
        val episode = season?.episodes?.firstOrNull { it.episode == pair.second }
        if (season == null || episode == null) return start(app)
        // Pressing Watch on the show starts this episode: count it as watched
        // now, as an episode row's OK does, so the next visit resumes after it.
        WatchedEpisodes.mark(context, api, card, season.number, episode.episode, signedIn)
        watched = watched + ((season.number to episode.episode) to System.currentTimeMillis())
        return when {
            app == WatchApp.HeatVod && "heatvod" in season.sources ->
                start(app, EpisodeLaunch.of(season, episode))
            app == WatchApp.VodUltra && ultraEpisodes && season.sources.any { it != "heatvod" } ->
                start(app, ultra = pair)
            else -> start(app)
        }
    }
    LaunchedEffect(card.key, signedIn) {
        if (card.isShow) {
            watched = WatchedEpisodes.load(context, api, card, signedIn)
            watchedLoaded = true
        }
    }
    // Once both are in: the season of the next episode to watch (only the
    // first time, not when they've picked one themselves).
    LaunchedEffect(seasons, watchedLoaded) {
        if (seasonChosen || seasons.isEmpty() || !watchedLoaded) return@LaunchedEffect
        seasonChosen = true
        upNext?.let { (s, _) -> seasons.indexOfFirst { it.number == s }.takeIf { it >= 0 }?.let { seasonIndex = it } }
    }

    fun say(text: String?) { text?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() } }
    trailer?.let { id ->
        TrailerPlayer(
            youtubeId = id,
            onClose = { trailer = null; runCatching { trailerFocus.requestFocus() } },
            // Its owner doesn't allow it on other sites: the YouTube app, as before.
            onCantEmbed = { trailer = null; say(playTrailer(context, id)) },
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(Ember.surfaceLowest)) {
            Backdrop(card)
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 56.dp, end = 56.dp, top = 48.dp, bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item(key = "head") {
                    Row(horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                        Box(
                            Modifier.width(250.dp).aspectRatio(2f / 3f)
                                .shadow(24.dp, Rounded, ambientColor = Ember.primaryContainer, spotColor = Ember.primaryContainer)
                                .clip(Rounded),
                        ) {
                            Poster(card, 500, Modifier.fillMaxSize())
                            // The trailer, on the poster: clearly not "watch the
                            // title" (those are the buttons on the right). Left
                            // from them reaches it.
                            detail?.trailer?.let { id ->
                                EmberButton(
                                    "Watch trailer",
                                    onClick = { trailer = id },
                                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp)
                                        .focusRequester(trailerFocus).then(endOfPage),
                                    icon = Icons.PLAY_CIRCLE,
                                )
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            // The title and description take focus too: Up from the
                            // buttons comes here, and the page scrolls back up to
                            // show them (nothing else up here can take focus).
                            // Left goes to the trailer (on the poster), as from the
                            // buttons; without one, nowhere (not down to the episodes).
                            Column(
                                Modifier.fillMaxWidth()
                                    .focusProperties { left = if (detail?.trailer != null) trailerFocus else FocusRequester.Cancel }
                                    .headFocus(),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Chip(if (card.isShow) "Series" else "Movie", color = Ember.primary)
                                    card.quality?.let { Chip(it) }
                                    detail?.rated?.let { Chip(it) }
                                    Text(facts(card), style = EmberType.bodyMd, color = Ember.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(card.title, style = EmberType.headlineXl, color = Ember.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (card.genres.isNotEmpty()) {
                                    Text(card.genres.joinToString("  ·  "), style = EmberType.titleMd, color = Ember.onSurfaceVariant)
                                }
                                ScoreBadges(card)
                                val overview = detail?.overview ?: detail?.blurb
                                Text(
                                    overview ?: if (detail == null) " " else "No synopsis yet.",
                                    style = EmberType.bodyMd, color = Ember.onSurfaceVariant,
                                    maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 900.dp),
                                )
                                detail?.networks?.takeIf { it.isNotEmpty() }?.let { nets ->
                                    Text("On " + nets.joinToString(", "), style = EmberType.titleMd, color = Ember.onSurfaceVariant)
                                }
                                detail?.cast?.takeIf { it.isNotEmpty() }?.let { cast ->
                                    Text("Starring " + cast.take(5).joinToString(", "), style = EmberType.bodySm, color = Ember.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }

                            // Where to watch, then Save.
                            val apps = watchApps(detail, context)
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(top = 6.dp),
                            ) {
                                apps.forEachIndexed { i, (app, quality) ->
                                    EmberButton(
                                        // "Watch on" only when there's one: two long buttons and Save don't fit.
                                        label = (if (apps.size == 1) "Watch on " else "") + app.label + (quality?.let { " · $it" } ?: ""),
                                        onClick = { say(startShow(app)) },
                                        modifier = (if (i == 0) Modifier.focusRequester(firstButton) else Modifier).then(endOfPage),
                                        icon = if (i == 0) Icons.PLAY else Icons.OPEN,
                                        kind = if (i == 0) ButtonKind.Primary else ButtonKind.Secondary,
                                        large = i == 0 && apps.size == 1,
                                    )
                                }
                                val saved = lists.any { card.key in it.items }
                                EmberButton(
                                    if (saved) "Saved" else "Save",
                                    onClick = { if (signedIn) saving = true else onSignIn() },
                                    modifier = (if (apps.isEmpty()) Modifier.focusRequester(firstButton) else Modifier).then(endOfPage),
                                    icon = if (saved) Icons.WATCHLISTS else Icons.SAVE,
                                )
                            }
                            if (detail != null && apps.isEmpty()) {
                                Text(
                                    missingApps(detail, context)?.let { "It's in $it, which isn't on this box." }
                                        ?: "Not in Heat VOD or VOD Ultra right now.",
                                    style = EmberType.bodySm, color = Ember.outline,
                                )
                            }
                            detail?.let { d ->
                                if (apps.any { it.first == WatchApp.VodUltra } && d.services.isNotEmpty()) {
                                    Text(
                                        "VOD Ultra has it from " + d.services.joinToString(", ") { Services.name(it) },
                                        style = EmberType.bodySm, color = Ember.outline,
                                    )
                                }
                            }
                        }
                    }
                }

                if (seasons.isNotEmpty()) {
                    item(key = "seasons-label") {
                        SectionLabel(
                            "Seasons & episodes · " + episodesSummary(seasons),
                            icon = Icons.TV, modifier = Modifier.padding(top = 18.dp),
                        )
                    }
                    item(key = "seasons") {
                        // Room around the pills for the focused one to grow
                        // (and its ring) without being cut off; shifted left
                        // so the first still lines up with the text above.
                        LazyRow(
                            Modifier.offset(x = -PILL_ROOM),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(horizontal = PILL_ROOM, vertical = 10.dp),
                        ) {
                            items(seasons.size) { i ->
                                val s = seasons[i]
                                EmberButton(
                                    seasonName(s.number),
                                    onClick = { seasonIndex = i; seasonChosen = true },
                                    kind = if (i == seasonIndex) ButtonKind.Primary else ButtonKind.Secondary,
                                )
                            }
                        }
                    }
                    val season = seasons.getOrNull(seasonIndex)
                    if (season != null) {
                        item(key = "season-sources-$seasonIndex") {
                            Text(
                                plural(season.episodes.size, "episode") + " · on " + season.sources.joinToString(", ", transform = ::sourceName),
                                style = EmberType.bodySm, color = Ember.outline,
                            )
                        }
                        items(season.episodes, key = { "ep-$seasonIndex-${it.episode}" }) { e ->
                            val last = e == season.episodes.last()
                            // OK starts the episode in Heat VOD when we have its id
                            // there (and the show is on Heat VOD); otherwise it
                            // opens the show.
                            val apps = watchApps(detail, context).map { it.first }
                            val launch = if (WatchApp.HeatVod in apps) EpisodeLaunch.of(season, e) else null
                            // Heat VOD whenever it has the season: the episode
                            // itself with its id, else the show's page (ids come
                            // nightly). VOD Ultra's autopilot only for seasons
                            // Heat VOD doesn't have.
                            val heatHasSeason = WatchApp.HeatVod in apps && "heatvod" in season.sources
                            val ultra = launch == null && !heatHasSeason && ultraEpisodes &&
                                WatchApp.VodUltra in apps && season.sources.any { it != "heatvod" }
                            val seen = (season.number to e.episode) in watched
                            val next = upNext == (season.number to e.episode)
                            EmberSurface(
                                onClick = {
                                    // Clicked counts as watched.
                                    WatchedEpisodes.mark(context, api, card, season.number, e.episode, signedIn)
                                    watched = watched + ((season.number to e.episode) to System.currentTimeMillis())
                                    say(
                                        when {
                                            launch != null -> start(WatchApp.HeatVod, launch)
                                            ultra -> start(WatchApp.VodUltra, ultra = season.number to e.episode)
                                            heatHasSeason -> start(WatchApp.HeatVod)
                                            else -> start(apps.firstOrNull() ?: WatchApp.HeatVod)
                                        },
                                    )
                                },
                                modifier = Modifier.fillMaxWidth().then(if (last) stopDown else Modifier),
                                scale = 1.01f,
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("${e.episode}", style = EmberType.titleMd, color = Ember.primary, modifier = Modifier.width(36.dp))
                                    // ▶: this one starts playing; without it, OK opens the show.
                                    Box(Modifier.width(24.dp)) {
                                        if (launch != null || ultra) Icon(Icons.PLAY, tint = Ember.primary)
                                    }
                                    Text(
                                        e.title, style = EmberType.titleMd,
                                        color = if (seen && !next) Ember.onSurfaceVariant else Ember.onSurface,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                                    )
                                    when {
                                        next -> Text(
                                            "Up next", style = EmberType.labelMd, color = Ember.onPrimary,
                                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Ember.primary)
                                                .padding(horizontal = 8.dp, vertical = 2.dp),
                                        )
                                        seen -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Icon(Icons.CHECK, tint = Ember.primary, size = 18.dp)
                                            Text("Watched", style = EmberType.labelMd, color = Ember.outline)
                                        }
                                    }
                                    Text(
                                        listOfNotNull(e.airDate.ifBlank { null }, e.minutes?.takeIf { it > 0 }?.let { "$it min" }).joinToString(" · "),
                                        style = EmberType.bodySm, color = Ember.outline,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit) {
            repeat(20) {
                if (runCatching { firstButton.requestFocus() }.isSuccess) return@LaunchedEffect
                kotlinx.coroutines.delay(50)
            }
        }
    }

    if (saving) {
        SaveDialog(
            card, lists,
            onToggle = { list ->
                val inList = card.key in list.items
                scope.launch {
                    runCatching { if (inList) api.removeFromList(list.id, card) else api.addToList(list.id, card) }
                        .onSuccess { lists = it; onListsChanged(); say(if (inList) "Removed from ${list.name}." else "Added to ${list.name}.") }
                        .onFailure { say(it.message) }
                }
            },
            onDismiss = { saving = false },
        )
    }
}

/** Tick the lists a title should be in. */
@Composable
private fun SaveDialog(card: Card, lists: List<WatchList>, onToggle: (WatchList) -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    EmberDialog("Save “${card.title}”", onDismiss) {
        if (lists.isEmpty()) Text("No lists yet: make one on the Watchlists screen.", style = EmberType.bodyMd, color = Ember.onSurfaceVariant)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            lists.forEachIndexed { i, list ->
                val inList = card.key in list.items
                EmberSurface(
                    onClick = { onToggle(list) },
                    modifier = Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                    scale = 1.02f,
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                                .background(if (inList) Ember.primary else Ember.surfaceHighest)
                                .border(2.dp, if (inList) Ember.primary else Ember.outline, RoundedCornerShape(6.dp)),
                            contentAlignment = Alignment.Center,
                        ) { if (inList) Text("✓", style = EmberType.labelMd, color = Ember.onPrimary) }
                        Text(list.name, style = EmberType.titleMd, color = Ember.onSurface, modifier = Modifier.weight(1f))
                        Text("${list.items.size}", style = EmberType.labelMd, color = Ember.outline)
                    }
                }
            }
        }
        EmberButton("Done", onDismiss, kind = ButtonKind.Primary, modifier = if (lists.isEmpty()) Modifier.focusRequester(first) else Modifier)
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/** The poster, blurred and faded, behind the page. */
@Composable
private fun Backdrop(card: Card) {
    Box(Modifier.fillMaxSize()) {
        app.ember.tv.ui.components.SoftPoster(card, alpha = 0.32f)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Ember.surfaceLowest.copy(alpha = 0.5f), Ember.surfaceLowest.copy(alpha = 0.85f), Ember.surfaceLowest))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Ember.surfaceLowest))))
    }
}

/** "2010 · 2h 28m · English". */
private fun facts(card: Card): String = listOfNotNull(
    card.year?.toString(),
    if (card.isShow) card.seasons?.let { plural(it, "season") } else card.runtime?.let(::runtimeText),
    card.lang?.let(::languageName),
).joinToString("  ·  ")

/** Space around a row of pills, for one to scale up when focused. */
private val PILL_ROOM = 14.dp

private fun seasonName(n: Int) = if (n == 0) "Specials" else "Season $n"

private fun sourceName(key: String) = if (key == "heatvod") "Heat VOD" else Services.name(key)

private fun episodesSummary(seasons: List<Season>): String =
    plural(seasons.count { it.number > 0 }, "season") + " · " + plural(seasons.sumOf { it.episodes.size }, "episode")

private fun plural(n: Int, word: String) = "$n $word" + if (n == 1) "" else "s"

/**
 * Focusable, with a cyan outline when focused that sits just outside the
 * content (so the text doesn't move): for text that has nothing to press
 * but must be reachable for the page to scroll to it.
 */
private fun Modifier.headFocus(): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    this.layout { measurable, constraints ->
        // 12dp of room around the content for the outline, laid out as if
        // it weren't there.
        val pad = 12.dp.roundToPx()
        val wider = constraints.copy(
            minWidth = if (constraints.minWidth > 0) constraints.minWidth + 2 * pad else 0,
            maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + 2 * pad else constraints.maxWidth,
        )
        val p = measurable.measure(wider)
        layout(p.width - 2 * pad, p.height - 2 * pad) { p.place(-pad, -pad) }
    }
        .border(2.dp, if (focused) Ember.primary else androidx.compose.ui.graphics.Color.Transparent, Rounded)
        .padding(12.dp)
        .onFocusChanged { focused = it.isFocused }
        .focusable()
}

