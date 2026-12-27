package com.antiprocrastinacion.lock

import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer

/**
 * V43: Escala de grises con fade simple de desaturación.
 *
 * Aplica un efecto de escala de grises sobre la interfaz de la app mediante
 * interpolación suave de saturación (1f ↔ 0f) en ~1000ms. Sin animaciones
 * extra (partículas, cortina, bounce).
 */
@Composable
fun AppGrayscaleWrapper(enabled: Boolean, content: @Composable () -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        Box(Modifier.fillMaxSize()) { content() }
        return
    }

    val saturation by animateFloatAsState(
        targetValue = if (enabled) 0f else 1f,
        animationSpec = tween(durationMillis = 1000, easing = LinearEasing),
        label = "saturation"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val matrix = android.graphics.ColorMatrix()
                matrix.setSaturation(saturation)
                renderEffect = android.graphics.RenderEffect
                    .createColorFilterEffect(
                        android.graphics.ColorMatrixColorFilter(matrix)
                    )
                    .asComposeRenderEffect()
            }
    ) { content() }
}
