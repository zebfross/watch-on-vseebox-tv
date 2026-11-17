package app.ember.tv

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import app.ember.tv.ui.WatchApp
import app.ember.tv.ui.watch
import app.ember.tv.data.Api
import app.ember.tv.data.Card
import app.ember.tv.ui.title.TitlePage
import app.ember.tv.data.Session
import app.ember.tv.ui.AppShell
import app.ember.tv.ui.Screen
import app.ember.tv.ui.account.SettingsScreen
import app.ember.tv.ui.account.SignInNeeded
import app.ember.tv.ui.account.SignInScreen
import app.ember.tv.ui.search.SearchScreen
import app.ember.tv.ui.search.SearchViewModel
import app.ember.tv.ui.theme.EmberTheme
import app.ember.tv.ui.watchlists.WatchlistsScreen
import app.ember.tv.ui.watchlists.WatchlistsViewModel

class EmberApp : Application() {
    val session by lazy { Session(this) }
    val api by lazy { Api(session) }
}

class MainActivity : ComponentActivity() {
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
    val search: SearchViewModel = viewModel { SearchViewModel(app.api) }
    // The title page (full screen) over whichever screen opened it.
    var openTitle by remember { mutableStateOf<Card?>(null) }

    // Signing in or out changes what's shown: lists, and adult titles in
    // results (shown signed in only, as on the site).
    var firstRun by remember { mutableStateOf(true) }
    LaunchedEffect(signedIn) {
        if (signedIn) signingIn = false
        if (firstRun) { firstRun = false; return@LaunchedEffect }
        search.reload()
        if (signedIn) watchlists.refresh()
    }

    // BACK from another screen returns Home; from Home it leaves the app.
    BackHandler(enabled = screen != Screen.Home) { screen = Screen.Home }

    val hints = when (screen) {
        Screen.Home -> listOf("◀▶▲▼" to "Navigate", "OK" to "Open", "BACK" to "Exit")
        Screen.Watchlists -> listOf("◀▶▲▼" to "Navigate", "OK" to "Open / select", "HOLD OK" to "Remove title", "BACK" to "Home")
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
    ) {
        when (screen) {
            Screen.Watchlists -> if (!signedIn) SignInNeeded(
                "Your lists",
                "Sign in to keep watchlists, the same ones as on the website.",
                contentFocus, onSignIn = { signingIn = true },
            ) else WatchlistsScreen(watchlists, onAddTitles = { search.loadLists(); screen = Screen.Home }, contentFocus = contentFocus, onOpen = { openTitle = it })
            Screen.Home -> SearchScreen(search, contentFocus, onOpen = { openTitle = it })
            Screen.Settings -> SettingsScreen(app.session, contentFocus, onSignIn = { signingIn = true })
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

    // Play on TV: while Ember is on screen, ask the site every few seconds
    // for a title sent from the website, and open it. (Not while another app
    // is in front: Android doesn't let a background app open things.)
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, signedIn) {
        if (!signedIn) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                runCatching { app.api.nextPlay() }.getOrNull()?.let { p ->
                    val target = WatchApp.entries.firstOrNull { it.key == p.app } ?: WatchApp.HeatVod
                    Toast.makeText(context, "Opening \u201c${p.title.title}\u201d in ${target.label}", Toast.LENGTH_LONG).show()
                    watch(context, p.title, target)?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                }
                kotlinx.coroutines.delay(3_000)
            }
        }
    }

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
        repeat(50) {
            // A title page opened meanwhile has the focus: leave it there.
            if (openTitle != null) return@LaunchedEffect
            if (runCatching { contentFocus.requestFocus() }.isSuccess) return@LaunchedEffect
            kotlinx.coroutines.delay(100)
        }
    }
}
