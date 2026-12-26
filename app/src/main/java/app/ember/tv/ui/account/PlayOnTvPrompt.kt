package app.ember.tv.ui.account

import app.ember.tv.BuildConfig

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.ember.tv.launch.HeatVodReady
import app.ember.tv.launch.PlayListenerService
import app.ember.tv.ui.components.ButtonKind
import app.ember.tv.ui.components.EmberButton
import app.ember.tv.ui.components.EmberDialog
import app.ember.tv.ui.components.Icons
import app.ember.tv.ui.theme.Ember
import app.ember.tv.ui.theme.EmberType

/**
 * "One more step for Play on TV": without "Display over other apps",
 * Android stops Ember opening a title sent from the website unless Ember is
 * on screen, and nothing says why. So, once signed in, we ask: right after
 * signing in, and on later starts at most once a day until it's allowed.
 */
object PlayOnTvPrompt {
    private const val PREFS = "play_on_tv"
    private const val KEY_LATER = "later_at"
    private const val AGAIN_AFTER_MS = 24 * 60 * 60 * 1000L

    /** Whether to ask now. [justSignedIn]: always (unless it's allowed). */
    fun due(context: Context, justSignedIn: Boolean): Boolean {
        if (PlayListenerService.canOpenFromBackground(context)) return false
        if (justSignedIn) return true
        val later = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LATER, 0L)
        return System.currentTimeMillis() - later > AGAIN_AFTER_MS
    }

    fun later(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LATER, System.currentTimeMillis()).apply()
    }
}

@Composable
fun PlayOnTvPermissionDialog(onDone: () -> Unit) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    var noScreen by remember { mutableStateOf(false) }
    val later = { PlayOnTvPrompt.later(context); onDone() }
    EmberDialog("One more step for Play on TV", onDismiss = later) {
        Text(
            "So titles you send from your phone open here even when the app isn't on screen, " +
                "allow it to display over other apps. Android's setting for it opens next: turn on ${BuildConfig.APP_NAME}, then press BACK.",
            style = EmberType.bodyMd, color = Ember.onSurfaceVariant,
        )
        if (noScreen) Text(
            "This box doesn't open that screen directly. Look in Settings → Apps → Special app access → Display over other apps → ${BuildConfig.APP_NAME}.",
            style = EmberType.bodySm, color = Ember.outline,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            EmberButton("Allow", {
                if (PlayListenerService.askToOpenFromBackground(context)) onDone() else noScreen = true
            }, Modifier.focusRequester(focus), icon = Icons.OPEN)
            EmberButton("Not now", later, kind = ButtonKind.Secondary)
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

/**
 * "Let Ember open Heat VOD": Usage access, so a title opens once Heat VOD
 * has finished starting (launch/HeatVodReady.kt). Asked when a Heat VOD
 * title is played (launch/HeatVodLaunchActivity.kt), until it's allowed.
 * Not now (or BACK) means never again (user, 2026-11-20); Settings still has
 * the switch. Allow, then leaving it off, asks again a day later.
 */
object HeatVodStartPrompt {
    private const val PREFS = "heat_vod_start"
    private const val KEY_LATER = "later_at"
    private const val KEY_DECLINED = "declined"
    private const val AGAIN_AFTER_MS = 24 * 60 * 60 * 1000L

    fun due(context: Context): Boolean {
        if (HeatVodReady.hasAccess(context)) return false
        // The autopilot sees Heat VOD's home screen itself: Usage access isn't
        // needed (HeatVodLaunchActivity), so don't send them to its long list.
        // Only while the service is actually connected: enabled with it dead
        // sees nothing, and the title would wait forever.
        if (app.ember.tv.launch.UltraAutopilot.isRunning()) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DECLINED, false)) return false
        return System.currentTimeMillis() - prefs.getLong(KEY_LATER, 0L) > AGAIN_AFTER_MS
    }

    /** Allow was pressed: if it's still off, ask again tomorrow. */
    fun later(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LATER, System.currentTimeMillis()).apply()
    }

    /** Not now: don't ask again. */
    fun decline(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_DECLINED, true).apply()
    }
}

/** [onAllowing]: Android's switch is open. [onLater]: Not now, or BACK. */
@Composable
fun HeatVodStartDialog(onAllowing: () -> Unit, onLater: () -> Unit) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    var noScreen by remember { mutableStateOf(false) }
    val later = { HeatVodStartPrompt.decline(context); onLater() }
    EmberDialog("Let ${BuildConfig.APP_NAME} open Heat VOD", onDismiss = later) {
        Text(
            "Allows a smoother experience when playing titles in the Heat VOD app.",
            style = EmberType.bodyMd, color = Ember.onSurfaceVariant,
        )
        if (noScreen) Text(
            "This box doesn't open that screen directly. Look in Settings → Apps → Special app access → Usage access → ${BuildConfig.APP_NAME}.",
            style = EmberType.bodySm, color = Ember.outline,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            EmberButton("Allow", {
                // Ask again tomorrow if it wasn't turned on after all.
                HeatVodStartPrompt.later(context)
                if (HeatVodReady.askForAccess(context)) onAllowing() else noScreen = true
            }, Modifier.focusRequester(focus), icon = Icons.OPEN)
            EmberButton("Not now", later, kind = ButtonKind.Secondary)
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}
