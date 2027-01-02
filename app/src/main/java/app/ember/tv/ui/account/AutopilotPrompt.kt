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
import app.ember.tv.R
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
 * never again (Settings still has it). Once it has been on, it is also asked
 * for when it turns off (Android does that on app updates, and some boxes do
 * it on every restart), even when nobody is signed in on the TV. On that
 * re-enable prompt Not now asks again tomorrow instead of declining for good,
 * because the box can turn it off again at any time.
 */
object AutopilotPrompt {
    private const val PREFS = "autopilot_prompt"
    private const val KEY_LATER = "later_at"
    private const val KEY_DECLINED = "declined"
    private const val KEY_WAS_ON = "was_on"
    private const val AGAIN_AFTER_MS = 24 * 60 * 60 * 1000L

    /** Remember whether the autopilot was on at any point (checked when the app comes to the front). */
    fun noteState(context: Context) {
        if (!BuildConfig.AUTOPILOT || !AutopilotSetup.isOn(context)) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_WAS_ON, true)
            .putBoolean(KEY_DECLINED, false)
            .putLong(KEY_LATER, 0L)
            .apply()
    }

    /** It was on before (an update or another service turned it off, say). */
    fun wasOn(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_WAS_ON, false)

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
    // Whether this box has an Accessibility screen Ember can open itself.
    // False: the button opens the Settings app instead, and the text says
    // where to look (an Android 11 box answered the accessibility Intents
    // with Android TV's stub: "You don't have an app that can do this").
    var direct by remember { mutableStateOf(AutopilotSetup.hasAccessibilityScreen(context)) }
    // Where the button got to, once pressed (null until then).
    var opened by remember { mutableStateOf<AutopilotSetup.SwitchScreen?>(null) }
    // Whether the button has been pressed. Back here with it still off after
    // a press means that screen didn't open: some boxes answer with Android
    // TV's stub ("You don't have an app that can do this"), so say how to
    // turn it on by hand.
    var pressed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(refresh) {
        step = currentStep(context)
        direct = AutopilotSetup.hasAccessibilityScreen(context)
        if (step == AutopilotStep.On) onOn()
    }
    val label = context.getString(R.string.autopilot_label)
    val where = "Settings → Device Preferences → Accessibility → \"$label\""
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
                AutopilotStep.TurnOn -> if (direct) {
                    "Turn on \"$label\" (choose Enable, then OK), then press BACK."
                } else {
                    "This box doesn't open the Accessibility screen from apps, so look in $where by hand. " +
                        "If there's no Accessibility there, this box's Android doesn't include it: VOD Ultra titles " +
                        "then can't be started for you, and Ember just opens VOD Ultra to search in."
                }
            },
            style = EmberType.bodyMd,
            color = if (step == AutopilotStep.On) Ember.primary else Ember.onSurface,
        )
        val manual = pressed || opened == AutopilotSetup.SwitchScreen.None ||
            (opened == AutopilotSetup.SwitchScreen.Settings && direct)
        if (step == AutopilotStep.TurnOn && manual) Text(
            when {
                opened == AutopilotSetup.SwitchScreen.None ->
                    "Nothing opened that could show it. Look in $where by hand: if this box has no Accessibility there, its Android doesn't include it."
                opened == AutopilotSetup.SwitchScreen.Settings ->
                    "This box opened Settings instead: look in $where."
                // Pressed it and came back with the autopilot still off: the
                // screen didn't open (Android TV's stub says "You don't have
                // an app that can do this"), so give the way in by hand.
                else ->
                    "Not on yet. If that said \"You don't have an app that can do this\", turn it on by hand: " +
                        "$where → Enable → OK, then press BACK."
            },
            style = EmberType.bodySm, color = Ember.outline,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (step == AutopilotStep.TurnOn) EmberButton(if (direct) "Open the setting" else "Open Settings", {
                pressed = true
                opened = AutopilotSetup.openSwitch(context)
                refresh++
            }, if (focus != null) Modifier.focusRequester(focus) else Modifier, icon = Icons.OPEN)
            extraButtons()
        }
    }
}

@Composable
fun AutopilotDialog(onDone: () -> Unit) {
    val context = LocalContext.current
    val again = AutopilotPrompt.wasOn(context)
    val focus = remember { FocusRequester() }
    EmberDialog(if (again) "Turn the autopilot back on?" else "Let the app press the buttons for you", onDismiss = { AutopilotPrompt.later(context); onDone() }) {
        Text(
            if (again) {
                "Android turns the autopilot off when the app updates, and some boxes turn it off when they restart. " +
                    "Turn it back on so picking a live channel still switches Heat Live to it and VOD Ultra titles " +
                    "still start playing, as if you pressed the buttons."
            } else {
                "With the autopilot on, picking a live channel switches Heat Live to it, and VOD Ultra titles start playing, " +
                    "as if you pressed the buttons. Android asks you to turn it on yourself, once."
            },
            style = EmberType.bodyMd, color = Ember.onSurfaceVariant,
        )
        AutopilotSteps(focus, onOn = onDone) {
            EmberButton("Not now", {
                // After it has been on, Not now means later: the box may turn it
                // off again on the next restart or update.
                if (again) AutopilotPrompt.later(context) else AutopilotPrompt.decline(context)
                onDone()
            }, kind = ButtonKind.Secondary)
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}
