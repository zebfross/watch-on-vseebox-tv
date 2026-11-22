package app.ember.tv.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.ember.tv.BuildConfig
import app.ember.tv.data.AppVersion
import app.ember.tv.ui.components.ButtonKind
import app.ember.tv.ui.components.EmberButton
import app.ember.tv.ui.components.EmberDialog
import app.ember.tv.ui.theme.Ember
import app.ember.tv.ui.theme.EmberType
import app.ember.tv.update.Updater.State
import kotlinx.coroutines.launch

/**
 * The update offer, over everything: shown when [Updater] finds a newer
 * version (on startup, or from Settings), and while it downloads. "Later"
 * hides it until Ember next starts.
 */
@Composable
fun UpdatePrompt() {
    if (!BuildConfig.SELF_UPDATE) return
    val state by Updater.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // A new state can replace the dialog's buttons: focus the new first one.
    val first = remember { FocusRequester() }
    var shown by remember { mutableIntStateOf(0) }
    fun later() { Updater.dismissed = true; shown++ }
    fun go(v: AppVersion) { scope.launch { Updater.install(context, v) } }
    val s = state
    if (Updater.dismissed && (s is State.Available || s is State.NeedsPermission)) return
    when (s) {
        is State.Available -> EmberDialog("${BuildConfig.APP_NAME} ${s.version.versionName} is out", ::later) {
            Text(
                "You have ${BuildConfig.VERSION_NAME}." + if (s.version.notes.isNotBlank()) " New: ${s.version.notes}" else "",
                style = EmberType.bodyMd, color = Ember.onSurfaceVariant,
            )
            Buttons(first, "Update now", { go(s.version) }, "Later", ::later)
        }
        is State.NeedsPermission -> EmberDialog("Allow ${BuildConfig.APP_NAME} to install its update", ::later) {
            Text(
                "In the Settings screen that opened, turn on \"Allow from this source\" for ${BuildConfig.APP_NAME}, press Back, then choose Update now.",
                style = EmberType.bodyMd, color = Ember.onSurfaceVariant,
            )
            Buttons(first, "Update now", { go(s.version) }, "Later", ::later)
        }
        is State.Downloading -> EmberDialog("Downloading ${BuildConfig.APP_NAME} ${s.version.versionName}", {}) {
            Text("${(s.done * 100).toInt()}%", style = EmberType.headlineMd, color = Ember.primary)
        }
        is State.Installing -> EmberDialog("Installing ${BuildConfig.APP_NAME} ${s.version.versionName}", {}) {
            Text(
                "Android asks you to confirm. The app closes and opens again as the new version.",
                style = EmberType.bodyMd, color = Ember.onSurfaceVariant,
            )
        }
        is State.Failed -> EmberDialog("The update didn't work", { Updater.reset() }) {
            Text(s.message, style = EmberType.bodyMd, color = Ember.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                EmberButton("OK", { Updater.reset() }, Modifier.focusRequester(first), kind = ButtonKind.Primary)
            }
        }
        else -> return
    }
    LaunchedEffect(s::class, shown) { runCatching { first.requestFocus() } }
}

@Composable
private fun Buttons(first: FocusRequester, yes: String, onYes: () -> Unit, no: String, onNo: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        EmberButton(yes, onYes, Modifier.focusRequester(first), kind = ButtonKind.Primary)
        EmberButton(no, onNo)
    }
}

