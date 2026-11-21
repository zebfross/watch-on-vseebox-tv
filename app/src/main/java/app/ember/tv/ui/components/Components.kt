package app.ember.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Glow
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.ember.tv.data.Card
import app.ember.tv.ui.theme.Ember
import app.ember.tv.ui.theme.EmberType
import coil.compose.AsyncImage
import kotlin.math.roundToInt

val Rounded = RoundedCornerShape(12.dp)
val RoundedSm = RoundedCornerShape(6.dp)

/** A small remote-key label, like the design's `<kbd>` chips ("OK", "BACK"). */
@Composable
fun Kbd(label: String, color: Color = Ember.primary, background: Color = Ember.surfaceHigh) {
    Text(
        label,
        style = EmberType.labelSm.copy(fontSize = 10.sp),
        color = color,
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(background).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** A static label chip ("4K", "FEATURED IN COLLECTION"). */
@Composable
fun Chip(label: String, color: Color = Ember.onSurfaceVariant, background: Color = Ember.surfaceHighest) {
    Text(
        label.uppercase(),
        style = EmberType.metric,
        color = color,
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(background).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/**
 * The focus look used across the app: grows a little, a cyan ring and a cyan
 * glow, like the design's focused cards and buttons.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun EmberSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = Rounded,
    color: Color = Ember.surfaceHigh,
    focusedColor: Color = Ember.surfaceHighest,
    scale: Float = 1.05f,
    onLongClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = color,
            focusedContainerColor = focusedColor,
            pressedContainerColor = focusedColor,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = scale),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(androidx.compose.foundation.BorderStroke(2.dp, Ember.primary), shape = shape),
        ),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow(Ember.glow, 18.dp)),
    ) { content() }
}

enum class ButtonKind { Primary, Secondary, Danger }

/** A remote-friendly button with an icon, a label and an optional key hint. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun EmberButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    hint: String? = null,
    kind: ButtonKind = ButtonKind.Secondary,
    large: Boolean = false,
) {
    val (bg, fg, focusedBg, focusedFg) = when (kind) {
        ButtonKind.Primary -> listOf(Ember.primaryContainer, Ember.onPrimary, Ember.primary, Ember.onPrimary)
        ButtonKind.Secondary -> listOf(Ember.surfaceHigh, Ember.onSurface, Ember.surfaceBright, Ember.onSurface)
        ButtonKind.Danger -> listOf(Ember.surfaceHigh, Ember.onSurface, Ember.errorContainer, Ember.onErrorContainer)
    }
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(Rounded),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = bg, contentColor = fg,
            focusedContainerColor = focusedBg, focusedContentColor = focusedFg,
            pressedContainerColor = focusedBg, pressedContentColor = focusedFg,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(androidx.compose.foundation.BorderStroke(2.dp, if (kind == ButtonKind.Danger) Ember.error else Ember.primary), shape = Rounded),
        ),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow(if (kind == ButtonKind.Danger) Color(0x55FF5449) else Ember.glow, 16.dp)),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = if (large) 22.dp else 16.dp, vertical = if (large) 12.dp else 9.dp),
        ) {
            if (icon != null) Icon(icon, size = if (large) 24.dp else 20.dp, tint = if (kind == ButtonKind.Danger) Ember.error else androidx.compose.ui.graphics.Color.Unspecified)
            // A label never wraps onto a second line; "" shows the icon alone.
            if (label.isNotEmpty()) Text(label, style = if (large) EmberType.headlineSm else EmberType.titleMd, maxLines = 1, softWrap = false)
            if (hint != null) Kbd(hint, background = Ember.surfaceLowest.copy(alpha = 0.7f))
        }
    }
}

/** IMDb / Rotten Tomatoes / Metacritic badges; each shows only if we have it. */
@Composable
fun ScoreBadges(card: Card, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        card.imdb?.let { score ->
            Badge(Ember.imdbYellow, Color.Black) {
                Icon(Icons.STAR, size = 14.dp, tint = Color.Black)
                Text("%.1f".format(score), style = EmberType.metric, color = Color.Black)
                Text("IMDb", style = EmberType.labelSm.copy(fontSize = 10.sp), color = Color.Black.copy(alpha = 0.75f))
            }
        }
        card.rt?.let { rt ->
            val fresh = rt >= 60
            Badge(Ember.surfaceHighest, Ember.onSurface) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(if (fresh) Ember.rtRed else Color(0xFF8DC63F)))
                Text("${rt.roundToInt()}%", style = EmberType.metric, color = Ember.onSurface)
                Text("RT", style = EmberType.labelSm.copy(fontSize = 10.sp), color = Ember.onSurfaceVariant)
            }
        }
        card.mc?.let { mc ->
            val bg = when {
                mc >= 61 -> Ember.metacriticGreen
                mc >= 40 -> Ember.metacriticYellow
                else -> Ember.metacriticRed
            }
            Badge(bg, Color.Black) {
                Text("${mc.roundToInt()}", style = EmberType.metric, color = Color.Black)
                Text("METASCORE", style = EmberType.labelSm.copy(fontSize = 10.sp), color = Color.Black.copy(alpha = 0.8f))
            }
        }
    }
}

@Composable
private fun Badge(bg: Color, fg: Color, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        content = content,
    )
}

/** A poster, or a lettered placeholder while it loads or if there isn't one. */
@Composable
fun Poster(card: Card, width: Int, modifier: Modifier = Modifier) {
    Box(modifier.background(Ember.surfaceHigh), contentAlignment = Alignment.Center) {
        Text(card.title.take(1).uppercase(), style = EmberType.headlineXl, color = Ember.outlineVariant)
        AsyncImage(
            model = card.posterAt(width),
            contentDescription = card.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** A title card for rails: poster with a position badge, then title and meta. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TitleCard(
    card: Card,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
    focused: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    /** Show the Rotten Tomatoes score instead of IMDb's (when sorted by it). */
    showRt: Boolean = false,
) {
    EmberSurface(onClick = onClick, onLongClick = onLongClick, modifier = modifier, color = Ember.surfaceContainer, focusedColor = Ember.surfaceHigh, scale = 1.06f) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
                Poster(card, 342, Modifier.fillMaxSize())
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(48.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Ember.surfaceLowest.copy(alpha = 0.9f))))
                )
                if (badge != null) {
                    Text(
                        badge,
                        style = EmberType.metric,
                        color = if (focused) Ember.onPrimary else Ember.onSurface,
                        modifier = Modifier.padding(8.dp).clip(RoundedCornerShape(4.dp))
                            .background(if (focused) Ember.primary else Ember.surfaceLowest.copy(alpha = 0.9f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                card.quality?.let { q ->
                    Text(
                        q,
                        style = EmberType.metric.copy(fontSize = 10.sp),
                        color = Ember.onSurface,
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(4.dp))
                            .background(Ember.surfaceLowest.copy(alpha = 0.85f)).padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
            }
            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(
                    card.title,
                    style = EmberType.titleMd,
                    color = if (focused) Ember.primary else Ember.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        cardMeta(card),
                        style = EmberType.labelSm.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
                        color = Ember.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    val rt = card.rt
                    if (showRt && rt != null) {
                        Row(
                            Modifier.padding(start = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(Modifier.size(9.dp).clip(RoundedCornerShape(5.dp)).background(if (rt >= 60) Ember.rtRed else Color(0xFF8DC63F)))
                            Text("${rt.roundToInt()}%", style = EmberType.labelSm, color = Ember.onSurface, softWrap = false)
                        }
                    } else card.imdb?.let {
                        Row(
                            Modifier.padding(start = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(Icons.STAR, size = 12.dp, tint = Ember.tertiary)
                            Text("%.1f".format(it), style = EmberType.labelSm, color = Ember.tertiary, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

/** "2024 • 2h 46m" for films, "2008 • 5 seasons" for shows. */
fun metaLine(card: Card): String = listOfNotNull(
    card.year?.toString(),
    if (card.isShow) card.seasons?.let { if (it == 1) "1 season" else "$it seasons" } else card.runtime?.let(::runtimeText),
).joinToString(" • ")

/** The short version for cards, which share the line with the rating. */
fun cardMeta(card: Card): String = card.year?.toString().orEmpty()

fun runtimeText(minutes: Int): String = when {
    minutes < 60 -> "${minutes}m"
    else -> "${minutes / 60}h %02dm".format(minutes % 60)
}

/**
 * "▲ Top  BACK": shown over a long list while it's scrolled down, saying that
 * BACK jumps back to the top (Live TV's guide, Home's results). Not focusable:
 * on a remote, BACK is always to hand and a button would need scrolling to.
 */
@Composable
fun TopPill(modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(20.dp)).background(Ember.surfaceHighest.copy(alpha = 0.95f))
            .border(1.dp, Ember.outlineVariant, RoundedCornerShape(20.dp))
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("▲ Top", style = EmberType.labelMd, color = Ember.onSurface)
        Kbd("BACK")
    }
}

/** A section label in the design's small-caps style. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (icon != null) Icon(icon, size = 15.dp, tint = Ember.primary)
        Text(text.uppercase(), style = EmberType.labelSm, color = Ember.onSurfaceVariant)
    }
}

@Composable
fun Dot(color: Color = Ember.primary, size: Dp = 6.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size)).background(color))
}

@Composable
fun Placeholder(text: String, modifier: Modifier = Modifier) {
    Box(modifier.border(1.dp, Ember.outlineVariant, Rounded).padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = EmberType.bodyMd, color = Ember.onSurfaceVariant)
    }
}

/**
 * A soft, blurred-looking poster behind a page: the poster decoded at 48 px
 * wide and stretched. A real blur (Modifier.blur) is redone by the GPU every
 * frame and took ~5 s on a box's Mali-G31; this costs almost nothing.
 */
@Composable
fun SoftPoster(card: Card, alpha: Float, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    AsyncImage(
        model = coil.request.ImageRequest.Builder(context)
            .data(card.posterAt(92))
            .size(48, 72)
            .build(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
        modifier = modifier.fillMaxSize().alpha(alpha),
    )
}
