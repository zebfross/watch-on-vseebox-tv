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

/**
 * One play server Heat VOD offers for a title, as the site measured it
 * (shared/title.gleam `server_to_json`). [number] is Heat VOD's own, the one its
 * menu writes ("Server 60"); the rest is what was measured about it.
 */
@Serializable
data class Server(
    @SerialName("s") val number: Int,
    /** Best rung of its ladder, "1920x1080"; null when it declares none. */
    @SerialName("r") val resolution: String? = null,
    @SerialName("b") val bitrate: Long? = null,
    /** "master" adapts between rungs; "flat" is one rate. */
    @SerialName("a") val adaptive: String = "flat",
    /** Audio language codes, comma-separated ("en,de"). */
    @SerialName("l") val audio: String = "",
) {
    val adapts: Boolean get() = adaptive == "master"
    val audioLangs: List<String> get() = if (audio.isBlank()) emptyList() else audio.split(",")
}

/**
 * The servers to try, best first -- what the site would send with Play on TV,
 * for titles started from this TV's own pages. The ones that declare
 * [prefAudio] come first, but only when the title isn't already in that
 * language: an English film plays in English on any server, so sorting there
 * would just put a 480p server above a 4K one.
 */
fun playServers(detail: TitleDetail?, card: Card, prefAudio: String): List<Int> {
    val servers = detail?.servers.orEmpty()
    if (servers.isEmpty()) return emptyList()
    if (prefAudio.isBlank() || card.lang == prefAudio) return servers.map { it.number }
    val (speaks, rest) = servers.partition { prefAudio in it.audioLangs }
    return (speaks + rest).map { it.number }
}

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
    /** The play servers we measured, best first (empty: never measured). */
    val servers: List<Server> = emptyList(),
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
data class Me(
    val email: String,
    @SerialName("display_name") val displayName: String? = null,
    /** The filters Home starts from ("lang=en"), saved on the website; "" for none. */
    @SerialName("default_filters") val defaultFilters: String = "",
    /** Audio track language Play on TV should start with ("de"); "" for the
     *  player's own choice. Set here or on the website's Settings → Playback. */
    @SerialName("pref_audio") val prefAudio: String = "",
    /** Subtitle language Play on TV should turn on; "" for none. */
    @SerialName("pref_subtitle") val prefSubtitle: String = "",
)

/** What PUT /api/me/playback answers: the preferences as saved (normalised). */
@Serializable
data class PlaybackPrefs(val audio: String = "", val subtitle: String = "")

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
 *  [season] and [episode], one episode of a show (Heat VOD). Or a live
 *  [channel] instead of a title (app "live"): tuned in the Live app by its
 *  number (Ember says it takes these with ?live=1). */
@Serializable
data class PlayRequest(
    val id: Int,
    val app: String,
    val title: Card? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val channel: LiveChannel? = null,
    /** Heat VOD's own server number to switch to, chosen on the website. */
    val server: Int? = null,
    /** That server and the ones behind it, best first: which servers a title
     *  has varies by moment and by box, so take the first one on offer. */
    val servers: List<Int> = emptyList(),
    /** Subtitle language code to turn on ("es"), chosen on the website. */
    val subtitle: String? = null,
    /** Audio track language code to switch to ("de"), from the person's
     *  playback preference: either app opens on its own choice otherwise. */
    val audio: String? = null,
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

// ---- Live TV (GET /api/v1/live/now; server/api.gleam live_now) --------------

/** A Heat Live channel. [number] is the one the Live apps tune to with the remote's digits. */
@Serializable
data class LiveChannel(
    /** The number to press in [app] (each app numbers its own channels). */
    val number: Int? = null,
    /** Which app carries it: "heatlive" (also in Backup by Heat), "liveultraplus" or "liveultra". */
    val app: String = "heatlive",
    val name: String,
    val slug: String,
    val category: String = "",
    val network: String? = null,
    val market: String? = null,
    @SerialName("call_sign") val callSign: String? = null,
)

/** A guide listing; times are UTC, ISO 8601 ("2026-11-21T00:00:00Z"). */
@Serializable
data class LiveProgram(
    val title: String,
    val start: String,
    val end: String,
    val description: String? = null,
    val sports: Boolean = false,
    /** In a [LiveSlot.schedule]: its title matches the search (the airing that found the channel). */
    val match: Boolean = false,
)

@Serializable
data class LiveSlot(
    val channel: LiveChannel,
    @SerialName("on_now") val onNow: LiveProgram? = null,
    val next: LiveProgram? = null,
    /** With `hours`: everything in the grid's window, in order. */
    val schedule: List<LiveProgram> = emptyList(),
)

@Serializable
data class LiveNowResponse(
    /** With `hours`: the grid's window (UTC, from the current half hour). */
    @SerialName("window_start") val windowStart: String? = null,
    @SerialName("window_end") val windowEnd: String? = null,
    val total: Int = 0,
    val page: Int = 1,
    @SerialName("per_page") val perPage: Int = 0,
    val results: List<LiveSlot> = emptyList(),
)

/** GET /api/favorites/channels: the slugs of the channels starred on the site. */
@Serializable
data class FavoriteChannels(val channels: List<String> = emptyList())

/** GET/PUT /api/watched/show/<id>[/<season>/<episode>]: the episodes the
 *  account has started, the last first (server/watched.gleam). */
@Serializable
data class WatchedResponse(val episodes: List<WatchedEpisode> = emptyList())

@Serializable
data class WatchedEpisode(val season: Int, val episode: Int, val at: Long)

/** GET /api/tv/upcoming: followed games and shows starting soon (alerts.upcoming). */
@Serializable
data class UpcomingResponse(val events: List<UpcomingEvent> = emptyList())

@Serializable
data class UpcomingEvent(
    val key: String,
    val title: String,
    /** Unix seconds. */
    val start: Long,
    /** "CH 772 · FOX 32 Chicago, CH 812 · FS1 +2". */
    val channels: String = "",
    /** The first of them: OK on the reminder switches to it. */
    val channel: LiveChannel? = null,
)

/** POST /api/app/report: the report's number. */
@Serializable
data class ReportSent(
    val id: Int,
    /** A page to describe it in their own words, shown as a QR code. */
    @SerialName("details_url") val detailsUrl: String? = null,
)
