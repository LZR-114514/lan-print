package com.lanprint.manager.ui

import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.lanprint.manager.data.AppPrefs

// Semantic status accents harmonized with Material 3 Expressive
val StatusGreenLight = Color(0xFF146C2E)
val StatusGreenDark = Color(0xFF6DD58C)
val StatusGreenContainerLight = Color(0xFFC4EED0)
val StatusGreenContainerDark = Color(0xFF0F5223)

val StatusAmberLight = Color(0xFF9A5B00)
val StatusAmberDark = Color(0xFFFFCA6B)
val StatusAmberContainerLight = Color(0xFFFFE0B2)
val StatusAmberContainerDark = Color(0xFF563400)

val StatusRedLight = Color(0xFFB3261E)
val StatusRedDark = Color(0xFFFFB4AB)
val StatusRedContainerLight = Color(0xFFF9DEDC)
val StatusRedContainerDark = Color(0xFF8C1D18)

object ExpressiveMotion {
    fun <T> spatialFast() = spring<T>(
        dampingRatio = 0.72f,
        stiffness = 650f,
    )

    fun <T> spatialDefault() = spring<T>(
        dampingRatio = 0.74f,
        stiffness = 380f,
    )

    fun <T> spatialSlow() = spring<T>(
        dampingRatio = 0.78f,
        stiffness = 220f,
    )

    fun <T> effectsDefault() = spring<T>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 500f,
    )

    val sizeSpring = spring<IntSize>(
        dampingRatio = 0.76f,
        stiffness = 380f,
    )

    val offsetSpring = spring<IntOffset>(
        dampingRatio = 0.78f,
        stiffness = 420f,
    )
}

private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

private val FallbackLightColors = lightColorScheme(
    primary = Color(0xFF0B57D0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    secondary = Color(0xFF006A60),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCE8E2),
    onSecondaryContainer = Color(0xFF00201C),
    error = StatusRedLight,
    onError = Color.White,
    errorContainer = StatusRedContainerLight,
    onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFF8F9FC),
    onBackground = Color(0xFF191C20),
    surface = Color(0xFFF8F9FC),
    onSurface = Color(0xFF191C20),
    surfaceVariant = Color(0xFFE1E6F0),
    onSurfaceVariant = Color(0xFF44474E),
)

private val FallbackDarkColors = darkColorScheme(
    primary = Color(0xFFA8C7FA),
    onPrimary = Color(0xFF062E6F),
    primaryContainer = Color(0xFF0842A0),
    onPrimaryContainer = Color(0xFFD3E3FD),
    secondary = Color(0xFF6DD58C),
    onSecondary = Color(0xFF003818),
    secondaryContainer = Color(0xFF0F5223),
    onSecondaryContainer = Color(0xFFC4EED0),
    error = StatusRedDark,
    onError = Color(0xFF601410),
    errorContainer = StatusRedContainerDark,
    onErrorContainer = Color(0xFFF9DEDC),
    background = Color(0xFF111318),
    onBackground = Color(0xFFE2E2E9),
    surface = Color(0xFF111318),
    onSurface = Color(0xFFE2E2E9),
    surfaceVariant = Color(0xFF282B33),
    onSurfaceVariant = Color(0xFFC4C6D0),
)

@Composable
fun LanPrintTheme(
    useDynamicColor: Boolean = AppPrefs.isDynamicColorEnabled(LocalContext.current),
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> FallbackDarkColors
        else -> FallbackLightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        shapes = ExpressiveShapes,
        content = content,
    )
}
