package com.paradox.smartcallrouter.presentation.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val Light = lightColorScheme(
    primary = Color(0xFF2F5BEA), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE3FF), onPrimaryContainer = Color(0xFF0A1C5C),
    secondary = Color(0xFF4F5B79), surface = Color(0xFFFBFBFE), background = Color(0xFFF5F6FA),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFB4C4FF), onPrimary = Color(0xFF0A1C5C),
    primaryContainer = Color(0xFF213F9E), onPrimaryContainer = Color(0xFFDCE3FF),
    surface = Color(0xFF14161C), background = Color(0xFF0F1115),
)

/** Status colours that read the same in light and dark. */
object StatusColors {
    val ok = Color(0xFF1E8E5A)
    val warn = Color(0xFFB7791F)
    val bad = Color(0xFFC0392B)
    val neutral = Color(0xFF6B7280)
}

@Composable
fun SmartCallRouterTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme: ColorScheme = if (Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    } else if (dark) Dark else Light
    MaterialTheme(colorScheme = scheme, content = content)
}
