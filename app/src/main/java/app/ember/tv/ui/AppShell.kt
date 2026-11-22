package app.ember.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.ember.tv.ui.components.Icon
import app.ember.tv.ui.components.Icons
import app.ember.tv.ui.components.Kbd
import app.ember.tv.ui.components.Rounded
import app.ember.tv.ui.theme.Ember
import app.ember.tv.ui.theme.EmberType

enum class Screen(val label: String, val icon: ImageVector) {
    Home("Home", Icons.HOME),
    Watchlists("Watchlists", Icons.WATCHLISTS),
    Live("Live TV", Icons.TV),
    Settings("Settings", Icons.SETTINGS),
}

/**
 * The frame around every signed-in screen: the left rail, and the strip of
 * remote hints along the bottom. [content] fills the rest.
 */
@Composable
fun AppShell(
    current: Screen,
    email: String?,
    onNavigate: (Screen) -> Unit,
    navFocus: FocusRequester,
    hints: List<Pair<String, String>>,
    /** A menu item highlighted: show that screen, focus staying in the menu. */
    onPreview: (Screen) -> Unit = {},
    /** The account corner pressed: Settings when signed in, sign-in when not. */
    onAccount: () -> Unit = {},
    /** Right on a menu item: into the page, where OK would go. False: no target yet. */
    onEnterPage: () -> Boolean = { false },
    content: @Composable () -> Unit,
) {
    Box(
        // One opaque gradient, not a fill plus a see-through gradient: the
        // boxes' GPUs (Mali-G31) pay for every full-screen layer every frame.
        Modifier.fillMaxSize()
            .background(
                Brush.radialGradient(
                    listOf(
                        androidx.compose.ui.graphics.lerp(Ember.surfaceLowest, Ember.primaryContainer, 0.10f),
                        Ember.surfaceLowest,
                    ),
                    center = androidx.compose.ui.geometry.Offset(300f, 200f),
                    radius = 900f,
                )
            )
    ) {
        Row(Modifier.fillMaxSize()) {
            Sidebar(current, email, onNavigate, onPreview, onAccount, onEnterPage, navFocus)
            Column(Modifier.fillMaxHeight().weight(1f)) {
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                HintBar(hints)
            }
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun Sidebar(current: Screen, email: String?, onNavigate: (Screen) -> Unit, onPreview: (Screen) -> Unit, onAccount: () -> Unit, onEnterPage: () -> Boolean, navFocus: FocusRequester) {
    // Highlighting an item shows its screen at once (a pause before it felt
    // like nothing happened, then a surprise). OK or Right enter it.
    var highlighted by remember { mutableStateOf<Screen?>(null) }
    LaunchedEffect(highlighted) {
        val s = highlighted ?: return@LaunchedEffect
        if (s != current) onPreview(s)
    }
    Column(
        Modifier.fillMaxHeight().width(196.dp)
            // Coming into the menu from anywhere (the account button included)
            // lands on the current page's item, not whatever is level with it.
            .focusProperties { enter = { navFocus } }
            .focusGroup()
            // Opaque and no shadow: cheaper to draw on every frame.
            .background(Ember.surfaceLowest)
            .padding(start = 28.dp, end = 14.dp, top = 28.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Brand()
            // Moving into the rail from the right lands on the current screen,
            // not on whichever item happens to be level with the focus.
            Column(
                Modifier.focusProperties { enter = { navFocus } }.focusGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Screen.entries.forEach { screen ->
                    NavItem(
                        screen = screen,
                        selected = screen == current,
                        onClick = { onNavigate(screen) },
                        modifier = (if (screen == current) Modifier.focusRequester(navFocus) else Modifier)
                            .onFocusChanged { f ->
                                if (f.isFocused) highlighted = screen
                                else if (highlighted == screen) highlighted = null
                            }
                            // Right goes where OK goes (on Home: the title last
                            // selected), not to whatever is level with the item.
                            .onPreviewKeyEvent { e ->
                                e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown &&
                                    e.key == androidx.compose.ui.input.key.Key.DirectionRight &&
                                    screen == current && onEnterPage()
                            },
                    )
                }
            }
        }
        // The account corner: a button (Down from the last menu item).
        // Signed in: OK opens Settings; signed out: OK starts signing in.
        Surface(
            onClick = onAccount,
            modifier = Modifier.fillMaxWidth(),
            shape = ClickableSurfaceDefaults.shape(Rounded),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                focusedContainerColor = Ember.surfaceHigh,
            ),
            border = ClickableSurfaceDefaults.border(
                focusedBorder = androidx.tv.material3.Border(androidx.compose.foundation.BorderStroke(2.dp, Ember.primary), shape = Rounded),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
        ) {
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier.size(28.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (email == null) Ember.surfaceHighest else Ember.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.PERSON, size = 16.dp, tint = if (email == null) Ember.onSurfaceVariant else Ember.onPrimary)
                }
                Column {
                    if (email == null) {
                        Text("Not signed in", style = EmberType.labelSm, color = Ember.outline)
                        Text("Sign in", style = EmberType.labelMd, color = Ember.onSurface)
                    } else {
                        Text("Signed in", style = EmberType.labelSm, color = Ember.primary)
                        Text(email, style = EmberType.labelMd, color = Ember.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun Brand() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val site = app.ember.tv.BuildConfig.APP_NAME.startsWith("Watch on ")
        Box(
            Modifier.size(30.dp).shadow(12.dp, RoundedCornerShape(8.dp), ambientColor = Ember.primaryContainer, spotColor = Ember.primaryContainer)
                .clip(RoundedCornerShape(8.dp)).background(Ember.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            // The website build: the site's own logo (TV + play); Play: Ember's.
            if (site) androidx.compose.foundation.Image(
                androidx.compose.ui.res.painterResource(app.ember.tv.R.drawable.brand_mark),
                contentDescription = null,
                modifier = Modifier.size(30.dp),
            ) else Icon(Icons.MOVIE, size = 18.dp, tint = Ember.surfaceLowest)
        }
        Column {
            Text(
                buildAnnotatedString {
                    // "Watch on vSeeBox" like the website's logo ("vSeeBox" in
                    // the accent; never upper-cased), or "EMBER" (Play).
                    val name = app.ember.tv.BuildConfig.APP_NAME
                    if (name.startsWith("Watch on ")) {
                        withStyle(SpanStyle(color = Ember.onSurface)) { append("Watch on ") }
                        withStyle(SpanStyle(color = Ember.primary)) { append(name.removePrefix("Watch on ")) }
                    } else {
                        withStyle(SpanStyle(color = Ember.primary)) { append(name.uppercase()) }
                    }
                },
                style = EmberType.headlineSm,
            )
            val tagline = app.ember.tv.BuildConfig.SIDEBAR_TAGLINE
            if (tagline.isNotBlank()) Text(tagline.uppercase(), style = EmberType.labelSm.copy(fontSize = 8.sp), color = Ember.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun NavItem(screen: Screen, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(Rounded),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Ember.surfaceHigh else Color.Transparent,
            contentColor = if (selected) Ember.primary else Ember.onSurfaceVariant,
            focusedContainerColor = Ember.primaryContainer,
            focusedContentColor = Ember.onPrimary,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(screen.icon, size = 20.dp)
            Text(screen.label, style = EmberType.titleMd)
        }
    }
}

/** The bottom strip: which remote button does what on this screen. */
@Composable
private fun HintBar(hints: List<Pair<String, String>>) {
    Row(
        Modifier.fillMaxWidth().height(40.dp).background(Ember.surfaceLowest.copy(alpha = 0.9f)).padding(horizontal = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        hints.forEach { (key, action) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Kbd(key)
                Text(action, style = EmberType.labelMd, color = Ember.onSurfaceVariant)
            }
        }
        Spacer(Modifier.weight(1f))
        Text(app.ember.tv.BuildConfig.APP_NAME.let { if (it == "Ember") "EMBER" else it }, style = EmberType.labelSm, color = Ember.onSurfaceVariant)
    }
}
