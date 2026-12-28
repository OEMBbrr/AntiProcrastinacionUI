package com.antiprocrastinacion.lock.ui.launcher

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.LockManager
import com.antiprocrastinacion.lock.SyncGuard
import com.antiprocrastinacion.lock.ui.theme.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale

private const val MAX_ATTACH_BYTES = 2 * 1024 * 1024
private const val MAX_TEXT_SNIPPET = 16_000
private val TEXT_EXTS = setOf("txt", "md", "csv", "json", "log", "xml", "yml", "yaml")

internal data class AiAttachment(
    val name: String,
    val localPath: String,
    val sizeBytes: Long
)

internal data class AiChatMsg(
    val id: String,
    val role: String, // "user" | "assistant"
    val text: String,
    val date: String,
    val status: String, // "pending" | "sending" | "done" | "error"
    val attachments: List<AiAttachment> = emptyList(),
    val meta: String = "",
    val targetDate: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

internal data class AiChatSession(
    val id: String,
    val title: String,
    val mode: String, // "cloud" | "api" | "local" | "standby"
    val messages: List<AiChatMsg>,
    val updatedAt: Long = System.currentTimeMillis()
)

internal data class AiChatsStore(val activeId: String, val sessions: List<AiChatSession>)

internal sealed class AiChatSendRes {
    data class Ok(val summary: String, val meta: String, val targetDate: String) : AiChatSendRes()
    data class Err(val message: String) : AiChatSendRes()
}

/**
 * Estado y cola persistente a nivel de app: evita que salir del chat o cambiar
 * a YouTube cancele la petición HTTP y deje mensajes pegados en "Enviando…".
 */
private object AiChatRuntime {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val inFlightIds: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
    val storeFlow = MutableStateFlow<AiChatsStore?>(null)
    val sendingFlow = MutableStateFlow(false)
    val noticeFlow = MutableStateFlow("")
    private val ioLock = Any()

    fun ensureLoaded(file: File): AiChatsStore = synchronized(ioLock) {
        storeFlow.value?.let { return it }
        val loaded = loadAiStore(file)
        var healed = false
        val fixedSessions = loaded.sessions.map { s ->
            val fixedMsgs = s.messages.map { m ->
                if (m.status == "sending" && m.id !in inFlightIds) {
                    healed = true
                    m.copy(status = "error")
                } else m
            }
            s.copy(messages = fixedMsgs)
        }
        val finalStore = loaded.copy(sessions = fixedSessions)
        if (healed) saveAiStore(file, finalStore)
        storeFlow.value = finalStore
        finalStore
    }

    fun commit(file: File, next: AiChatsStore) = synchronized(ioLock) {
        storeFlow.value = next
        saveAiStore(file, next)
    }

    fun sendPending(ctx: Context, file: File, chatId: String, onlyIds: Set<String>? = null, lockManager: LockManager? = null) {
        if (sendingFlow.value) return
        val prefs = ctx.getSharedPreferences("anti_procrastinacion_prefs", Context.MODE_PRIVATE)
        val cur = ensureLoaded(file)
        val chat = cur.sessions.firstOrNull { it.id == chatId } ?: return
        val batch = if (onlyIds != null) {
            chat.messages.filter { it.role == "user" && it.id in onlyIds }
        } else {
            chat.messages.filter { it.role == "user" && (it.status == "pending" || it.status == "error") }
        }
        if (batch.isEmpty()) return
        val useExternalApi = chat.mode == "api"
        val useLocal = chat.mode == "local"
        var base = ""
        var cookie = ""
        if (!useExternalApi && !useLocal) {
            if (!SyncGuard.isNetworkAllowed(ctx)) {
                noticeFlow.value = "Sin Wi-Fi: órdenes guardadas en espera"
                return
            }
            cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "").orEmpty()
            if (cookie.isBlank()) {
                noticeFlow.value = "Inicia sesión en OEMB Cloud (Mi Cuenta)"
                return
            }
            base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
        }
        val ids = batch.map { it.id }.toSet()
        inFlightIds.addAll(ids)
        sendingFlow.value = true
        noticeFlow.value = ""
        commit(file, cur.copy(sessions = cur.sessions.map { s ->
            if (s.id != chatId) s else s.copy(
                messages = s.messages.map { m -> if (m.id in ids) m.copy(status = "sending") else m },
                updatedAt = System.currentTimeMillis()
            )
        }))
        scope.launch {
            try {
                val res = when {
                    useLocal -> LocalLlmEngine.runLocal(ctx, lockManager, batch)
                    useExternalApi -> ExternalLlmRouter.runWithFailover(ctx, lockManager, batch)
                    else -> postAiChatBatch(base, cookie, batch)
                }
                synchronized(ioLock) {
                    val latest = ensureLoaded(file)
                    val updated = latest.copy(sessions = latest.sessions.map { s ->
                        if (s.id != chatId) s else when (res) {
                            is AiChatSendRes.Ok -> s.copy(
                                messages = s.messages.map { m -> if (m.id in ids) m.copy(status = "done") else m } +
                                    AiChatMsg(
                                        id = "res_${System.currentTimeMillis()}",
                                        role = "assistant",
                                        text = res.summary,
                                        date = chatTodayIso(),
                                        status = "done",
                                        meta = res.meta,
                                        targetDate = res.targetDate
                                    ),
                                updatedAt = System.currentTimeMillis()
                            )
                            is AiChatSendRes.Err -> {
                                noticeFlow.value = res.message
                                s.copy(
                                    messages = s.messages.map { m -> if (m.id in ids) m.copy(status = "error") else m },
                                    updatedAt = System.currentTimeMillis()
                                )
                            }
                        }
                    })
                    storeFlow.value = updated
                    saveAiStore(file, updated)
                }
            } finally {
                inFlightIds.removeAll(ids)
                sendingFlow.value = false
            }
        }
    }
}

/**
 * Mini-app de chat IA multi-sesión (estilo Notas/Sueño/Tareas):
 * - Varios chats independientes con sus órdenes pendientes locales offline.
 * - Adjuntos reales (archivos/imágenes guardados en filesDir/ai_attachments y enviados al servidor).
 * - Selector de modo: Nube (Antigravity vía OEMB Cloud) o En espera (offline).
 */
@Composable
fun AiChatScreen(
    lockManager: LockManager? = null,
    onBack: () -> Unit,
    onOpenPlanner: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val appCtx = remember { context.applicationContext }
    val scope = rememberCoroutineScope()
    val storeFile = remember { File(appCtx.filesDir, "ai_chats_v1.json") }
    val attachDir = remember { File(appCtx.filesDir, "ai_attachments").apply { mkdirs() } }

    LaunchedEffect(Unit) { AiChatRuntime.ensureLoaded(storeFile) }
    val storeNullable by AiChatRuntime.storeFlow.collectAsState()
    val store = storeNullable ?: AiChatRuntime.ensureLoaded(storeFile)
    val sending by AiChatRuntime.sendingFlow.collectAsState()
    val notice by AiChatRuntime.noticeFlow.collectAsState()
    var input by remember { mutableStateOf("") }
    var pendingAttachments by remember { mutableStateOf<List<AiAttachment>>(emptyList()) }
    var showChatsDialog by remember { mutableStateOf(false) }
    var showApiConfig by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val active = store.sessions.firstOrNull { it.id == store.activeId } ?: store.sessions.first()
    val pendingMsgs = active.messages.filter { it.role == "user" && (it.status == "pending" || it.status == "error") }

    fun commit(next: AiChatsStore) {
        AiChatRuntime.commit(storeFile, next)
    }

    fun updateActive(transform: (AiChatSession) -> AiChatSession) {
        val cur = AiChatRuntime.ensureLoaded(storeFile)
        val updated = cur.sessions.map { if (it.id == active.id) transform(it) else it }
        commit(cur.copy(sessions = updated))
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (pendingAttachments.size >= 3) {
            AiChatRuntime.noticeFlow.value = "Máximo 3 adjuntos por mensaje"
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val copied = withContext(Dispatchers.IO) { copyUriToAttachments(appCtx, uri, attachDir) }
            if (copied == null) {
                AiChatRuntime.noticeFlow.value = "No se pudo adjuntar (máx. 2 MB)"
            } else {
                pendingAttachments = pendingAttachments + copied
                AiChatRuntime.noticeFlow.value = ""
            }
        }
    }

    fun sendPendingForChat(chatId: String, onlyIds: Set<String>? = null) {
        AiChatRuntime.sendPending(appCtx, storeFile, chatId, onlyIds, lockManager)
    }

    fun discardPendingForChat(chatId: String) {
        val cur = AiChatRuntime.ensureLoaded(storeFile)
        commit(cur.copy(sessions = cur.sessions.map { s ->
            if (s.id != chatId) s else s.copy(
                messages = s.messages.filterNot { it.role == "user" && (it.status == "pending" || it.status == "error") },
                updatedAt = System.currentTimeMillis()
            )
        }))
    }

    fun submitMessage(prefill: String? = null) {
        val text = (prefill ?: input).trim()
        if (text.isEmpty() && pendingAttachments.isEmpty()) return
        val finalText = if (text.isEmpty()) "Analiza los archivos adjuntos" else text.take(4000)
        val userMsg = AiChatMsg(
            id = "u_${System.currentTimeMillis()}_${(100..999).random()}",
            role = "user",
            text = finalText,
            date = chatTodayIso(),
            status = "pending",
            attachments = pendingAttachments
        )
        val newTitle = if (active.messages.isEmpty()) finalText.take(28).let { if (finalText.length > 28) "$it…" else it } else active.title
        updateActive { it.copy(title = newTitle, messages = it.messages + userMsg, updatedAt = System.currentTimeMillis()) }
        if (prefill == null) input = ""
        pendingAttachments = emptyList()
        if (active.mode == "cloud" || active.mode == "api" || active.mode == "local") sendPendingForChat(active.id, setOf(userMsg.id))
        else AiChatRuntime.noticeFlow.value = "Guardado en espera (modo offline)"
    }

    fun createNewChat() {
        val s = AiChatSession(
            id = "chat_${System.currentTimeMillis()}",
            title = "Nuevo chat",
            mode = active.mode,
            messages = emptyList()
        )
        commit(AiChatsStore(activeId = s.id, sessions = listOf(s) + store.sessions))
        showChatsDialog = false
    }

    fun deleteChat(id: String) {
        val rest = store.sessions.filterNot { it.id == id }
        if (rest.isEmpty()) {
            val fresh = AiChatSession(id = "chat_${System.currentTimeMillis()}", title = "Nuevo chat", mode = "cloud", messages = emptyList())
            commit(AiChatsStore(activeId = fresh.id, sessions = listOf(fresh)))
        } else {
            val nextActive = if (store.activeId == id) rest.first().id else store.activeId
            commit(AiChatsStore(activeId = nextActive, sessions = rest))
        }
    }

    LaunchedEffect(active.messages.size) {
        if (active.messages.isNotEmpty()) listState.animateScrollToItem(active.messages.lastIndex)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Barra superior
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Volver", tint = ZenCharcoal)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(active.title, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = ZenCharcoal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when (active.mode) {
                        "cloud" -> "Nube · Antigravity"
                        "api" -> "API Externa · Failover (sin PC)"
                        "local" -> "Local · ${LocalLlmEngine.activeLabel(appCtx)} (offline)"
                        else -> "En espera · sin enviar"
                    },
                    fontSize = 11.sp,
                    color = ZenSage
                )
            }
            IconButton(onClick = { showApiConfig = true }) {
                Icon(Icons.Default.Settings, contentDescription = "Configurar APIs externas", tint = ZenCharcoal)
            }
            Text(
                text = "Chats (${store.sessions.size})",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = ZenCharcoal,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(ZenBgSoft)
                    .border(1.dp, ZenBorderLight, RoundedCornerShape(999.dp))
                    .clickable { showChatsDialog = true }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
            IconButton(onClick = { createNewChat() }) {
                Icon(Icons.Default.Add, contentDescription = "Nuevo chat", tint = ZenCharcoal)
            }
        }

        // Selector de modo / modelo
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("cloud" to "Nube (Antigravity)", "api" to "API Externa", "local" to "Local (Offline)", "standby" to "En espera").forEach { (k, label) ->
                val sel = active.mode == k
                Text(
                    text = label,
                    fontSize = 11.5.sp,
                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (sel) Color.White else ZenCharcoal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (sel) ZenOlive else ZenWhite)
                        .border(1.dp, if (sel) ZenOlive else ZenBorderLight, RoundedCornerShape(999.dp))
                        .clickable { updateActive { it.copy(mode = k) } }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        if (pendingMsgs.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ZenBgSoft)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    "${pendingMsgs.size} pendiente(s) / fallida(s)",
                    fontSize = 11.5.sp,
                    color = ZenCharcoal,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "Descartar",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = ZenSage,
                    modifier = Modifier.clickable(enabled = !sending) { discardPendingForChat(active.id) }
                )
                Text(
                    text = if (sending) "Enviando…" else "Reintentar",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = ZenOlive,
                    modifier = Modifier.clickable(enabled = !sending) { sendPendingForChat(active.id) }
                )
            }
        } else {
            Spacer(Modifier.height(6.dp))
        }

        // Conversación
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            if (active.messages.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 40.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(56.dp).clip(CircleShape).background(ZenBgSoft)
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = ZenOlive, modifier = Modifier.size(26.dp))
                        }
                        Text("Asistente de AntiProcrastinación", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal)
                        Text(
                            "Crea nodos conectados, notas y recordatorios. Si no tienes red, se guarda en este chat hasta que vuelvas.",
                            fontSize = 12.5.sp,
                            color = ZenSage,
                            modifier = Modifier.padding(horizontal = 18.dp)
                        )
                        Spacer(Modifier.height(4.dp))
                        listOf(
                            "Crea un nodo de Trading con tareas revisar FVG y anotar journal conectado a Repaso",
                            "Crea una nota de idea llamada Mejoras OEMB",
                            "Agenda un recordatorio mañana a las 09:00 para revisar metas"
                        ).forEach { ex ->
                            Text(
                                text = ex,
                                fontSize = 12.sp,
                                color = ZenCharcoal,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(ZenWhite)
                                    .border(1.dp, ZenBorderLight, RoundedCornerShape(14.dp))
                                    .clickable { submitMessage(ex) }
                                    .padding(12.dp)
                            )
                        }
                    }
                }
            }
            items(active.messages, key = { it.id }) { msg ->
                if (msg.role == "user") {
                    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 300.dp)
                                .clip(RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp))
                                .background(ZenOlive.copy(alpha = 0.16f))
                                .border(1.dp, ZenOlive.copy(alpha = 0.35f), RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(msg.text, fontSize = 13.5.sp, color = ZenCharcoal)
                            if (msg.attachments.isNotEmpty()) {
                                msg.attachments.forEach { att ->
                                    Text("📎 ${att.name}", fontSize = 11.sp, color = ZenOlive, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        Text(
                            when (msg.status) {
                                "pending" -> "En espera"
                                "sending" -> "Enviando…"
                                "error" -> "Error · toca Enviar ahora"
                                else -> "Sincronizado"
                            },
                            fontSize = 10.sp,
                            color = if (msg.status == "error") Color(0xFFD97D75) else ZenSage,
                            modifier = Modifier.padding(top = 2.dp, end = 4.dp)
                        )
                    }
                } else {
                    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 310.dp)
                                .clip(RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp))
                                .background(ZenWhite)
                                .border(1.dp, ZenBorderLight, RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(msg.text, fontSize = 13.5.sp, color = ZenCharcoal)
                            if (msg.meta.isNotBlank()) {
                                Text(msg.meta, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ZenOlive)
                            }
                            if (msg.targetDate.isNotBlank()) {
                                Text(
                                    "Ver en planificador (${msg.targetDate}) →",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ZenOlive,
                                    modifier = Modifier.clickable { onOpenPlanner(msg.targetDate) }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (notice.isNotBlank()) {
            Text(notice, fontSize = 11.5.sp, color = Color(0xFFD97D75), modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
        }

        if (pendingAttachments.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                pendingAttachments.forEach { att ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(ZenBgSoft)
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text("📎 ${att.name}", fontSize = 11.sp, color = ZenCharcoal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Quitar adjunto",
                            tint = ZenSage,
                            modifier = Modifier.size(14.dp).clickable { pendingAttachments = pendingAttachments.filterNot { it.localPath == att.localPath } }
                        )
                    }
                }
            }
        }

        // Barra inferior de escritura
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(ZenWhite)
                .border(1.dp, ZenBorderLight)
                .padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            IconButton(onClick = { filePicker.launch(arrayOf("*/*")) }, enabled = !sending) {
                Icon(Icons.Default.AttachFile, contentDescription = "Adjuntar archivo", tint = ZenOlive)
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("Escribe una orden o idea…", fontSize = 13.sp, color = ZenSage) },
                maxLines = 5,
                shape = RoundedCornerShape(18.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ZenOlive,
                    unfocusedBorderColor = ZenBorderLight,
                    focusedTextColor = ZenCharcoal,
                    unfocusedTextColor = ZenCharcoal,
                    cursorColor = ZenOlive
                ),
                modifier = Modifier.weight(1f)
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(if ((input.isNotBlank() || pendingAttachments.isNotEmpty()) && !sending) ZenOlive else ZenBgSoft)
                    .clickable(enabled = (input.isNotBlank() || pendingAttachments.isNotEmpty()) && !sending) { submitMessage() }
            ) {
                if (sending) {
                    CircularProgressIndicator(strokeWidth = 2.dp, color = ZenOlive, modifier = Modifier.size(20.dp))
                } else {
                    Icon(
                        Icons.Default.Send,
                        contentDescription = "Enviar",
                        tint = if (input.isNotBlank() || pendingAttachments.isNotEmpty()) Color.White else ZenSage,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }

    if (showChatsDialog) {
        AlertDialog(
            onDismissRequest = { showChatsDialog = false },
            containerColor = ZenWhite,
            title = { Text("Chats", color = ZenCharcoal, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    store.sessions.forEach { s ->
                        val pCount = s.messages.count { it.role == "user" && (it.status == "pending" || it.status == "error") }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (s.id == active.id) ZenOlive.copy(alpha = 0.14f) else ZenBgSoft)
                                .clickable {
                                    commit(store.copy(activeId = s.id))
                                    showChatsDialog = false
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(s.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${s.messages.size} msgs" + if (pCount > 0) " · $pCount en espera" else "",
                                    fontSize = 11.sp,
                                    color = ZenSage
                                )
                            }
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Borrar chat",
                                tint = ZenSage,
                                modifier = Modifier.size(18.dp).clickable { deleteChat(s.id) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { createNewChat() }, colors = ButtonDefaults.buttonColors(containerColor = ZenOlive, contentColor = Color.White)) {
                    Text("Nuevo chat")
                }
            },
            dismissButton = {
                TextButton(onClick = { showChatsDialog = false }) { Text("Cerrar", color = ZenSage) }
            }
        )
    }

    if (showApiConfig) {
        ExternalLlmConfigDialog(ctx = appCtx, onDismiss = { showApiConfig = false })
    }
}

private fun chatTodayIso(): String {
    val c = Calendar.getInstance()
    return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
}

private fun copyUriToAttachments(ctx: Context, uri: Uri, dir: File): AiAttachment? {
    return try {
        var displayName = "archivo"
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) displayName = c.getString(0) ?: displayName
        }
        val safeName = displayName.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(80)
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        if (bytes.size > MAX_ATTACH_BYTES) return null
        val dst = File(dir, "${System.currentTimeMillis()}_$safeName")
        dst.writeBytes(bytes)
        AiAttachment(name = safeName, localPath = dst.absolutePath, sizeBytes = bytes.size.toLong())
    } catch (_: Exception) { null }
}

private fun postAiChatBatch(base: String, cookie: String, batch: List<AiChatMsg>): AiChatSendRes = try {
    val msgsArr = JSONArray()
    val attachArr = JSONArray()
    batch.forEach { m ->
        msgsArr.put(JSONObject().apply {
            put("id", m.id)
            put("text", m.text)
            put("date", m.date)
            put("createdAt", m.createdAt)
        })
        m.attachments.forEach { att ->
            val f = File(att.localPath)
            if (f.exists() && f.length() <= MAX_ATTACH_BYTES) {
                val ext = f.extension.lowercase(Locale.US)
                val obj = JSONObject().put("name", att.name)
                if (ext in TEXT_EXTS) {
                    obj.put("textContent", f.readText(Charsets.UTF_8).take(MAX_TEXT_SNIPPET))
                } else {
                    obj.put("base64", Base64.encodeToString(f.readBytes(), Base64.NO_WRAP))
                }
                attachArr.put(obj)
            }
        }
    }
    val payload = JSONObject().apply {
        put("defaultDate", chatTodayIso())
        put("messages", msgsArr)
        if (attachArr.length() > 0) put("attachments", attachArr)
    }
    val c = (URL("${base.trimEnd('/')}/api/ai/inbox").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        doOutput = true
        connectTimeout = 5_000
        readTimeout = 100_000
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty("Cookie", cookie)
    }
    c.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
    val code = c.responseCode
    val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
    c.disconnect()
    when (code) {
        in 200..299 -> {
            val j = JSONObject(body)
            val cr = j.optJSONObject("created")
            val parts = mutableListOf<String>()
            if (cr != null) {
                if (cr.optInt("nodes") > 0) parts += "${cr.optInt("nodes")} nodo(s)"
                if (cr.optInt("connections") > 0) parts += "${cr.optInt("connections")} conexión(es)"
                if (cr.optInt("notes") > 0) parts += "${cr.optInt("notes")} nota(s)"
                if (cr.optInt("plans2027") > 0) parts += "${cr.optInt("plans2027")} plan 2027"
                if (cr.optInt("tasks") > 0) parts += "${cr.optInt("tasks")} tarea(s)"
                if (cr.optInt("memories") > 0) parts += "${cr.optInt("memories")} recuerdo(s)"
                if (cr.optInt("files") > 0) parts += "${cr.optInt("files")} archivo(s)"
            }
            val dates = j.optJSONArray("dates")
            val firstDate = if (dates != null && dates.length() > 0) dates.optString(0) else ""
            AiChatSendRes.Ok(
                summary = j.optString("summary", "Listo"),
                meta = parts.joinToString(" · "),
                targetDate = firstDate
            )
        }
        401 -> AiChatSendRes.Err("Inicia sesión en OEMB Cloud (Mi Cuenta)")
        else -> AiChatSendRes.Err("Servidor devolvió $code")
    }
} catch (_: Exception) {
    AiChatSendRes.Err("Sin conexión con OEMB Cloud · guardado en espera")
}

private fun loadAiStore(file: File): AiChatsStore = try {
    if (!file.exists()) {
        val first = AiChatSession(id = "chat_default", title = "Asistente principal", mode = "cloud", messages = emptyList())
        AiChatsStore(activeId = first.id, sessions = listOf(first))
    } else {
        val root = JSONObject(file.readText(Charsets.UTF_8))
        val arr = root.optJSONArray("sessions") ?: JSONArray()
        val sessions = (0 until arr.length()).mapNotNull { i ->
            val s = arr.optJSONObject(i) ?: return@mapNotNull null
            val mArr = s.optJSONArray("messages") ?: JSONArray()
            val msgs = (0 until mArr.length()).mapNotNull { j ->
                val m = mArr.optJSONObject(j) ?: return@mapNotNull null
                val aArr = m.optJSONArray("attachments") ?: JSONArray()
                val atts = (0 until aArr.length()).mapNotNull { k ->
                    val a = aArr.optJSONObject(k) ?: return@mapNotNull null
                    AiAttachment(a.optString("name"), a.optString("localPath"), a.optLong("sizeBytes"))
                }
                AiChatMsg(
                    id = m.optString("id"),
                    role = m.optString("role"),
                    text = m.optString("text"),
                    date = m.optString("date"),
                    status = m.optString("status", "done"),
                    attachments = atts,
                    meta = m.optString("meta"),
                    targetDate = m.optString("targetDate"),
                    createdAt = m.optLong("createdAt")
                )
            }
            AiChatSession(
                id = s.optString("id"),
                title = s.optString("title", "Chat"),
                mode = s.optString("mode", "cloud"),
                messages = msgs,
                updatedAt = s.optLong("updatedAt")
            )
        }
        if (sessions.isEmpty()) {
            val first = AiChatSession(id = "chat_default", title = "Asistente principal", mode = "cloud", messages = emptyList())
            AiChatsStore(activeId = first.id, sessions = listOf(first))
        } else {
            AiChatsStore(activeId = root.optString("activeId", sessions.first().id), sessions = sessions)
        }
    }
} catch (_: Exception) {
    val first = AiChatSession(id = "chat_default", title = "Asistente principal", mode = "cloud", messages = emptyList())
    AiChatsStore(activeId = first.id, sessions = listOf(first))
}

private fun saveAiStore(file: File, store: AiChatsStore) {
    try {
        val arr = JSONArray()
        store.sessions.take(30).forEach { s ->
            val mArr = JSONArray()
            s.messages.takeLast(120).forEach { m ->
                val aArr = JSONArray()
                m.attachments.forEach { a ->
                    aArr.put(JSONObject().put("name", a.name).put("localPath", a.localPath).put("sizeBytes", a.sizeBytes))
                }
                mArr.put(JSONObject().apply {
                    put("id", m.id); put("role", m.role); put("text", m.text); put("date", m.date)
                    put("status", m.status); put("attachments", aArr); put("meta", m.meta)
                    put("targetDate", m.targetDate); put("createdAt", m.createdAt)
                })
            }
            arr.put(JSONObject().apply {
                put("id", s.id); put("title", s.title); put("mode", s.mode)
                put("messages", mArr); put("updatedAt", s.updatedAt)
            })
        }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(JSONObject().put("activeId", store.activeId).put("sessions", arr).toString(), Charsets.UTF_8)
        tmp.renameTo(file)
    } catch (_: Exception) {}
}
