package app.ember.tv.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.ember.tv.data.Facet
import app.ember.tv.data.Filters
import app.ember.tv.data.Services
import app.ember.tv.data.Sorts
import app.ember.tv.data.languageName
import app.ember.tv.ui.components.ButtonKind
import app.ember.tv.ui.components.EmberButton
import app.ember.tv.ui.components.EmberDialog
import app.ember.tv.ui.components.EmberSurface
import app.ember.tv.ui.theme.Ember
import app.ember.tv.ui.theme.EmberType
import java.util.Calendar

/** Which picker is open. */
enum class FilterPicker { Type, Sort, Genres, Language, Service, Network, Year, Ratings }

/**
 * The website's filters as a row of chips under the search box. Each chip
 * says what's set; OK opens its picker. 4K toggles in place; Reset clears all.
 */
@Composable
fun FilterBar(
    filters: Filters,
    hasQuery: Boolean,
    firstChip: FocusRequester,
    searchFocus: FocusRequester,
    onOpen: (FilterPicker) -> Unit,
    onChange: (Filters) -> Unit,
) {
    val chips = buildList {
        add(Triple(FilterPicker.Type, "Type", when (filters.type) { "movie" -> "Movies"; "show" -> "TV series"; else -> null }))
        add(Triple(FilterPicker.Sort, "Sort", Sorts.label(filters.sort ?: if (hasQuery) "relevance" else "popular")))
        add(Triple(FilterPicker.Genres, "Genres", summary(filters.genres) { it }))
        add(Triple(FilterPicker.Language, "Language", summary(filters.langs, ::languageName)))
        add(Triple(FilterPicker.Service, "Service", summary(filters.services, Services::name)))
        add(Triple(FilterPicker.Network, "Network", summary(filters.networkGroups.map { "$it (all)" } + filters.networks) { it }))
        add(Triple(FilterPicker.Year, "Year", yearLabel(filters.yearMin, filters.yearMax)))
        add(Triple(FilterPicker.Ratings, "Ratings", ratingsLabel(filters)))
    }
    // Every chip is composed (a plain scrolling row, not a lazy one): the
    // search box's Down target [firstChip] is always attached, even when the
    // row has been scrolled to the right.
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEach { (picker, name, value) ->
            EmberButton(
                if (value == null) name else "$name: $value",
                onClick = { onOpen(picker) },
                modifier = Modifier
                    .focusProperties { up = searchFocus }
                    .then(if (picker == FilterPicker.Type) Modifier.focusRequester(firstChip) else Modifier),
                kind = if (value != null && picker != FilterPicker.Sort) ButtonKind.Primary else ButtonKind.Secondary,
            )
        }
        EmberButton(if (filters.fourK) "4K ✓" else "4K", onClick = { onChange(filters.copy(fourK = !filters.fourK)) },
            modifier = Modifier.focusProperties { up = searchFocus },
            kind = if (filters.fourK) ButtonKind.Primary else ButtonKind.Secondary)
        if (filters.count > 0) {
            EmberButton("Reset", onClick = { onChange(Filters(sort = filters.sort)) },
                modifier = Modifier.focusProperties { up = searchFocus })
        }
    }
}

private fun <T> summary(items: List<T>, name: (T) -> String): String? = when (items.size) {
    0 -> null
    1 -> name(items[0])
    else -> name(items[0]) + " +" + (items.size - 1)
}

private fun yearLabel(min: Int?, max: Int?): String? = when {
    min == null && max == null -> null
    min != null && max != null && min == max -> "$min"
    min != null && max != null -> "$min–$max"
    min != null -> "$min+"
    else -> "Until $max"
}

private fun ratingsLabel(f: Filters): String? = listOfNotNull(
    f.imdbMin?.let { "IMDb ${fmt(it)}+" },
    f.rtMin?.let { "RT $it%+" },
    f.votesMin?.let { ">" + compact(it) + " votes" },
).takeIf { it.isNotEmpty() }?.joinToString(" · ")

private fun fmt(d: Double) = if (d % 1.0 == 0.0) d.toInt().toString() else d.toString()
private fun compact(n: Int) = if (n >= 1000) "${n / 1000}k" else "$n"

/** The open picker, as a dialog; each change applies at once (the results update behind it). */
@Composable
fun FilterPickerDialog(
    picker: FilterPicker,
    filters: Filters,
    hasQuery: Boolean,
    facets: app.ember.tv.data.Facets,
    onChange: (Filters) -> Unit,
    onDismiss: () -> Unit,
) {
    when (picker) {
        FilterPicker.Type -> Choices(
            "Type", listOf<Pair<String?, String>>(null to "Movies and TV series", "movie" to "Movies", "show" to "TV series"),
            filters.type, { onChange(filters.copy(type = it)); onDismiss() }, onDismiss,
        )
        FilterPicker.Sort -> Choices(
            "Sort by",
            Sorts.all.filter { hasQuery || it.first != "relevance" }.map { (k, v) -> k as String? to v },
            filters.sort ?: if (hasQuery) "relevance" else "popular",
            { onChange(filters.copy(sort = it)); onDismiss() }, onDismiss,
        )
        FilterPicker.Genres -> MultiPick(
            "Genres", facets.genre, filters.genres, { it },
            onToggle = { g -> onChange(filters.copy(genres = toggle(filters.genres, g))) },
            onClear = { onChange(filters.copy(genres = emptyList())) }, onDismiss = onDismiss,
            extra = {
                if (filters.genres.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Match", style = EmberType.labelMd, color = Ember.onSurfaceVariant)
                    EmberButton("Any", { onChange(filters.copy(allGenres = false)) }, kind = if (!filters.allGenres) ButtonKind.Primary else ButtonKind.Secondary)
                    EmberButton("All", { onChange(filters.copy(allGenres = true)) }, kind = if (filters.allGenres) ButtonKind.Primary else ButtonKind.Secondary)
                }
            },
        )
        FilterPicker.Language -> MultiPick(
            "Language", facets.lang, filters.langs, ::languageName,
            onToggle = { l -> onChange(filters.copy(langs = toggle(filters.langs, l))) },
            onClear = { onChange(filters.copy(langs = emptyList())) }, onDismiss = onDismiss,
        )
        FilterPicker.Service -> MultiPick(
            "Streaming service", facets.service, filters.services, Services::name,
            onToggle = { s -> onChange(filters.copy(services = toggle(filters.services, s))) },
            onClear = { onChange(filters.copy(services = emptyList())) }, onDismiss = onDismiss,
            alphabetical = true,
        )
        FilterPicker.Network -> {
            val groupOf = facets.network.associate { it.value to it.group }
            MultiPick(
                "TV network", facets.network, filters.networks, { it },
                onToggle = { n ->
                    val g = groupOf[n]
                    if (g != null && g in filters.networkGroups) {
                        // Unticking one network of a whole group: the rest of it, by name.
                        val others = facets.network.filter { it.group == g && it.value != n && it.value !in filters.networks }.map { it.value }
                        onChange(filters.copy(networkGroups = filters.networkGroups - g, networks = filters.networks + others))
                    } else onChange(filters.copy(networks = toggle(filters.networks, n)))
                },
                onClear = { onChange(filters.copy(networks = emptyList(), networkGroups = emptyList())) }, onDismiss = onDismiss,
                alphabetical = true,
                selectedGroups = filters.networkGroups,
                onToggleGroup = { g ->
                    onChange(
                        if (g in filters.networkGroups) filters.copy(networkGroups = filters.networkGroups - g)
                        // Its networks ticked one by one fold into the group.
                        else filters.copy(networkGroups = filters.networkGroups + g, networks = filters.networks.filter { groupOf[it] != g })
                    )
                },
            )
        }
        FilterPicker.Year -> {
            // java.time is API 26+; boxes include Android 5.1 (API 21/25).
            val y = Calendar.getInstance().get(Calendar.YEAR)
            val ranges = listOf<Pair<Pair<Int?, Int?>, String>>(
                (null to null) to "Any year", (y to y) to "$y", (y - 4 to y) to "Last 5 years",
                (2020 to 2029) to "2020s", (2010 to 2019) to "2010s", (2000 to 2009) to "2000s",
                (1990 to 1999) to "1990s", (1980 to 1989) to "1980s", (null to 1979) to "Before 1980",
            )
            Choices(
                "Release year", ranges.map { (r, label) -> "${r.first}-${r.second}" as String? to label },
                "${filters.yearMin}-${filters.yearMax}",
                { key ->
                    val (a, b) = (key ?: "null-null").split("-").map { it.toIntOrNull() }
                    onChange(filters.copy(yearMin = a, yearMax = b)); onDismiss()
                },
                onDismiss,
            )
        }
        FilterPicker.Ratings -> EmberDialog("Ratings", onDismiss) {
            val first = remember { FocusRequester() }
            ChipRow("IMDb at least", listOf(null, 6.0, 7.0, 7.5, 8.0, 8.5), filters.imdbMin, { it?.let { v -> "${fmt(v)}+" } ?: "Any" },
                { onChange(filters.copy(imdbMin = it)) }, Modifier.focusRequester(first))
            ChipRow("Rotten Tomatoes at least", listOf(null, 60, 75, 90), filters.rtMin, { it?.let { v -> "$v%+" } ?: "Any" },
                { onChange(filters.copy(rtMin = it)) })
            ChipRow("IMDb votes", listOf(null, 1_000, 10_000, 100_000), filters.votesMin, { it?.let { v -> ">" + compact(v) } ?: "Any" },
                { onChange(filters.copy(votesMin = it)) })
            EmberButton("Done", onDismiss, kind = ButtonKind.Primary)
            LaunchedEffect(Unit) { first.requestFocus() }
        }
    }
}

private fun toggle(list: List<String>, v: String) = if (v in list) list - v else list + v

/** One choice from a list; the current one is marked. */
@Composable
private fun <K> Choices(title: String, options: List<Pair<K, String>>, current: K, onPick: (K) -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    EmberDialog(title, onDismiss) {
        LazyColumn(Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(options.size) { i ->
                val (key, label) = options[i]
                CheckRow(label, null, selected = key == current, onClick = { onPick(key) },
                    modifier = if (key == current || (i == 0 && options.none { it.first == current })) Modifier.focusRequester(first) else Modifier)
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/** Several from a list with counts (from the search's facets); ticked ones first, even with no results now. */
@Composable
private fun MultiPick(
    title: String,
    facets: List<Facet>,
    selected: List<String>,
    name: (String) -> String,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    extra: @Composable () -> Unit = {},
    /** The unticked ones A-Z (services, networks) rather than by count. */
    alphabetical: Boolean = false,
    /** Grouped lists (networks): whole groups ticked, and ticking a heading. */
    selectedGroups: List<String> = emptyList(),
    onToggleGroup: ((String) -> Unit)? = null,
) {
    val first = remember { FocusRequester() }
    val counts = facets.associate { it.value to it.count }
    val restFacets = facets.filter { it.value !in selected }
    // Networks come grouped, in order (server): keep it, with headings.
    val grouped = restFacets.any { it.group != null }
    val rest = restFacets.map { it.value to it.count }
    val options = selected.map { it to (counts[it] ?: 0) } +
        if (alphabetical && !grouped) rest.sortedBy { name(it.first).lowercase() } else rest
    val groupOf = restFacets.associate { it.value to it.group }
    EmberDialog(title, onDismiss) {
        extra()
        if (options.isEmpty()) {
            Text("Nothing to pick for this search.", style = EmberType.bodyMd, color = Ember.onSurfaceVariant)
        }
        LazyColumn(Modifier.heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(options.size, key = { options[it].first }) { i ->
                val (value, count) = options[i]
                val group = groupOf[value]
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // A heading where the group changes.
                    if (grouped && group != null && value !in selected &&
                        (i == 0 || groupOf[options[i - 1].first] != group || options[i - 1].first in selected)
                    ) {
                        if (onToggleGroup != null) {
                            // The heading ticks the whole group.
                            CheckRow(
                                "All of " + group, null, selected = group in selectedGroups,
                                onClick = { onToggleGroup(group) },
                                modifier = Modifier.padding(top = if (i == 0) 0.dp else 10.dp)
                                    .then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                                heading = true,
                            )
                        } else Text(
                            group.uppercase(), style = EmberType.labelSm, color = Ember.primary,
                            modifier = Modifier.padding(start = 6.dp, top = if (i == 0) 0.dp else 10.dp),
                        )
                    }
                    val headingTookFocus = i == 0 && onToggleGroup != null && grouped && value !in selected
                    CheckRow(name(value), count, selected = value in selected || group in selectedGroups, onClick = { onToggle(value) },
                        modifier = if (i == 0 && !headingTookFocus) Modifier.focusRequester(first) else Modifier)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            EmberButton("Done", onDismiss, kind = ButtonKind.Primary)
            if (selected.isNotEmpty()) EmberButton("Clear", onClear)
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
private fun CheckRow(label: String, count: Int?, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, heading: Boolean = false) {
    EmberSurface(onClick = onClick, modifier = modifier.fillMaxWidth(), scale = 1.02f) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(if (selected) Ember.primary else Ember.surfaceHighest)
                    .border(2.dp, if (selected) Ember.primary else Ember.outline, RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) { if (selected) Text("✓", style = EmberType.labelMd, color = Ember.onPrimary) }
            Text(
                if (heading) label.uppercase() else label,
                style = if (heading) EmberType.labelMd else EmberType.titleMd,
                color = if (heading) Ember.primary else Ember.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (count != null) Text("%,d".format(count), style = EmberType.labelMd, color = Ember.outline)
        }
    }
}

/** A labelled row of choices (the Ratings picker). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChipRow(label: String, values: List<T?>, current: T?, text: (T?) -> String, onPick: (T?) -> Unit, firstModifier: Modifier = Modifier) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = EmberType.labelMd, color = Ember.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            values.forEachIndexed { i, v ->
                EmberButton(text(v), { onPick(v) }, modifier = if (i == 0) firstModifier else Modifier,
                    kind = if (v == current) ButtonKind.Primary else ButtonKind.Secondary)
            }
        }
    }
}
