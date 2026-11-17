package app.ember.tv.ui

import android.content.Context
import app.ember.tv.data.Card
import app.ember.tv.data.TitleDetail
import app.ember.tv.launch.UltraAutopilot
import app.ember.tv.launch.WatchLauncher

/** The box apps a title can be watched in, best first. */
enum class WatchApp(val key: String, val label: String) {
    HeatVod("heatvod", "Heat VOD"),
    VodUltra("heatvod_ultra", "VOD Ultra"),
}

/**
 * Which apps carry this title, from its detail. Before the detail arrives we
 * assume Heat VOD, which carries nearly the whole catalog.
 */
fun watchApps(detail: TitleDetail?): List<Pair<WatchApp, String?>> {
    if (detail == null) return listOf(WatchApp.HeatVod to null)
    return WatchApp.entries.mapNotNull { app ->
        detail.apps.firstOrNull { it.key == app.key }?.let { app to it.quality }
    }
}

/** Opens [card] in [app]. Returns a message to show if it couldn't. */
fun watch(context: Context, card: Card, app: WatchApp): String? = when (app) {
    WatchApp.HeatVod ->
        if (WatchLauncher.openInHeatVod(context, card)) null
        else "Heat VOD isn't installed on this box."
    WatchApp.VodUltra -> {
        // With the autopilot on, it searches and presses Play in VOD Ultra.
        val autopilot = UltraAutopilot.isEnabled(context)
        if (autopilot) UltraAutopilot.request(card.title)
        when {
            !WatchLauncher.openVodUltra(context, fresh = autopilot) -> "VOD Ultra isn't installed on this box."
            autopilot -> "VOD Ultra is opening: Ember will find \"${card.title}\" and press Play."
            else -> "VOD Ultra is opening: search for \"${card.title}\" there."
        }
    }
}
