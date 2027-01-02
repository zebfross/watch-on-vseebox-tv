package app.ember.tv

import app.ember.tv.data.Telemetry

import android.app.Application
import android.os.Bundle
import app.ember.tv.crash.CrashReporter
import kotlinx.coroutines.launch
import app.ember.tv.update.UpdatePrompt
import app.ember.tv.update.Updater
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.platform.LocalContext
import app.ember.tv.data.Api
import app.ember.tv.data.Card
import app.ember.tv.data.Filters
import app.ember.tv.launch.PlayListenerService
import app.ember.tv.ui.account.AutopilotDialog
import app.ember.tv.ui.account.AutopilotPrompt
import app.ember.tv.ui.account.PlayOnTvPermissionDialog
import app.ember.tv.ui.account.PlayOnTvPrompt
import app.ember.tv.ui.title.TitlePage
import app.ember.tv.data.Session
import app.ember.tv.ui.AppShell
import app.ember.tv.ui.Screen
import app.ember.tv.ui.account.SettingsScreen
import app.ember.tv.ui.account.SignInNeeded
import app.ember.tv.ui.account.SignInScreen
import app.ember.tv.ui.live.LiveScreen
import app.ember.tv.ui.live.LiveViewModel
import app.ember.tv.ui.search.SearchScreen
import app.ember.tv.ui.search.SearchViewModel
import app.ember.tv.ui.theme.EmberTheme
import app.ember.tv.ui.watchlists.WatchlistsScreen
import app.ember.tv.ui.watchlists.WatchlistsViewModel

class EmberApp : Application() {
    val session by lazy { Session(this) }
    val api by lazy { Api(session, liveApps = { app.ember.tv.launch.LiveLauncher.installedKeys(this) }) }

    override fun onCreate() {
        super.onCreate()
        // Crash reports (crash/CrashReporter.kt): saved when Ember crashes,
        // sent the next time it starts (the app, or the Play on TV service).
        CrashReporter.install(this)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
            .launch { CrashReporter.sendPending(this@EmberApp) }
    }
}

class MainActivity : ComponentActivity() {
    // Play on TV can only open titles from here while Ember is on screen,
    // unless it may display over other apps (PlayListener.kt).
    override fun onResume() {
        super.onResume()
        PlayListenerService.emberInFront = true
        AutopilotPrompt.noteState(this)
    }

    override fun onPause() {
        PlayListenerService.emberInFront = false
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as EmberApp
        // Full screen: a TV has no status bar, but some boxes show one.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent {
            EmberTheme {
                Main(app)
            }
        }
    }
}

/**
 * The app, signed in or not: browsing needs no account. Signing in comes up
 * (over everything, BACK to skip it) only for what does: lists, saving, and
 * Play on TV.
 */
@Composable
private fun Main(app: EmberApp) {
    val signedIn by app.session.signedIn.collectAsState()
    var signingIn by remember { mutableStateOf(false) }
    var screen by rememberSaveable { mutableStateOf(Screen.Home) }
    val navFocus = remember { FocusRequester() }
    val contentFocus = remember(screen) { FocusRequester() }
    val watchlists: WatchlistsViewModel = viewModel { WatchlistsViewModel(app.api) }
    Telemetry.signedIn = { app.session.signedIn.value }
    val search: SearchViewModel = viewModel { SearchViewModel(app.api, Filters.fromQuery(app.session.defaultFilters)) }
    // The account's default filters (saved on the website): kept for the next
    // start, and applied now if Home hasn't been touched.
    LaunchedEffect(signedIn) {
        if (!signedIn) return@LaunchedEffect
        val me = runCatching { app.api.me() }.getOrNull() ?: return@LaunchedEffect
        app.session.defaultFilters = me.defaultFilters
        search.applyDefault(Filters.fromQuery(me.defaultFilters))
    }
    val live: LiveViewModel = viewModel { LiveViewModel(app.api) }
    // Live TV's Starred filter: the channels starred on the site.
    LaunchedEffect(signedIn) { live.setSignedIn(signedIn) }
    // The title page (full screen) over whichever screen opened it.
    var openTitle by remember { mutableStateOf<Card?>(null) }
    // The screen was switched by highlighting it in the menu (see AppShell).
    var stayInMenu by remember { mutableStateOf(false) }

    // Signing in or out changes what's shown: lists, and adult titles in
    // results (shown signed in only, as on the site).
    var firstRun by remember { mutableStateOf(true) }
    // Play on TV needs "Display over other apps": ask once signed in.
    var askPlayOnTv by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    // The website build's autopilot: asked once signed in (not on a first
    // look around), then on later starts once a day until it's on or
    // declined. Once it has been on, also ask for it when it's off (an app
    // update or a box restart turns it off), even when nobody is signed in
    // on the TV, and again when Ember comes back to the front.
    // Turning it on covers Play on TV too, so that ask waits.
    var askAutopilot by remember { mutableStateOf(false) }
    var resumeTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(signedIn) {
        if (signedIn) signingIn = false
        if ((signedIn || AutopilotPrompt.wasOn(ctx)) && AutopilotPrompt.due(ctx)) askAutopilot = true
        else if (signedIn && PlayOnTvPrompt.due(ctx, justSignedIn = !firstRun)) askPlayOnTv = true
        if (firstRun) { firstRun = false; return@LaunchedEffect }
        search.reload()
        if (signedIn) watchlists.refresh()
    }

    // BACK from another screen returns Home; from Home it leaves the app.
    BackHandler(enabled = screen != Screen.Home) { screen = Screen.Home }

    val hints = when (screen) {
        Screen.Home -> listOf("◀▶▲▼" to "Navigate", "OK" to "Open", "BACK" to "Top, then Exit")
        Screen.Live -> listOf("◀▶▲▼" to "Navigate", "OK" to "Tune in", "HOLD OK" to "Star", "BACK" to "Top, then Home")
        Screen.Watchlists -> listOf("◀▶▲▼" to "Navigate", "OK" to "Open / select", "HOLD OK" to "Remove title", "BACK" to "Top, then Home")
        Screen.Settings -> listOf("OK" to "Select", "BACK" to "Home")
    }

    AppShell(
        current = screen,
        email = app.session.email,
        onNavigate = { next ->
            if (next == screen) runCatching { contentFocus.requestFocus() }
            else {
                // Coming back to the lists: pick up anything added from Home.
                if (next == Screen.Watchlists) watchlists.refresh()
                if (next == Screen.Home) search.loadLists()
                screen = next
            }
        },
        navFocus = navFocus,
        hints = hints,
        onEnterPage = { runCatching { contentFocus.requestFocus() }.isSuccess },
        // The account corner: Settings when signed in, sign-in when not.
        onAccount = {
            if (signedIn) {
                if (screen == Screen.Settings) runCatching { contentFocus.requestFocus() } else screen = Screen.Settings
            } else signingIn = true
        },
        onPreview = { next ->
            if (next != screen) {
                if (next == Screen.Watchlists) watchlists.refresh()
                if (next == Screen.Home) search.loadLists()
                stayInMenu = true
                screen = next
            }
        },
    ) {
        when (screen) {
            Screen.Watchlists -> if (!signedIn) SignInNeeded(
                "Your lists",
                "Sign in to keep watchlists, the same ones as on the website.",
                contentFocus, onSignIn = { signingIn = true },
            ) else WatchlistsScreen(watchlists, app.api, onAddTitles = { search.loadLists(); screen = Screen.Home }, contentFocus = contentFocus, onOpen = { openTitle = it })
            Screen.Home -> SearchScreen(search, contentFocus, onOpen = { openTitle = it })
            Screen.Live -> LiveScreen(live, contentFocus)
            Screen.Settings -> SettingsScreen(app.api, app.session, contentFocus, onSignIn = { signingIn = true })
        }
    }

    openTitle?.let { card ->
        TitlePage(
            app.api, card,
            signedIn = signedIn,
            onSignIn = { signingIn = true },
            onDismiss = { openTitle = null },
            onListsChanged = { watchlists.refresh(); search.loadLists() },
        )
    }

    // Play on TV: a service listens while signed in (launch/PlayListener.kt),
    // also with Ember closed.
    val context = LocalContext.current
    LaunchedEffect(signedIn) {
        if (signedIn) PlayListenerService.start(context) else PlayListenerService.stop(context)
    }

    // Updates (the website build): a quiet check each time the app comes to
    // the front (at most every half hour; Updater.checkIfDue), as well as on
    // startup; the offer, if any, shows over everything (update/UpdatePrompt.kt).
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val updateScope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                updateScope.launch { Updater.checkIfDue(app.api) }
                // Usage counts: an "open", at most hourly (data/Telemetry.kt).
                Telemetry.opened(app)
                resumeTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Coming back to Ember: the autopilot may have been turned off while it
    // was in the background (a restart, an update, another service).
    LaunchedEffect(resumeTick) {
        if (resumeTick == 0) return@LaunchedEffect
        AutopilotPrompt.noteState(ctx)
        if ((signedIn || AutopilotPrompt.wasOn(ctx)) && AutopilotPrompt.due(ctx)) askAutopilot = true
    }
    UpdatePrompt()

    if (askAutopilot && !signingIn && openTitle == null) AutopilotDialog(onDone = { askAutopilot = false })
    else if (askPlayOnTv && !signingIn) PlayOnTvPermissionDialog(onDone = { askPlayOnTv = false })

    if (signingIn) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { signingIn = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            SignInScreen(app.api, onCancel = { signingIn = false })
        }
    }

    // Put focus in the screen's content whenever the screen changes. The
    // targets (the active list tab, Home's first title) appear once data
    // loads, so retry for a few seconds.
    LaunchedEffect(screen) {
        // Shown from the menu: focus stays there until OK or Right.
        if (stayInMenu) { stayInMenu = false; return@LaunchedEffect }
        repeat(50) {
            // A title page opened meanwhile has the focus: leave it there.
            if (openTitle != null) return@LaunchedEffect
            if (runCatching { contentFocus.requestFocus() }.isSuccess) return@LaunchedEffect
            kotlinx.coroutines.delay(100)
        }
    }
}
