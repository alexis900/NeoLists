package io.alexis900.neolists.core.designsystem.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** One selectable accent: the wire name stored in preferences and its previews. */
data class NeoAccentOption(
    val wire: String,
    val light: Color,
    val dark: Color,
    val lightContainer: Color,
    val darkContainer: Color
)

object NeoAccents {
    /** Follows the wallpaper colours on Android 12+, coral otherwise. */
    const val SYSTEM = "system"

    val systemAvailable: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val options: List<NeoAccentOption> = listOf(
        NeoAccentOption("coral", Color(0xFFDC4C3E), Color(0xFFF0847A), Color(0xFFFBE6E4), Color(0xFF4A1F1B)),
        NeoAccentOption("emerald", Color(0xFF176B58), Color(0xFF4FB79B), Color(0xFFCFE7DF), Color(0xFF0F5143)),
        NeoAccentOption("blue", Color(0xFF246FE0), Color(0xFF6FA8FF), Color(0xFFE3EDFC), Color(0xFF152A4A)),
        NeoAccentOption("indigo", Color(0xFF4F5BD5), Color(0xFF9AA3FF), Color(0xFFE7E8FB), Color(0xFF232754)),
        NeoAccentOption("violet", Color(0xFF7E57C2), Color(0xFFC3A6FF), Color(0xFFEFE8FA), Color(0xFF33234F)),
        NeoAccentOption("amber", Color(0xFFB4690E), Color(0xFFF0B45C), Color(0xFFFBEFDD), Color(0xFF4A3113)),
        NeoAccentOption("rose", Color(0xFFC2185B), Color(0xFFF07AA5), Color(0xFFFBE4EE), Color(0xFF4A1528)),
        NeoAccentOption("teal", Color(0xFF0E7C86), Color(0xFF58C4CC), Color(0xFFDFF2F3), Color(0xFF0C3338))
    )

    fun find(wire: String?): NeoAccentOption =
        options.firstOrNull { it.wire.equals(wire, ignoreCase = true) } ?: options.first()

    fun contains(wire: String?): Boolean =
        options.any { it.wire.equals(wire, ignoreCase = true) }
}

// Neutral surfaces close to a clean task app; the accent only drives the primary roles.
private val NeoLightBase = lightColorScheme(
    primary = Color(0xFFDC4C3E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFBE6E4),
    onPrimaryContainer = Color(0xFF202020),
    secondary = Color(0xFF5F6368),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF0F0F0),
    onSecondaryContainer = Color(0xFF202020),
    tertiary = Color(0xFF058527),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE6F4EA),
    onTertiaryContainer = Color(0xFF0B3D1E),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF202020),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF202020),
    surfaceVariant = Color(0xFFF5F5F5),
    onSurfaceVariant = Color(0xFF666666),
    outline = Color(0xFF8A8A8A),
    outlineVariant = Color(0xFFEBEBEB),
    error = Color(0xFFDC4C3E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFBE6E4),
    onErrorContainer = Color(0xFF5C1712),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFAFA),
    surfaceContainer = Color(0xFFF5F5F5),
    surfaceContainerHigh = Color(0xFFEFEFEF),
    surfaceContainerHighest = Color(0xFFE8E8E8)
)

private val NeoDarkBase = darkColorScheme(
    primary = Color(0xFFF0847A),
    onPrimary = Color(0xFF1E1E1E),
    primaryContainer = Color(0xFF4A1F1B),
    onPrimaryContainer = Color(0xFFEEEEEE),
    secondary = Color(0xFFA6A6A6),
    onSecondary = Color(0xFF1F1F1F),
    secondaryContainer = Color(0xFF333333),
    onSecondaryContainer = Color(0xFFEEEEEE),
    tertiary = Color(0xFF3CC47C),
    onTertiary = Color(0xFF06210F),
    tertiaryContainer = Color(0xFF103A24),
    onTertiaryContainer = Color(0xFFD7F2E2),
    background = Color(0xFF1F1F1F),
    onBackground = Color(0xFFEEEEEE),
    surface = Color(0xFF282828),
    onSurface = Color(0xFFEEEEEE),
    surfaceVariant = Color(0xFF323232),
    onSurfaceVariant = Color(0xFFA6A6A6),
    outline = Color(0xFF7A7A7A),
    outlineVariant = Color(0xFF3D3D3D),
    error = Color(0xFFF0847A),
    onError = Color(0xFF1E1E1E),
    errorContainer = Color(0xFF4A1F1B),
    onErrorContainer = Color(0xFFFBE6E4),
    surfaceContainerLowest = Color(0xFF1A1A1A),
    surfaceContainerLow = Color(0xFF232323),
    surfaceContainer = Color(0xFF282828),
    surfaceContainerHigh = Color(0xFF2F2F2F),
    surfaceContainerHighest = Color(0xFF363636)
)

private fun lightScheme(accent: NeoAccentOption): ColorScheme = NeoLightBase.copy(
    primary = accent.light,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = accent.lightContainer,
    onPrimaryContainer = Color(0xFF202020)
)

private fun applyOled(base: ColorScheme): ColorScheme = base.copy(
    background = Color(0xFF000000),
    onBackground = Color(0xFFF2F2F2),
    surface = Color(0xFF0A0A0A),
    onSurface = Color(0xFFF2F2F2),
    surfaceVariant = Color(0xFF121212),
    onSurfaceVariant = Color(0xFFB0B0B0),
    outline = Color(0xFF6A6A6A),
    outlineVariant = Color(0xFF262626),
    secondaryContainer = Color(0xFF1C1C1C),
    onSecondaryContainer = Color(0xFFE6E6E6),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF070707),
    surfaceContainer = Color(0xFF0A0A0A),
    surfaceContainerHigh = Color(0xFF0F0F0F),
    surfaceContainerHighest = Color(0xFF151515)
)

private fun darkScheme(accent: NeoAccentOption, oledBlack: Boolean): ColorScheme {
    val scheme = NeoDarkBase.copy(
        primary = accent.dark,
        onPrimary = Color(0xFF1E1E1E),
        primaryContainer = accent.darkContainer,
        onPrimaryContainer = Color(0xFFEEEEEE)
    )
    return if (oledBlack) applyOled(scheme) else scheme
}

private val NeoShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun NeoListTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    accent: String = "coral",
    textScale: String = "normal",
    oledBlack: Boolean = false,
    content: @Composable () -> Unit
) {
    val wantsSystem = accent.equals(NeoAccents.SYSTEM, ignoreCase = true)
    val useDynamic = wantsSystem && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val accentOption = if (wantsSystem) NeoAccents.options.first() else NeoAccents.find(accent)
    val colorScheme = when {
        useDynamic -> {
            val context = LocalContext.current
            if (darkTheme) {
                val dynamic = dynamicDarkColorScheme(context)
                if (oledBlack) applyOled(dynamic) else dynamic
            } else {
                dynamicLightColorScheme(context)
            }
        }
        darkTheme -> darkScheme(accentOption, oledBlack)
        else -> lightScheme(accentOption)
    }

    val factor = when (textScale) {
        "small" -> 0.9f
        "large" -> 1.15f
        else -> 1f
    }
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, density.fontScale * factor)
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = NeoShapes,
            content = content
        )
    }
}
