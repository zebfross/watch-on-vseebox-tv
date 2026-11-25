package app.ember.tv.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** (season, episode) to when it was last started, in ms. */
typealias Watched = Map<Pair<Int, Int>, Long>

/**
 * The episodes of a show someone has started, counted as watched (we can't
 * tell how much they watched): marked on the show's page, which opens at the
 * next one ([upNext]). Signed in, they're kept with the account on the site
 * (server/watched.gleam), so Play on TV from the website counts too; signed
 * out, on this box.
 */
object WatchedEpisodes {
    private const val PREFS = "watched_episodes"
    /** Shows kept on the box, signed out: the most recent this many. */
    private const val MAX_SHOWS = 300

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun load(context: Context, api: Api, card: Card, signedIn: Boolean): Watched =
        if (signedIn) {
            runCatching { api.watched(card) }
                .map { list -> list.associate { (it.season to it.episode) to it.at * 1000 } }
                .getOrElse { emptyMap() }
        } else local(context, card)

    /** They just started [season] [episode] of [card]. */
    fun mark(context: Context, api: Api, card: Card, season: Int, episode: Int, signedIn: Boolean) {
        if (signedIn) {
            scope.launch { runCatching { api.markWatched(card, season, episode) } }
            return
        }
        val now = System.currentTimeMillis()
        val updated = local(context, card) + ((season to episode) to now)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(card.key, encode(updated)).apply()
        // Keep the box's list bounded: drop the shows started longest ago.
        val all = prefs.all
        if (all.size > MAX_SHOWS) {
            val oldest = all.entries
                .sortedBy { e -> decode(e.value as? String).values.maxOrNull() ?: 0L }
                .take(all.size - MAX_SHOWS)
            prefs.edit().apply { oldest.forEach { remove(it.key) } }.apply()
        }
    }

    /**
     * The episode to show first: the one after the last started (the next
     * season's first, after a season's last), or that one again if it was
     * the last there is. Null if none were started.
     */
    fun upNext(seasons: List<Season>, watched: Watched): Pair<Int, Int>? {
        val (last, _) = watched.maxByOrNull { it.value } ?: return null
        // Specials (season 0) aren't in the running order.
        val order = seasons.filter { it.number > 0 }.sortedBy { it.number }
            .flatMap { s -> s.episodes.map { it.episode }.sorted().map { s.number to it } }
        val i = order.indexOf(last)
        return when {
            i < 0 -> last.takeIf { (s, e) -> seasons.any { it.number == s && it.episodes.any { x -> x.episode == e } } }
            i + 1 < order.size -> order[i + 1]
            else -> last
        }
    }

    private fun local(context: Context, card: Card): Watched =
        decode(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(card.key, null))

    /** "3.1@1764000000000,3.2@…" */
    private fun encode(w: Watched): String =
        w.entries.joinToString(",") { (k, at) -> "${k.first}.${k.second}@$at" }

    private fun decode(text: String?): Watched =
        text.orEmpty().split(',').mapNotNull { part ->
            val (se, at) = part.split('@').takeIf { it.size == 2 } ?: return@mapNotNull null
            val (s, e) = se.split('.').takeIf { it.size == 2 } ?: return@mapNotNull null
            val key = (s.toIntOrNull() ?: return@mapNotNull null) to (e.toIntOrNull() ?: return@mapNotNull null)
            key to (at.toLongOrNull() ?: return@mapNotNull null)
        }.toMap()
}
