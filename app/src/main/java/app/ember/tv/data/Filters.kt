package app.ember.tv.data

import java.util.Locale

/**
 * Every filter the website's search has, as the same query parameters
 * (shared/src/shared/query.gleam `to_params`), so a search means the same on
 * the TV as on the site: type, genre (+ genre_mode), lang, service, network, year_min,
 * year_max, imdb_min, rt_min, votes_min, quality=4k and sort.
 */
data class Filters(
    /** "movie", "show" or null for both. */
    val type: String? = null,
    val genres: List<String> = emptyList(),
    /** Titles in every ticked genre (genre_mode=all) instead of any of them. */
    val allGenres: Boolean = false,
    /** Original-language codes: "en", "ko". */
    val langs: List<String> = emptyList(),
    /** Streaming service keys (Services). */
    val services: List<String> = emptyList(),
    /** TV networks, TMDB's names ("Showtime"): series that aired on any of them. */
    val networks: List<String> = emptyList(),
    /** Whole groups of networks ("Streaming", "Korea"): any network in them. */
    val networkGroups: List<String> = emptyList(),
    val yearMin: Int? = null,
    val yearMax: Int? = null,
    val imdbMin: Double? = null,
    val rtMin: Int? = null,
    val votesMin: Int? = null,
    val fourK: Boolean = false,
    /** A Sorts key, or null for the default (best match with text, most popular without: the site's homepage). */
    val sort: String? = null,
) {
    /** How many filters are set (not counting the sort). */
    val count: Int
        get() = listOf(
            type != null, genres.isNotEmpty(), langs.isNotEmpty(), services.isNotEmpty(), networks.isNotEmpty() || networkGroups.isNotEmpty(),
            yearMin != null || yearMax != null, imdbMin != null, rtMin != null, votesMin != null, fourK,
        ).count { it }

    companion object {
        /**
         * The website's query string ("lang=en&type=movie": a saved default)
         * as filters. Lenient, as the site's parser: unknown or malformed
         * parts are left out.
         */
        fun fromQuery(qs: String): Filters {
            val p = qs.split("&").mapNotNull { kv ->
                val i = kv.indexOf('=')
                if (i <= 0) null
                else runCatching {
                    java.net.URLDecoder.decode(kv.substring(0, i), "UTF-8") to java.net.URLDecoder.decode(kv.substring(i + 1), "UTF-8")
                }.getOrNull()
            }.toMap()
            fun csv(k: String) = p[k]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
            return Filters(
                type = p["type"]?.takeIf { it == "movie" || it == "show" },
                genres = csv("genre"),
                allGenres = p["genre_mode"] == "all",
                langs = csv("lang"),
                services = csv("service"),
                networks = csv("network"),
                networkGroups = csv("network_group"),
                yearMin = p["year_min"]?.toIntOrNull(),
                yearMax = p["year_max"]?.toIntOrNull(),
                imdbMin = p["imdb_min"]?.toDoubleOrNull(),
                rtMin = p["rt_min"]?.toIntOrNull(),
                votesMin = p["votes_min"]?.toIntOrNull(),
                fourK = p["quality"]?.lowercase(Locale.ROOT) == "4k",
                sort = p["sort"]?.takeIf { s -> Sorts.all.any { it.first == s } },
            )
        }
    }

    /** The search's query parameters, in the website's names. */
    fun params(query: String, page: Int): List<Pair<String, String>> = buildList {
        if (query.isNotBlank()) add("q" to query.trim())
        type?.let { add("type" to it) }
        if (genres.isNotEmpty()) add("genre" to genres.joinToString(","))
        if (allGenres && genres.size > 1) add("genre_mode" to "all")
        if (langs.isNotEmpty()) add("lang" to langs.joinToString(","))
        if (services.isNotEmpty()) add("service" to services.joinToString(","))
        if (networks.isNotEmpty()) add("network" to networks.joinToString(","))
        if (networkGroups.isNotEmpty()) add("network_group" to networkGroups.joinToString(","))
        yearMin?.let { add("year_min" to it.toString()) }
        yearMax?.let { add("year_max" to it.toString()) }
        imdbMin?.let { add("imdb_min" to (if (it % 1.0 == 0.0) it.toInt().toString() else it.toString())) }
        rtMin?.let { add("rt_min" to it.toString()) }
        votesMin?.let { add("votes_min" to it.toString()) }
        if (fourK) add("quality" to "4k")
        add("sort" to (sort ?: if (query.isBlank()) "popular" else "relevance"))
        if (page > 1) add("page" to page.toString())
    }
}

/** The site's sorts (query.gleam `sorts`), with its labels. */
object Sorts {
    val all = listOf(
        "relevance" to "Best match",
        "trending" to "Trending now",
        "popular" to "Most popular",
        "imdb" to "IMDb rating",
        "rt" to "Rotten Tomatoes",
        "year" to "Newest",
        "title" to "Title A–Z",
    )
    fun label(key: String?) = all.firstOrNull { it.first == key }?.second
}

/** Streaming services (shared/src/shared/services.gleam), in the site's order. */
object Services {
    val all = listOf(
        "netflix" to "Netflix", "prime-video" to "Prime Video", "max" to "Max",
        "disney-plus" to "Disney+", "hulu" to "Hulu", "apple-tv-plus" to "Apple TV+",
        "paramount-plus" to "Paramount+", "peacock" to "Peacock", "discovery-plus" to "Discovery+",
        "starz" to "Starz", "hallmark" to "Hallmark", "bet-plus" to "BET+", "the-cw" to "The CW", "viki" to "Viki",
        "movies-anywhere" to "Movies Anywhere", "directv" to "DirecTV", "fubo" to "Fubo",
        "pluto-tv" to "Pluto TV", "roku" to "The Roku Channel", "plex" to "Plex",
        "free-channels" to "Free channels", "free-movies" to "Free movies",
    )
    fun name(key: String) = all.firstOrNull { it.first == key }?.second ?: key
}

/** "ko" -> "Korean". */
fun languageName(code: String): String =
    Locale(code).getDisplayLanguage(Locale.ENGLISH).takeIf { it.isNotBlank() && it != code } ?: code.uppercase()
