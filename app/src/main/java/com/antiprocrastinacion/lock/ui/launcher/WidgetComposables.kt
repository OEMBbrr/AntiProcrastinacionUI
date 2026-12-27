package com.antiprocrastinacion.lock.ui.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Cabecera compartida para todos los widgets del launcher (Enfoque, Paseo, Sin Redes, Escuela).
 * Reduce duplicación de ~25 líneas por widget (4 widgets = ~100 líneas ahorradas).
 */
@Composable
fun ModeWidgetHeader(
    icon: ImageVector,
    title: String,
    subtitle: String,
    iconTint: Color = LchAccent,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {}
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(iconTint.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(19.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = iconTint,
                letterSpacing = 1.8.sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = LchMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        trailing()
    }
}

/** Superficie compartida de los widgets del home: SECCIÓN ABIERTA, sin caja.
 *  El contenido vive directo sobre el fondo con textura de puntos; el estado
 *  activo lo comunica la tipografía y el acento, no un contenedor. */
fun Modifier.widgetCard(
    isActive: Boolean = false,
    activeTint: Color = LchAccent
): Modifier = this
    .fillMaxWidth()
    .padding(vertical = 4.dp)

/** Registra la posición de un widget para que el tutorial pueda localizarlo. */
fun Modifier.tutorialAnchor(key: String): Modifier = this.onGloballyPositioned { c ->
    val p = c.positionInWindow()
    TutorialPositionState.put(key, Rect(p.x, p.y, p.x + c.size.width, p.y + c.size.height))
}
