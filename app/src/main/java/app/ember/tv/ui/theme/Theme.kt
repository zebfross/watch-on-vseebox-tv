package app.ember.tv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/**
 * Colour tokens from the Stitch design ("CineMetrics Search Engine", dark).
 * Names follow the Material roles the design uses.
 */
object Ember {
    val primary = Color(0xFF4CD7F6)
    val primaryContainer = Color(0xFF06B6D4)
    val onPrimary = Color(0xFF003640)
    val onPrimaryContainer = Color(0xFF00424F)
    val secondary = Color(0xFFC0C1FF)
    val tertiary = Color(0xFFF0C110)
    val error = Color(0xFFFFB4AB)
    val errorContainer = Color(0xFF93000A)
    val onErrorContainer = Color(0xFFFFDAD6)

    val surfaceLowest = Color(0xFF0A0E16)
    val surfaceLow = Color(0xFF181C24)
    val surface = Color(0xFF0F131C)
    val surfaceContainer = Color(0xFF1C2028)
    val surfaceHigh = Color(0xFF262A33)
    val surfaceHighest = Color(0xFF31353E)
    val surfaceBright = Color(0xFF353942)
    val onSurface = Color(0xFFDFE2EE)
    val onSurfaceVariant = Color(0xFFBCC9CD)
    val outline = Color(0xFF869397)
    val outlineVariant = Color(0xFF3D494C)

    val imdbYellow = Color(0xFFF5C518)
    val rtRed = Color(0xFFFA320A)
    val metacriticGreen = Color(0xFF66CC33)
    val metacriticYellow = Color(0xFFFFCC33)
    val metacriticRed = Color(0xFFFF0000)

    val glow = Color(0x7306B6D4)

    // Spacing scale from the design.
    val spaceXs = 4.dp
    val spaceSm = 8.dp
    val spaceMd = 16.dp
    val spaceLg = 24.dp
    val spaceXl = 40.dp
    /** TV overscan-safe edge margin (5% of 960dp-wide screen ≈ 48dp). */
    val edge = 48.dp
}

/**
 * The design pairs Plus Jakarta Sans (headlines) with Inter (body). We don't
 * bundle font files yet; sans-serif falls back to Roboto, which is close to
 * Inter. Headlines get extra weight to keep the design's character.
 */
private val Headline = FontFamily.SansSerif
private val Body = FontFamily.SansSerif

object EmberType {
    val headlineXl = TextStyle(fontFamily = Headline, fontWeight = FontWeight.ExtraBold, fontSize = 36.sp, lineHeight = 42.sp)
    val headlineLg = TextStyle(fontFamily = Headline, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp, lineHeight = 34.sp)
    val headlineMd = TextStyle(fontFamily = Headline, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp)
    val headlineSm = TextStyle(fontFamily = Headline, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 24.sp)
    val titleMd = TextStyle(fontFamily = Headline, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp)
    val bodyMd = TextStyle(fontFamily = Body, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp)
    val bodySm = TextStyle(fontFamily = Body, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 17.sp)
    val labelMd = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.sp)
    val labelSm = TextStyle(fontFamily = Body, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.6.sp)
    val metric = TextStyle(fontFamily = Body, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, lineHeight = 14.sp)
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun EmberTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Ember.primary,
            onPrimary = Ember.onPrimary,
            primaryContainer = Ember.primaryContainer,
            onPrimaryContainer = Ember.onPrimaryContainer,
            secondary = Ember.secondary,
            tertiary = Ember.tertiary,
            background = Ember.surfaceLowest,
            onBackground = Ember.onSurface,
            surface = Ember.surface,
            onSurface = Ember.onSurface,
            surfaceVariant = Ember.surfaceHighest,
            onSurfaceVariant = Ember.onSurfaceVariant,
            error = Ember.error,
            errorContainer = Ember.errorContainer,
            onErrorContainer = Ember.onErrorContainer,
            border = Ember.primary,
            borderVariant = Ember.outlineVariant,
        ),
        content = content,
    )
}
