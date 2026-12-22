package dev.trinitymoin.cosplay

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.view.WindowInsetsControllerCompat

private val LocalNight = staticCompositionLocalOf { true }
internal val Night @Composable @ReadOnlyComposable get() = LocalNight.current
val Black = Color.Black
val Ground @Composable @ReadOnlyComposable get() = if (Night) Color(0xFF101110) else Color(0xFFFAFBF8)
val Paper @Composable @ReadOnlyComposable get() = if (Night) Color(0xFF191B19) else Color(0xFFF0F2ED)
val Panel @Composable @ReadOnlyComposable get() = if (Night) Color(0xFF242724) else Color(0xFFE9ECE6)
val Raised @Composable @ReadOnlyComposable get() = if (Night) Color(0xFF303430) else Color(0xFFDEE3DC)
val Rule @Composable @ReadOnlyComposable get() = if (Night) Color(0xFF393D39) else Color(0xFFD5DAD4)
val Ink @Composable @ReadOnlyComposable get() = if (Night) Color(0xFFF6F7F4) else Color(0xFF151915)
val Subtle @Composable @ReadOnlyComposable get() = if (Night) Color(0xFFA5AAA5) else Color(0xFF555E55)
val Mint @Composable @ReadOnlyComposable get() = if (Night) Color(0xFFB5F59E) else Color(0xFF226329)
val OnMint @Composable @ReadOnlyComposable get() = if (Night) Color(0xFF10210E) else Color(0xFFFFFFFF)
val Tint @Composable @ReadOnlyComposable get() = if (Night) Color(0xFF263D28) else Color(0xFFD3F4D0)
val ErrorInk @Composable @ReadOnlyComposable get() = if (Night) Color(0xFFFF97A4) else Color(0xFFA82040)

val DisplayFace = FontFamily(
    Font(R.font.manrope_600, FontWeight.SemiBold),
    Font(R.font.manrope_800, FontWeight.ExtraBold)
)

fun Context.activity(): ComponentActivity? {
    var target: Context = this
    while (target is ContextWrapper) {
        if (target is ComponentActivity) return target
        target = target.baseContext
    }
    return null
}

@Composable
fun ViewerTheme(mode: ThemeMode = ThemeMode.Dark, fullscreen: Boolean = false, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
        ThemeMode.System -> isSystemInDarkTheme()
    }
    val view = LocalView.current
    SideEffect {
        view.context.activity()?.window?.let { window ->
            WindowInsetsControllerCompat(window, view).apply {
                isAppearanceLightStatusBars = !dark && !fullscreen
                isAppearanceLightNavigationBars = !dark && !fullscreen
            }
        }
    }
    CompositionLocalProvider(LocalNight provides dark) {
        val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
            primary = Mint, onPrimary = OnMint, primaryContainer = Tint, onPrimaryContainer = Mint,
            secondary = Ink, onSecondary = Ground, secondaryContainer = Raised, onSecondaryContainer = Ink,
            tertiary = Ink, onTertiary = Ground, tertiaryContainer = Panel, onTertiaryContainer = Ink,
            background = Ground, onBackground = Ink, surface = Ground, onSurface = Ink,
            surfaceVariant = Panel, onSurfaceVariant = Subtle, surfaceTint = Color.Transparent,
            surfaceContainer = Panel, surfaceContainerLow = Paper, surfaceContainerHigh = Raised,
            surfaceContainerHighest = Raised, surfaceContainerLowest = Ground,
            outline = Rule, outlineVariant = Rule, error = ErrorInk, onError = Ground, scrim = Black,
            inverseSurface = Ink, inverseOnSurface = Ground, inversePrimary = OnMint
        )
        MaterialTheme(colorScheme = scheme) {
            CompositionLocalProvider(
                LocalTextSelectionColors provides TextSelectionColors(Mint, Mint.copy(alpha = .32f)),
                LocalContentColor provides Ink,
                LocalTextStyle provides TextStyle(color = Ink)
            ) { content() }
        }
    }
}

// Photographs and full screen playback always sit on black.
@Composable
fun MediaCanvas(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalNight provides true, LocalContentColor provides Color.White, content = content)
}
