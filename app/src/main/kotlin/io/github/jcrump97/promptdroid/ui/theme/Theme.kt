package io.github.jcrump97.promptdroid.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val Violet = Color(0xFF6C4CE0)
private val Amber = Color(0xFFF5B83D)

private val Light = lightColorScheme(
    primary = Violet,
    onPrimary = Color.White,
    secondary = Color(0xFF5B5675),
    tertiary = Color(0xFFB07A00),
    tertiaryContainer = Color(0xFFFFE6B0),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFC9BCFF),
    onPrimary = Color(0xFF2E1A86),
    secondary = Color(0xFFC8C3E0),
    tertiary = Amber,
    tertiaryContainer = Color(0xFF5A4300),
)

/** App theme. Uses the wallpaper colors on Android 12+ and the Typing Hero violet before that. */
@Composable
fun PromptDroidTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
