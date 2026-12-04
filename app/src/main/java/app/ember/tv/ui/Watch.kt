package app.ember.tv.ui

import android.content.Context
import app.ember.tv.data.Card
import app.ember.tv.data.Telemetry
import app.ember.tv.data.TitleDetail
import app.ember.tv.launch.EpisodeLaunch
import app.ember.tv.launch.UltraAutopilot
import app.ember.tv.launch.WatchLauncher

/** The box apps a title can be watched in, best first. */
enum class WatchApp(val key: String, val label: String, val pkg: String) {
    HeatVod("heatvod", "Heat VOD", WatchLauncher.HEAT_VOD),
    VodUltra("heatvod_ultra", "VOD Ultra", "com.google.heatvodultra"),
}

/**
 * Which apps carry this title, from its detail. Before the detail arrives we
 * assume Heat VOD, which carries nearly the whole catalog.
 */
fun watchApps(detail: TitleDetail?, context: Context? = null): List<Pair<WatchApp, String?>> {
    val all = if (detail == null) listOf(WatchApp.HeatVod to null)
    else WatchApp.entries.mapNotNull { app ->
        detail.apps.firstOrNull { it.key == app.key }?.let { app to it.quality }
    }
    // Only the apps on this box: a button for one that isn't would only say so.
    return if (context == null) all else all.filter { (app, _) -> WatchLauncher.isInstalled(context, app.pkg) }
}

/**
 * When a title is only in apps this box doesn't have: which ("VOD Ultra"),
 * to say so instead of offering them. Null when one it has carries it, or
 * no app does.
 */
fun missingApps(detail: TitleDetail?, context: Context): String? {
    if (detail == null) return null
    val carrying = watchApps(detail)
    if (carrying.isEmpty() || watchApps(detail, context).isNotEmpty()) return null
    return carrying.joinToString(" or ") { it.first.label }
}

/**
 * A trailer (its YouTube id), in the box's YouTube app; failing that,
 * whatever opens YouTube links. Returns a message to show if nothing can.
 */
fun playTrailer(context: Context, youtubeId: String): String? {
    val url = android.net.Uri.parse("https://www.youtube.com/watch?v=$youtubeId")
    val view = android.content.Intent(android.content.Intent.ACTION_VIEW, url)
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    for (pkg in listOf("com.google.android.youtube.tv", "com.google.android.youtube", null)) {
        try {
            context.startActivity(android.content.Intent(view).apply { if (pkg != null) setPackage(pkg) })
            return null
        } catch (_: android.content.ActivityNotFoundException) {
        }
    }
    return "This box has no app that plays YouTube videos."
}

/** Opens [card] in [app]; with [episode], starts that episode in Heat VOD;
 *  with [ultraEpisode] (season to episode), the autopilot finds and plays it
 *  in VOD Ultra. Returns a message to show, if any. */
fun watch(
    context: Context,
    card: Card,
    app: WatchApp,
    episode: EpisodeLaunch? = null,
    ultraEpisode: Pair<Int, Int>? = null,
    /** "tv", or "phone" for Play on TV: for the usage counts (data/Telemetry.kt). */
    via: String = "tv",
    /** Heat VOD: a server the person picked on the site, and its fallbacks
     *  (empty when they didn't pick one). Both apps: the audio track and the
     *  subtitle chosen on the website. */
    servers: List<Int> = emptyList(),
    /** [servers]'s first is a server the person picked: wait for it to load. */
    chosenServer: Boolean = false,
    audio: String? = null,
    subtitle: String? = null,
): String? {
    val message = openIn(context, card, app, episode, ultraEpisode, servers, chosenServer, audio, subtitle)
    if (message?.contains("isn't installed") != true) {
        Telemetry.watched(
            context,
            app = if (app == WatchApp.HeatVod) "heatvod" else "vodultra",
            kind = if (episode != null || ultraEpisode != null) "episode" else card.type,
            titleKey = card.key,
            title = card.title,
            via = via,
        )
    }
    return message
}

private fun openIn(
    context: Context,
    card: Card,
    app: WatchApp,
    episode: EpisodeLaunch?,
    ultraEpisode: Pair<Int, Int>?,
    servers: List<Int> = emptyList(),
    chosenServer: Boolean = false,
    audio: String? = null,
    subtitle: String? = null,
): String? = when (app) {
    WatchApp.HeatVod ->
        if (WatchLauncher.openInHeatVod(context, card, episode, servers, chosenServer, audio, subtitle)) null
        else "Heat VOD isn't installed on this box."
    WatchApp.VodUltra -> {
        // With the autopilot on and connected, it searches and presses Play in
        // VOD Ultra, then puts the player on the chosen audio track and
        // subtitle. The switch can be on with the service dead: then it can't,
        // and the message mustn't promise it.
        val autopilot = UltraAutopilot.isEnabled(context) && UltraAutopilot.isRunning()
        if (autopilot) UltraAutopilot.request(card.title, ultraEpisode, audio, subtitle)
        val ep = ultraEpisode?.let { " season ${it.first}, episode ${it.second} of" }.orEmpty()
        when {
            !WatchLauncher.openVodUltra(context, fresh = autopilot) -> "VOD Ultra isn't installed on this box."
            autopilot && ultraEpisode != null -> "VOD Ultra is opening: the autopilot will find$ep \"${card.title}\" and play it."
            autopilot -> "VOD Ultra is opening: the autopilot will find \"${card.title}\" and press Play."
            else -> "VOD Ultra is opening: the autopilot isn't running, so search for$ep \"${card.title}\" there."
        }
    }
}
