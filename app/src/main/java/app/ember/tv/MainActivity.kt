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
import androidx.lifecycle.viewmodel.compose.viewModel
import app.ember.tv.data.Api
import app.ember.tv.data.Session
import app.ember.tv.ui.AppShell
import app.ember.tv.ui.Screen
import app.ember.tv.ui.account.SettingsScreen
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
                val signedIn by app.session.signedIn.collectAsState()
                if (signedIn) SignedIn(app) else SignInScreen(app.api)
            }
        }
    }
}

@Composable
private fun SignedIn(app: EmberApp) {
    var screen by rememberSaveable { mutableStateOf(Screen.Watchlists) }
    val navFocus = remember { FocusRequester() }
    val contentFocus = remember(screen) { FocusRequester() }
    val watchlists: WatchlistsViewModel = viewModel { WatchlistsViewModel(app.api) }
    val search: SearchViewModel = viewModel { SearchViewModel(app.api) }

    // BACK from another screen returns to the lists; from the lists it leaves the app.
    BackHandler(enabled = screen != Screen.Watchlists) { screen = Screen.Watchlists }

    val hints = when (screen) {
        Screen.Watchlists -> listOf("◀▶▲▼" to "Navigate", "OK" to "Watch / select", "HOLD OK" to "Remove title", "BACK" to "Exit")
        Screen.Search -> listOf("◀▶▲▼" to "Navigate", "OK" to "Watch or save to a list", "BACK" to "Your lists")
        Screen.Settings -> listOf("OK" to "Select", "BACK" to "Your lists")
    }

    AppShell(
        current = screen,
        email = app.session.email,
        onNavigate = { next ->
            if (next == screen) runCatching { contentFocus.requestFocus() }
            else {
                // Coming back to the lists: pick up anything added in Search.
                if (next == Screen.Watchlists) watchlists.refresh()
                if (next == Screen.Search) search.loadLists()
                screen = next
            }
        },
        navFocus = navFocus,
        hints = hints,
    ) {
        when (screen) {
            Screen.Watchlists -> WatchlistsScreen(watchlists, onAddTitles = { search.loadLists(); screen = Screen.Search }, contentFocus = contentFocus)
            Screen.Search -> SearchScreen(search, contentFocus)
            Screen.Settings -> SettingsScreen(app.session, contentFocus)
        }
    }

    // Put focus in the screen's content whenever the screen changes. The
    // lists screen's target (the active list tab) appears once data loads,
    // so retry briefly.
    LaunchedEffect(screen) {
        repeat(20) {
            if (runCatching { contentFocus.requestFocus() }.isSuccess) return@LaunchedEffect
            kotlinx.coroutines.delay(100)
        }
    }
}
