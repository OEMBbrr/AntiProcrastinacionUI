package com.antiprocrastinacion.lock.ui.launcher

import com.antiprocrastinacion.lock.OembClient
import com.antiprocrastinacion.lock.SyncGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.LockManager
import com.antiprocrastinacion.lock.R
import com.antiprocrastinacion.lock.ZenNote
import com.antiprocrastinacion.lock.DateDetector
import com.antiprocrastinacion.lock.DetectedDate
import com.antiprocrastinacion.lock.PlannerItem
import com.antiprocrastinacion.lock.PlannerWidget
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.*

/**
 * V26: App Notas estilo Google Keep.
 * Estructura y estética tomadas de la pestaña "Notas" de la extensión de Chrome:
 * cabecera + buscador, filtros por categoría (con iconos 3D en PNG), caja de
 * crear nota con TÍTULO + texto + FOTO, y cuadrícula de tarjetas tipo Keep.
 * Las notas guardan título, texto, imagen (base64) y categoría, y sincronizan
 * con la extensión a través de LockManager.
 */

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.Assignment
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.LibraryBooks

private data class NoteCategory(val key: String, val label: String, val icon: ImageVector)

private val NOTE_CATEGORIES = listOf(
    NoteCategory("general", "General", Icons.Default.Assignment),
    NoteCategory("tarea", "Tarea", Icons.Default.CheckBox),
    NoteCategory("idea", "Idea", Icons.Default.Lightbulb),
    NoteCategory("reflexion", "Reflexión", Icons.Default.WbSunny)
)

@Composable
fun NotesAppScreen(
    lockManager: LockManager,
    onBack: () -> Unit,
    onPlanCreated: (String) -> Unit = {}
) {
    var notesList by remember { mutableStateOf<List<ZenNote>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var filterCat by remember { mutableStateOf("all") }
    var editingNote by remember { mutableStateOf<ZenNote?>(null) }
    var detailNote by remember { mutableStateOf<ZenNote?>(null) }
    var showHelp by remember { mutableStateOf(false) }
    // noteId -> fechas ISO ya enviadas al planificador (dedupe)
    var plannedMap by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    // fecha -> ids de cajones que EXISTEN en el planificador (verificación anti-fantasma)
    var plannerIdsByDate by remember { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    val context = LocalContext.current
    val gson = remember { com.google.gson.Gson() }

    LaunchedEffect(Unit) {
        lockManager.observeNotes { updated ->
            notesList = updated
        }
        val saved = context.getSharedPreferences("notes_plan", Context.MODE_PRIVATE).getString("map", null)
        if (saved != null) {
            try {
                plannedMap = gson.fromJson<Map<String, List<String>>>(saved, object : com.google.gson.reflect.TypeToken<Map<String, List<String>>>() {}.type)
                    ?: emptyMap()
            } catch (e: Exception) { emptyMap<String, List<String>>() }
        }
    }

    // Verificación periódica: ¿los cajones anotados siguen existiendo en el planificador?
    // Si el usuario borra un cajón, la fecha deja de verse tachada en la nota.
    LaunchedEffect(notesList, plannedMap) {
        while (true) {
            val isos = sortedSetOf<String>()
            notesList.forEach { n ->
                (n.plannedDates ?: emptyList()).forEach { isos.add(it) }
                (plannedMap[n.id] ?: emptyList()).forEach { isos.add(it) }
            }
            if (isos.isNotEmpty()) {
                lockManager.fetchPlannerIdsForDates(isos.toList()) { result ->
                    if (result.isNotEmpty()) plannerIdsByDate = result
                }
            }
            delay(8000)
        }
    }

    fun noteWidgetId(noteId: String, iso: String) = "note_${noteId}_${iso}"

    fun isDateDone(note: ZenNote, iso: String): Boolean {
        val known = plannerIdsByDate[iso]
        return known?.contains(noteWidgetId(note.id, iso))
            ?: ((note.plannedDates ?: emptyList()).contains(iso) || (plannedMap[note.id] ?: emptyList()).contains(iso))
    }

    fun planificarNota(note: ZenNote, det: DetectedDate) {
        val widgetId = noteWidgetId(note.id, det.iso)
        val yaExiste = plannerIdsByDate[det.iso]?.contains(widgetId) == true
        val yaHechas = (note.plannedDates ?: emptyList()) + (plannedMap[note.id] ?: emptyList())
        if (!yaExiste && !yaHechas.contains(det.iso)) {
            val title = (note.title.ifBlank { note.content.lineSequence().firstOrNull()?.take(50) ?: "" }).ifBlank { "Nueva tarea" }
            val phrase = det.phrase.ifBlank { title }.take(200)
            // ID DERIVABLE nota+fecha: permite detectar si el cajón fue borrado
            val widget = PlannerWidget(
                id = widgetId,
                title = title,
                type = "checklist",
                x = 50, y = 50,
                width = 280, height = 0,
                items = listOf(PlannerItem(content = phrase)),
                color = "#0366d6",
                priority = "none",
                time = det.time
            )
            lockManager.addNoteTaskToPlanner(det.iso, widget)
            // Dedupe CRUZADO: la fecha queda guardada EN la nota (Firebase) y también local
            lockManager.addPlannedDateToNote(note.id, det.iso)
            val updated = plannedMap.toMutableMap()
            updated[note.id] = (updated[note.id] ?: emptyList()) + det.iso
            plannedMap = updated
            android.widget.Toast.makeText(
                context,
                "Cajón creado en el planificador del ${DateDetector.formatPretty(det.iso)}",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
        // Ambos casos llevan directo al planificador (crear o ver lo anotado)
        onPlanCreated(det.iso)
    }

    val filtered = remember(notesList, query, filterCat) {
        notesList.filter { note ->
            val catOk = filterCat == "all" || note.category == filterCat
            val q = query.trim()
            val qOk = q.isBlank() ||
                note.title.contains(q, ignoreCase = true) ||
                note.content.contains(q, ignoreCase = true)
            catOk && qOk
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = LchBg
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Spacer(modifier = Modifier.height(24.dp)) // Dynamic Island

            // Cabecera estilo Keep
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Volver",
                        tint = LchText
                    )
                }
                Spacer(modifier = Modifier.width(2.dp))
                Column {
                    Text(
                        text = "Notas",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = LchText
                    )
                    Text(
                        text = "Sincronizadas con tu extensión",
                        fontSize = 11.sp,
                        color = LchMuted
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = if (notesList.size == 1) "1 nota" else "${notesList.size} notas",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = LchMuted
                )
                IconButton(onClick = { showHelp = true }) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(LchMuted.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("i", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = LchText)
                    }
                }
            }

            // Buscador tipo Keep
            KeepSearchBox(query = query, onQuery = { query = it })

            // Filtros por categoría
            CategoryFilterRow(filterCat = filterCat, onSelect = { filterCat = it })

            // Caja para crear nota (título + texto + foto + categoría)
            CreateNoteBox(
                onSave = { title, content, image, category ->
                    lockManager.addNote(content, category, title, image)
                }
            )

            // V42: Caja para editar nota existente
            editingNote?.let { noteToEdit ->
                EditNoteBox(
                    note = noteToEdit,
                    onSave = { title, content, image, category ->
                        lockManager.updateNote(noteToEdit.id, title, content, image, category)
                        editingNote = null
                    },
                    onCancel = { editingNote = null }
                )
            }

            if (filtered.isEmpty()) {
                NotesEmptyState(hasNotes = notesList.isNotEmpty())
            } else {
                androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid(
                    columns = androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells.Fixed(2),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(bottom = 28.dp),
                    verticalItemSpacing = 10.dp,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filtered, key = { it.id }) { note ->
                        NoteCard(
                            note = note,
                            plannedDates = (note.plannedDates ?: emptyList()) + (plannedMap[note.id] ?: emptyList()),
                            plannerIds = plannerIdsByDate,
                            isDone = { iso -> isDateDone(note, iso) },
                            onPlanRequest = { det -> planificarNota(note, det) },
                            onEdit = { editingNote = note },
                            onDelete = { lockManager.deleteNote(note.id) },
                            onOpen = { detailNote = note }
                        )
                    }
                }
            }
        }

        // AYUDA DE NOTAS
        if (showHelp) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showHelp = false },
                confirmButton = {
                    TextButton(onClick = { showHelp = false }) {
                        Text("Entendido", fontWeight = FontWeight.Bold)
                    }
                },
                title = {
                    Text("Cómo usar Notas", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HelpLine("Crea notas con título, texto y foto, y organízalas por categoría.")
                        HelpLine("Escribe fechas en el texto — \"mañana\", \"lunes\", \"15 de agosto\", \"15/8\"… — y se vuelven enlaces clicables.", boldPart = "fechas")
                        HelpLine("Azul subrayado: toca para crear el cajón de esa fecha en el planificador (te lleva directo).", color = Color(0xFF33587D))
                        HelpLine("Verde tachado: el cajón ya existe; toca para abrir ese día. Si borras el cajón, la fecha vuelve a azul automáticamente.", color = Color(0xFF28A745))
                        HelpLine("Toca una nota para leerla completa; desde ahí también la editas o eliminas.")
                    }
                }
            )
        }

        // VISTA DE LECTURA COMPLETA: leer sin recortes y editar/eliminar.
        detailNote?.let { sel ->
            NoteDetailOverlay(
                note = sel,
                isDone = { iso -> isDateDone(sel, iso) },
                onPlanRequest = { det -> planificarNota(sel, det) },
                onEdit = {
                    editingNote = sel
                    detailNote = null
                },
                onDelete = {
                    lockManager.deleteNote(sel.id)
                    detailNote = null
                },
                onClose = { detailNote = null }
            )
        }
    }
}

@Composable
private fun KeepSearchBox(query: String, onQuery: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(LchAccent.copy(alpha = 0.08f))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = LchMuted,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            textStyle = TextStyle(color = LchText, fontSize = 14.sp),
            cursorBrush = SolidColor(LchAccent),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box {
                    if (query.isEmpty()) {
                        Text(
                            text = "Buscar notas...",
                            fontSize = 13.sp,
                            color = LchMuted
                        )
                    }
                    inner()
                }
            }
        )
    }
}

@Composable
private fun CategoryFilterRow(filterCat: String, onSelect: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            key = "all",
            label = "Notas",
            icon = Icons.Default.LibraryBooks,
            selected = filterCat,
            onSelect = onSelect
        )
        NOTE_CATEGORIES.forEach { cat ->
            FilterChip(
                key = cat.key,
                label = cat.label,
                icon = cat.icon,
                selected = filterCat,
                onSelect = onSelect
            )
        }
    }
}

@Composable
private fun FilterChip(
    key: String,
    label: String,
    icon: ImageVector,
    selected: String,
    onSelect: (String) -> Unit
) {
    val isSel = selected == key
    Surface(
        onClick = { onSelect(key) },
        shape = RoundedCornerShape(20.dp),
        color = if (isSel) LchAccent.copy(alpha = 0.14f) else LchSurface,
        border = BorderStroke(1.dp, if (isSel) LchAccent.copy(alpha = 0.45f) else LchBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isSel) LchAccent else LchMuted,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                color = if (isSel) LchAccent else LchMuted
            )
        }
    }
}

@Composable
private fun CreateNoteBox(
    onSave: (title: String, content: String, image: String, category: String) -> Unit
) {
    val context = LocalContext.current
    var title by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var imageData by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("general") }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { imageData = uriToJpegBase64(context, it) }
    }

    val canSave = title.isNotBlank() || text.isNotBlank() || imageData.isNotBlank()

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = LchSurface),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            BasicTextField(
                value = title,
                onValueChange = { title = it },
                singleLine = true,
                textStyle = TextStyle(color = LchText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                cursorBrush = SolidColor(LchAccent),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    Box {
                        if (title.isEmpty()) {
                            Text(
                                text = "Título",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = LchMuted.copy(alpha = 0.7f)
                            )
                        }
                        inner()
                    }
                }
            )
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                textStyle = TextStyle(color = LchText, fontSize = 14.sp),
                cursorBrush = SolidColor(LchAccent),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp),
                decorationBox = { inner ->
                    Box {
                        if (text.isEmpty()) {
                            Text(
                                text = "Añade una nota...",
                                fontSize = 14.sp,
                                color = LchMuted.copy(alpha = 0.7f)
                            )
                        }
                        inner()
                    }
                }
            )

            if (imageData.isNotBlank()) {
                val bmp = rememberNoteBitmap(imageData, 800)
                if (bmp != null) {
                    Box {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Vista previa",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        Surface(
                            onClick = { imageData = "" },
                            shape = CircleShape,
                            color = Color(0x99000000),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Quitar imagen",
                                tint = Color.White,
                                modifier = Modifier
                                    .size(26.dp)
                                    .padding(4.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NOTE_CATEGORIES.forEach { cat ->
                    val sel = category == cat.key
                    Surface(
                        onClick = { category = cat.key },
                        shape = RoundedCornerShape(20.dp),
                        color = if (sel) LchAccent.copy(alpha = 0.14f) else LchBg,
                        border = BorderStroke(1.dp, if (sel) LchAccent.copy(alpha = 0.45f) else LchBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = cat.icon,
                                contentDescription = null,
                                tint = if (sel) LchAccent else LchMuted,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = cat.label,
                                fontSize = 11.sp,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                color = if (sel) LchAccent else LchMuted
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { pickImage.launch("image/*") }) {
                    Icon(
                        imageVector = Icons.Default.AddPhotoAlternate,
                        contentDescription = "Añadir imagen",
                        tint = LchMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
                TextButton(
                    onClick = {
                        if (canSave) {
                            onSave(title.trim(), text.trim(), imageData, category)
                            title = ""
                            text = ""
                            imageData = ""
                            category = "general"
                        }
                    },
                    enabled = canSave
                ) {
                    Text(
                        text = "Guardar",
                        fontWeight = FontWeight.Bold,
                        color = if (canSave) LchAccent else LchMuted
                    )
                }
            }
        }
    }
}

/** V42: Caja de edición de nota existente, pre-rellenada con los datos actuales. */
@Composable
private fun EditNoteBox(
    note: ZenNote,
    onSave: (title: String, content: String, image: String, category: String) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    var title by remember { mutableStateOf(note.title) }
    var text by remember { mutableStateOf(note.content) }
    var imageData by remember { mutableStateOf(note.image) }
    var category by remember { mutableStateOf(note.category) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { imageData = uriToJpegBase64(context, it) }
    }

    val canSave = title.isNotBlank() || text.isNotBlank() || imageData.isNotBlank()

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = LchAccent.copy(alpha = 0.12f)),
        border = BorderStroke(2.dp, LchAccent.copy(alpha = 0.5f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Editando nota",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = LchAccent
                )
                IconButton(onClick = onCancel, modifier = Modifier.size(24.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Cancelar edición",
                        tint = LchMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            BasicTextField(
                value = title,
                onValueChange = { title = it },
                singleLine = true,
                textStyle = TextStyle(color = LchText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                cursorBrush = SolidColor(LchAccent),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    Box {
                        if (title.isEmpty()) {
                            Text(
                                text = "Título...",
                                fontSize = 16.sp,
                                color = LchMuted.copy(alpha = 0.4f),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        inner()
                    }
                }
            )

            BasicTextField(
                value = text,
                onValueChange = { text = it },
                textStyle = TextStyle(color = LchText, fontSize = 14.sp, lineHeight = 20.sp),
                cursorBrush = SolidColor(LchAccent),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp, max = 120.dp),
                decorationBox = { inner ->
                    Box {
                        if (text.isEmpty()) {
                            Text(
                                text = "Escribe tu nota...",
                                fontSize = 14.sp,
                                color = LchMuted.copy(alpha = 0.4f)
                            )
                        }
                        inner()
                    }
                }
            )

            if (imageData.isNotBlank()) {
                Box(modifier = Modifier.fillMaxWidth().height(80.dp)) {
                    val bmp = rememberNoteBitmap(imageData)
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(8.dp))
                        )
                    }
                    Surface(
                        onClick = { imageData = "" },
                        shape = CircleShape,
                        color = Color(0x99000000),
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Quitar imagen",
                            tint = Color.White,
                            modifier = Modifier.size(26.dp).padding(4.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NOTE_CATEGORIES.forEach { cat ->
                    val sel = category == cat.key
                    Surface(
                        onClick = { category = cat.key },
                        shape = RoundedCornerShape(20.dp),
                        color = if (sel) LchAccent.copy(alpha = 0.14f) else LchBg,
                        border = BorderStroke(1.dp, if (sel) LchAccent.copy(alpha = 0.45f) else LchBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = cat.icon,
                                contentDescription = null,
                                tint = if (sel) LchAccent else LchMuted,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = cat.label,
                                fontSize = 11.sp,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                color = if (sel) LchAccent else LchMuted
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = { pickImage.launch("image/*") },
                    shape = CircleShape,
                    color = LchAccent.copy(alpha = 0.1f),
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AddPhotoAlternate,
                        contentDescription = "Adjuntar imagen",
                        tint = LchAccent,
                        modifier = Modifier.padding(6.dp)
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Surface(
                    onClick = { onSave(title, text, imageData, category) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (canSave) LchAccent else LchMuted.copy(alpha = 0.3f)
                ) {
                    Text(
                        text = "Guardar",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (canSave) Color.White else LchMuted,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun NoteCard(
    note: ZenNote,
    plannedDates: List<String>,
    plannerIds: Map<String, Set<String>> = emptyMap(),
    isDone: (String) -> Boolean = { it.isEmpty() },
    onPlanRequest: (DetectedDate) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onOpen: () -> Unit = {}
) {
    val dateStr = remember(note.timestamp) {
        if (note.timestamp == 0L) ""
        else SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(note.timestamp))
    }
    val cat = remember(note.category) {
        NOTE_CATEGORIES.firstOrNull { it.key == note.category } ?: NOTE_CATEGORIES.first()
    }
    val bmp = rememberNoteBitmap(note.image)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(6.dp, RoundedCornerShape(16.dp), spotColor = androidx.compose.ui.graphics.Color(0x142C302E))
            .clickable { onOpen() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = LchSurface),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = cat.icon,
                        contentDescription = null,
                        tint = LchMuted,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = cat.label,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = LchMuted
                    )
                }
                Row {
                    IconButton(onClick = onEdit, modifier = Modifier.size(26.dp)) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = "Editar",
                            tint = LchAccent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(26.dp)) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Eliminar",
                            tint = LchWarm,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (note.title.isNotBlank()) {
                Text(
                    text = note.title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = LchText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                        .padding(top = 6.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
            }

            // FECHAS COMO LINKS: cada fecha detectada es clicable dentro del texto.
            //  - pendiente → azul subrayado; tap = crea el cajón y lleva al planificador
            //  - ya creada → verde TACHADA; tap = abre el planificador de ese día
            if (note.content.isNotBlank()) {
                NoteDateLinksText(
                    note = note,
                    isDone = isDone,
                    maxLines = 5,
                    onDateTap = onPlanRequest,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            Text(
                text = dateStr,
                fontSize = 10.sp,
                color = LchMuted,
                modifier = Modifier.padding(top = 10.dp)
            )
        }
    }
}

/**
 * Texto de nota con fechas clicables. Compartido por la tarjeta y la vista
 * de lectura completa. El estado "hecha" viene de isDone() (verificación
 * contra el planificador: si borraron el cajón, destacha).
 */
@Composable
private fun NoteDateLinksText(
    note: ZenNote,
    isDone: (String) -> Boolean,
    maxLines: Int,
    onDateTap: (DetectedDate) -> Unit,
    modifier: Modifier = Modifier,
    fontSize: androidx.compose.ui.unit.TextUnit = 13.sp,
    lineHeight: androidx.compose.ui.unit.TextUnit = 18.sp
) {
    val spans = remember(note.id, note.content) { DateDetector.detectAll(note.content) }
    val doneKey = spans.map { isDone(it.iso) }.joinToString(",")
    val annotated = remember(note.id, note.content, doneKey) {
        buildAnnotatedString {
            var pos = 0
            for (d in spans) {
                append(note.content.substring(pos, d.start))
                pushStringAnnotation(tag = "DATE", annotation = d.iso)
                withStyle(
                    SpanStyle(
                        color = if (isDone(d.iso)) Color(0xFF28A745) else Color(0xFF33587D),
                        fontWeight = FontWeight.SemiBold,
                        textDecoration = if (isDone(d.iso)) TextDecoration.LineThrough else TextDecoration.Underline
                    )
                ) { append(note.content.substring(d.start, d.end)) }
                pop()
                pos = d.end
            }
            append(note.content.substring(pos))
        }
    }
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = annotated,
        fontSize = fontSize,
        lineHeight = lineHeight,
        color = LchText,
        maxLines = maxLines,
        overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
        onTextLayout = { layoutResult = it },
        modifier = modifier.pointerInput(note.id, spans) {
            detectTapGestures { offset ->
                val lay = layoutResult ?: return@detectTapGestures
                val p = lay.getOffsetForPosition(offset)
                annotated.getStringAnnotations("DATE", p, p).firstOrNull()?.let { ann ->
                    val d = spans.firstOrNull { it.iso == ann.item } ?: return@detectTapGestures
                    onDateTap(DetectedDate(d.iso, d.time, d.phrase))
                }
            }
        }
    )
}

/**
 * VISTA DE LECTURA COMPLETA de una nota: texto sin recortes con fechas
 * clicables, imagen grande y acciones de editar/eliminar.
 */
@Composable
private fun NoteDetailOverlay(
    note: ZenNote,
    isDone: (String) -> Boolean,
    onPlanRequest: (DetectedDate) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit
) {
    val dateStr = remember(note.timestamp) {
        if (note.timestamp == 0L) ""
        else SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(note.timestamp))
    }
    val cat = remember(note.category) {
        NOTE_CATEGORIES.firstOrNull { it.key == note.category } ?: NOTE_CATEGORIES.first()
    }
    val bmp = rememberNoteBitmap(note.image)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = LchBg
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(24.dp))

            // Cabecera
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Volver",
                        tint = LchText
                    )
                }
                Text(
                    text = "Nota",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = LchText
                )
                Spacer(modifier = Modifier.weight(1f))
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, "Editar", tint = LchAccent, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, "Eliminar", tint = LchWarm, modifier = Modifier.size(20.dp))
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    Icon(cat.icon, null, tint = LchMuted, modifier = Modifier.size(14.dp))
                    Text(cat.label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = LchMuted)
                    Text("· $dateStr", fontSize = 11.sp, color = LchMuted)
                }

                if (note.title.isNotBlank()) {
                    Text(
                        text = note.title,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = LchText,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }

                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                }

                if (note.content.isNotBlank()) {
                    NoteDateLinksText(
                        note = note,
                        isDone = isDone,
                        maxLines = Int.MAX_VALUE,
                        onDateTap = onPlanRequest,
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }

                Spacer(modifier = Modifier.height(28.dp))
            }
        }
    }
}

@Composable
private fun HelpLine(text: String, boldPart: String? = null, color: Color? = null) {
    Text(
        text = text,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = color ?: LchText
    )
}

@Composable
private fun NotesEmptyState(hasNotes: Boolean) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.LibraryBooks,
                contentDescription = null,
                tint = LchMuted,
                modifier = Modifier.size(64.dp)
            )
            Text(
                text = if (hasNotes) "Sin resultados" else "No tienes notas todavía",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = LchText
            )
            Text(
                text = if (hasNotes)
                    "Prueba con otra búsqueda o categoría."
                else
                    "Escribe un título, una nota o añade una foto.\nSe sincronizará con tu extensión.",
                fontSize = 12.sp,
                color = LchMuted,
                textAlign = TextAlign.Center
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Utilidades de imagen (misma estrategia que la extensión: JPEG 800px, calidad 0.7)
// ---------------------------------------------------------------------------

private fun uriToJpegBase64(context: Context, uri: Uri, maxWidth: Int = 800, quality: Int = 70): String {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return ""
        val sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxWidth, maxWidth)
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return ""
        val scaled = if (bitmap.width > maxWidth) {
            Bitmap.createScaledBitmap(bitmap, maxWidth, (bitmap.height * maxWidth.toFloat() / bitmap.width).toInt().coerceAtLeast(1), true)
        } else bitmap
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        if (scaled !== bitmap) bitmap.recycle()
        "data:image/jpeg;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    } catch (e: Exception) {
        ""
    }
}

private val noteUrlBitmapCache = ConcurrentHashMap<String, Bitmap>()

@Composable
private fun rememberNoteBitmap(src: String, reqW: Int = 600): Bitmap? {
    val context = LocalContext.current
    val syncBmp = remember(src, reqW) {
        when {
            src.isBlank() -> null
            src.startsWith("data:image", ignoreCase = true) -> base64ToBitmap(src, reqW)
            src.startsWith("http://") || src.startsWith("https://") -> noteUrlBitmapCache["$src|$reqW"]
            else -> base64ToBitmap(src, reqW)
        }
    }
    var asyncBmp by remember(src, reqW) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(src, reqW) {
        if (syncBmp != null || !(src.startsWith("http://") || src.startsWith("https://"))) return@LaunchedEffect
        if (!SyncGuard.isNetworkAllowed(context)) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            fetchUrlBitmap(src, OembClient.savedCookie(context), reqW)
        }
        if (loaded != null) {
            if (noteUrlBitmapCache.size > 30) noteUrlBitmapCache.clear()
            noteUrlBitmapCache["$src|$reqW"] = loaded
            asyncBmp = loaded
        }
    }
    return syncBmp ?: asyncBmp
}

private fun fetchUrlBitmap(urlStr: String, cookie: String, reqW: Int): Bitmap? {
    var conn: HttpURLConnection? = null
    return try {
        conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 10000
            if (cookie.isNotEmpty()) setRequestProperty("Cookie", cookie)
        }
        if (conn.responseCode !in 200..299) return null
        val bytes = conn.inputStream.use { it.readBytes() }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        opts.inSampleSize = calculateInSampleSize(opts.outWidth, opts.outHeight, reqW, reqW)
        opts.inJustDecodeBounds = false
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    } catch (_: Exception) {
        null
    } finally {
        conn?.disconnect()
    }
}

private fun base64ToBitmap(dataUrl: String, reqW: Int = 600): Bitmap? {
    if (dataUrl.isBlank()) return null
    return try {
        val b64 = dataUrl.substringAfter("base64,", "")
        val bytes = Base64.decode(b64, Base64.NO_WRAP)
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        opts.inSampleSize = calculateInSampleSize(opts.outWidth, opts.outHeight, reqW, reqW)
        opts.inJustDecodeBounds = false
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    } catch (e: Exception) {
        null
    }
}

private fun calculateInSampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
    var sample = 1
    if (height > reqHeight || width > reqWidth) {
        val halfH = height / 2
        val halfW = width / 2
        while (halfH / sample >= reqHeight && halfW / sample >= reqWidth) sample *= 2
    }
    return sample
}
