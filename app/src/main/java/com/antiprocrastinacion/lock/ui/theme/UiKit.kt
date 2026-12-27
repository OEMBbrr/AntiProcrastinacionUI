package com.antiprocrastinacion.lock.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.PathEffect

// Textura de puntos de la web: cuadrícula sutil sobre el fondo, sin cajas.
fun Modifier.dotGrid(
    color: Color = Color.Black.copy(alpha = 0.05f),
    spacingDp: Dp = 24.dp,
    dotRadiusDp: Dp = 1.dp
): Modifier = composed {
    val density = LocalDensity.current.density
    val spacing = spacingDp.value * density
    val r = dotRadiusDp.value * density
    drawBehind {
        var y = 0f
        while (y < size.height) {
            var x = 0f
            while (x < size.width) {
                drawCircle(color = color, radius = r, center = Offset(x, y))
                x += spacing
            }
            y += spacing
        }
    }
}

// ---------------------------------------------------------------------------
// UI KIT — componentes compartidos del sistema de diseño unificado.
// Fuente única de verdad: todas las pantallas consumen estos estilos en vez
// de definir sus propias tarjetas/botones/badges.
// ---------------------------------------------------------------------------

// Física de pulsación universal: escala 0.97 con rebote suave al soltar.
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.pressScale(
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "pressScale"
    )
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .then(
            if (onLongClick != null) {
                Modifier.combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    onClick = onClick,
                    onLongClick = onLongClick
                )
            } else {
                Modifier.clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
            }
        )
}

// Botón primario: gradiente 135° acento→acento oscuro + sombra teñida del color.
@Composable
fun PrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    height: Dp = 52.dp,
    fontSize: Int = 15,
    gradient: Boolean = true,
    containerColor: Color? = null,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    val base = containerColor ?: ZenOlive
    val bgBrush: Brush = when {
        !enabled -> Brush.linearGradient(listOf(base.copy(alpha = 0.30f), ZenOliveDark.copy(alpha = 0.30f)))
        gradient -> Brush.linearGradient(listOf(base, ZenOliveDark))
        else -> Brush.linearGradient(listOf(base, base))
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .shadow(if (enabled) 10.dp else 0.dp, shape, spotColor = base)
            .clip(shape)
            .background(bgBrush)
            .pressScale(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            Text(
                text = text,
                color = if (enabled) Color.White else Color.White.copy(alpha = 0.75f),
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                fontSize = fontSize.sp
            )
        }
    }
}

// Botón fantasma: fondo transparente + hairline salvia + texto principal.
@Composable
fun GhostButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconTint: Color = ZenOlive,
    enabled: Boolean = true,
    height: Dp = 48.dp,
    pill: Boolean = false,
    contentColor: Color = ZenCharcoal,
    borderColor: Color? = null,
    onClick: () -> Unit
) {
    val shape = if (pill) RoundedCornerShape(50) else RoundedCornerShape(14.dp)
    val edge = borderColor ?: ZenSage.copy(alpha = if (enabled) 0.45f else 0.22f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .defaultMinSize(minHeight = height)
            .clip(shape)
            .background(Color.Transparent)
            .border(BorderStroke(1.dp, edge), shape)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .pressScale(enabled = enabled, onClick = onClick)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = iconTint.copy(alpha = if (enabled) 1f else 0.45f), modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(7.dp))
        }
        Text(
            text = text,
            color = contentColor.copy(alpha = if (enabled) 1f else 0.45f),
            fontSize = 13.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

// Badge píldora con tinte (.badge de la web): fondo tenue + borde tenue.
@Composable
fun PillBadge(
    text: String,
    modifier: Modifier = Modifier,
    tint: Color = ZenOlive,
    dot: Boolean = false,
    dotColor: Color? = null
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(tint.copy(alpha = 0.12f))
            .border(BorderStroke(1.dp, tint.copy(alpha = 0.35f)), RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 5.dp)
    ) {
        if (dot) {
            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(dotColor ?: tint))
        }
        Text(
            text = text.uppercase(),
            fontSize = 10.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            letterSpacing = 1.4.sp,
            color = tint
        )
    }
}

// Etiqueta micro (eyebrow): mayúsculas espaciadas sobre un bloque de contenido.
@Composable
fun EyebrowLabel(text: String, modifier: Modifier = Modifier, color: Color = ZenSage) {
    Text(
        text = text.uppercase(),
        fontSize = 10.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
        letterSpacing = 2.sp,
        color = color,
        modifier = modifier
    )
}

// Cabecera de sección plana: título H2 + acción opcional a la derecha.
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    action: (@Composable () -> Unit)? = null
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 20.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                letterSpacing = (-0.3).sp,
                color = ZenCharcoal
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(text = subtitle, fontSize = 13.sp, lineHeight = 18.sp, color = ZenSage)
            }
        }
        if (action != null) action()
    }
}

// Superficie plana sustituta de las tarjetas pesadas: sin borde duro,
// sombra difusa mínima y radio generoso.
@Composable
fun FlatSection(
    modifier: Modifier = Modifier,
    backgroundColor: Color = ZenWhite,
    cornerRadius: Int = 18,
    contentPadding: Dp = 18.dp,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .shadow(6.dp, shape, spotColor = SoftShadowTint)
            .clip(shape)
            .background(backgroundColor)
            .padding(contentPadding)
    ) {
        content()
    }
}

// Divisor hairline.
@Composable
fun HairDivider(modifier: Modifier = Modifier, indent: Dp = 0.dp) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = indent)
            .height(1.dp)
            .background(HairLine)
    )
}

// Texto numérico tabular (contadores, horas, montos).
@Composable
fun NumText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.displayLarge,
    color: Color = ZenCharcoal
) {
    Text(text = text, style = style, color = color, modifier = modifier)
}

// Chip de dato compacto: valor en negrita + etiqueta pequeña debajo.
@Composable
fun StatChip(value: String, label: String, modifier: Modifier = Modifier, accent: Color = ZenOlive) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = NumCompact,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            color = accent
        )
        Spacer(modifier = Modifier.height(1.dp))
        Text(
            text = label.uppercase(),
            fontSize = 9.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            letterSpacing = 1.sp,
            color = ZenSage,
            textAlign = TextAlign.Center
        )
    }
}

// ---------------------------------------------------------------------------
// V49 "Lienzo Zen" — piezas del nuevo Inicio
// ---------------------------------------------------------------------------

/** Divisor hairline con desvanecido horizontal (patrón de la web: nunca una
 *  línea plana dura). Se usa para separar secciones abiertas sin cajas. */
@Composable
fun HairlineGradient(modifier: Modifier = Modifier, tint: Color = ZenOlive) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, tint.copy(alpha = 0.35f), Color.Transparent)
                )
            )
    )
}

/** Fondos ambientales de la página: dos gradientes radiales fijos (oliva arriba
 *  a la derecha, coral abajo al centro) tras todo el contenido, igual que el
 *  body::before de la web. Da profundidad orgánica SIN contenedores. */
fun Modifier.ambientGradients(
    oliveAlpha: Float = 0.10f,
    coralAlpha: Float = 0.06f
): Modifier = composed {
    val olive = ZenOlive.copy(alpha = oliveAlpha)
    val coral = ZenCoral.copy(alpha = coralAlpha)
    drawBehind {
        val w = size.width
        val h = size.height
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(olive, Color.Transparent),
                center = Offset(w * 0.88f, -h * 0.05f),
                radius = w * 0.95f
            )
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(coral, Color.Transparent),
                center = Offset(w * 0.5f, h * 1.08f),
                radius = w * 0.85f
            )
        )
    }
}

/** Marco punteado del modo edición: comunica "esto es reordenable/redimensionable"
 *  sin añadir fondo ni sombra (sigue siendo sección abierta). */
fun Modifier.editOutline(enabled: Boolean, color: Color = ZenSage): Modifier =
    composed {
        if (!enabled) this else {
            val density = LocalDensity.current.density
            val stroke = 1.dp.value * density
            drawBehind {
                val r = 20.dp.value * density
                drawRoundRect(
                    color = color.copy(alpha = 0.55f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = stroke,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 7f))
                    )
                )
            }
        }
    }

/**
 * V50-F1b: long-press que funciona AUNQUE el contenido del bloque tenga
 * clickables/scrollables propios (observa la pasada inicial, antes del
 * consumo de los hijos). Se cancela si el dedo se mueve más que el slop
 * o se suelta antes del tiempo del sistema.
 */
fun Modifier.editLongPress(onEnter: () -> Unit): Modifier = composed {
    val timeoutMs = android.view.ViewConfiguration.getLongPressTimeout().toLong()
    val slopPx = LocalView.current.context.resources.displayMetrics.density * 8f
    val scope = rememberCoroutineScope()
    pointerInput(onEnter) {
        awaitPointerEventScope {
            while (true) {
                // Esperar un Press en la pasada inicial (antes de los hijos)
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.type != PointerEventType.Press) continue
                val down = e.changes.firstOrNull { it.pressed } ?: continue

                var fired = false
                var cancelled = false
                val job = scope.launch {
                    kotlinx.coroutines.delay(timeoutMs)
                    if (!cancelled) {
                        fired = true
                        onEnter()
                    }
                }
                val start = down.position
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    // Tras disparar el long-press, consumimos TODOS los eventos
                    // para que el hijo presionado (switch/botón/scroll) no reaccione.
                    if (fired) ev.changes.forEach { it.consume() }
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    if (!fired && (ch.position - start).getDistance() > slopPx) break
                }
                cancelled = true
                job.cancel()
            }
        }
    }
}
