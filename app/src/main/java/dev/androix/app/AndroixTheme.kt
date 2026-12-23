package dev.androix.app

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

enum class Appearance { MATERIAL, GLASS }
val Ice = Color(0xFFA6C8FF)
val Lime = Ice

@Composable
fun DroidDeskTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val scheme = remember(appearance, context, dark, LocalConfiguration.current) {
        when {
            appearance == Appearance.GLASS -> darkColorScheme(
                primary = Color.White, onPrimary = Color.Black, background = Color.Black,
                surface = Color(0xFF121316), surfaceVariant = Color(0xFF22252A),
                surfaceContainer = Color(0xFF17181E), surfaceContainerHigh = Color(0xFF1B1C21),
                surfaceContainerHighest = Color(0xFF292B31), surfaceTint = Color.Transparent,
                primaryContainer = Color(0xFF263951), onPrimaryContainer = Color(0xFFE1EDFF),
                secondaryContainer = Color(0xFF243449), onSecondaryContainer = Color(0xFFDBEAFE),
                onSurface = Color(0xFFF5F5F7), onBackground = Color(0xFFF5F5F7),
                onSurfaceVariant = Color(0xFFAAADB7), outline = Color(0xFF747884),
                outlineVariant = Color(0xFF36383E), onSecondary = Color(0xFF091527),
                secondary = Ice, error = Color(0xFFFF8A89),
            )
            Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            dark -> darkColorScheme(primary = Lime)
            else -> lightColorScheme(primary = Color(0xFF42691D))
        }
    }
    MaterialTheme(colorScheme = scheme, typography = remember { Typography() }, content = content)
}
