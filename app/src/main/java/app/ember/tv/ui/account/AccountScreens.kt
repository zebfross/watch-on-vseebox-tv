package app.ember.tv.ui.account

import app.ember.tv.R
import androidx.compose.foundation.background
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.ember.tv.BuildConfig
import app.ember.tv.data.Api
import app.ember.tv.data.Session
import app.ember.tv.ui.components.ButtonKind
import app.ember.tv.ui.components.EmberButton
import app.ember.tv.ui.components.EmberDialog
import app.ember.tv.ui.components.EmberSurface
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import app.ember.tv.ui.components.EmberTextField
import app.ember.tv.ui.components.Icon
import app.ember.tv.ui.components.Icons
import app.ember.tv.ui.components.Rounded
import app.ember.tv.ui.theme.Ember
import app.ember.tv.ui.theme.EmberType
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.activity.compose.BackHandler
import app.ember.tv.data.ApiException
import app.ember.tv.data.PairStatus
import app.ember.tv.data.Pairing
import app.ember.tv.ui.components.QrCode

private val siteHost: String get() = BuildConfig.API_BASE.substringAfter("://").trimEnd('/')

/**
 * Signing in. The main way is from a phone: scan the QR code, approve on the
 * site, and the TV signs itself in (server/tv_pairing.gleam). Email and
 * password with the remote are still there for anyone without a phone handy.
 */
@Composable
fun SignInScreen(api: Api, onCancel: () -> Unit) {
    var withPassword by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxSize().background(Ember.surfaceLowest)
            .background(Brush.radialGradient(listOf(Ember.primaryContainer.copy(alpha = 0.14f), Color.Transparent), radius = 1100f)),
        contentAlignment = Alignment.Center,
    ) {
        if (withPassword) PasswordSignIn(api, onBack = { withPassword = false })
        else PhoneSignIn(api, onUsePassword = { withPassword = true }, onCancel = onCancel)
    }
}

@Composable
private fun Brand() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)).background(Ember.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(Icons.MOVIE, size = 22.dp, tint = Ember.surfaceLowest)
        }
        Column {
            Text(BuildConfig.APP_NAME, style = EmberType.headlineMd, color = Ember.primary)
            Text(app.ember.tv.BuildConfig.TAGLINE, style = EmberType.labelMd, color = Ember.onSurfaceVariant)
        }
    }
}

/** The QR code and code to type, while asking the site every few seconds. */
@Composable
private fun PhoneSignIn(api: Api, onUsePassword: () -> Unit, onCancel: () -> Unit) {
    var pairing by remember { mutableStateOf<Pairing?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var secondsLeft by remember { mutableStateOf(0) }
    val buttonFocus = remember { FocusRequester() }

    // Get a code, then ask until it's approved; a code that runs out is
    // swapped for a new one, so the screen can be left up.
    LaunchedEffect(Unit) {
        while (true) {
            val p = try {
                api.startPairing()
            } catch (e: Exception) {
                problem = "Can't reach $siteHost. Check the internet connection."
                pairing = null
                delay(10_000)
                continue
            }
            pairing = p; problem = null
            val ends = System.currentTimeMillis() + p.expiresIn * 1000L
            var renew = false
            while (!renew) {
                secondsLeft = ((ends - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0)
                delay(p.interval * 1000L)
                // A dropped connection just means asking again next time.
                runCatching { api.checkPairing(p) }
                    .onSuccess { status ->
                        when (status) {
                            PairStatus.Waiting -> if (System.currentTimeMillis() > ends) renew = true
                            PairStatus.Expired -> renew = true
                            // The session now holds the key: the app moves on to the lists.
                            is PairStatus.SignedIn -> return@LaunchedEffect
                        }
                    }
                    .onFailure { e -> if (e is ApiException && e.status != 429) problem = e.message }
            }
        }
    }

    Row(
        Modifier.background(Ember.surfaceContainer.copy(alpha = 0.92f), Rounded).padding(32.dp),
        horizontalArrangement = Arrangement.spacedBy(36.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(220.dp).clip(Rounded).background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            val p = pairing
            if (p != null) QrCode(p.url, Modifier.size(208.dp))
            else Text("…", style = EmberType.headlineLg, color = Color.Black)
        }
        Column(Modifier.width(380.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Brand()
            Text("Sign in with your phone", style = EmberType.headlineLg, color = Ember.onSurface)
            Text(
                "Scan the code with your phone's camera and approve this TV. You'll sign in to $siteHost there if you need to.",
                style = EmberType.bodyMd, color = Ember.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Or go to", style = EmberType.bodyMd, color = Ember.onSurfaceVariant)
                Text("$siteHost/tv", style = EmberType.titleMd, color = Ember.onSurface)
            }
            Text(
                pairing?.code ?: "····-····",
                style = EmberType.headlineXl.copy(letterSpacing = androidx.compose.ui.unit.TextUnit(4f, androidx.compose.ui.unit.TextUnitType.Sp)),
                color = Ember.primary,
            )
            Text(
                problem ?: when {
                    pairing == null -> "Getting a code…"
                    secondsLeft > 0 -> "Waiting for your phone · new code in ${(secondsLeft + 59) / 60} min"
                    else -> "Waiting for your phone…"
                },
                style = EmberType.bodySm,
                color = if (problem != null) Ember.error else Ember.outline,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EmberButton(
                    "Use email and password instead", onUsePassword,
                    Modifier.focusRequester(buttonFocus), icon = Icons.PERSON,
                )
                EmberButton("Not now", onCancel)
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { buttonFocus.requestFocus() } }
}

/** Email and password, typed with the remote; the app then keeps an API key. */
@Composable
private fun PasswordSignIn(api: Api, onBack: () -> Unit) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val emailFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val submit: () -> Unit = {
        if (!busy && email.isNotBlank() && password.isNotEmpty()) {
            busy = true; error = null
            scope.launch {
                runCatching { api.signIn(email.trim(), password) }
                    .onFailure { error = it.message ?: "Couldn't sign in." }
                busy = false
            }
        }
    }
    BackHandler(onBack = onBack)

    Column(
        Modifier.width(420.dp).background(Ember.surfaceContainer.copy(alpha = 0.9f), Rounded).padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Brand()
        Text(
            "Sign in with your $siteHost account to see your lists.",
            style = EmberType.bodyMd, color = Ember.onSurfaceVariant,
        )
        EmberTextField(
            email, { email = it }, "Email",
            Modifier.fillMaxWidth().focusRequester(emailFocus),
            keyboardType = KeyboardType.Email, imeAction = ImeAction.Next,
            onSubmit = { passwordFocus.requestFocus() },
        )
        EmberTextField(
            password, { password = it }, "Password",
            Modifier.fillMaxWidth().focusRequester(passwordFocus),
            password = true, imeAction = ImeAction.Go, onSubmit = submit,
        )
        error?.let { Text(it, style = EmberType.bodySm, color = Ember.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            EmberButton(if (busy) "Signing in…" else "Sign in", submit, kind = ButtonKind.Primary, icon = Icons.PERSON)
            EmberButton("Use my phone", onBack)
        }
        Text(
            "No account yet? Make one at $siteHost.",
            style = EmberType.bodySm, color = Ember.outline,
        )
    }
    LaunchedEffect(Unit) { emailFocus.requestFocus() }
}

/** In place of a screen that needs an account, when signed out. */
@Composable
fun SignInNeeded(title: String, text: String, contentFocus: FocusRequester, onSignIn: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(start = 32.dp, end = 40.dp, top = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text(title, style = EmberType.headlineXl, color = Ember.onSurface)
        Text(text, style = EmberType.bodyMd, color = Ember.onSurfaceVariant, modifier = Modifier.width(560.dp))
        EmberButton("Sign in", onSignIn, Modifier.focusRequester(contentFocus), icon = Icons.PERSON, kind = ButtonKind.Primary)
        Text(
            "Free. Scan a code with your phone; no typing with the remote.",
            style = EmberType.bodySm, color = Ember.outline,
        )
    }
}

@Composable
fun SettingsScreen(api: Api, session: Session, contentFocus: FocusRequester, onSignIn: () -> Unit) {
    // Follow signing in and out: the email alone isn't observed, so without
    // this the page kept its signed-out state after signing in from here.
    val signedIn by session.signedIn.collectAsState()
    val email = if (signedIn) session.email else null
    // Signing out removes the focused Sign out button: put focus on what
    // replaced it (Sign in, or Sign out after signing in), not nowhere.
    var firstState by remember { mutableStateOf(true) }
    LaunchedEffect(signedIn) {
        if (firstState) { firstState = false; return@LaunchedEffect }
        repeat(10) { if (runCatching { contentFocus.requestFocus() }.isSuccess) return@LaunchedEffect; delay(50) }
    }
    // Two columns, so everything shows without scrolling (a remote can't
    // scroll to what it can't focus): the settings, then Support and About.
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxSize().padding(start = 32.dp, end = 40.dp, top = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        // Taller than the screen once signed in: it scrolls, and moving down
        // to Sign out brings it into view.
        Column(
            Modifier.width(460.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text("Settings", style = EmberType.headlineXl, color = Ember.onSurface)
            Column(
                Modifier.fillMaxWidth().focusRequester(contentFocus).background(Ember.surfaceContainer.copy(alpha = 0.7f), Rounded).focusCard().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row("Account", email ?: "Not signed in")
                if (email != null) Row("This TV", api.shortDeviceName)
                Row("Server", siteHost)
                Row("Version", BuildConfig.VERSION_NAME)
            }
            ReportProblemSetting(api, signedIn)
            RemindersSetting(api, signedIn)
            HeatVodStartSetting()
            if (email == null) {
                EmberButton("Sign in", onSignIn, icon = Icons.PERSON, kind = ButtonKind.Primary)
                Text(
                    "Signing in keeps your watchlists, saves titles from here, and lets you send titles to this TV from the website.",
                    style = EmberType.bodySm, color = Ember.outline,
                )
            } else {
                PlaybackSetting(api)
                PlayOnTvSetting()
                UltraAutopilotSetting()
                EmberButton("Sign out", session::clear, icon = Icons.SIGN_OUT, kind = ButtonKind.Danger)
                Text(
                    "Signing out forgets this TV's key. To cut it off completely, delete \"${BuildConfig.APP_NAME} TV\" under Settings → API keys on $siteHost.",
                    style = EmberType.bodySm, color = Ember.outline,
                )
            }
        }
        Column(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            UpdateSetting(api)
            SupportSection(api)
            // TMDB's required attribution: its logo and notice (developer.themoviedb.org/docs/faq).
            Column(Modifier.focusCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("About the data", style = EmberType.labelMd, color = Ember.onSurfaceVariant)
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(R.drawable.tmdb_logo),
                    contentDescription = "TMDB",
                )
                Text(
                    "This product uses the TMDB API but is not endorsed or certified by TMDB.",
                    style = EmberType.bodySm, color = Ember.outline,
                )
                Text(
                    "${BuildConfig.APP_NAME} is an independent project: not affiliated with or endorsed by vSeeBox, Heat VOD, VOD Ultra, IMDb, Rotten Tomatoes, Metacritic or TMDB.",
                    style = EmberType.bodySm, color = Ember.outline,
                )
            }
        }
    }
}

@Composable
private fun Row(label: String, value: String) {
    androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = EmberType.bodyMd, color = Ember.onSurfaceVariant)
        Text(value, style = EmberType.titleMd, color = Ember.onSurface)
    }
}

/**
 * Play on TV: how to use it, this TV's name on the website, whether the site
 * can reach it right now, and "Display over other apps" when it's missing
 * (needed to open titles while another app is on screen).
 */
@Composable
private fun PlayOnTvSetting() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val listener = app.ember.tv.launch.PlayListenerService
    var allowed by remember { mutableStateOf(listener.canOpenFromBackground(context)) }
    var noScreen by remember { mutableStateOf(false) }
    // Coming back from Android's settings screen: check again.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) allowed = listener.canOpenFromBackground(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val reached by listener.lastReached.collectAsState()
    val problem by listener.lastProblem.collectAsState()
    // Re-read the clock now and then, so "connected" turns to "not reached" if the site stops answering.
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(2_000); now = System.currentTimeMillis() } }
    // Each request is held by the site up to 25 s (PlayListener's WAIT_S), so
    // a minute without an answer, or a request that failed, is a problem; 15 s
    // said "Can't reach" for part of every held request.
    val connected = reached != null && now - reached!! < 60_000 && problem == null

    Column(
        Modifier.width(520.dp).background(Ember.surfaceContainer.copy(alpha = 0.7f), Rounded).then(if (allowed) Modifier.focusCard() else Modifier).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Play on TV", style = EmberType.titleMd, color = Ember.onSurface)
        Text(
            "On $siteHost, open any title and choose Play on TV. It starts here.",
            style = EmberType.bodySm, color = Ember.onSurfaceVariant,
        )
        Row("This TV", listener.tvName)
        Row(
            "Status",
            when {
                connected -> "Ready"
                reached == null && problem == null -> "Connecting…"
                else -> "Can't reach $siteHost"
            },
        )
        if (!allowed) {
            Text(
                "Titles open here only while the app is on screen. To have them open any time, allow it to display over other apps.",
                style = EmberType.bodySm, color = Ember.onSurfaceVariant,
            )
            EmberButton("Allow over other apps", {
                noScreen = !listener.askToOpenFromBackground(context)
            }, icon = Icons.OPEN)
            if (noScreen) Text(
                "This box doesn't open that screen directly. Look in Settings → Apps → Special app access → Display over other apps → ${BuildConfig.APP_NAME}.",
                style = EmberType.bodySm, color = Ember.outline,
            )
        }
    }
}

/**
 * Usage access, so a title opens only once Heat VOD has finished starting
 * (launch/HeatVodReady.kt): on, or how to turn it on. Shown only with Heat
 * VOD on the box.
 */
@Composable
private fun HeatVodStartSetting() {
    val context = androidx.compose.ui.platform.LocalContext.current
    if (!app.ember.tv.launch.WatchLauncher.isInstalled(context, app.ember.tv.launch.WatchLauncher.HEAT_VOD)) return
    // With the autopilot on, it sees Heat VOD start itself: no need.
    if (app.ember.tv.launch.UltraAutopilot.isEnabled(context)) return
    val ready = app.ember.tv.launch.HeatVodReady
    var on by remember { mutableStateOf(ready.hasAccess(context)) }
    var noScreen by remember { mutableStateOf(false) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) on = ready.hasAccess(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    Column(
        Modifier.width(520.dp).background(Ember.surfaceContainer.copy(alpha = 0.7f), Rounded).then(if (on) Modifier.focusCard() else Modifier).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Open Heat VOD", style = EmberType.titleMd, color = Ember.onSurface)
        Text(
            if (on) "On: a smoother experience when playing titles in the Heat VOD app."
            else "Allows a smoother experience when playing titles in the Heat VOD app.",
            style = EmberType.bodySm, color = Ember.onSurfaceVariant,
        )
        if (!on) EmberButton("Allow", {
            noScreen = !ready.askForAccess(context)
        }, icon = Icons.OPEN)
        if (noScreen) Text(
            "This box doesn't open that screen directly. Look in Settings → Apps → Special app access → Usage access → ${BuildConfig.APP_NAME}.",
            style = EmberType.bodySm, color = Ember.outline,
        )
    }
}

/** The autopilot (VOD Ultra and Heat Live): on, or the steps to turn it on (AutopilotPrompt.kt). */
@Composable
private fun UltraAutopilotSetting() {
    // Not in the Play Store build, which has no accessibility service.
    if (!BuildConfig.AUTOPILOT) return
    val context = androidx.compose.ui.platform.LocalContext.current
    var on by remember { mutableStateOf(app.ember.tv.launch.AutopilotSetup.isOn(context)) }
    Column(
        Modifier.width(520.dp).background(Ember.surfaceContainer.copy(alpha = 0.7f), Rounded).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Autopilot · experimental", style = EmberType.titleMd, color = Ember.onSurface)
        Text(
            if (on) "On: picking a live channel switches Heat Live to it, VOD Ultra titles start playing, and titles open in Heat VOD as soon as it's ready."
            else "The app can press the buttons for you: switch Heat Live to the channel you pick, and start VOD Ultra titles. Android asks you to turn it on yourself, once:",
            style = EmberType.bodySm, color = Ember.onSurfaceVariant,
        )
        if (!on) app.ember.tv.ui.account.AutopilotSteps(onOn = { on = true })
    }
}

/**
 * Live TV reminders (launch/LiveReminders.kt): what they are, and a button
 * that shows one now, to see what it looks like (and to test it).
 */
/**
 * Playback: the audio track and subtitles a title should start with, saved to
 * the account -- the same preference the website's Settings → Playback edits,
 * so a title sent from the site starts that way and so does one played here.
 *
 * Both players' menus list audio tracks as codes; Heat VOD's subtitle menu
 * words them in English ("Spanish AI") and lists codes in its Track tab, so
 * the tuners match on either; what is saved is the two-letter code.
 */
@Composable
private fun PlaybackSetting(api: Api) {
    val scope = rememberCoroutineScope()
    var audio by remember { mutableStateOf<String?>(null) }
    var subtitle by remember { mutableStateOf("") }
    // Which menu is open: "audio", "subtitle" or null.
    var picking by remember { mutableStateOf<String?>(null) }
    var said by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { api.me() }.getOrNull()?.let { me ->
            audio = me.prefAudio
            subtitle = me.prefSubtitle
        }
    }

    fun save(a: String, s: String) {
        if (audio == a && subtitle == s) return
        audio = a
        subtitle = s
        scope.launch {
            said = runCatching { api.savePlaybackPrefs(a, s) }.fold(
                onSuccess = {
                    if (a.isEmpty() && s.isEmpty()) "Saved: titles start however the app opens them."
                    else "Saved. Play on TV starts new titles this way."
                },
                onFailure = { "Couldn't save that: " + (it.message ?: "try again") },
            )
        }
    }

    val audioNow = audio
    Column(
        Modifier.fillMaxWidth().background(Ember.surfaceContainer.copy(alpha = 0.7f), Rounded).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "Playback · " + listOfNotNull(
                audioNow?.takeIf { it.isNotEmpty() }?.let { "audio " + languageName(it) },
                subtitle.takeIf { it.isNotEmpty() }?.let { "subtitles " + languageName(it) },
            ).ifEmpty { listOf("the app's own choice") }.joinToString(", "),
            style = EmberType.titleMd, color = Ember.onSurface,
        )
        Text(
            "Which audio track and subtitles Play on TV should start a title with, here and from the website. " +
                "A title that doesn't offer your language plays as it would have.",
            style = EmberType.bodySm, color = Ember.onSurfaceVariant,
        )
        if (audioNow == null) {
            Text("Loading…", style = EmberType.bodySm, color = Ember.outline)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EmberButton("Audio: " + languageLabel(audioNow, "No preference"), { picking = "audio" })
                EmberButton("Subtitles: " + languageLabel(subtitle, "Off"), { picking = "subtitle" })
            }
        }
        said?.let { Text(it, style = EmberType.bodySm, color = Ember.outline) }
    }

    when (picking) {
        "audio" -> LanguagePicker("Audio track", audioNow.orEmpty(), "No preference") { code ->
            save(code, subtitle)
            picking = null
        }.also { }
        "subtitle" -> LanguagePicker("Subtitles", subtitle, "Off") { code ->
            save(audioNow.orEmpty(), code)
            picking = null
        }
        else -> Unit
    }
}

/** Codes offered, in Heat VOD's own order of usefulness; it writes them in
 *  English on screen, and names them by code in its Track tab. */
private val playbackLanguages = listOf(
    "en", "es", "fr", "de", "it", "pt", "nl", "sv", "da", "no", "fi", "pl",
    "ru", "uk", "tr", "ar", "he", "hi", "ta", "te", "ml", "kn", "bn", "ur",
    "fa", "th", "vi", "id", "ms", "tl", "ja", "ko", "zh", "el", "cs", "sk",
    "hu", "ro", "bg", "hr", "sr", "sl", "ca",
)

private fun languageName(code: String): String =
    java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.ENGLISH)
        .ifEmpty { code.uppercase() }

private fun languageLabel(code: String, none: String): String =
    if (code.isEmpty()) none else languageName(code)

/** A list of languages to pick from; the first entry clears the preference. */
@Composable
private fun LanguagePicker(title: String, current: String, none: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(true) }
    val first = remember { FocusRequester() }
    if (!open) return
    EmberDialog(title, onDismiss = { open = false }) {
        LazyColumn(Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val options = listOf("" to none) + playbackLanguages.map { it to languageName(it) }
            items(options) { (code, label) ->
                EmberSurface(
                    onClick = { open = false; onPick(code) },
                    modifier = (if (code == current) Modifier.focusRequester(first) else Modifier).fillMaxWidth(),
                    scale = 1.02f,
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (code == current) Icon(Icons.CHECK) else Box(Modifier.size(24.dp))
                        Text(label, style = EmberType.bodyMd, color = Ember.onSurface)
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
private fun RemindersSetting(api: Api, signedIn: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var said by remember { mutableStateOf<String?>(null) }
    var on by remember { mutableStateOf(app.ember.tv.launch.LiveReminders.isOn(context)) }
    Column(
        Modifier.fillMaxWidth().background(Ember.surfaceContainer.copy(alpha = 0.7f), Rounded).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Live TV reminders · " + if (on) "On" else "Off", style = EmberType.titleMd, color = Ember.onSurface)
        Text(
            if (signedIn) "Games and shows you follow on Live TV (Alerts, on the website) pop up on screen a minute before they start, whatever you're watching."
            else "Sign in, and games and shows you follow on Live TV (Alerts, on the website) pop up on screen a minute before they start.",
            style = EmberType.bodySm, color = Ember.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            EmberButton(if (on) "Turn off" else "Turn on", {
                on = !on
                app.ember.tv.launch.LiveReminders.setOn(context, on)
                said = if (on) "Reminders are on." else "Reminders are off: nothing will pop up."
            }, icon = if (on) Icons.CLOSE else Icons.CHECK)
            // Test builds only (debug, or pointed at a server other than the
            // site): to see a card without waiting for one.
            if (app.ember.tv.BuildConfig.DEBUG || !app.ember.tv.BuildConfig.API_BASE.startsWith("https://watchonvseebox.com")) {
                EmberButton("Show one now", {
                    scope.launch { said = app.ember.tv.launch.LiveReminders.showNow(context, api, signedIn) }
                }, icon = Icons.TV)
            }
        }
        said?.let { Text(it, style = EmberType.bodySm, color = Ember.outline) }
    }
}

/**
 * Report a problem: pick what's wrong (no typing on a remote), and the app
 * sends it with the details we'd otherwise ask for (data/Diagnostics.kt):
 * the box, Android, how it was installed, the autopilot's state, the other
 * apps' versions and its recent log. Shows the report's number after.
 */
@Composable
private fun ReportProblemSetting(api: Api, signedIn: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    // null: closed; "": choosing; else what's happening.
    var step by remember { mutableStateOf<String?>(null) }
    var sentId by remember { mutableStateOf<Int?>(null) }
    var detailsUrl by remember { mutableStateOf<String?>(null) }
    val firstChoice = remember { FocusRequester() }
    val doneButton = remember { FocusRequester() }
    Column(
        Modifier.fillMaxWidth().background(Ember.surfaceContainer.copy(alpha = 0.7f), Rounded).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Something not working?", style = EmberType.titleMd, color = Ember.onSurface)
        when {
            step == null -> {
                Text(
                    "Send us a report: pick what's wrong, and the app adds this box's details, so we don't have to ask.",
                    style = EmberType.bodySm, color = Ember.onSurfaceVariant,
                )
                EmberButton("Report a problem", { sentId = null; step = "" }, icon = Icons.INFO)
            }
            step == "" -> {
                Text("What's wrong?", style = EmberType.bodySm, color = Ember.onSurfaceVariant)
                app.ember.tv.data.Diagnostics.problems.forEachIndexed { i, problem ->
                    EmberButton(problem, {
                        step = "Sending…"
                        scope.launch {
                            step = try {
                                val report = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    app.ember.tv.data.Diagnostics.collect(context, problem, signedIn)
                                }
                                val sent = api.reportProblem(app.ember.tv.data.Telemetry.installId(context), report, problem)
                                sentId = sent.id
                                detailsUrl = sent.detailsUrl
                                "sent"
                            } catch (e: Exception) {
                                "Couldn't send it: ${e.message ?: "no connection"}. Try again in a moment."
                            }
                        }
                    }, modifier = if (i == 0) Modifier.focusRequester(firstChoice) else Modifier)
                }
                EmberButton("Cancel", { step = null }, icon = Icons.CLOSE)
                LaunchedEffect(Unit) { repeat(10) { if (runCatching { firstChoice.requestFocus() }.isSuccess) return@LaunchedEffect; delay(50) } }
            }
            step == "Sending…" -> Text("Sending…", style = EmberType.bodySm, color = Ember.onSurfaceVariant)
            else -> {
                Text(
                    if (step == "sent") "Sent: report #$sentId. Thanks! It has this box's model, Android version, how the app was installed, the autopilot's state, the apps' versions and the app's recent log."
                    else step.orEmpty(),
                    style = EmberType.bodySm, color = if (step == "sent") Ember.onSurface else Ember.error,
                )
                // Typing on a remote is no fun: a phone, to say what happened.
                val url = detailsUrl
                if (step == "sent" && url != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.background(androidx.compose.ui.graphics.Color.White, RoundedCornerShape(10.dp)).padding(8.dp)) {
                            QrCode(url, Modifier.size(150.dp))
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Tell us what happened", style = EmberType.titleMd, color = Ember.onSurface)
                            Text(
                                "Scan this with your phone's camera and say what you were doing and what went wrong. It goes with this report.",
                                style = EmberType.bodySm, color = Ember.onSurfaceVariant,
                            )
                            // Beside the code, not under it: focusing it then
                            // keeps the whole code on screen to scan.
                            EmberButton("Done", { step = null }, modifier = Modifier.focusRequester(doneButton))
                        }
                    }
                } else {
                    EmberButton("Done", { step = null }, modifier = Modifier.focusRequester(doneButton))
                }
                LaunchedEffect(step) { repeat(10) { if (runCatching { doneButton.requestFocus() }.isSuccess) return@LaunchedEffect; delay(50) } }
            }
        }
    }
}

/** Updates (the website build): this version, and a button to look for a new one. */
@Composable
private fun UpdateSetting(api: Api) {
    if (!BuildConfig.SELF_UPDATE) return
    val state by app.ember.tv.update.Updater.state.collectAsState()
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxWidth().background(Ember.surfaceContainer.copy(alpha = 0.7f), Rounded).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Updates", style = EmberType.titleMd, color = Ember.onSurface)
        Text(
            when (val s = state) {
                is app.ember.tv.update.Updater.State.Checking -> "Checking…"
                is app.ember.tv.update.Updater.State.UpToDate -> "${BuildConfig.APP_NAME} ${BuildConfig.VERSION_NAME} is the newest."
                is app.ember.tv.update.Updater.State.Available -> "${BuildConfig.APP_NAME} ${s.version.versionName} is out (you have ${BuildConfig.VERSION_NAME})."
                else -> "${BuildConfig.APP_NAME} ${BuildConfig.VERSION_NAME}. It checks for updates when it opens."
            },
            style = EmberType.bodySm, color = Ember.onSurfaceVariant,
        )
        // "Check now": the card says Updates, and its column is narrow.
        EmberButton("Check now", {
            app.ember.tv.update.Updater.dismissed = false
            scope.launch { app.ember.tv.update.Updater.check(api, quiet = false) }
        }, icon = Icons.SYNC)
    }
}

/**
 * Support (donate): when the site has a Support page (DONATE_URL), a QR code
 * to open it on a phone, since paying on a TV is no fun. Nothing otherwise,
 * and never in the Play Store build: Google Play's payments policy doesn't
 * allow pointing to donations outside its billing.
 */
@Composable
private fun SupportSection(api: Api) {
    if (BuildConfig.STORE == "play") return
    var url by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { url = runCatching { api.meta().donateUrl }.getOrNull() }
    val link = url ?: return
    Column(
        Modifier.fillMaxWidth().background(Ember.surfaceContainer.copy(alpha = 0.7f), Rounded).focusCard().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Support ${BuildConfig.APP_NAME}", style = EmberType.titleMd, color = Ember.onSurface)
        Box(Modifier.size(112.dp).clip(Rounded).background(Color.White), contentAlignment = Alignment.Center) {
            QrCode(link, Modifier.size(100.dp))
        }
        Text(
            "Watch on vSeeBox is free and independent. If it helps you, scan to chip in from your phone.",
            style = EmberType.bodySm, color = Ember.onSurfaceVariant,
        )
        Text(link.removePrefix("https://"), style = EmberType.labelMd, color = Ember.primary)
    }
}

/**
 * A card the remote can land on (Settings): highlighted when focused, so
 * Up and Down step through every card and the page scrolls to each. Only
 * for cards without buttons: a focusable card hides the buttons inside it
 * from Up/Down, and the button already brings its card into view.
 */
private fun Modifier.focusCard(): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    this.border(2.dp, if (focused) Ember.primary else Color.Transparent, Rounded)
        .onFocusChanged { focused = it.isFocused }
        .focusable()
}
