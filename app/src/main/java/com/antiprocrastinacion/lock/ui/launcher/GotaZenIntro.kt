package com.antiprocrastinacion.lock.ui.launcher

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.pow

/**
 * Intro nativa "Gota Zen" (60 fps) para AntiProcrastinación.
 * Solo aparece la primera vez (o con extra show_intro=true).
 */
@Composable
fun GotaZenIntro(
    title: String = "Bienvenido a AntiProcrastinación",
    onFinished: () -> Unit
) {
    val prog = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    var closing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        prog.animateTo(1f, animationSpec = tween(durationMillis = 3200, easing = LinearEasing))
        if (!closing) {
            closing = true
            fade.animateTo(0f, animationSpec = tween(durationMillis = 380))
            onFinished()
        }
    }

    LaunchedEffect(closing) {
        if (closing && fade.value > 0f) {
            fade.animateTo(0f, animationSpec = tween(durationMillis = 280))
            onFinished()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { closing = true }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val alphaMul = fade.value
            val p = prog.value

            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF0A100E), Color(0xFF0C1412), Color(0xFF090F0D))
                ),
                alpha = alphaMul
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x5C405E52), Color.Transparent),
                    center = Offset(w * 0.5f, h * 0.92f),
                    radius = w * 0.9f
                ),
                center = Offset(w * 0.5f, h * 0.92f),
                radius = w * 0.9f,
                alpha = alphaMul
            )

            val cx = w * 0.5f
            val waterY = h * 0.52f
            val impactT = 0.28f

            if (p < impactT) {
                val k = (p / impactT).pow(1.6f)
                val startY = h * 0.14f
                val dy = startY + (waterY - startY) * k
                val r = 11.dp.toPx()
                val dropPath = Path().apply {
                    moveTo(cx, dy - r * 1.7f)
                    quadraticTo(cx + r * 1.1f, dy, cx, dy + r * 1.1f)
                    quadraticTo(cx - r * 1.1f, dy, cx, dy - r * 1.7f)
                    close()
                }
                drawPath(
                    path = dropPath,
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFDFF5EC), Color(0xFF7CB39B), Color(0xFF3D6052)),
                        center = Offset(cx - r * 0.3f, dy - r * 0.2f),
                        radius = r * 1.5f
                    ),
                    alpha = alphaMul
                )
            } else {
                val after = (p - impactT) / (1f - impactT)
                val dxs = floatArrayOf(-1.1f, -0.5f, 0.08f, 0.55f, 1.15f)
                val dys = floatArrayOf(-0.9f, -1.35f, -1.5f, -1.2f, -0.8f)
                val spT = (after / 0.30f).coerceAtMost(1f)
                if (spT < 1f) {
                    val ease = 1f - (1f - spT) * (1f - spT)
                    for (i in dxs.indices) {
                        val sx = cx + dxs[i] * 44.dp.toPx() * ease
                        val sy = waterY + dys[i] * 46.dp.toPx() * ease + 12.dp.toPx() * spT * spT
                        drawCircle(
                            color = Color(0xFFBFE8D8).copy(alpha = (1f - spT) * 0.92f * alphaMul),
                            radius = 3.dp.toPx() * (1f - spT * 0.6f),
                            center = Offset(sx, sy)
                        )
                    }
                }
                for (i in 0 until 4) {
                    val rt = (after - i * 0.09f) / 0.72f
                    if (rt <= 0f || rt >= 1f) continue
                    val ease = 1f - (1f - rt).pow(2.6f)
                    val rx = 14.dp.toPx() + ease * w * 0.44f
                    val ry = rx * 0.25f
                    drawOval(
                        color = Color(0xFFA7DAC6).copy(alpha = (1f - rt) * 0.80f * alphaMul),
                        topLeft = Offset(cx - rx, waterY - ry),
                        size = Size(rx * 2f, ry * 2f),
                        style = Stroke(width = 2.dp.toPx() * (1f - rt * 0.55f))
                    )
                }
            }

            val txT = ((p - 0.38f) / 0.26f).coerceIn(0f, 1f)
            if (txT > 0f) {
                val ease = 1f - (1f - txT) * (1f - txT)
                val ty = waterY + 84.dp.toPx() + (1f - ease) * 14.dp.toPx()
                val tp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    textAlign = android.graphics.Paint.Align.CENTER
                    typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD)
                    textSize = 20.dp.toPx()
                    color = android.graphics.Color.argb((ease * alphaMul * 255).toInt(), 238, 245, 241)
                }
                val sp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    textAlign = android.graphics.Paint.Align.CENTER
                    textSize = 11.dp.toPx()
                    color = android.graphics.Color.argb((ease * alphaMul * 175).toInt(), 188, 212, 202)
                }
                drawContext.canvas.nativeCanvas.drawText(title, cx, ty, tp)
                drawContext.canvas.nativeCanvas.drawText("TOCA PARA ENTRAR", cx, ty + 22.dp.toPx(), sp)
            }
        }
    }
}
