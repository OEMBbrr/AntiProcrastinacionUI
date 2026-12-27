package com.antiprocrastinacion.lock.ui.launcher

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.ui.theme.ZenCharcoal
import com.antiprocrastinacion.lock.ui.theme.ZenOlive
import com.antiprocrastinacion.lock.ui.theme.ZenSage
import kotlinx.coroutines.launch

@Composable
fun TutorialOverlay(onComplete: () -> Unit) {

    data class Step(
        val title: String,
        val description: String,
        val targetKey: String
    )

    val steps = listOf(
        Step("Tu centro de control", "Aquí ves la hora, modos activos y acceso rápido a todo.", "clock"),
        Step("Modo Enfoque", "Toca el reloj para iniciar una sesión de concentración.", "focus"),
        Step("Modos especiales", "Paseo, Sin Redes y Escuela/Trabajo: gestiona tu tiempo.", "paseo"),
        Step("Cajón de Apps", "Toca Aplicaciones en el dock para ver todas tus apps.", "appgrid"),
        Step("Acceso rápido", "Notas, Sueño, Tareas y Ajustes al fondo de la pantalla.", "dock")
    )

    var stepIndex by remember { mutableIntStateOf(0) }
    val step = steps[stepIndex]
    val isLast = stepIndex == steps.size - 1
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val targetRect = TutorialPositionState.getScreenRect(step.targetKey)

    val spotlightCenter = if (targetRect != null) {
        Offset(
            x = (targetRect.left + targetRect.right) / 2f,
            y = (targetRect.top + targetRect.bottom) / 2f
        )
    } else {
        Offset(540f, 960f)
    }

    val spotlightRadius = if (targetRect != null) {
        maxOf(targetRect.width, targetRect.height) / 2f + with(density) { 24.dp.toPx() }
    } else {
        with(density) { 100.dp.toPx() }
    }

    // Auto-scroll: when target is off-screen, scroll to bring it into view
    LaunchedEffect(stepIndex) {
        val scroll = TutorialPositionState.scrollState ?: return@LaunchedEffect
        val rect = targetRect ?: return@LaunchedEffect
        val screenHeight = with(density) { 800.dp.toPx() }
        val cardHeight = with(density) { 200.dp.toPx() }

        val visibleTop = TutorialPositionState.scrollY
        val visibleBottom = visibleTop + screenHeight

        if (rect.bottom > visibleBottom - cardHeight || rect.top < visibleTop) {
            val targetScroll = (rect.top - screenHeight / 3f).coerceIn(0f, TutorialPositionState.maxScrollY)
            scroll.animateScrollTo(targetScroll.toInt())
        }
    }

    // Pulse animation
    val infiniteTransition = rememberInfiniteTransition(label = "tut")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    // Smooth position animation
    val animatedCenterX by animateFloatAsState(
        targetValue = spotlightCenter.x,
        animationSpec = tween(400, easing = FastOutSlowInEasing),
        label = "cx"
    )
    val animatedCenterY by animateFloatAsState(
        targetValue = spotlightCenter.y,
        animationSpec = tween(400, easing = FastOutSlowInEasing),
        label = "cy"
    )

    // Dynamic card position: top when spotlight is near bottom, bottom otherwise
    val isSpotlightNearBottom = targetRect?.let { rect ->
        val screenH = with(density) { 800.dp.toPx() }
        (rect.top + rect.bottom) / 2f > screenH * 0.65f
    } ?: false

    Box(modifier = Modifier.fillMaxSize()) {
        // Dark overlay with transparent spotlight cutout
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() }
                ) { /* consume clicks */ }
        ) {
            // Canvas with CompositingStrategy.Offscreen for proper BlendMode.Clear
            androidx.compose.foundation.Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
            ) {
                drawRect(
                    color = Color.Black.copy(alpha = 0.7f),
                    size = size
                )
                drawCircle(
                    color = Color.Transparent,
                    radius = spotlightRadius * pulseScale,
                    center = Offset(animatedCenterX, animatedCenterY),
                    blendMode = BlendMode.Clear
                )
            }

            // Spotlight ring
            Box(
                modifier = Modifier
                    .offset(
                        x = with(density) { (animatedCenterX - spotlightRadius * pulseScale).toDp() },
                        y = with(density) { (animatedCenterY - spotlightRadius * pulseScale).toDp() }
                    )
                    .size(with(density) { (spotlightRadius * pulseScale * 2).toDp() })
                    .clip(CircleShape)
                    .border(2.5.dp, ZenOlive.copy(alpha = 0.8f), CircleShape)
            )
        }

        // Info card — positioned at top or bottom depending on spotlight location
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp, vertical = 40.dp),
            verticalArrangement = if (isSpotlightNearBottom) Arrangement.Top else Arrangement.Bottom,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Dot indicators
            Row(
                modifier = Modifier.padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                repeat(steps.size) { i ->
                    Box(
                        modifier = Modifier
                            .size(if (i == stepIndex) 10.dp else 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (i == stepIndex) ZenOlive
                                else Color.White.copy(alpha = 0.35f)
                            )
                    )
                }
            }

            // Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = step.title,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = ZenCharcoal,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = step.description,
                        fontSize = 14.sp,
                        color = ZenSage,
                        textAlign = TextAlign.Center,
                        lineHeight = 20.sp
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = {
                            if (isLast) onComplete() else stepIndex++
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ZenOlive,
                            contentColor = Color.White
                        )
                    ) {
                        if (isLast) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("¡Entendido!", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Text("Siguiente", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}
