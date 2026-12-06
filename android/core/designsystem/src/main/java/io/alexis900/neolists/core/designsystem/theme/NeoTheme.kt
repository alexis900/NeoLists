package io.alexis900.neolists.core.designsystem.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

// Neo ecosystem palette mapped to Material 3 ColorScheme roles
private val NeoLightColorScheme = lightColorScheme(
    primary = Color(0xFF176B58),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCFE7DF),
    onPrimaryContainer = Color(0xFF0B3B31),
    secondary = Color(0xFF3F514A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEDF3F0),
    onSecondaryContainer = Color(0xFF111A17),
    tertiary = Color(0xFF1F5FA8),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE6EFFA),
    onTertiaryContainer = Color(0xFF0E2B4F),
    background = Color(0xFFF6F8F7),
    onBackground = Color(0xFF111A17),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111A17),
    surfaceVariant = Color(0xFFEDF3F0),
    onSurfaceVariant = Color(0xFF3F514A),
    outline = Color(0xFF5A6C64),
    outlineVariant = Color(0xFFD8E2DD),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFBE7E5),
    onErrorContainer = Color(0xFF410E0B)
)

private val NeoDarkColorScheme = darkColorScheme(
    primary = Color(0xFF4FB79B),
    onPrimary = Color(0xFF06110D),
    primaryContainer = Color(0xFF0F5143),
    onPrimaryContainer = Color(0xFFE4F1ED),
    secondary = Color(0xFF8FA79D),
    onSecondary = Color(0xFF0E1512),
    secondaryContainer = Color(0xFF1B2823),
    onSecondaryContainer = Color(0xFFE6F0EB),
    tertiary = Color(0xFF9CC7FF),
    onTertiary = Color(0xFF0A1D36),
    tertiaryContainer = Color(0xFF142234),
    onTertiaryContainer = Color(0xFFE6EFFA),
    background = Color(0xFF0E1512),
    onBackground = Color(0xFFE6F0EB),
    surface = Color(0xFF16201C),
    onSurface = Color(0xFFE6F0EB),
    surfaceVariant = Color(0xFF1B2823),
    onSurfaceVariant = Color(0xFFB6CBC2),
    outline = Color(0xFF7D9A8E),
    outlineVariant = Color(0xFF2A3A34),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF2B1715),
    onErrorContainer = Color(0xFFFFDAD6)
)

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
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> NeoDarkColorScheme
        else -> NeoLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        shapes = NeoShapes,
        content = content
    )
}
