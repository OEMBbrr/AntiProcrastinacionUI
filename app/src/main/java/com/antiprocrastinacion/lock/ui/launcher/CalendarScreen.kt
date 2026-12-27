package com.antiprocrastinacion.lock.ui.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.antiprocrastinacion.lock.CalendarTask
import com.antiprocrastinacion.lock.LockManager
import java.text.SimpleDateFormat
import java.util.*

// Tokens exactos de calendar.css de la extensión (+ variante oscura para modo oscuro)
class ZenColors(
    val pageBg: Color,
    val surface: Color,
    val border: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val danger: Color,
    val subtleBg: Color,
    val otherMonth: Color,
    val dots: Color
)

// V50-F6b: chrome del calendario alineado a la identidad del launcher (crema/navy)
val LightZen = ZenColors(
    pageBg = Color(0xFFF9F8F6), surface = Color(0xFFFFFFFF), border = Color(0xFFE0DDD5),
    text = Color(0xFF2C302E), muted = Color(0xFF8C9B90), accent = Color(0xFF33587D),
    danger = Color(0xFFD97D75), subtleBg = Color(0xFFF3F1EC), otherMonth = Color(0xFFEFEBE3),
    dots = Color(0xFFE0DDD5)
)

val DarkZen = ZenColors(
    pageBg = Color(0xFF0F171E), surface = Color(0xFF1B252E), border = Color(0xFF3A4654),
    text = Color(0xFFF1F5F9), muted = Color(0xFF94A3B8), accent = Color(0xFF82ABD4),
    danger = Color(0xFFE57373), subtleBg = Color(0xFF141C24), otherMonth = Color(0xFF121A21),
    dots = Color(0xFF243444)
)

@Composable
fun zenPalette(): ZenColors = if (isSystemInDarkTheme()) DarkZen else LightZen

// Getters adaptables: todas las llamadas existentes siguen compilando igual
private val CalBg: Color @Composable get() = zenPalette().pageBg
private val CalSurface: Color @Composable get() = zenPalette().surface
private val CalBorder: Color @Composable get() = zenPalette().border
private val CalText: Color @Composable get() = zenPalette().text
private val CalMuted: Color @Composable get() = zenPalette().muted
private val CalAccent: Color @Composable get() = zenPalette().accent
private val CalDanger: Color @Composable get() = zenPalette().danger
private val CalWeekdaysBg: Color @Composable get() = zenPalette().subtleBg
private val CalOtherMonth: Color @Composable get() = zenPalette().otherMonth
private val CalFooterBg: Color @Composable get() = zenPalette().subtleBg

// Paleta compartida calendario+planificador (calendar.css :root)
val ExtPalette = listOf(
    "#0366d6", // blue
    "#28a745", // green
    "#f66a0a", // orange
    "#d73a49", // red
    "#6f42c1", // purple
    "#24292e"  // neutral
)

fun parseExtColor(hex: String?): Color =
    try { Color(android.graphics.Color.parseColor(hex ?: "#0366d6")) } catch (_: Exception) { Color(0xFF0366D6) }

@Composable
fun CalendarScreen(
    onBack: () -> Unit,
    onDayClick: (String) -> Unit // Navega al Planificador del día
) {
    val context = LocalContext.current
    val lockManager = remember { LockManager.getInstance(context) }
    var allTasks by remember { mutableStateOf(emptyList<CalendarTask>()) }
    var currentMonth by remember { mutableStateOf(Calendar.getInstance()) }
    var modalDate by remember { mutableStateOf<String?>(null) }   // día largo-presionado → nueva tarea
    var editTask by remember { mutableStateOf<CalendarTask?>(null) }

    // V50-B F3: ayuda del Calendario
    var showHelp by remember { mutableStateOf(false) }
    if (showHelp) {
        ZenHelpSheet(
            titulo = "Calendario",
            items = listOf(
                HelpItem(null, "Meses", "Navega con las flechas y toca un día para abrirlo en el Planificador."),
                HelpItem(null, "Puntitos", "Cada punto es un cajón o nota de ese día, con el color que le hayas puesto."),
                HelpItem(null, "Tarea rápida", "Presión larga sobre un día crea una tarea directamente ahí."),
                HelpItem(null, "Días vecinos", "Los días en gris claro pertenecen al mes anterior o siguiente.")
            ),
            onDismiss = { showHelp = false }
        )
    }

    LaunchedEffect(Unit) {
        lockManager.observeCalendar { allTasks = it }
    }

    // Semana inicia en DOMINGO, igual que la extensión (Dom..Sáb)
    val weeks = remember(currentMonth, allTasks.size) {
        val cal = currentMonth.clone() as Calendar
        cal.set(Calendar.DAY_OF_MONTH, 1)
        val maxDays = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val firstDow = cal.get(Calendar.DAY_OF_WEEK) // 1=Dom
        val offset = firstDow - 1
        fun fmt(c: Calendar): String =
            String.format("%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
        val cells = mutableListOf<CalendarDay?>()
        // V45: días finales del mes ANTERIOR con fecha real (número + puntitos)
        for (back in offset downTo 1) {
            val c = cal.clone() as Calendar
            c.add(Calendar.DAY_OF_MONTH, -back)
            cells.add(CalendarDay(c.get(Calendar.DAY_OF_MONTH), fmt(c), otherMonth = true))
        }
        for (i in 1..maxDays) {
            val dateStr = String.format("%04d-%02d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, i)
            cells.add(CalendarDay(i, dateStr))
        }
        // V45: primeros días del mes SIGUIENTE para completar la última fila
        var fwd = 1
        while (cells.size % 7 != 0) {
            val last = cal.clone() as Calendar
            last.set(Calendar.DAY_OF_MONTH, maxDays)
            last.add(Calendar.DAY_OF_MONTH, fwd)
            cells.add(CalendarDay(last.get(Calendar.DAY_OF_MONTH), fmt(last), otherMonth = true))
            fwd++
        }
        cells.chunked(7)
    }
    val todayStr = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date()) }
    val monthFormat = SimpleDateFormat("MMMM yyyy", Locale.getDefault())

    fun openNew(d: String) { editTask = null; modalDate = d }
    fun openEdit(t: CalendarTask) { modalDate = t.date; editTask = t }

    Surface(modifier = Modifier.fillMaxSize(), color = CalBg) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            // ===== Keep Header =====
            Surface(color = CalSurface, shadowElevation = 0.dp) {
                Column(modifier = Modifier.background(CalSurface)) {
                    Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver", tint = CalMuted)
                        }
        Text("Calendario", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = CalText)
        Spacer(Modifier.weight(1f))
        IconButton(onClick = { showHelp = true }, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Outlined.HelpOutline, "Ayuda", tint = CalMuted)
        }
    }
                }
            }

            // Controles de mes (fila propia bajo el header en móvil)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CalSurface)
                    .drawBottomBorder()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = {
                    val c = currentMonth.clone() as Calendar; c.add(Calendar.MONTH, -1); currentMonth = c
                }) { Icon(Icons.Default.ChevronLeft, "Mes anterior", tint = CalMuted) }
                Text(
                    text = monthFormat.format(currentMonth.time).replaceFirstChar { it.uppercase() },
                    fontSize = 15.sp, fontWeight = FontWeight.Bold, color = CalText,
                    textAlign = TextAlign.Center, modifier = Modifier.weight(1f)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        val c = currentMonth.clone() as Calendar; c.add(Calendar.MONTH, 1); currentMonth = c
                    }) { Icon(Icons.Default.ChevronRight, "Mes siguiente", tint = CalMuted) }
                    Button(
                        onClick = { currentMonth = Calendar.getInstance() },
                        colors = ButtonDefaults.buttonColors(containerColor = CalAccent, contentColor = Color.White),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(30.dp)
                    ) { Text("Hoy", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                }
            }

            // ===== Tarjeta del mes (margen superior = margen lateral) =====
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(CalSurface)
                    .border(1.dp, CalBorder, RoundedCornerShape(10.dp))
            ) {
                // Weekdays Dom..Sáb
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CalWeekdaysBg)
                        .drawBottomBorder(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf("DOM", "LUN", "MAR", "MIÉ", "JUE", "VIE", "SÁB").forEachIndexed { i, d ->
                        Text(
                            d, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = CalMuted,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .weight(1f)
                                .then(if (i < 6) Modifier.drawRightBorder() else Modifier)
                                .padding(vertical = 8.dp)
                        )
                    }
                }

                // Grid con líneas de 1px (gap sobre fondo border-color)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CalBorder),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    weeks.forEach { week ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            week.forEach { day ->
                                DayCell(
                                    day = day,
                                    isToday = day?.dateStr == todayStr,
                                    tasks = day?.let { d -> allTasks.filter { it.date == d.dateStr } } ?: emptyList(),
                                    onClick = { day?.let { onDayClick(it.dateStr) } },
                                    onLongPress = { day?.let { openNew(it.dateStr) } },
                                    onTaskClick = { openEdit(it) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(1.dp))
                }
            }
        }
    }

    // Modal de tarea (nueva o edición)
    val shown = modalDate
    if (shown != null) {
        TaskModal(
            initial = editTask,
            date = shown,
            onDismiss = { modalDate = null; editTask = null },
            onSave = { t -> lockManager.saveCalendarTask(t); modalDate = null; editTask = null },
            onDelete = { t -> lockManager.deleteCalendarTask(t.id); modalDate = null; editTask = null },
            onOpenPlanner = { onDayClick(shown) }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DayCell(
    day: CalendarDay?,
    isToday: Boolean,
    tasks: List<CalendarTask>,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onTaskClick: (CalendarTask) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            // V45: celdas un ~25% más altas que antes (antes 1.3)
            .aspectRatio(1f / 1.63f)
            .clipToBounds()
            .background(if (day?.otherMonth == true) CalOtherMonth else CalSurface)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(start = 1.dp, end = 1.dp, top = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (day != null) {
            // Altura fija para el número: hoy (círculo) y días normales alinean igual
            Box(
                modifier = Modifier.height(18.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isToday) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(CalAccent),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(day.number.toString(), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Text(
                        day.number.toString(),
                        fontSize = 12.sp, fontWeight = FontWeight.Medium,
                        color = if (day.otherMonth) CalMuted else CalText
                    )
                }
            }
            // V45: puntitos PEGADOS AL PIE de la celda con 4dp de margen inferior,
            // para dejar libre el centro (zona de toque del día).
            Spacer(Modifier.weight(1f))
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.padding(bottom = 4.dp)
            ) {
                tasks.take(3).forEach { t ->
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(parseExtColor(t.color))
                            .clickable { onTaskClick(t) }
                    )
                }
            }
        }
    }
}

/** Modal idéntico al modal-card de la extensión. */
@Composable
private fun TaskModal(
    initial: CalendarTask?,
    date: String,
    onDismiss: () -> Unit,
    onSave: (CalendarTask) -> Unit,
    onDelete: (CalendarTask) -> Unit,
    onOpenPlanner: () -> Unit
) {
    var title by remember(initial) { mutableStateOf(initial?.text ?: "") }
    var time by remember(initial) { mutableStateOf(initial?.time ?: "") }
    var desc by remember(initial) { mutableStateOf(initial?.desc ?: "") }
    var priority by remember(initial) { mutableStateOf(initial?.priority ?: "none") }
    var color by remember(initial) { mutableStateOf(initial?.color ?: ExtPalette[0]) }
    var prioMenu by remember { mutableStateOf(false) }
    val prioLabels = mapOf("none" to "Normal (Sin prioridad)", "low" to "Baja Prioridad", "medium" to "Media Prioridad", "high" to "Alta Prioridad")

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            color = CalSurface,
            shape = RoundedCornerShape(12.dp)
        ) {
            Column {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawBottomBorder()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(if (initial == null) "Añadir Tarea" else "Editar Tarea", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = CalText)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, "Cerrar", tint = CalMuted, modifier = Modifier.size(18.dp))
                    }
                }
                // Body
                Column(
                    modifier = Modifier
                        .padding(20.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    ModalLabel("Título de la tarea")
                    ModalField(value = title, onValueChange = { title = it }, placeholder = "Ej. Terminar reporte mensual...")
                    ModalLabel("Hora (Opcional)")
                    ModalField(value = time, onValueChange = { time = it }, placeholder = "HH:MM")
                    ModalLabel("Descripción detallada")
                    ModalField(value = desc, onValueChange = { desc = it }, placeholder = "Añade detalles, links o notas adicionales...", minLines = 3)
                    ModalLabel("Prioridad")
                    Box {
                        OutlinedButton(
                            onClick = { prioMenu = true },
                            shape = RoundedCornerShape(6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = CalText),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(prioLabels[priority] ?: priority, fontSize = 13.sp)
                            Spacer(Modifier.width(4.dp)); Icon(Icons.Default.KeyboardArrowDown, null, tint = CalMuted)
                        }
                        DropdownMenu(expanded = prioMenu, onDismissRequest = { prioMenu = false }) {
                            prioLabels.forEach { (k, v) ->
                                DropdownMenuItem(text = { Text(v, fontSize = 13.sp) }, onClick = { priority = k; prioMenu = false })
                            }
                        }
                    }
                    ModalLabel("Color")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ExtPalette.forEach { hex ->
                            val selected = hex == color
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(parseExtColor(hex))
                                    .border(
                                        width = if (selected) 2.dp else 0.dp,
                                        color = if (selected) CalText else Color.Transparent,
                                        shape = CircleShape
                                    )
                                    .clickable { color = hex }
                            )
                        }
                    }
                }
                // Footer
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CalFooterBg)
                        .drawTopBorder()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, alignment = Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (initial != null) {
                        Button(
                            onClick = { onDelete(initial) },
                            colors = ButtonDefaults.buttonColors(containerColor = CalDanger, contentColor = Color.White),
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) { Text("Eliminar", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                    }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(6.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CalMuted)
                    ) { Text("Cancelar", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                    Button(
                        onClick = {
                            if (title.isNotBlank()) {
                                onSave(
                                    CalendarTask(
                                        id = initial?.id ?: UUID.randomUUID().toString(),
                                        date = date,
                                        time = time.trim(),
                                        desc = desc.trim(),
                                        priority = priority,
                                        text = title.trim(),
                                        color = color,
                                        timestamp = initial?.timestamp ?: System.currentTimeMillis()
                                    )
                                )
                            }
                        },
                        enabled = title.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = CalAccent, contentColor = Color.White),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                    ) { Text("Guardar", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                }
                // Acceso directo al planificador del día (flujo propio de la app)
                TextButton(
                    onClick = onOpenPlanner,
                    modifier = Modifier.align(Alignment.End).padding(end = 20.dp, bottom = 10.dp)
                ) { Text("Abrir planificador del día →", fontSize = 11.sp, color = CalAccent, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

@Composable
private fun ModalLabel(text: String) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = CalMuted)
}

@Composable
private fun ModalField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    minLines: Int = 1
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, fontSize = 13.sp, color = CalMuted.copy(alpha = 0.7f)) },
        minLines = minLines,
        singleLine = minLines == 1,
        textStyle = LocalTextStyle.current.copy(fontSize = 13.sp, color = CalText),
        shape = RoundedCornerShape(6.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = CalAccent,
            unfocusedBorderColor = CalBorder,
            cursorColor = CalAccent
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

/** Bordes de 1px estilo CSS (calendar.css). */
@Composable
private fun Modifier.drawBottomBorder(): Modifier {
    val c = CalBorder
    return drawBehind {
        val stroke = 1.dp.toPx()
        drawRect(color = c, topLeft = Offset(0f, size.height - stroke), size = Size(size.width, stroke))
    }
}

@Composable
private fun Modifier.drawTopBorder(): Modifier {
    val c = CalBorder
    return drawBehind {
        val stroke = 1.dp.toPx()
        drawRect(color = c, topLeft = Offset.Zero, size = Size(size.width, stroke))
    }
}

@Composable
private fun Modifier.drawRightBorder(): Modifier {
    val c = CalBorder
    return drawBehind {
        val stroke = 1.dp.toPx()
        drawRect(color = c, topLeft = Offset(size.width - stroke, 0f), size = Size(stroke, size.height))
    }
}

private data class CalendarDay(
    val number: Int,
    val dateStr: String,
    // V45: true si el día pertenece al mes anterior/siguiente visible en la grilla
    val otherMonth: Boolean = false
)
