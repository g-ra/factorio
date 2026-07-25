package com.gra.bookdigest.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Спокойная «бумажная» палитра: приложение для чтения, а не для уведомлений.
private val Ink = Color(0xFF1F1B16)
private val Amber = Color(0xFF7A5A2E)
private val AmberLight = Color(0xFFF3E5D0)
private val Paper = Color(0xFFFCF8F3)

private val LightColors = lightColorScheme(
    primary = Amber,
    onPrimary = Color.White,
    primaryContainer = AmberLight,
    onPrimaryContainer = Ink,
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    surfaceVariant = Color(0xFFF0E7DA),
    onSurfaceVariant = Color(0xFF51453A),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFE5C08D),
    onPrimary = Color(0xFF3F2E12),
    primaryContainer = Color(0xFF5A4322),
    onPrimaryContainer = AmberLight,
    background = Color(0xFF16130F),
    onBackground = Color(0xFFEAE1D8),
    surface = Color(0xFF16130F),
    onSurface = Color(0xFFEAE1D8),
    surfaceVariant = Color(0xFF2C2620),
    onSurfaceVariant = Color(0xFFD1C5B7),
)

/** Чуть более просторная типографика: основной сценарий — длинное чтение. */
private val ReadingTypography = Typography().let { base ->
    base.copy(
        bodyLarge = base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 26.sp),
        bodyMedium = base.bodyMedium.copy(lineHeight = 22.sp),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp),
    )
}

@Composable
fun BookDigestTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colors = when {
        // На EMUI/HarmonyOS Material You работает начиная с Android 12.
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)

        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colors,
        typography = ReadingTypography,
        content = content,
    )
}
