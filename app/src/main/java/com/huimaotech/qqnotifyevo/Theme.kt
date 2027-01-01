/*
 * SPDX-FileCopyrightText: 2026 huimao28 and QQ Notify Evolution contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.huimaotech.qqnotifyevo

import android.os.Build
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigationevent.NavigationEvent

/** Google Settings-style opaque horizontal push/pop and standard Android predictive back transitions. */
object GoogleSettingsTransitions {
    private val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
    private val StandardDecelerate = CubicBezierEasing(0.0f, 0.0f, 0.0f, 1.0f)
    private val StandardAccelerate = CubicBezierEasing(0.3f, 0.0f, 1.0f, 1.0f)
    private const val FORWARD_MS = 320
    private const val BACK_MS = 280
    const val PREDICTIVE_BACK_MS = 300

    fun forward(): ContentTransform = ContentTransform(
        targetContentEnter = slideInHorizontally(
            animationSpec = tween(durationMillis = FORWARD_MS, easing = EmphasizedDecelerate),
            initialOffsetX = { fullWidth -> fullWidth },
        ),
        initialContentExit = slideOutHorizontally(
            animationSpec = tween(durationMillis = FORWARD_MS, easing = EmphasizedDecelerate),
            targetOffsetX = { fullWidth -> -(fullWidth * 0.25f).toInt() },
        ),
        targetContentZIndex = 1f,
    )

    fun backward(): ContentTransform = ContentTransform(
        targetContentEnter = slideInHorizontally(
            animationSpec = tween(durationMillis = BACK_MS, easing = EmphasizedDecelerate),
            initialOffsetX = { fullWidth -> -(fullWidth * 0.25f).toInt() },
        ),
        initialContentExit = slideOutHorizontally(
            animationSpec = tween(durationMillis = BACK_MS, easing = EmphasizedDecelerate),
            targetOffsetX = { fullWidth -> fullWidth },
        ),
        targetContentZIndex = -1f,
    )

    fun predictiveBack(swipeEdge: Int): ContentTransform {
        val isRightEdge = swipeEdge == NavigationEvent.EDGE_RIGHT
        return ContentTransform(
            targetContentEnter = slideInHorizontally(
                animationSpec = tween(durationMillis = PREDICTIVE_BACK_MS, easing = LinearOutSlowInEasing),
                initialOffsetX = { fullWidth ->
                    val parallax = (fullWidth * 0.12f).toInt()
                    if (isRightEdge) parallax else -parallax
                },
            ),
            initialContentExit = scaleOut(
                targetScale = 0.86f,
                transformOrigin = TransformOrigin(
                    pivotFractionX = if (isRightEdge) 0.15f else 0.85f,
                    pivotFractionY = 0.5f,
                ),
                animationSpec = tween(durationMillis = PREDICTIVE_BACK_MS, easing = StandardDecelerate),
            ) + slideOutHorizontally(
                animationSpec = tween(
                    durationMillis = 170,
                    delayMillis = 130,
                    easing = StandardAccelerate,
                ),
                targetOffsetX = { fullWidth -> if (isRightEdge) -fullWidth else fullWidth },
            ),
            targetContentZIndex = -1f,
        )
    }

    fun tabSwitch(): ContentTransform = ContentTransform(
        targetContentEnter = EnterTransition.None,
        initialContentExit = ExitTransition.None,
    )
}

private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

private val ExpressiveTypography = Typography().let { base ->
    base.copy(
        displaySmall = base.displaySmall.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
        ),
        headlineLarge = base.headlineLarge.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
        ),
        headlineMedium = base.headlineMedium.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.25).sp,
        ),
        headlineSmall = base.headlineSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.15).sp,
        ),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        labelMedium = base.labelMedium.copy(fontWeight = FontWeight.Medium),
    )
}

private val QneLightColors = lightColorScheme(
    primary = Color(0xFF00639B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDE5FF),
    onPrimaryContainer = Color(0xFF001D33),
    secondary = Color(0xFF4F6070),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD2E4F7),
    onSecondaryContainer = Color(0xFF0B1D2B),
    tertiary = Color(0xFF63597C),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE9DDFF),
    onTertiaryContainer = Color(0xFF1F1635),
    background = Color(0xFFF6F9FC),
    surface = Color(0xFFF6F9FC),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F4F8),
    surfaceContainer = Color(0xFFEAEFF4),
    surfaceContainerHigh = Color(0xFFE4E9EE),
    surfaceContainerHighest = Color(0xFFDFE4E9),
    error = Color(0xFFBA1A1A),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private val QneDarkColors = darkColorScheme(
    primary = Color(0xFF94CCFF),
    onPrimary = Color(0xFF003353),
    primaryContainer = Color(0xFF004A76),
    onPrimaryContainer = Color(0xFFCDE5FF),
    secondary = Color(0xFFB6C8DA),
    onSecondary = Color(0xFF213240),
    secondaryContainer = Color(0xFF384958),
    onSecondaryContainer = Color(0xFFD2E4F7),
    tertiary = Color(0xFFCDC0E9),
    onTertiary = Color(0xFF342B4B),
    tertiaryContainer = Color(0xFF4B4263),
    onTertiaryContainer = Color(0xFFE9DDFF),
    background = Color(0xFF101418),
    surface = Color(0xFF101418),
    surfaceContainerLowest = Color(0xFF0B0F12),
    surfaceContainerLow = Color(0xFF181C20),
    surfaceContainer = Color(0xFF1C2024),
    surfaceContainerHigh = Color(0xFF262A2F),
    surfaceContainerHighest = Color(0xFF31353A),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

/**
 * Opaque per-scene gradient. Page Scaffolds are transparent (background = Transparent)
 * so the gradient shows through; each NavDisplay scene must paint this itself,
 * otherwise predictive-back scaling reveals the underlying scene through the
 * whole top page instead of only around its edges.
 */
val LocalAppGradient = staticCompositionLocalOf<Brush> {
    Brush.verticalGradient(listOf(Color.Black, Color.Black))
}

@Composable
fun QqNotifyEvoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    var prefDynamic by remember(context) { mutableStateOf(Prefs.isDynamicColorEnabled(context)) }
    DisposableEffect(context) {
        val store = Prefs.store(context)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "dynamic_color_enabled") prefDynamic = Prefs.isDynamicColorEnabled(context)
        }
        store.registerOnSharedPreferenceChangeListener(listener)
        onDispose { store.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val useDynamic = dynamicColor ?: prefDynamic
    val baseScheme = remember(context, darkTheme, useDynamic) {
        when {
            useDynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            darkTheme -> QneDarkColors
            else -> QneLightColors
        }
    }
    // Gradient canvas (brand palette when Monet is off, dynamic palette when on);
    // transparent background lets page Scaffolds show the gradient through.
    val gradient = remember(baseScheme) {
        Brush.verticalGradient(
            listOf(
                lerp(baseScheme.background, baseScheme.primary, 0.22f),
                lerp(baseScheme.background, baseScheme.primary, 0.10f),
                baseScheme.background,
                lerp(baseScheme.background, Color.Black, if (darkTheme) 0.25f else 0.03f),
            )
        )
    }
    MaterialTheme(
        colorScheme = baseScheme.copy(background = Color.Transparent),
        shapes = ExpressiveShapes,
        typography = ExpressiveTypography,
    ) {
        CompositionLocalProvider(LocalAppGradient provides gradient) {
            Box(Modifier.fillMaxSize().background(gradient)) { content() }
        }
    }
}
