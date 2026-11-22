package app.ember.tv.ui.account

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Text
import app.ember.tv.BuildConfig
import app.ember.tv.launch.AutopilotSetup
import app.ember.tv.ui.components.ButtonKind
import app.ember.tv.ui.components.EmberButton
import app.ember.tv.ui.components.EmberDialog
import app.ember.tv.ui.components.Icons
import app.ember.tv.ui.theme.Ember
import app.ember.tv.ui.theme.EmberType

/**
 * "Let Ember press the buttons for you": the autopilot (website build only)
 * switches Heat Live to a channel and starts VOD Ultra titles. Asked once
 * signed in (MainActivity), at most once a day, until it's on; Not now means
 * never again (Settings still has it).
 */
object AutopilotPrompt {
    private const val PREFS = "autopilot_prompt"
    private const val KEY_LATER = "later_at"
    private const val KEY_DECLINED = "declined"
    private const val AGAIN_AFTER_MS = 24 * 60 * 60 * 1000L

    fun due(context: Context): Boolean {
        if (!BuildConfig.AUTOPILOT || AutopilotSetup.isOn(context)) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DECLINED, false)) return false
        return System.currentTimeMillis() - prefs.getLong(KEY_LATER, 0L) > AGAIN_AFTER_MS
    }

    /** Started but not finished: ask again tomorrow. */
    fun later(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_LATER, System.currentTimeMillis()).apply()
    }

    fun decline(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DECLINED, true).apply()
    }
}

/** Where they are in turning it on, read again whenever Ember comes back on screen. */
private enum class AutopilotStep { TurnOn, Reinstall, On }

private fun currentStep(context: Context): AutopilotStep = when {
    AutopilotSetup.isOn(context) -> AutopilotStep.On
    AutopilotSetup.restricted(context) == true -> AutopilotStep.Reinstall
    else -> AutopilotStep.TurnOn
}

/** What to do now, with a button for it. Shared by the prompt and Settings. */
@Composable
fun AutopilotSteps(focus: FocusRequester? = null, onOn: () -> Unit = {}, extraButtons: @Composable () -> Unit = {}) {
    val context = LocalContext.current
    var step by remember { mutableStateOf(currentStep(context)) }
    var refresh by remember { mutableIntStateOf(0) }
    var noScreen by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(refresh) {
        step = currentStep(context)
        if (step == AutopilotStep.On) onOn()
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            when (step) {
                AutopilotStep.On -> "It's on."
                // Installed from a downloaded file: Android keeps the switch
                // off for good, and TV settings can't lift that.
                AutopilotStep.Reinstall ->
                    "Android won't let it be turned on here: this copy of the app was installed from a downloaded file. " +
                        "Install it again with ${BuildConfig.APP_NAME} Installer: open Downloader and type ${AutopilotSetup.INSTALLER_CODE}. " +
                        "It replaces this copy (sign in again afterwards), and then the setting works."
                AutopilotStep.TurnOn -> "Turn on \"${BuildConfig.APP_NAME} autopilot\" (choose Enable, then OK), then press BACK."
            },
            style = EmberType.bodyMd,
            color = if (step == AutopilotStep.On) Ember.primary else Ember.onSurface,
        )
        if (noScreen) Text(
            "This box doesn't open that screen directly. Look in Settings → Accessibility → ${BuildConfig.APP_NAME} autopilot.",
            style = EmberType.bodySm, color = Ember.outline,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (step == AutopilotStep.TurnOn) EmberButton("Open the setting", {
                noScreen = !AutopilotSetup.openSwitch(context)
                refresh++
            }, if (focus != null) Modifier.focusRequester(focus) else Modifier, icon = Icons.OPEN)
            extraButtons()
        }
    }
}

@Composable
fun AutopilotDialog(onDone: () -> Unit) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    EmberDialog("Let the app press the buttons for you", onDismiss = { AutopilotPrompt.later(context); onDone() }) {
        Text(
            "With the autopilot on, picking a live channel switches Heat Live to it, and VOD Ultra titles start playing, " +
                "as if you pressed the buttons. Android asks you to turn it on yourself, once.",
            style = EmberType.bodyMd, color = Ember.onSurfaceVariant,
        )
        AutopilotSteps(focus, onOn = onDone) {
            EmberButton("Not now", { AutopilotPrompt.decline(context); onDone() }, kind = ButtonKind.Secondary)
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}
