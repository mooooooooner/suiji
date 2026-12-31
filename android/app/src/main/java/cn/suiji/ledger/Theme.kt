package cn.suiji.ledger

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Space {
    val s4 = 4.dp
    val s8 = 8.dp
    val s12 = 12.dp
    val s16 = 16.dp
    val s24 = 24.dp
    val s32 = 32.dp
    val s48 = 48.dp
}

object StrokeWidth {
    val normal = 1.dp
    val emphasis = 2.dp
}

object Elevation {
    val flat = 0.dp
    val popup = 8.dp
}

object Size {
    val tap = 48.dp
    val field = 56.dp
    val icon = 24.dp
    val smallIcon = 20.dp
    val page = 640.dp
    val form = 480.dp
}

internal val day =
    lightColorScheme(
        primary = Color(0xff006653),
        onPrimary = Color.White,
        primaryContainer = Color(0xffd6f2e6),
        onPrimaryContainer = Color(0xff004938),
        secondary = Color(0xff40675c),
        onSecondary = Color.White,
        secondaryContainer = Color(0xffdef0e8),
        onSecondaryContainer = Color(0xff075541),
        tertiary = Color(0xff925000),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xffffebcd),
        onTertiaryContainer = Color(0xff693700),
        error = Color(0xffb33128),
        onError = Color.White,
        errorContainer = Color(0xffffe7e2),
        onErrorContainer = Color(0xff842116),
        background = Color(0xfff4f7f5),
        onBackground = Color(0xff152e28),
        surface = Color.White,
        onSurface = Color(0xff152e28),
        surfaceVariant = Color(0xffe5ede9),
        onSurfaceVariant = Color(0xff526a62),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xfff4f7f5),
        surfaceContainer = Color(0xffeef4f1),
        surfaceContainerHigh = Color(0xffe5efea),
        surfaceContainerHighest = Color(0xffdce8e2),
        surfaceTint = Color(0xff006653),
        outline = Color(0xff728780),
        outlineVariant = Color(0xffd7e3dd),
        inverseSurface = Color(0xff193b33),
        inverseOnSurface = Color(0xfff3fcf6),
        inversePrimary = Color(0xffa5f4d2),
    )

internal val night =
    darkColorScheme(
        primary = Color(0xff85e0bf),
        onPrimary = Color(0xff00382c),
        primaryContainer = Color(0xff174f41),
        onPrimaryContainer = Color(0xffaff5db),
        secondary = Color(0xffb3d5c7),
        onSecondary = Color(0xff17372d),
        secondaryContainer = Color(0xff25483e),
        onSecondaryContainer = Color(0xffc1f5df),
        tertiary = Color(0xffffc477),
        onTertiary = Color(0xff452500),
        tertiaryContainer = Color(0xff523518),
        onTertiaryContainer = Color(0xffffdfa9),
        error = Color(0xffffafa2),
        onError = Color(0xff5b100a),
        errorContainer = Color(0xff58211c),
        onErrorContainer = Color(0xffffdad3),
        background = Color(0xff0d1815),
        onBackground = Color(0xffe4f2eb),
        surface = Color(0xff182722),
        onSurface = Color(0xffe4f2eb),
        surfaceVariant = Color(0xff263830),
        onSurfaceVariant = Color(0xffadc3b9),
        surfaceContainerLowest = Color(0xff0b1511),
        surfaceContainerLow = Color(0xff15211c),
        surfaceContainer = Color(0xff20332c),
        surfaceContainerHigh = Color(0xff263b32),
        surfaceContainerHighest = Color(0xff354a42),
        surfaceTint = Color(0xff85e0bf),
        outline = Color(0xff829990),
        outlineVariant = Color(0xff344b42),
        inverseSurface = Color(0xffdef1e7),
        inverseOnSurface = Color(0xff152e28),
        inversePrimary = Color(0xff006653),
    )

// Equal black/white contrast occurs when (luminance + .05)^2 = .05 * 1.05.
internal fun chartInk(background: Color) =
    if (background.luminance() > .17913f) Color.Black else Color.White

private fun type(size: Int, height: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = height.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = "tnum",
    )

private val textScale =
    Typography(
        displayLarge = type(40, 48, FontWeight.Bold),
        displayMedium = type(36, 44, FontWeight.Bold),
        displaySmall = type(32, 40, FontWeight.Bold),
        headlineLarge = type(28, 36, FontWeight.Bold),
        headlineMedium = type(24, 32, FontWeight.Bold),
        headlineSmall = type(20, 28, FontWeight.Bold),
        titleLarge = type(18, 28, FontWeight.SemiBold),
        titleMedium = type(16, 24, FontWeight.SemiBold),
        titleSmall = type(14, 20, FontWeight.SemiBold),
        bodyLarge = type(16, 24),
        bodyMedium = type(14, 20),
        bodySmall = type(12, 16),
        labelLarge = type(16, 24, FontWeight.Medium),
        labelMedium = type(14, 20, FontWeight.Medium),
        labelSmall = type(12, 16, FontWeight.Medium),
    )

private val corners =
    Shapes(
        extraSmall = RoundedCornerShape(4.dp),
        small = RoundedCornerShape(8.dp),
        medium = RoundedCornerShape(12.dp),
        large = RoundedCornerShape(16.dp),
        extraLarge = RoundedCornerShape(24.dp),
    )

val palette
    @Composable get() = MaterialTheme.colorScheme
val fonts
    @Composable get() = MaterialTheme.typography
val cornersUi
    @Composable get() = MaterialTheme.shapes
val muted
    @Composable get() = palette.onSurfaceVariant
val titleStyle
    @Composable get() = fonts.titleLarge

@Composable
fun SuijiTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) night else day,
        shapes = corners,
        typography = textScale,
        content = content,
    )
}
