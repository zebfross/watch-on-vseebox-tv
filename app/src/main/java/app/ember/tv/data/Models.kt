package app.ember.tv.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A title as the site's internal API sends it (`shared/title.gleam` card_to_json). */
@Serializable
data class Card(
    val key: String,
    val type: String,
    val title: String,
    val year: Int? = null,
    val runtime: Int? = null,
    val poster: String? = null,
    val imdb: Double? = null,
    val votes: Int? = null,
    val rt: Double? = null,
    val mc: Double? = null,
    val lang: String? = null,
    val genres: List<String> = emptyList(),
    @SerialName("imdb_id") val imdbId: String? = null,
    val slug: String? = null,
    val quality: String? = null,
    val seasons: Int? = null,
) {
    /** "movie" or "show". */
    val kind: String get() = key.substringBefore('/')
    /** The Heat VOD content id (a TMDB id). */
    val contentId: String get() = key.substringAfter('/')
    val isShow: Boolean get() = kind == "show"

    /** A poster of the given TMDB width; other hosts' URLs are left alone. */
    fun posterAt(width: Int): String? = poster?.replace("/w500/", "/w$width/")
}

@Serializable
data class WatchList(val id: Int, val name: String, val items: List<String> = emptyList())

@Serializable
data class ListsResponse(val lists: List<WatchList>)

@Serializable
data class TitlesResponse(val titles: List<Card>)

@Serializable
data class AppAvailability(val key: String, val name: String, val quality: String? = null)

@Serializable
data class TitleDetail(
    val card: Card,
    val overview: String? = null,
    val blurb: String? = null,
    val cast: List<String> = emptyList(),
    val rated: String? = null,
    val services: List<String> = emptyList(),
    val apps: List<AppAvailability> = emptyList(),
    /** Series: the networks it aired on. */
    val networks: List<String> = emptyList(),
    /** Its trailer's YouTube video id. */
    val trailer: String? = null,
)

@Serializable
data class SearchResponse(
    val total: Int,
    val page: Int,
    val per: Int,
    val results: List<Card>,
    /** Counts per genre, language and service for the current search (for the filter pickers). */
    val facets: Facets = Facets(),
)

@Serializable
data class Facet(
    val value: String,
    val count: Int,
    /** Networks only: the group it's listed under ("Streaming", "Korea"...). */
    val group: String? = null,
)

@Serializable
data class Facets(
    val genre: List<Facet> = emptyList(),
    val lang: List<Facet> = emptyList(),
    val service: List<Facet> = emptyList(),
    val network: List<Facet> = emptyList(),
)

@Serializable
data class Me(val email: String, @SerialName("display_name") val displayName: String? = null)

@Serializable
data class NewKeyResponse(val token: String)

@Serializable
data class ApiError(val error: String)

/** A started phone sign-in (POST /api/tv/pair). */
@Serializable
data class Pairing(
    val code: String,
    val secret: String,
    val url: String,
    @SerialName("expires_in") val expiresIn: Int,
    val interval: Int,
)

/** A show's seasons and episodes, from every source (GET /api/titles/show/:id/episodes). */
@Serializable
data class EpisodesResponse(val seasons: List<Season> = emptyList())

@Serializable
data class Season(@SerialName("season") val number: Int, val sources: List<String> = emptyList(), val episodes: List<Episode> = emptyList())

@Serializable
data class Episode(
    val episode: Int,
    val title: String,
    @SerialName("air_date") val airDate: String = "",
    val image: String = "",
    val minutes: Int? = null,
    /** Heat VOD's id for the episode, or "": its player starts an episode by it. */
    @SerialName("heat_id") val heatId: String = "",
)

/** The newest Ember the site offers (GET /api/app/version; update/Updater.kt). */
@Serializable
data class AppVersion(
    @SerialName("version_code") val versionCode: Int,
    @SerialName("version_name") val versionName: String,
    val size: Long = 0,
    val sha256: String,
    val notes: String = "",
    val url: String,
)

/** A title sent from the website's "Play on TV" (GET /api/tv/next); with
 *  [season] and [episode], one episode of a show (Heat VOD). */
@Serializable
data class PlayRequest(
    val id: Int,
    val app: String,
    val title: Card,
    val season: Int? = null,
    val episode: Int? = null,
)

@Serializable
data class PairedKey(val token: String, val email: String)

/** What the server says when the TV asks whether it's been approved. */
sealed interface PairStatus {
    data object Waiting : PairStatus
    data object Expired : PairStatus
    data class SignedIn(val email: String) : PairStatus
}

/** GET /api/meta: what Ember uses of it. */
@Serializable
data class SiteMeta(@SerialName("donate_url") val donateUrl: String? = null)
