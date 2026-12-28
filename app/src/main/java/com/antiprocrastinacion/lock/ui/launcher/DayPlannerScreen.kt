package com.antiprocrastinacion.lock.ui.launcher

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.window.Dialog
import com.antiprocrastinacion.lock.ConnectionType
import com.antiprocrastinacion.lock.FocusPlan
import com.antiprocrastinacion.lock.LockManager
import com.antiprocrastinacion.lock.PlannerItem
import com.antiprocrastinacion.lock.PlannerWidget
import com.antiprocrastinacion.lock.WidgetConnection
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.PI

// Resuelve cajones superpuestos empujándolos hacia abajo (cascada).
// Lógica determinística e idéntica a la de la extensión (day_planner.js)
// para que ambos lados calculen el mismo layout y no se peleen al guardar.
fun plannerWidth(p: PlannerWidget) = if (p.width > 0) p.width.toFloat() else 300f
fun plannerHeight(p: PlannerWidget): Float {
    if (p.height > 0) return p.height.toFloat()
    val charsPerLine = ((plannerWidth(p) - 76f) / 7.5f).toInt().coerceAtLeast(16)
    val items = if (p.items.isNotEmpty()) p.items else listOf(PlannerItem())
    val bodyH = items.sumOf {
        val lines = ((it.content.length + charsPerLine - 1) / charsPerLine).coerceAtLeast(1)
        (lines * 22 + 12).coerceAtLeast(34)
    }
    return (118 + bodyH).coerceAtLeast(170).toFloat()
}

fun resolveOverlaps(list: List<PlannerWidget>): List<PlannerWidget> {
    val gap = 24
    val sorted = list.sortedWith(compareBy<PlannerWidget> { it.y }.thenBy { it.x })
    val placed = mutableListOf<PlannerWidget>()
    val byId = mutableMapOf<String, PlannerWidget>()
    for (w in sorted) {
        var newY = w.y.toFloat()
        var guard = 0
        while (guard++ < 100) {
            val collider = placed
                .filter { p ->
                    w.x < p.x + plannerWidth(p) && w.x + plannerWidth(w) > p.x &&
                        newY < p.y + plannerHeight(p) && newY + plannerHeight(w) > p.y
                }
                .maxByOrNull { p -> p.y + plannerHeight(p) }
            if (collider == null) break
            newY = collider.y + plannerHeight(collider) + gap
        }
        val resolved = w.copy(y = newY.toInt())
        placed.add(resolved)
        byId[resolved.id] = resolved
    }
    return list.map { byId[it.id] ?: it }
}

// Top-level helper functions
fun wouldCreateCycle(sourceId: String, targetId: String, widgets: List<PlannerWidget>): Boolean {
    val visited = mutableSetOf<String>()
    val stack = mutableListOf(targetId)
    while (stack.isNotEmpty()) {
        val current = stack.removeAt(stack.lastIndex)
        if (current == sourceId) return true
        if (current in visited) continue
        visited.add(current)
        val widget = widgets.find { it.id == current }
        widget?.connections?.forEach { conn -> stack.add(conn.targetId) }
    }
    return false
}

fun removeConnectionsToWidget(targetId: String, widgets: List<PlannerWidget>): List<PlannerWidget> {
    return widgets.map { w ->
        if (w.connections.isNotEmpty()) {
            w.copy(connections = w.connections.filter { it.targetId != targetId })
        } else w
    }
}

// Punto de anclaje de un widget según el lado (left/right/top/bottom).
// Devuelve null si el lado es nulo o desconocido → fallback al centro.
// NOTA: las coordenadas son LOCALES al Canvas (px pre-transformación);
// el escalado visual lo aplica el graphicsLayer del contenedor. NO multiplicar
// por 'scale' aquí o quedarían doblemente escalados.
fun anchorPoint(widget: PlannerWidget, side: String?, density: Float): Offset? {
    if (side.isNullOrEmpty()) return null
    val d = density
    val w = plannerWidth(widget)
    val h = plannerHeight(widget)
    return when (side) {
        "left" -> Offset((widget.x) * d, (widget.y + h / 2f) * d)
        "right" -> Offset((widget.x + w) * d, (widget.y + h / 2f) * d)
        "top" -> Offset((widget.x + w / 2f) * d, (widget.y) * d)
        "bottom" -> Offset((widget.x + w / 2f) * d, (widget.y + h) * d)
        else -> null
    }
}

private fun signOrOne(v: Float): Float = if (v >= 0f) 1f else -1f

// Geometría de una conexión en px locales del Canvas (pre-graphicsLayer).
// Reutilizada por drawConnection y por el detector de tap sobre líneas.
private class ConnGeom(
    val sx: Float, val sy: Float,
    val c1x: Float, val c1y: Float,
    val c2x: Float, val c2y: Float,
    val tx: Float, val ty: Float
)

private fun buildConnGeom(
    sourceWidget: PlannerWidget,
    targetWidget: PlannerWidget,
    connection: WidgetConnection,
    density: Float
): ConnGeom? {
    // Elegir lados: anclas manuales (from/to) o, si faltan, la MISMA regla que
    // pickAnchors() de la extensión (dominio del eje según centros).
    var fromSide: String? = connection.from
    var toSide: String? = connection.to
    if (fromSide.isNullOrEmpty() || toSide.isNullOrEmpty()) {
        val cdx = (targetWidget.x + targetWidget.width / 2f) - (sourceWidget.x + sourceWidget.width / 2f)
        val cdy = (targetWidget.y + targetWidget.height / 2f) - (sourceWidget.y + sourceWidget.height / 2f)
        if (kotlin.math.abs(cdx) >= kotlin.math.abs(cdy)) {
            if (fromSide.isNullOrEmpty()) fromSide = if (cdx >= 0) "right" else "left"
            if (toSide.isNullOrEmpty()) toSide = if (cdx >= 0) "left" else "right"
        } else {
            if (fromSide.isNullOrEmpty()) fromSide = if (cdy >= 0) "bottom" else "top"
            if (toSide.isNullOrEmpty()) toSide = if (cdy >= 0) "top" else "bottom"
        }
    }
    val sp = anchorPoint(sourceWidget, fromSide, density)
    val ep = anchorPoint(targetWidget, toSide, density)
    if (sp == null || ep == null) return null
    val sx = sp.x
    val sy = sp.y
    val tx = ep.x
    val ty = ep.y

    val horizontalSides = listOf("left", "right")
    val fromH = fromSide in horizontalSides
    val toH = toSide in horizontalSides
    // Mismos puntos de control que pathD() de la extensión:
    // off = clamp(distanciaDelEje * 0.45, 40, 180), cada lado extiende su propio eje.
    val axisDist = if (fromH) kotlin.math.abs(tx - sx) else kotlin.math.abs(ty - sy)
    val off = (axisDist * 0.45f).coerceIn(40f * density, 180f * density)
    val sxDir = signOrOne(tx - sx)
    val syDir = signOrOne(ty - sy)
    return ConnGeom(
        sx, sy,
        if (fromH) sx + sxDir * off else sx,
        if (fromH) sy else sy + syDir * off,
        if (toH) tx - sxDir * off else tx,
        if (toH) ty else ty - syDir * off,
        tx, ty
    )
}

// Distancia mínima (aprox., muestreando la Bézier) de un punto a la curva.
private fun distToCubic(px: Float, py: Float, g: ConnGeom): Float {
    var bestSq = Float.MAX_VALUE
    val steps = 32
    for (i in 0..steps) {
        val t = i / steps.toFloat()
        val mt = 1f - t
        val x = mt * mt * mt * g.sx + 3f * mt * mt * t * g.c1x + 3f * mt * t * t * g.c2x + t * t * t * g.tx
        val y = mt * mt * mt * g.sy + 3f * mt * mt * t * g.c1y + 3f * mt * t * t * g.c2y + t * t * t * g.ty
        val dx = x - px
        val dy = y - py
        val d = dx * dx + dy * dy
        if (d < bestSq) bestSq = d
    }
    return kotlin.math.sqrt(bestSq)
}

// Bezier path for connections
fun drawConnection(
    canvas: DrawScope,
    sourceWidget: PlannerWidget,
    targetWidget: PlannerWidget,
    connection: WidgetConnection,
    color: Color,
    scale: Float,
    density: Float
) {
    val g = buildConnGeom(sourceWidget, targetWidget, connection, density) ?: return
    val sx = g.sx
    val sy = g.sy
    val tx = g.tx
    val ty = g.ty
    val cpx1 = g.c1x
    val cpy1 = g.c1y
    val cpx2 = g.c2x
    val cpy2 = g.c2y

    val path = Path().apply {
        moveTo(sx, sy)
        cubicTo(cpx1, cpy1, cpx2, cpy2, tx, ty)
    }

    // Estilos idénticos a la web: FLOW azul sólida + flecha, DEPENDENCY naranja
    // punteada + flecha, HIERARCHY morada fina sin flecha, DECOR blanca sin flecha.
    val drawColor = when (connection.type) {
        ConnectionType.DEPENDENCY -> Color(0xFFF66A0A)
        ConnectionType.HIERARCHY -> Color(0xFF6F42C1)
        ConnectionType.DECOR -> Color.White
        else -> Color(0xFF0366D6)
    }
    val drawStrokeWidth = when (connection.type) {
        ConnectionType.HIERARCHY -> 1.5f * density
        else -> 2f * density
    }
    val dashEffect = if (connection.type == ConnectionType.DEPENDENCY) {
        PathEffect.dashPathEffect(floatArrayOf(10f * density, 6f * density), 0f)
    } else null

    canvas.drawPath(path, drawColor, style = Stroke(width = drawStrokeWidth, pathEffect = dashEffect))

    if (connection.type != ConnectionType.HIERARCHY && connection.type != ConnectionType.DECOR) {
        // Draw arrowhead (HIERARCHY no lleva flecha, igual que la web)
        val angle = atan2(ty - cpy2, tx - cpx2)
        val arrowSize = 12f * density
        val arrowX1 = (tx - arrowSize * cos(angle - PI / 6)).toFloat()
        val arrowY1 = (ty - arrowSize * sin(angle - PI / 6)).toFloat()
        val arrowX2 = (tx - arrowSize * cos(angle + PI / 6)).toFloat()
        val arrowY2 = (ty - arrowSize * sin(angle + PI / 6)).toFloat()

        val arrowPath = Path().apply {
            moveTo(tx, ty)
            lineTo(arrowX1, arrowY1)
            moveTo(tx, ty)
            lineTo(arrowX2, arrowY2)
        }
        canvas.drawPath(arrowPath, drawColor, style = Stroke(width = drawStrokeWidth))
    }
}

// Color utilities (top-level)
fun parseColor(colorStr: String?): Color? {
    return colorStr?.let { Color(android.graphics.Color.parseColor(it)) }
}

fun colorToHex(color: Color): String {
    return "#${color.value.toString(16).substring(2).uppercase()}"
}

// Reglas de bloqueo por flecha entrante (idénticas a la extensión):
// - SOLO los cajones checklist participan del bloqueo.
// - FLOW: flujo estricto, exige el checklist anterior 100% completo.
// - DEPENDENCY: exige al menos un ítem completado en el origen (empezar cuenta).
// - HIERARCHY: no bloquea (solo auto-completa hijos).
// - Cajones NO-checklist (numerada/viñetas/texto) son TRANSPARENTES: nunca se
//   bloquean y el bloqueo "salta" a través de ellos hasta el checklist previo
//   (checklist → numerada → checklist = el último depende del primero).
// - Un origen sin ítems nunca bloquea (evita flujos trabados).
fun isWidgetBlocked(widget: PlannerWidget, allWidgets: List<PlannerWidget>): Boolean {
    if (!widget.type.contains("check", ignoreCase = true)) return false
    return upstreamBlocks(widget.id, allWidgets, mutableSetOf())
}

// El umbral lo fija el PRIMER checklist aguas arriba y el tipo de ESA arista.
// Los no-checklist son cables: transmiten por cualquier arista menos DECOR.
private fun upstreamBlocks(
    targetId: String,
    allWidgets: List<PlannerWidget>,
    seen: MutableSet<String>
): Boolean {
    if (!seen.add(targetId)) return false // ciclo: cortar
    return allWidgets.any { src ->
        src.id != targetId && src.connections.any { c ->
            if (c.targetId != targetId || c.type == ConnectionType.DECOR) return@any false
            if (!src.type.contains("check", ignoreCase = true)) {
                return@any upstreamBlocks(src.id, allWidgets, seen)
            }
            if (c.type != ConnectionType.FLOW && c.type != ConnectionType.DEPENDENCY) return@any false
            if (src.items.isEmpty()) return@any false
            val done = src.items.count { it.checked }
            when (c.type) {
                ConnectionType.FLOW -> done < src.items.size
                else -> done == 0 // DEPENDENCY
            }
        }
    }
}

// HIERARCHY: señal BIDIRECCIONAL — al 100% marca hijos en cascada; si el padre
// baja del 100%, DESMARCA a los hijos completos (recursivo; cables se cruzan, DECOR corta)
fun handleHierarchyAutoCheck(completedWidgetId: String, currentWidgets: List<PlannerWidget>): List<PlannerWidget> {
    val start = currentWidgets.find { it.id == completedWidgetId } ?: return currentWidgets
    if (!start.type.contains("check", ignoreCase = true)) return currentWidgets
    if (start.items.isEmpty()) return currentWidgets

    var updated = currentWidgets
    val seen = mutableSetOf<String>()
    val complete = start.items.all { it.checked }

    fun signalFrom(id: String) {
        if (!seen.add(id)) return // ciclo
        val w = updated.find { it.id == id } ?: return
        w.connections.forEach { c ->
            if (c.targetId == id || c.type == ConnectionType.DECOR) return@forEach
            val idx = updated.indexOfFirst { it.id == c.targetId }
            if (idx < 0) return@forEach
            val t = updated[idx]
            if (t.type.contains("check", ignoreCase = true)) {
                if (c.type != ConnectionType.HIERARCHY) return@forEach // gate
                if (t.items.isEmpty()) return@forEach
                val tComplete = t.items.all { it.checked }
                if (complete && !tComplete) {
                    val markedChild = t.copy(items = t.items.map { it.copy(checked = true) })
                    updated = updated.mapIndexed { i, ww -> if (i == idx) markedChild else ww }
                } else if (!complete && tComplete) {
                    val clearedChild = t.copy(items = t.items.map { it.copy(checked = false) })
                    updated = updated.mapIndexed { i, ww -> if (i == idx) clearedChild else ww }
                }
                signalFrom(c.targetId) // seguir la cascada desde el hijo (ajustado o ya consistente)
            } else {
                signalFrom(c.targetId) // cable: la señal lo cruza
            }
        }
    }

    signalFrom(completedWidgetId)
    return updated
}

// Connection Type Option Data
data class ConnectionTypeOption(
    val type: ConnectionType,
    val title: String,
    val description: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
)

// Opciones de creación de cajones con iconos Material (sin emojis del sistema),
// reutilizado por el botón "Nuevo" y por el menú de pulsación larga.
private val widgetTypeOptions = listOf(
    Triple("checklist", "Checklist", Icons.Default.CheckBox),
    Triple("numbered", "Numerada", Icons.Default.FormatListNumbered),
    Triple("bullets", "Viñetas", Icons.Default.FormatListBulleted),
    Triple("text", "Texto libre", Icons.Default.Notes)
)

@Composable
fun WidgetTypeMenuItems(onPick: (String) -> Unit) {
    widgetTypeOptions.forEach { (key, label, icon) ->
        DropdownMenuItem(
            leadingIcon = {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            },
            text = { Text(label, color = MaterialTheme.colorScheme.onSurface) },
            onClick = { onPick(key) }
        )
    }
}

@Composable
fun PlannerHelpDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cómo usar el planificador") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                HelpSection("CREAR CAJONES")
                HelpText("Botón \"+\" arriba, o mantén pulsado 1,5 segundos un espacio vacío del lienzo.")
                HelpText("Tipos: Checklist (casillas), Numerada (pasos ordenados), Viñetas y Texto libre.")
                Spacer(modifier = Modifier.height(10.dp))
                HelpSection("MOVER Y AJUSTAR")
                HelpText("Arrastra el asa superior de un cajón para moverlo. Arrastra el control de la esquina inferior derecha para redimensionarlo.")
                HelpText("El candado indica que el cajón está bloqueado por una dependencia sin completar.")
                Spacer(modifier = Modifier.height(10.dp))
                HelpSection("PROPIEDADES DEL CAJÓN")
                HelpText("Botón de paleta en cada cajón: color, prioridad y hora.")
                Spacer(modifier = Modifier.height(10.dp))
                HelpSection("CONEXIONES")
                HelpDotRow(Color(0xFF0366D6), "Flujo: secuencia de pasos. El destino se bloquea (candado) hasta completar TODO el anterior.")
                HelpDotRow(Color(0xFFF66A0A), "Dependencia: el destino se bloquea hasta que INICIES el anterior (1 casilla marcada).")
                HelpDotRow(Color(0xFF6F42C1), "Jerarquía: al completar el padre, auto-marca a sus hijos en cascada.")
                HelpDotRow(Color(0xFFE8EAED), "Decorativa: línea blanca decorativa, no hace nada.")
                HelpText("Un cajón sin ítems nunca bloquea. Las numeradas/viñetas son \"cables\": no se bloquean y dejan pasar el flujo y la cascada de jerarquía.")
                HelpText("Se crean desde el PC arrastrando entre los puertos laterales de los cajones. En el móvil, toca cerca de una línea para cambiar su tipo o borrarla.")
                Spacer(modifier = Modifier.height(10.dp))
                HelpSection("ZOOM")
                HelpText("Pellizca con dos dedos, usa los botones + y −, o el botón de ajustar para ver el día completo.")
                Spacer(modifier = Modifier.height(10.dp))
                HelpSection("SINCRONIZACIÓN")
                HelpText("Todo se guarda y sincroniza automáticamente con la extensión de Chrome en tu PC.")
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Entendido") }
        }
    )
}

@Composable
private fun HelpDotRow(color: Color, text: String) {
    Row(
        modifier = Modifier.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .background(color, CircleShape)
        )
        Spacer(modifier = Modifier.width(8.dp))
        HelpText(text)
    }
}

@Composable
private fun HelpSection(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun HelpText(text: String) {
    Text(
        text = text,
        fontSize = 13.sp,
        color = MaterialTheme.colorScheme.onSurface,
        lineHeight = 17.sp
    )
}

// ===================================================================
// DAY PLANNER SCREEN
// ===================================================================
@Composable
fun DayPlannerScreen(
    date: String, // format YYYY-MM-DD
    onBack: () -> Unit,
    // V31 PLAN: navega a Modos tras crear el plan de acción
    onGoToModos: () -> Unit = {}
) {
    val context = LocalContext.current
    val prefs = context.getSharedPreferences("AppPrefs", android.content.Context.MODE_PRIVATE)
    // Paleta adaptable claro/oscuro compartida con el calendario
    val zen = zenPalette()
    val lockManager = remember { LockManager.getInstance(context) }

    // V31 PLAN: armar plan de acción → crea el plan y salta directo a Modos.
    // Allí se configuran actividades y descansos como edición de sesión (R2).
    val handleBuildPlan: (PlannerWidget) -> Unit = { source ->
        val pasos = lockManager.buildPlanStepsFromWidget(date, source.id)
        if (pasos.isEmpty()) {
            android.widget.Toast.makeText(
                context,
                "Este cajón no tiene checks conectados",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        } else {
            val plan = FocusPlan(
                id = UUID.randomUUID().toString(),
                name = "${source.title.ifBlank { "Cajón" }} · Plan",
                createdAt = System.currentTimeMillis(),
                sourceWidgetId = source.id,
                date = date,
                steps = pasos.map { it.copy(durationMinutes = 25, lockMode = "total", restAfterMinutes = 0) }
            )
            lockManager.saveFocusPlan(plan)
            lockManager.selectedFocusPlanId = plan.id
            onGoToModos()
        }
    }

    var widgets by remember { mutableStateOf(emptyList<PlannerWidget>()) }
    var showMenu by remember { mutableStateOf(false) }
    var isListMode by remember { mutableStateOf(prefs.getBoolean("view_mode_list", false)) }
    // Proporciones equivalentes PC <-> teléfono: el canvas mide 3000 unidades en ambos.
    val screenWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    // Zoom por defecto en el teléfono: 60% (ajustable con botones +/- y pellizco).
    var scale by remember { mutableStateOf(0.6f) }

    var isRemoteUpdate by remember { mutableStateOf(false) }

    var saveJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val scope = rememberCoroutineScope()

    // Connection mode state
    var connectionMode by remember { mutableStateOf(false) }
    var connectionSourceWidget by remember { mutableStateOf<String?>(null) }
    var connectionTargetWidget by remember { mutableStateOf<String?>(null) }
    var showConnectionTypeDialog by remember { mutableStateOf(false) }

    // Menú de creación por pulsación larga (1,5 s) en espacio vacío del lienzo
    var showLongPressMenu by remember { mutableStateOf(false) }
    var lpVisualX by remember { mutableStateOf(0f) }
    var lpVisualY by remember { mutableStateOf(0f) }
    var lpSpawnX by remember { mutableStateOf(50) }
    var lpSpawnY by remember { mutableStateOf(50) }
    // Botón de ayuda fijo en esquina
    var showHelpDialog by remember { mutableStateOf(false) }
    // MODO BLOQUEO POR DÍA: OFF = construcción libre; ON = bloqueos activos
    // (solo se apaga automáticamente al completar TODO el día)
    var lockModeEnabled by remember { mutableStateOf(false) }
    // Enlace seleccionado tocando cerca de su línea
    var selConnSrc by remember { mutableStateOf<String?>(null) }
    var selConnTgt by remember { mutableStateOf<String?>(null) }

    // V47: CANDADO DEL DÍA — los cajones conectados al plan de acción ARMADO de
    // esta fecha quedan protegidos hasta completar el plan o desvincularlo.
    // Protegido = NO renombrar/borrar/editar items/conexiones; SÍ mover,
    // SÍ marcar checks y SÍ crear enlaces decorativos nuevos.
    val armedPlanId = lockManager.selectedFocusPlanId.takeIf { it.isNotBlank() }
        ?.let { pid -> lockManager.focusPlans.find { it.id == pid && it.date == date }?.id }
    val protectedIds: Set<String> = remember(date, armedPlanId, widgets) {
        if (armedPlanId == null) {
            emptySet()
        } else {
            val plan = lockManager.focusPlans.firstOrNull { it.id == armedPlanId }
                ?: return@remember emptySet<String>()
            val pendientes = lockManager.pendingStepsForPlan(plan.id)
            if (pendientes.isEmpty()) emptySet() // plan completo → día liberado
            else (plan.steps.map { it.widgetId } + listOfNotNull(plan.sourceWidgetId.takeIf { it.isNotBlank() })).toSet()
        }
    }

    val density = LocalDensity.current.density

    fun saveImmediate() {
        saveJob?.cancel()
        isRemoteUpdate = false
        lockManager.savePlannerBlocks(date, widgets, lockMode = lockModeEnabled)
    }

    // Con el modo bloqueo ON, al completar TODO el día se apaga solo
    fun maybeAutoUnlockDay() {
        if (!lockModeEnabled) return
        val checklists = widgets.filter { it.type.contains("check", true) && it.items.isNotEmpty() }
        if (checklists.isNotEmpty() && checklists.all { w -> w.items.all { it.checked } }) {
            lockModeEnabled = false
            saveImmediate()
            android.widget.Toast.makeText(context, "¡Día completo! Bloqueos desactivados", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun save() {
        if (isRemoteUpdate) return
        maybeAutoUnlockDay()
        saveJob?.cancel()
        // Anti-revert: registrar el cambio LOCAL ya, antes del PUT debounced, para
        // que el poll de observePlanner no aplique el estado remoto y "restaure"
        // lo que el usuario acaba de editar mientras el servidor aterriza.
        lockManager.notifyLocalPlannerChange(date, widgets)
        saveJob = scope.launch {
            delay(300)
            lockManager.savePlannerBlocks(date, widgets, lockMode = lockModeEnabled)
        }
    }

    // Crea un cajón. Con atX/atY (unidades de canvas) lo centra en ese punto
    // (pulsación larga); sin ellos busca un lugar libre al azar (botón Nuevo).
    fun spawnWidget(type: String, atX: Int?, atY: Int?) {
        val nw = 300
        val nh = 100
        var nx: Int
        var ny: Int
        if (atX == null || atY == null) {
            nx = 50
            ny = 50
            for (attempt in 0 until 200) {
                nx = 50 + (Math.random() * 500).toInt()
                ny = 50 + (Math.random() * 500).toInt()
                val overlaps = widgets.any { o ->
                    nx < o.x + plannerWidth(o) && nx + nw > o.x &&
                        ny < o.y + plannerHeight(o) && ny + nh > o.y
                }
                if (!overlaps) break
            }
        } else {
            nx = (atX - nw / 2).coerceAtLeast(0)
            ny = (atY - nh / 2).coerceAtLeast(0)
        }
        widgets = widgets + PlannerWidget(
            id = "w_${UUID.randomUUID()}",
            title = "Nuevo Cajón",
            type = type,
            x = nx,
            y = ny,
            width = nw,
            height = 0,
            items = listOf(PlannerItem()),
            color = null,
            connections = emptyList()
        )
        saveImmediate()
    }

    // Connection mode functions
    fun enterConnectionMode(sourceId: String) {
        connectionMode = true
        connectionSourceWidget = sourceId
        connectionTargetWidget = null
    }

    fun exitConnectionMode() {
        connectionMode = false
        connectionSourceWidget = null
        connectionTargetWidget = null
    }

    fun selectConnectionTarget(targetId: String) {
        connectionTargetWidget = targetId
        showConnectionTypeDialog = true
    }

    fun createConnection(type: ConnectionType) {
        val sourceId = connectionSourceWidget
        val targetId = connectionTargetWidget
        if (sourceId == null || targetId == null || sourceId == targetId) {
            exitConnectionMode()
            showConnectionTypeDialog = false
            return
        }

        // Check for cycles (using top-level function)
        if (wouldCreateCycle(sourceId, targetId, widgets)) {
            // TODO: Show toast
            exitConnectionMode()
            showConnectionTypeDialog = false
            return
        }

        val sourceIndex = widgets.indexOfFirst { it.id == sourceId }
        if (sourceIndex >= 0) {
            val sourceWidget = widgets[sourceIndex]
            // Paridad con el PC: si algún extremo está bloqueado por candado,
            // la única conexión posible es Decorativa (solo con bloqueos ON).
            val srcBlocked = lockModeEnabled && isWidgetBlocked(sourceWidget, widgets)
            val tgtBlocked = widgets.find { it.id == targetId }?.let { lockModeEnabled && isWidgetBlocked(it, widgets) } ?: false
            // V47: si algún extremo pertenece al plan armado del día, solo Decorativa
            val protTouch = sourceId in protectedIds || targetId in protectedIds
            val effectiveType = if (srcBlocked || tgtBlocked || protTouch) ConnectionType.DECOR else type
            val newConnection = WidgetConnection(targetId = targetId, type = effectiveType)
            val updatedSource = sourceWidget.copy(connections = sourceWidget.connections + newConnection)
            widgets = widgets.map { if (it.id == sourceId) updatedSource else it }
        }

        exitConnectionMode()
        showConnectionTypeDialog = false
        saveImmediate()
    }

    fun removeConnectionsToWidgetLocal(targetId: String) {
        widgets = removeConnectionsToWidget(targetId, widgets)
    }

    LaunchedEffect(date) {
        lockManager.observePlanner(date) { updatedWidgets ->
            if (saveJob?.isActive == true) return@observePlanner
            isRemoteUpdate = true
            val resolved = resolveOverlaps(updatedWidgets)
            widgets = resolved
        }
        lockManager.observePlannerLock(date) { enabled ->
            if (enabled != lockModeEnabled) {
                lockModeEnabled = enabled
                if (enabled) {
                    android.widget.Toast.makeText(context, "Bloqueos activados para este día", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    DisposableEffect(date) {
        onDispose { lockManager.cleanupPlannerLock(date) }
    }

    // (Auto-fit eliminado: el zoom inicia siempre en 60%.)

    // Resetear isRemoteUpdate tras 200ms sin updates remotos.
    LaunchedEffect(widgets) {
        if (isRemoteUpdate) {
            delay(200)
            isRemoteUpdate = false
        }
    }

    // FIX CRÍTICO: Guardar cambios pendientes al salir de la pantalla.
    // Sin esto, el saveJob se cancela (scope destruido) y Phone→PC nunca sincroniza.
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            lockManager.cleanupPlannerListener()
            val pending = widgets
            if (pending.isNotEmpty()) {
                lockManager.savePlannerBlocks(date, pending)
            }
        }
    }

    Scaffold(
        topBar = {
            // Barra superior con fondo adaptable y borde inferior (estilo extensión)
            Column(modifier = Modifier.background(zen.surface)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .padding(top = 28.dp), // dynamic island
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = MaterialTheme.colorScheme.onSurface)
                }
                Spacer(modifier = Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.DateRange,
                            contentDescription = "Fecha",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = date,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false
                        )
                    }
                    Text(
                        text = if (isListMode) "Modo Lista" else "Zoom ${(scale * 100).toInt()}%",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                IconButton(onClick = {
                    isListMode = !isListMode
                    prefs.edit().putBoolean("view_mode_list", isListMode).apply()
                }) {
    Icon(if (isListMode) Icons.Default.GridView else Icons.Default.ViewList, "Modo Vista")
}

                // MODO BLOQUEO: OFF = construcción libre; ON = solo se apaga al completar TODO
                IconButton(
                    onClick = {
                        if (!lockModeEnabled) {
                            lockModeEnabled = true
                            saveImmediate()
                        } else {
                            android.widget.Toast.makeText(
                                context,
                                "Bloqueos ON: se desactivan solos al completar TODO el día",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = if (lockModeEnabled) "Bloqueos activos" else "Modo libre",
                        tint = if (lockModeEnabled) Color(0xFFD73A49) else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }

                if (!isListMode) {
                    IconButton(
                        onClick = { scale = (scale / 1.25f).coerceIn(0.15f, 3f) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Default.ZoomOut, "Alejar", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
                    }
                    IconButton(
                        onClick = { scale = (scale * 1.25f).coerceIn(0.15f, 3f) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Default.ZoomIn, "Acercar", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
                    }
                }

                Box {
                    IconButton(onClick = { showMenu = true }, modifier = Modifier.size(40.dp)) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "Nuevo cajón",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                        modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                    ) {
                        WidgetTypeMenuItems(onPick = { type ->
                            spawnWidget(type, null, null)
                            showMenu = false
                        })
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = zen.border)
            }
        },
        containerColor = zen.pageBg
    ) { padding ->
        Box(modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                // Fondo de puntos del lienzo (estilo extensión, adaptable)
                drawRect(zen.pageBg)
                val step = 22.dp.toPx()
                val r = 1.dp.toPx()
                var y = step / 2
                while (y < size.height) {
                    var x = step / 2
                    while (x < size.width) {
                        drawCircle(zen.dots, r, Offset(x, y))
                        x += step
                    }
                    y += step
                }
            }
        ) {
        if (isListMode) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(widgets, key = { it.id }) { widget ->
                    WidgetCard(
                        widget = widget,
                        allWidgets = widgets,
                        isListMode = true,
                        onUpdate = { updated ->
                            widgets = widgets.map { if (it.id == updated.id) updated else it }
                            save()
                        },
                        onDelete = {
                            // V47: cajón del plan armado → no se puede borrar
                            if (widget.id in protectedIds) {
                                android.widget.Toast.makeText(
                                    context, "Este cajón pertenece al plan activo",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                widgets = widgets.filterNot { it.id == widget.id }
                                saveImmediate()
                            }
                        },
                        onDuplicate = {
                            val duplicate = widget.copy(
                                id = java.util.UUID.randomUUID().toString(),
                                x = widget.x + 20,
                                y = widget.y + 20
                            )
                            widgets = widgets + duplicate
                            save()
                        },
                        onHierarchyComplete = { updatedWidgets ->
                            widgets = updatedWidgets
                            saveImmediate()
                        },
                        onBuildPlan = handleBuildPlan,
                        connectionMode = connectionMode,
                        forceUnlocked = !lockModeEnabled,
                        planProtected = widget.id in protectedIds,
                        connectionSourceWidget = connectionSourceWidget,
                        onConnectionAction = { widgetId, isSource ->
                            if (isSource) {
                                if (connectionMode && connectionSourceWidget == widgetId) {
                                    exitConnectionMode()
                                } else {
                                    enterConnectionMode(widgetId)
                                }
                            } else {
                                selectConnectionTarget(widgetId)
                            }
                        }
                    )
                }
            }
        } else {
            // Marca de agua con la fecha (equivalente al .page-title de la extensión)
            Text(
                text = date,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = zen.text.copy(alpha = 0.55f),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(start = 20.dp, top = 4.dp)
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .pointerInput(Unit) {
                        detectTransformGestures { _, _, zoom, _ ->
                            scale = (scale * zoom).coerceIn(0.15f, 3f)
                        }
                    }
                    .horizontalScroll(rememberScrollState())
                    .verticalScroll(rememberScrollState())
            ) {
                // Canvas: el Box externo define el área scrolleable en tamaño visible
                // (3000 unidades * escala). El Box interno es el lienzo de 3000 unidades
                // escalado visualmente, así las posiciones/dimensiones son las mismas
                // unidades compartidas con la extensión (PC <-> teléfono).
                Box(
                    modifier = Modifier
                        .size((3000 * scale).dp, (3000 * scale).dp)
                        .pointerInput(Unit) {
                            // Mantener pulsado 1,5 s sobre espacio vacío → menú de creación.
                            // Se cancela si el dedo se mueve, se suelta antes, o un hijo
                            // (cajón/scroll/pinch) consume el gesto.
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                var cancelled = false
                                val timedOut = withTimeoutOrNull(1500L) {
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val allUp = ev.changes.none { it.pressed }
                                        val moved = ev.changes.any { it.positionChange().getDistance() > 24f }
                                        val stolen = ev.changes.any { it.isConsumed }
                                        if (allUp || moved || stolen) {
                                            cancelled = true
                                            break
                                        }
                                    }
                                }
                                if (!cancelled && timedOut == null && !isListMode) {
                                    // Posición visual (px) para anclar el menú donde se pulsó
                                    lpVisualX = down.position.x
                                    lpVisualY = down.position.y
                                    // Unidades de canvas para crear el cajón ahí
                                    lpSpawnX = (down.position.x / (density * scale)).toInt().coerceAtLeast(0)
                                    lpSpawnY = (down.position.y / (density * scale)).toInt().coerceAtLeast(0)
                                    showLongPressMenu = true
                                }
                            }
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .size(3000.dp, 3000.dp)
                            .zIndex(1f)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                transformOrigin = TransformOrigin(0f, 0f)
                            }
                    ) {
                        // Render widgets
                        widgets.forEach { widget ->
                            key(widget.id) {
                            WidgetCard(
                                widget = widget,
                                allWidgets = widgets,
                                onUpdate = { updated ->
                                    widgets = widgets.map { if (it.id == updated.id) updated else it }
                                    save()
                                },
                                onDelete = {
                                    // V47: cajón del plan armado → no se puede borrar
                                    if (widget.id in protectedIds) {
                                        android.widget.Toast.makeText(
                                            context, "Este cajón pertenece al plan activo",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        widgets = widgets.filterNot { it.id == widget.id }
                                        saveImmediate()
                                    }
                                },
                                onDuplicate = {
                                    val duplicate = widget.copy(
                                        id = java.util.UUID.randomUUID().toString(),
                                        x = widget.x + 20,
                                        y = widget.y + 20
                                    )
                                    widgets = widgets + duplicate
                                    save()
                                },
                                onHierarchyComplete = { updatedWidgets ->
                                    widgets = updatedWidgets
                                    saveImmediate()
                                },
                                onBuildPlan = handleBuildPlan,
                                connectionMode = connectionMode,
                                forceUnlocked = !lockModeEnabled,
                                planProtected = widget.id in protectedIds,
                                connectionSourceWidget = connectionSourceWidget,
                                onConnectionAction = { widgetId, isSource ->
                                    if (isSource) {
                                        if (connectionMode && connectionSourceWidget == widgetId) {
                                            exitConnectionMode()
                                        } else {
                                            enterConnectionMode(widgetId)
                                        }
                                    } else {
                                        selectConnectionTarget(widgetId)
                                    }
                                }
                            )
                            }
                        }
                    }

                    // Menú de pulsación larga, anclado al punto donde se pulsó
                    DropdownMenu(
                        expanded = showLongPressMenu,
                        onDismissRequest = { showLongPressMenu = false },
                        offset = DpOffset((lpVisualX / density).dp, (lpVisualY / density).dp),
                        modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                    ) {
                        WidgetTypeMenuItems(onPick = { type ->
                            showLongPressMenu = false
                            spawnWidget(type, lpSpawnX, lpSpawnY)
                        })
                    }

                    // Connections Canvas Overlay
                    if (widgets.any { it.connections.isNotEmpty() }) {
                        // Resolver densidad y color FUERA del Canvas (requiere contexto @Composable)
                        val fallbackPrimary = MaterialTheme.colorScheme.primary
                        val density = LocalDensity.current.density
                        val widgetColors = widgets.map { widget ->
                            widget.id to (parseColor(widget.color) ?: fallbackPrimary)
                        }.toMap()

                        Canvas(
                            modifier = Modifier
                                .size(3000.dp, 3000.dp)
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    transformOrigin = TransformOrigin(0f, 0f)
                                }
                                .pointerInput(widgets, density) {
                                    // Tocar cerca de una línea → seleccionarla para editar/borrar.
                                    // El pointerInput va DESPUÉS del graphicsLayer para recibir
                                    // coordenadas en px locales (el mismo espacio de los trazos).
                                    detectTapGestures { pos ->
                                        var bestDist = 16f * density
                                        var hitSrc: String? = null
                                        var hitTgt: String? = null
                                        widgets.forEach { w ->
                                            w.connections.forEach { c ->
                                                val t = widgets.find { it.id == c.targetId } ?: return@forEach
                                                val g = buildConnGeom(w, t, c, density) ?: return@forEach
                                                val d = distToCubic(pos.x, pos.y, g)
                                                if (d < bestDist) {
                                                    bestDist = d
                                                    hitSrc = w.id
                                                    hitTgt = c.targetId
                                                }
                                            }
                                        }
                                        if (hitSrc != null && hitTgt != null) {
                                            selConnSrc = hitSrc
                                            selConnTgt = hitTgt
                                        }
                                    }
                                }
                        ) {
                            widgets.forEach { widget ->
                                if (widget.connections.isNotEmpty()) {
                                    val color = widgetColors[widget.id] ?: fallbackPrimary
                                    widget.connections.forEach { conn ->
                                        val targetWidget = widgets.find { it.id == conn.targetId }
                                        targetWidget?.let { target ->
                                            drawConnection(this, widget, target, conn, color, scale, density)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Botón de ayuda fijo en la esquina inferior derecha del planificador
        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 36.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            shadowElevation = 4.dp,
            onClick = { showHelpDialog = true }
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(44.dp)) {
                Text(
                    text = "!",
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp
                )
            }
        }

        // Diálogo de ayuda
        if (showHelpDialog) {
            PlannerHelpDialog(onDismiss = { showHelpDialog = false })
        }

        // V31 PLAN: el diálogo viejo de "armar plan" se eliminó — ahora el botón
        // crea el plan directo (25 min/paso, bloqueo total) y navega a Modos,
        // donde se ajustan actividades y descansos como edición de sesión.

        // Diálogo para modificar o borrar un enlace tocando cerca de la línea

        // Diálogo para modificar o borrar un enlace tocando cerca de la línea
        val editSrc = selConnSrc
        val editTgt = selConnTgt
        if (editSrc != null && editTgt != null) {
            val srcW = widgets.find { it.id == editSrc }
            val tgtW = widgets.find { it.id == editTgt }
            val curConn = srcW?.connections?.find { it.targetId == editTgt }
            if (srcW == null || tgtW == null || curConn == null) {
                selConnSrc = null
                selConnTgt = null
            } else {
                AlertDialog(
                    onDismissRequest = { selConnSrc = null; selConnTgt = null },
                    title = { Text("Modificar enlace") },
                    text = {
                        Column {
                            Text(
                                text = "${srcW.title} → ${tgtW.title}",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                                 listOf(
                                     Triple(ConnectionType.DECOR, "Decorativa", Color(0xFFE8EAED)),
                                     Triple(ConnectionType.FLOW, "Flujo", Color(0xFF0366D6)),
                                     Triple(ConnectionType.DEPENDENCY, "Dependencia", Color(0xFFF66A0A)),
                                     Triple(ConnectionType.HIERARCHY, "Jerarquía", Color(0xFF6F42C1))
                             ).forEach { (ctype, label, ccolor) ->
                                // V47: enlace que toca un cajón del plan armado → solo Decorativa
                                val linkProt = editSrc in protectedIds || editTgt in protectedIds
                                 Row(
                                     modifier = Modifier
                                         .fillMaxWidth()
                                         .clip(RoundedCornerShape(8.dp))
                                         .clickable {
                                             if (!linkProt || ctype == ConnectionType.DECOR) {
                                                 widgets = widgets.map { w ->
                                                     if (w.id == editSrc) {
                                                         w.copy(connections = w.connections.map { c ->
                                                             if (c.targetId == editTgt) c.copy(type = ctype) else c
                                                         })
                                                     } else w
                                                 }
                                                 saveImmediate()
                                                 selConnSrc = null
                                                 selConnTgt = null
                                             }
                                         }
                                         .padding(vertical = 10.dp, horizontal = 4.dp),
                                     verticalAlignment = Alignment.CenterVertically
                                 ) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .background(ccolor, CircleShape)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(label, color = MaterialTheme.colorScheme.onSurface)
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Eliminar enlace",
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        // V47: no se puede borrar un enlace que toca
                                        // un cajón protegido por el plan armado
                                        if (editSrc in protectedIds || editTgt in protectedIds) {
                                            android.widget.Toast.makeText(
                                                context,
                                                "Este enlace toca un cajón del plan activo",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        } else {
                                            widgets = widgets.map { w ->
                                                if (w.id == editSrc) {
                                                    w.copy(connections = w.connections.filterNot { c -> c.targetId == editTgt })
                                                } else w
                                            }
                                            saveImmediate()
                                            selConnSrc = null
                                            selConnTgt = null
                                        }
                                    }
                                    .padding(vertical = 10.dp, horizontal = 4.dp)
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { selConnSrc = null; selConnTgt = null }) {
                            Text("Cerrar")
                        }
                    }
                )
            }
        }
        }
    }

    // Connection Type Dialog
    if (showConnectionTypeDialog) {
        ConnectionTypeDialog(
            onDismiss = { showConnectionTypeDialog = false },
            onTypeSelected = { type ->
                createConnection(type)
            }
        )
    }
}

// ===================================================================
// CONNECTION MODE HELPERS (inside DayPlannerScreen scope)
// ===================================================================
@Composable
fun ConnectionTypeDialog(
    onDismiss: () -> Unit,
    onTypeSelected: (ConnectionType) -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            shape = RoundedCornerShape(20.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Text("Tipo de Conexión", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Spacer(modifier = Modifier.height(16.dp))

                listOf(
                    ConnectionTypeOption(ConnectionType.DECOR, "Decorativa", "Línea blanca decorativa, sin función", Icons.Default.Palette),
                    ConnectionTypeOption(ConnectionType.FLOW, "Flujo (Flow)", "Secuencia: bloquea hasta completar TODO el anterior", Icons.Default.Call),
                    ConnectionTypeOption(ConnectionType.DEPENDENCY, "Dependencia", "Bloquea hasta que inicies el anterior", Icons.Default.Link),
                    ConnectionTypeOption(ConnectionType.HIERARCHY, "Jerarquía", "Auto-check hijos al completar padre", Icons.Default.Call)
                ).forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp)
                            .clickable { onTypeSelected(option.type); onDismiss() },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(option.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                        Spacer(modifier = Modifier.width(16.dp))
                        Column {
                            Text(option.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                            Text(option.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (option.type != ConnectionType.HIERARCHY) HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

// Connection mode helpers (defined inside to access DayPlannerScreen state)
@Composable
fun ConnectionModeHelpers(
    connectionMode: Boolean,
    connectionSourceWidget: String?,
    connectionTargetWidget: String?,
    showConnectionTypeDialog: Boolean,
    widgets: List<PlannerWidget>,
    onEnterConnectionMode: (String) -> Unit,
    onExitConnectionMode: () -> Unit,
    onSelectConnectionTarget: (String) -> Unit,
    onCreateConnection: (ConnectionType) -> Unit,
    onShowConnectionTypeDialog: (Boolean) -> Unit,
) {
    // Empty - helpers are inline in DayPlannerScreen for now
}

// ===================================================================
// WIDGET CARD
// ===================================================================
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun WidgetCard(
    widget: PlannerWidget,
    allWidgets: List<PlannerWidget>,
    isListMode: Boolean = false,
    onUpdate: (PlannerWidget) -> Unit,
    onDelete: () -> Unit,
    onDuplicate: () -> Unit = {},
    onHierarchyComplete: (List<PlannerWidget>) -> Unit = {},
    onBuildPlan: (PlannerWidget) -> Unit = {},
    connectionMode: Boolean = false,
    connectionSourceWidget: String? = null,
    onConnectionAction: (String, Boolean) -> Unit,
    forceUnlocked: Boolean = false,
    // V47: cajón conectado al plan de acción armado del día (protección estructural)
    planProtected: Boolean = false
) {
    var offsetXDp by remember { mutableStateOf(widget.x.toFloat()) }
    var offsetYDp by remember { mutableStateOf(widget.y.toFloat()) }
    var wWidth by remember { mutableStateOf(if (widget.width > 0) widget.width.dp else 280.dp) }
    var wHeight by remember { mutableStateOf(if (widget.height > 0) widget.height.dp else androidx.compose.ui.unit.Dp.Unspecified) }
    var isDragging by remember { mutableStateOf(false) }
    var isResizing by remember { mutableStateOf(false) }
    var showPropsMenu by remember { mutableStateOf(false) }
    var showContextMenu by remember { mutableStateOf(false) }
    val density = LocalDensity.current.density
    // Paleta adaptable claro/oscuro compartida con el calendario
    val zen = zenPalette()
    val widgetColor = parseColor(widget.color) ?: MaterialTheme.colorScheme.primary

    // DEPENDENCY blocking check (solo con el modo bloqueo ON)
    val isBlocked = !forceUnlocked && isWidgetBlocked(widget, allWidgets)
    // V47: bloqueo estructural = candado secuencial O pertenecer al plan armado.
    // Con planProtected los checks siguen marcables; solo se congela la estructura.
    val hardLocked = isBlocked || planProtected

    LaunchedEffect(widget.x, widget.y) {
        if (!isDragging) {
            offsetXDp = widget.x.toFloat()
            offsetYDp = widget.y.toFloat()
        }
    }

    LaunchedEffect(widget.width, widget.height) {
        if (!isResizing) {
            wWidth = if (widget.width > 0) widget.width.dp else 280.dp
            wHeight = if (widget.height > 0) widget.height.dp else androidx.compose.ui.unit.Dp.Unspecified
        }
    }

    val cardBorderColor = when {
        isBlocked -> zen.danger
        planProtected -> Color(0xFFFFC107) // V47: dorado = protegido por el plan activo
        else -> zen.border
    }
    val cardHeaderBg = if (widget.color != null) widgetColor.copy(alpha = 0.10f) else zen.text.copy(alpha = 0.03f)
    val itemTextColor = if (isBlocked) MaterialTheme.colorScheme.onSurfaceVariant else zen.text

    Box(modifier = Modifier
        .then(if (isListMode) Modifier.fillMaxWidth() else Modifier.offset { IntOffset((offsetXDp * density).roundToInt(), (offsetYDp * density).roundToInt()) }.width(wWidth))
        .then(if (wHeight != androidx.compose.ui.unit.Dp.Unspecified && !isListMode) Modifier.height(wHeight) else Modifier)
        .clipToBounds()
        .padding(if (isListMode) 0.dp else 4.dp)
        .pointerInput(Unit) {
            detectTapGestures(
                onLongPress = { showContextMenu = true }
            )
        }
    ) {
        // Overlay de BLOQUEO — dibujado ENCIMA del contenido (después del Card)
        // para que se vea claro. No consume toques: el cajón sigue arrastrable.

        Card(
            modifier = Modifier.fillMaxWidth().then(if (wHeight != androidx.compose.ui.unit.Dp.Unspecified && !isListMode) Modifier.fillMaxHeight() else Modifier).shadow(10.dp, RoundedCornerShape(16.dp), spotColor = androidx.compose.ui.graphics.Color(0x1A2C302E)),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = zen.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            val columnModifier = Modifier.fillMaxWidth().then(if (wHeight != androidx.compose.ui.unit.Dp.Unspecified && !isListMode) Modifier.fillMaxHeight() else Modifier)
            Column(modifier = columnModifier) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cardHeaderBg)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Drag handle
                    Icon(
                        imageVector = Icons.Default.DragIndicator,
                        contentDescription = "Arrastrar",
                        tint = itemTextColor,
modifier = Modifier
                            .size(20.dp)
                            .then(
                                // Un cajón bloqueado SÍ se puede mover
                                if (isListMode) Modifier else Modifier.pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = { isDragging = true },
                                        onDragEnd = {
                                            isDragging = false
                                            onUpdate(widget.copy(x = offsetXDp.toInt(), y = offsetYDp.toInt()))
                                        },
                                        onDragCancel = { isDragging = false },
                                        onDrag = { change, dragAmount ->
                                            change.consume()

                                            val newX = (offsetXDp + (dragAmount.x / density)).coerceAtLeast(0f)
                                            val newY = (offsetYDp + (dragAmount.y / density)).coerceAtLeast(0f)

                                            var canMoveX = true
                                            var canMoveY = true

                                            val myWidth = wWidth.value
                                            val myHeight = if (wHeight == androidx.compose.ui.unit.Dp.Unspecified) 100f else wHeight.value

                                            val rectX = Rect(newX, offsetYDp, newX + myWidth, offsetYDp + myHeight)
                                            val rectY = Rect(offsetXDp, newY, offsetXDp + myWidth, newY + myHeight)

                                            for (other in allWidgets) {
                                                if (other.id == widget.id) continue
                                                val oWidth = if (other.width > 0) other.width.toFloat() else 280f
                                                val oHeight = if (other.height > 0) other.height.toFloat() else 100f
                                                val oRect = Rect(other.x.toFloat(), other.y.toFloat(), other.x.toFloat() + oWidth, other.y.toFloat() + oHeight)

                                                if (rectX.overlaps(oRect)) canMoveX = false
                                                if (rectY.overlaps(oRect)) canMoveY = false
                                            }

                                            if (canMoveX) offsetXDp = newX
                                            if (canMoveY) offsetYDp = newY
                                        }
                                    )
                                }
                            )
                    )
                    Spacer(modifier = Modifier.width(8.dp))

                    // Title
                    BasicTextField(
                        value = widget.title,
                        onValueChange = { if (!hardLocked) onUpdate(widget.copy(title = it)) },
                        readOnly = hardLocked,
                        textStyle = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold, color = itemTextColor),
                        modifier = Modifier.weight(1f)
                    )

                    // Botón de propiedades + menú desplegable (equivalente al popover del PC)
                    Box {
                        IconButton(onClick = { showPropsMenu = !showPropsMenu }) {
                            Icon(Icons.Default.Palette, contentDescription = "Color, prioridad y hora", tint = itemTextColor, modifier = Modifier.size(20.dp))
                        }
                        DropdownMenu(
                            expanded = showPropsMenu,
                            onDismissRequest = { showPropsMenu = false },
                            modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                        ) {
                            Column(
                                modifier = Modifier
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .width(232.dp)
                            ) {
                                Text("Color", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .border(
                                                border = if (widget.color == null) BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface) else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                                shape = CircleShape
                                            )
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                            .clickable(enabled = !hardLocked) {
                                                onUpdate(widget.copy(color = null))
                                                showPropsMenu = false
                                            }
                                    )
                                    listOf("#33587d", "#28a745", "#f66a0a", "#d73a49", "#6f42c1", "#24292e").forEach { hex ->
                                        Box(
                                            modifier = Modifier
                                                .size(24.dp)
                                                .clip(CircleShape)
                                                .border(
                                                    border = if (widget.color == hex) BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface) else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                                    shape = CircleShape
                                                )
                                                .background(Color(android.graphics.Color.parseColor(hex)))
                                                .clickable(enabled = !hardLocked) {
                                                    onUpdate(widget.copy(color = hex))
                                                    showPropsMenu = false
                                                }
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                Text("Prioridad", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("none" to "Normal", "low" to "Baja", "medium" to "Media", "high" to "Alta").forEach { (value, label) ->
                                        val selected = widget.priority == value
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(
                                                    if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                                                    else MaterialTheme.colorScheme.surfaceVariant
                                                )
                                                 .clickable(enabled = !hardLocked) {
                                                     onUpdate(widget.copy(priority = value))
                                                     showPropsMenu = false
                                                 }
                                                .padding(vertical = 5.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                label,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                Text("Hora", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedTextField(
                                    value = widget.time,
                                    onValueChange = { if (!hardLocked) onUpdate(widget.copy(time = it)) },
                                    readOnly = hardLocked,
                                    placeholder = { Text("HH:MM", fontSize = 13.sp) },
                                    singleLine = true,
                                    textStyle = TextStyle(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = MaterialTheme.colorScheme.outline,
                                    modifier = Modifier.padding(vertical = 10.dp)
                                )
                                // V31 PLAN: botón bonito → crea plan y salta a Modos
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                        .clickable {
                                            showPropsMenu = false
                                            onBuildPlan(widget)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Icon(
                                        Icons.Default.AccountTree,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            "Armar plan de acción",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            "sigue las flechas desde este cajón",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)

                // Body
                val bodyModifier = if (wHeight != androidx.compose.ui.unit.Dp.Unspecified && !isListMode) {
                    Modifier.weight(1f)
                } else {
                    Modifier
                }
                Column(
                    modifier = bodyModifier
                        .fillMaxWidth()
                        .then(if (isListMode) Modifier else Modifier.verticalScroll(rememberScrollState()))
                        .padding(12.dp)
                ) {
                    widget.items.forEachIndexed { index, item ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Prefix
                            when (widget.type) {
                                "checklist" -> {
                                    // Sin el mínimo táctil de 48dp de Material: en PC cada
                                    // casilla mide ~16px y los cajones auto-ajustados quedan compactos
                                    CompositionLocalProvider(LocalMinimumInteractiveComponentEnforcement provides false) {
                                        Checkbox(
                                            checked = item.checked,
                                            onCheckedChange = if (isBlocked) null else { c ->
                                                val newItems = widget.items.toMutableList()
                                                newItems[index] = item.copy(checked = c)
                                                val updatedWidget = widget.copy(items = newItems)
                                                onUpdate(updatedWidget)

                                                // HIERARCHY bidireccional: marca hijos al 100%,
                                                // los desmarca si el padre baja del 100%.
                                                // IMPORTANTE: usar la lista YA ACTUALIZADA con este toggle.
                                                val baseList = allWidgets.map {
                                                    if (it.id == updatedWidget.id) updatedWidget else it
                                                }
                                                val updatedWidgets = handleHierarchyAutoCheck(widget.id, baseList)
                                                if (updatedWidgets != baseList) {
                                                    onHierarchyComplete(updatedWidgets)
                                                }
                                            },
                                            colors = CheckboxDefaults.colors(
                                                checkedColor = zen.accent,
                                                uncheckedColor = itemTextColor
                                            ),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                }
                                "numbered" -> {
                                    Text("${index + 1}.", fontWeight = FontWeight.Bold, color = itemTextColor, fontSize = 14.sp)
                                    Spacer(modifier = Modifier.width(4.dp))
                                }
                                "bullets" -> {
                                    Text("•", fontSize = 16.sp, color = itemTextColor)
                                    Spacer(modifier = Modifier.width(4.dp))
                                }
                            }

                            BasicTextField(
                                value = item.content,
                                onValueChange = { t ->
                                    if (hardLocked) return@BasicTextField
                                    val newItems = widget.items.toMutableList()
                                    newItems[index] = item.copy(content = t)
                                    onUpdate(widget.copy(items = newItems))
                                },
                                readOnly = hardLocked,
                                textStyle = TextStyle(
                                    fontSize = 14.sp,
                                    color = if (item.checked || hardLocked) MaterialTheme.colorScheme.onSurfaceVariant else itemTextColor,
                                    textDecoration = if (item.checked) TextDecoration.LineThrough else null
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .then(if (isBlocked) Modifier.pointerInput(Unit) {} else Modifier)
                            )

                            // Up
                            if (index > 0 && !hardLocked) {
                                IconButton(
                                    onClick = {
                                        val newItems = widget.items.toMutableList()
                                        val temp = newItems[index]
                                        newItems[index] = newItems[index - 1]
                                        newItems[index - 1] = temp
                                        onUpdate(widget.copy(items = newItems))
                                    },
                                    modifier = Modifier.size(20.dp)
                                ) {
                                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Subir", tint = itemTextColor, modifier = Modifier.size(16.dp))
                                }
                            } else {
                                Spacer(modifier = Modifier.size(20.dp))
                            }

                            // Down
                            if (index < widget.items.size - 1 && !hardLocked) {
                                IconButton(
                                    onClick = {
                                        val newItems = widget.items.toMutableList()
                                        val temp = newItems[index]
                                        newItems[index] = newItems[index + 1]
                                        newItems[index + 1] = temp
                                        onUpdate(widget.copy(items = newItems))
                                    },
                                    modifier = Modifier.size(20.dp)
                                ) {
                                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Bajar", tint = itemTextColor, modifier = Modifier.size(16.dp))
                                }
                            } else {
                                Spacer(modifier = Modifier.size(20.dp))
                            }

                            // Delete item
                            if (!hardLocked) {
                                IconButton(
                                    onClick = {
                                        val newItems = widget.items.toMutableList()
                                        newItems.removeAt(index)
                                        onUpdate(widget.copy(items = newItems))
                                    },
                                    modifier = Modifier.size(20.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Eliminar", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(14.dp))
                                }
                            } else {
                                Spacer(modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
                // Footer + Resize Handle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp, max = 40.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .then(if (hardLocked) Modifier.pointerInput(Unit) {} else Modifier.clickable {
                                val newItems = widget.items + PlannerItem()
                                onUpdate(widget.copy(items = newItems))
                            }),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add", tint = itemTextColor, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = when {
                                isBlocked -> "Bloqueado"
                                planProtected -> "En plan activo"
                                else -> "Añadir item"
                            },
                            fontSize = 12.sp,
                            color = itemTextColor
                        )
                    }
                    IconButton(
                        onClick = (if (hardLocked) { { } } else onDelete) as () -> Unit,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Default.Delete, "Eliminar", tint = if (hardLocked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                    }
                    IconButton(
                        onClick = (if (hardLocked) { { } } else onDuplicate) as () -> Unit,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Filled.ContentCopy, "Duplicar", tint = if (hardLocked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(16.dp))
                    }
                    if (!isListMode && !isBlocked && !planProtected) {
                        Icon(
                            imageVector = Icons.Default.AspectRatio,
                            contentDescription = "Redimensionar",
                            tint = itemTextColor,
                            modifier = Modifier
                                .size(24.dp)
                                .padding(2.dp)
                                .pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = { isResizing = true },
                                        onDragEnd = {
                                            isResizing = false
                                            onUpdate(widget.copy(width = wWidth.value.toInt(), height = if (wHeight == androidx.compose.ui.unit.Dp.Unspecified) 0 else wHeight.value.toInt()))
                                        },
                                        onDragCancel = { isResizing = false },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            wWidth = (wWidth + (dragAmount.x / density).dp).coerceAtLeast(200.dp)
                                            val currentH = if (wHeight == androidx.compose.ui.unit.Dp.Unspecified) 100.dp else wHeight
                                            wHeight = (currentH + (dragAmount.y / density).dp).coerceAtLeast(100.dp)
                                        }
                                    )
                                }
                        )
                    }
                }
            }
        }

        // Menú contextual de larga pulsación
        DropdownMenu(
            expanded = showContextMenu,
            onDismissRequest = { showContextMenu = false },
            modifier = Modifier.background(MaterialTheme.colorScheme.surface)
        ) {
            DropdownMenuItem(
                text = { Text("Duplicar", fontSize = 14.sp) },
                onClick = {
                    showContextMenu = false
                    if (!hardLocked) onDuplicate()
                },
                leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
            DropdownMenuItem(
                text = { Text("Eliminar", fontSize = 14.sp, color = if (hardLocked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error) },
                onClick = {
                    showContextMenu = false
                    if (!hardLocked) onDelete()
                },
                leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = if (hardLocked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp)) }
            )
        }

        // Franja lateral de color (equivalente al border-left 4px de la extensión)
        if (!isBlocked && widget.color != null) {
            Box(modifier = Modifier
                .matchParentSize()
                .clip(RoundedCornerShape(14.dp))
            ) {
                Spacer(modifier = Modifier.fillMaxHeight().width(4.dp).background(widgetColor))
            }
        }

        // Overlay de BLOQUEO — ENCIMA de todo el contenido para que se vea claro.
        // No consume toques: el cajón sigue arrastrable desde su asa.
        if (isBlocked) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.45f))
            )
            Column(
                modifier = Modifier
                    .matchParentSize()
                    .padding(top = 52.dp, bottom = 44.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    Icons.Default.Lock,
                    contentDescription = "Bloqueado",
                    tint = Color(0xFFFFC107),
                    modifier = Modifier.size(34.dp)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Bloqueado",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Completa la tarea anterior",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 10.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
        } else if (planProtected) {
            // V47: insignia discreta — estructura congelada por el plan armado,
            // pero los checks siguen marcables y el cajón se puede mover.
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    Icons.Default.Lock,
                    contentDescription = null,
                    tint = Color(0xFFFFC107),
                    modifier = Modifier.size(11.dp)
                )
                Text(
                    "Plan activo",
                    color = Color.White,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
