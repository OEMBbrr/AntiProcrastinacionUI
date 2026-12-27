package com.antiprocrastinacion.lock.ui.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.ui.theme.HairLine
import com.antiprocrastinacion.lock.ui.theme.ZenCharcoal
import com.antiprocrastinacion.lock.ui.theme.ZenOlive
import com.antiprocrastinacion.lock.ui.theme.ZenSage
import com.antiprocrastinacion.lock.ui.theme.ZenWhite

/**
 * V50-B F3: ayuda unificada de la app - bottom sheet estilo iOS.
 * Una instancia por pantalla con la lista de explicaciones de esa pantalla.
 */
data class HelpItem(
    val icono: ImageVector?,
    val titulo: String,
    val texto: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZenHelpSheet(
    titulo: String,
    items: List<HelpItem>,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ZenWhite,
        tonalElevation = 0.dp,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 4.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .background(ZenSage.copy(alpha = 0.35f), CircleShape)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
        ) {
            Text(
                text = titulo,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraLight,
                color = ZenCharcoal
            )
            Spacer(Modifier.height(14.dp))
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 28.dp)
            ) {
                items(items) { item ->
                    Row(
                        verticalAlignment = Alignment.Top,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp)
                    ) {
                        if (item.icono != null) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .background(ZenOlive.copy(alpha = 0.12f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = item.icono,
                                    contentDescription = null,
                                    tint = ZenOlive,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Spacer(Modifier.width(16.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.titulo,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = ZenCharcoal
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = item.texto,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = ZenSage
                            )
                        }
                    }
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = HairLine,
                        modifier = Modifier.padding(start = if (item.icono != null) 54.dp else 0.dp)
                    )
                }
            }
        }
    }
}
