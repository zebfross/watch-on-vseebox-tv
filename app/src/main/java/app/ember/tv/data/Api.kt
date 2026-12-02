package app.ember.tv.data

import android.os.Build
import app.ember.tv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A failed request, with the server's own message when it sent one. */
class ApiException(val status: Int, message: String) : IOException(message)

/**
 * The site's internal API, signed in with a personal API key (`wovb_…`) sent
 * as a bearer token. Signing in with email and password makes that key; see
 * [signIn].
 */
class Api(
    private val session: Session,
    /** The live apps on this box ("heatlive", "liveultraplus", "liveultra"): Live TV lists only their channels. */
    private val liveApps: () -> List<String> = { listOf("heatlive") },
) {
    private val base = BuildConfig.API_BASE.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val http = OkHttpClient.Builder()
        // Which build this is ("play" or "sideload"): the server leaves
        // adult titles out for the Play Store build.
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("X-Ember-Store", BuildConfig.STORE).build())
        }
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json".toMediaType()
    /** For Play on TV's held requests (up to 25 s, plus the network): a longer read timeout. */
    private val longPoll = http.newBuilder().readTimeout(45, TimeUnit.SECONDS).build()

    // ---- account -----------------------------------------------------------

    /**
     * Signs in with email and password, then trades the 30-day session for a
     * personal API key named after this device, so the TV stays signed in.
     * The session itself is logged out again; only the key is kept.
     */
    suspend fun signIn(email: String, password: String) = withContext(Dispatchers.IO) {
        val login = Request.Builder().url("$base/api/login")
            .post(body(buildJsonObject { put("email", email); put("password", password) }.toString()))
            .build()
        val cookie = http.newCall(login).execute().use { res ->
            if (!res.isSuccessful) throw failure(res.code, res.body?.string())
            res.headers("Set-Cookie").firstOrNull { it.startsWith("mc_session=") }
                ?.substringBefore(';')
                ?: throw ApiException(res.code, "The server didn't start a session.")
        }
        val keyName = deviceName
        val makeKey = Request.Builder().url("$base/api/keys")
            .header("Cookie", cookie)
            .post(body(buildJsonObject { put("name", keyName) }.toString()))
            .build()
        val token = http.newCall(makeKey).execute().use { res ->
            val text = res.body?.string()
            if (!res.isSuccessful) throw failure(res.code, text)
            json.decodeFromString<NewKeyResponse>(text!!).token
        }
        runCatching {
            http.newCall(
                Request.Builder().url("$base/api/logout").header("Cookie", cookie).post(body("{}")).build()
            ).execute().close()
        }
        session.save(token, email)
    }

    /**
     * The name this TV goes by on the approval page and as its API key.
     * Signing in replaces the account's key of the same name, so the box's
     * own tag is in it: two boxes of one model are two TVs.
     */
    val deviceName: String get() = "${BuildConfig.APP_NAME} TV (${Build.MODEL.take(24)}${BuildConfig.DEVICE_SUFFIX}, ${session.boxTag})"

    /** How the website lists this TV (the part of [deviceName] in brackets). */
    val shortDeviceName: String get() = deviceName.substringAfter(" TV (").removeSuffix(")")

    /** Start signing in from a phone: a code and QR link to show. */
    suspend fun startPairing(): Pairing = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("$base/api/tv/pair")
            .post(body(buildJsonObject { put("name", deviceName) }.toString()))
            .build()
        http.newCall(req).execute().use { res ->
            val text = res.body?.string()
            if (!res.isSuccessful) throw failure(res.code, text)
            json.decodeFromString<Pairing>(text!!)
        }
    }

    /**
     * Has the phone approved it yet? On approval this saves the key, which
     * signs the app in.
     */
    suspend fun checkPairing(pairing: Pairing): PairStatus = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("$base/api/tv/pair/claim")
            .post(body(buildJsonObject { put("secret", pairing.secret) }.toString()))
            .build()
        http.newCall(req).execute().use { res ->
            val text = res.body?.string()
            when (res.code) {
                202 -> PairStatus.Waiting
                410 -> PairStatus.Expired
                200 -> {
                    val key = json.decodeFromString<PairedKey>(text!!)
                    session.save(key.token, key.email)
                    PairStatus.SignedIn(key.email)
                }
                else -> throw failure(res.code, text)
            }
        }
    }

    /**
     * Anything sent to this TV from the website's "Play on TV"? Null when
     * not (204). Asking also tells the site this TV is on, and [ready]:
     * whether it can open a title now. When it can't, the site holds the
     * request (and says why) until it can.
     */
    /**
     * The next title sent to this TV, or null. With [waitS], the site holds
     * the request until one is sent or that many seconds pass (long
     * polling). Cancelling the coroutine cancels the request.
     */
    suspend fun nextPlay(ready: Boolean, waitS: Int = 0): PlayRequest? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("$base/api/tv/next?ready=${if (ready) 1 else 0}&wait=$waitS&live=1&ultra=1").get()
        session.token?.let { req.header("Authorization", "Bearer $it") }
        longPoll.newCall(req.build()).await().use { res ->
            val text = res.body?.string().orEmpty()
            when {
                res.code == 204 -> null
                res.isSuccessful -> json.decodeFromString<PlayRequest>(text)
                else -> {
                    if (res.code == 401) signOutIfKeyGone(res.request.url.encodedPath, text)
                    throw failure(res.code, text)
                }
            }
        }
    }

    suspend fun me(): Me? = get<Me?>("/api/me")

    /** The site's settings Ember shows (the Support page). */
    /** Saves the preferred audio track and subtitle language (Settings →
     *  Playback); Play on TV applies them server-side. */
    suspend fun savePlaybackPrefs(audio: String, subtitle: String): PlaybackPrefs =
        send("PUT", "/api/me/playback",
            buildJsonObject { put("audio", audio); put("subtitle", subtitle) }.toString())

    suspend fun meta(): SiteMeta = get("/api/meta")

    /** The newest Ember on the site, or null before the first release (404). */
    suspend fun latestVersion(): AppVersion? = try {
        get<AppVersion>("/api/app/version")
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }

    // ---- lists -------------------------------------------------------------

    /** The homepage strip: Continue watching, then Trending, then New. */
    suspend fun home(): HomeShelves = get("/api/home")

    suspend fun lists(): List<WatchList> = get<ListsResponse>("/api/lists").lists

    suspend fun listTitles(listId: Int): List<Card> = get<TitlesResponse>("/api/lists/$listId/titles").titles

    suspend fun createList(name: String): WatchList =
        send("POST", "/api/lists", buildJsonObject { put("name", name) }.toString())

    suspend fun renameList(listId: Int, name: String): List<WatchList> =
        send<ListsResponse>("PATCH", "/api/lists/$listId", buildJsonObject { put("name", name) }.toString()).lists

    suspend fun deleteList(listId: Int): List<WatchList> = send<ListsResponse>("DELETE", "/api/lists/$listId").lists

    suspend fun addToList(listId: Int, card: Card): List<WatchList> =
        send<ListsResponse>("PUT", "/api/lists/$listId/items/${card.kind}/${card.contentId}").lists

    suspend fun removeFromList(listId: Int, card: Card): List<WatchList> =
        send<ListsResponse>("DELETE", "/api/lists/$listId/items/${card.kind}/${card.contentId}").lists

    // ---- titles ------------------------------------------------------------

    suspend fun detail(card: Card): TitleDetail = get("/api/title/${card.kind}/${card.contentId}")

    /** Followed games and shows starting in the next few hours. */
    suspend fun upcoming(): List<UpcomingEvent> = get<UpcomingResponse>("/api/tv/upcoming").events

    /** The episodes of a show this account has started (server/watched.gleam). */
    suspend fun watched(card: Card): List<WatchedEpisode> =
        get<WatchedResponse>("/api/watched/${card.kind}/${card.contentId}").episodes

    /** This account just started [season] [episode] of [card]. */
    suspend fun markWatched(card: Card, season: Int, episode: Int): List<WatchedEpisode> =
        send<WatchedResponse>("PUT", "/api/watched/${card.kind}/${card.contentId}/$season/$episode").episodes

    suspend fun episodes(card: Card): List<Season> =
        get<EpisodesResponse>("/api/titles/${card.kind}/${card.contentId}/episodes").seasons

    /** The website's search, with every filter it has ([Filters.params]). */
    suspend fun search(query: String, filters: Filters = Filters(), page: Int = 1): SearchResponse {
        val url = "$base/api/search".toHttpUrl().newBuilder()
            .apply { filters.params(query, page).forEach { (k, v) -> addQueryParameter(k, v) } }
            .build()
        return call(Request.Builder().url(url).get())
    }

    // ---- live TV -----------------------------------------------------------

    /**
     * Channels with what's on now and next (the public API, the same guide as
     * the site's Live TV). [category] is a slug ("sports"); [channels] limits
     * it to those slugs (the starred ones); [query] matches a channel's name,
     * number or call sign, or a program on in the next 3 hours ("football").
     * Pages hold up to 200.
     */
    suspend fun liveNow(
        category: String? = null,
        channels: List<String>? = null,
        query: String? = null,
        /** Also each channel's schedule for a grid this many hours wide. */
        hours: Int? = null,
        /** With [hours]: the grid starts this many minutes after the current half hour. */
        ahead: Int = 0,
        page: Int = 1,
        perPage: Int = 100,
    ): LiveNowResponse {
        val url = "$base/api/v1/live/now".toHttpUrl().newBuilder()
            .apply {
                category?.let { addQueryParameter("category", it) }
                channels?.let { addQueryParameter("channels", it.joinToString(",")) }
                query?.trim()?.takeIf { it.isNotEmpty() }?.let { addQueryParameter("q", it) }
                hours?.let { addQueryParameter("hours", it.toString()) }
                addQueryParameter("apps", liveApps().joinToString(","))
                if (ahead > 0) addQueryParameter("ahead", ahead.toString())
                addQueryParameter("page", page.toString())
                addQueryParameter("per_page", perPage.toString())
            }
            .build()
        return call(Request.Builder().url(url).get())
    }

    /** The channels starred on the site (signed in only). */
    suspend fun favoriteChannels(): List<String> = get<FavoriteChannels>("/api/favorites/channels").channels

    /** Stars a channel (or unstars it); the starred list after, in order. Same list as the site's. */
    suspend fun starChannel(slug: String, on: Boolean): List<String> =
        send<FavoriteChannels>(if (on) "PUT" else "DELETE", "/api/favorites/channels/$slug").channels

    /**
     * Settings → Report a problem (data/Diagnostics.kt): sends the report,
     * with this TV's key when it has one so the site knows who it's from.
     * The report's number, to tell the person.
     */
    suspend fun reportProblem(installId: String, report: Diagnostics.Report, problem: String): ReportSent {
        val payload = buildJsonObject {
            put("install_id", installId)
            put("version", BuildConfig.VERSION_NAME)
            put("problem", problem)
            put("summary", report.summary)
            put("info", report.info.toString())
            put("logs", report.logs)
        }
        return send<ReportSent>("POST", "/api/app/report", payload.toString())
    }

    // ---- plumbing ----------------------------------------------------------

    private suspend inline fun <reified T> get(path: String): T = call(Request.Builder().url(base + path).get())

    private suspend inline fun <reified T> send(method: String, path: String, payload: String? = null): T =
        call(Request.Builder().url(base + path).method(method, payload?.let(::body) ?: if (method == "DELETE") null else body("{}")))

    private suspend inline fun <reified T> call(builder: Request.Builder): T = withContext(Dispatchers.IO) {
        session.token?.let { builder.header("Authorization", "Bearer $it") }
        http.newCall(builder.build()).execute().use { res ->
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                if (res.code == 401) signOutIfKeyGone(res.request.url.encodedPath, text)
                throw failure(res.code, text)
            }
            json.decodeFromString<T>(text)
        }
    }

    /**
     * A 401 with our key: forget the key only if the server confirms it's
     * gone (deleted on the site, or replaced by signing in again). A 401 for
     * any other reason must not sign the TV out.
     */
    private fun signOutIfKeyGone(path: String, text: String) {
        val token = session.token ?: return
        android.util.Log.w("Ember", "401 from $path: $text")
        val gone = runCatching {
            http.newCall(Request.Builder().url("$base/api/me").header("Authorization", "Bearer $token").get().build())
                .execute().use { res -> res.isSuccessful && res.body?.string()?.trim() == "null" }
        }.getOrDefault(false)
        if (gone && session.token == token) session.clear()
    }

    private fun body(text: String): RequestBody = text.toRequestBody(jsonType)

    private fun failure(status: Int, text: String?): ApiException {
        val message = text?.let { runCatching { json.decodeFromString<ApiError>(it).error }.getOrNull() }
        return ApiException(status, message ?: "Request failed ($status).")
    }
}

/** Runs the call; cancelling the coroutine cancels it (a held request ends at once). */
private suspend fun okhttp3.Call.await(): okhttp3.Response =
    kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) {
                if (!cont.isCancelled) cont.resumeWith(Result.failure(e))
            }
            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                cont.resumeWith(Result.success(response))
            }
        })
    }
