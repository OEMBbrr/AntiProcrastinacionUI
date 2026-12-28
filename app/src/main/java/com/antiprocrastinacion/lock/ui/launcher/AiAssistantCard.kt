package com.antiprocrastinacion.lock.ui.launcher

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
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
import com.antiprocrastinacion.lock.SyncGuard
import com.antiprocrastinacion.lock.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale

private const val KEY_AI_QUEUE = "pending_ai_queue"

private data class AiQueuedMsg(val id: String, val text: String, val date: String, val createdAt: Long)

private sealed class AiSendResult {
    data class Ok(val summary: String) : AiSendResult()
    data class Err(val message: String, val keepQueued: Boolean) : AiSendResult()
}

/**
 * Asistente IA híbrido (Fase 1):
 * - Guarda las órdenes en cola local (pending_ai_queue) para funcionar 100% offline.
 * - Al haber Wi-Fi/Tailscale con OEMB Cloud, envía el lote a POST /api/ai/inbox
 *   (agy.exe --json-schema en la nube -> Notas/Calendario/Nodos conectados vía SSE).
 */
@Composable
fun AiAssistantCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("anti_procrastinacion_prefs", Context.MODE_PRIVATE) }

    var input by remember { mutableStateOf("") }
    var queueRaw by remember { mutableStateOf(prefs.getString(KEY_AI_QUEUE, "[]") ?: "[]") }
    var sending by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    var statusIsError by remember { mutableStateOf(false) }

    val queue = remember(queueRaw) { parseAiQueue(queueRaw) }

    fun persistQueue(items: List<AiQueuedMsg>) {
        val raw = encodeAiQueue(items)
        queueRaw = raw
        prefs.edit().putString(KEY_AI_QUEUE, raw).apply()
    }

    fun drainQueue() {
        if (sending) return
        val snapshot = parseAiQueue(prefs.getString(KEY_AI_QUEUE, "[]") ?: "[]")
        if (snapshot.isEmpty()) return
        if (!SyncGuard.isNetworkAllowed(context)) {
            statusText = "En espera (${snapshot.size}) · se enviará con Wi-Fi"
            statusIsError = false
            return
        }
        val cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "").orEmpty()
        if (cookie.isBlank()) {
            statusText = "En espera (${snapshot.size}) · inicia sesión en OEMB Cloud"
            statusIsError = true
            return
        }
        val base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
        sending = true
        statusText = "Procesando ${snapshot.size} orden(es)…"
        statusIsError = false
        scope.launch {
            val res = withContext(Dispatchers.IO) { postAiInbox(base, cookie, snapshot) }
            sending = false
            when (res) {
                is AiSendResult.Ok -> {
                    val sentIds = snapshot.map { it.id }.toSet()
                    val latest = parseAiQueue(prefs.getString(KEY_AI_QUEUE, "[]") ?: "[]")
                    persistQueue(latest.filterNot { it.id in sentIds })
                    statusText = res.summary
                    statusIsError = false
                }
                is AiSendResult.Err -> {
                    statusText = res.message
                    statusIsError = !res.keepQueued
                }
            }
        }
    }

    fun submitInput() {
        val text = input.trim()
        if (text.isEmpty()) return
        val item = AiQueuedMsg(
            id = "ai_${System.currentTimeMillis()}_${(100..999).random()}",
            text = text.take(4000),
            date = aiTodayIso(),
            createdAt = System.currentTimeMillis()
        )
        val next = parseAiQueue(prefs.getString(KEY_AI_QUEUE, "[]") ?: "[]") + item
        persistQueue(next.takeLast(20))
        input = ""
        drainQueue()
    }

    LaunchedEffect(Unit) {
        if (queue.isNotEmpty()) drainQueue()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(ZenWhite)
            .border(1.dp, ZenBorderLight, RoundedCornerShape(22.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = ZenOlive, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Asistente IA", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal, modifier = Modifier.weight(1f))
            if (queue.isNotEmpty()) {
                Text(
                    text = if (sending) "Enviando…" else "En espera (${queue.size})",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ZenOlive,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(ZenBgSoft)
                        .clickable { showQueue = !showQueue }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = {
                    Text(
                        "Ej: nodo de Trading con 2 tareas unido a Repaso…",
                        fontSize = 12.sp,
                        color = ZenSage,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                singleLine = false,
                maxLines = 3,
                textStyle = LocalTextStyle.current.copy(fontSize = 12.5.sp, color = ZenCharcoal),
                shape = RoundedCornerShape(14.dp),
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
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (input.isNotBlank() && !sending) ZenOlive else ZenBgSoft)
                    .clickable(enabled = input.isNotBlank() && !sending) { submitInput() }
            ) {
                if (sending) {
                    CircularProgressIndicator(strokeWidth = 2.dp, color = ZenOlive, modifier = Modifier.size(18.dp))
                } else {
                    Icon(
                        Icons.Default.Send,
                        contentDescription = "Enviar orden IA",
                        tint = if (input.isNotBlank()) Color.White else ZenSage,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        if (statusText.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = statusText,
                    fontSize = 11.sp,
                    color = if (statusIsError) Color(0xFFD97D75) else ZenSage,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (queue.isNotEmpty() && !sending) {
                    Text(
                        text = "Reintentar",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ZenOlive,
                        modifier = Modifier.clickable { drainQueue() }.padding(start = 8.dp, top = 2.dp, bottom = 2.dp)
                    )
                }
            }
        }

        if (showQueue && queue.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                queue.forEach { msg ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ZenBgSoft)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(msg.text, fontSize = 11.5.sp, color = ZenCharcoal, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Quitar de espera",
                            tint = ZenSage,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable(enabled = !sending) {
                                    persistQueue(queue.filterNot { it.id == msg.id })
                                    if (queue.size <= 1) showQueue = false
                                }
                        )
                    }
                }
            }
        }
    }
}

private fun aiTodayIso(): String {
    val c = Calendar.getInstance()
    return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
}

private fun parseAiQueue(raw: String): List<AiQueuedMsg> = try {
    val arr = JSONArray(raw)
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val t = o.optString("text").trim()
        if (t.isEmpty()) null else AiQueuedMsg(
            id = o.optString("id", "ai_$i"),
            text = t,
            date = o.optString("date", aiTodayIso()),
            createdAt = o.optLong("createdAt", 0L)
        )
    }
} catch (_: Exception) { emptyList() }

private fun encodeAiQueue(items: List<AiQueuedMsg>): String = JSONArray().apply {
    items.forEach { m ->
        put(JSONObject().apply {
            put("id", m.id)
            put("text", m.text)
            put("date", m.date)
            put("createdAt", m.createdAt)
        })
    }
}.toString()

private fun postAiInbox(base: String, cookie: String, items: List<AiQueuedMsg>): AiSendResult = try {
    val payload = JSONObject().apply {
        put("defaultDate", aiTodayIso())
        put("messages", JSONArray().apply {
            items.forEach { m ->
                put(JSONObject().apply {
                    put("id", m.id)
                    put("text", m.text)
                    put("date", m.date)
                    put("createdAt", m.createdAt)
                })
            }
        })
    }
    val c = (URL("${base.trimEnd('/')}/api/ai/inbox").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        doOutput = true
        connectTimeout = 5_000
        readTimeout = 95_000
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
                if (cr.optInt("tasks") > 0) parts += "${cr.optInt("tasks")} tarea(s)"
            }
            val head = j.optString("summary", "Listo")
            AiSendResult.Ok(if (parts.isNotEmpty()) "$head (${parts.joinToString(" · ")})" else head)
        }
        401 -> AiSendResult.Err("Inicia sesión en OEMB Cloud (Mi Cuenta); orden guardada", keepQueued = false)
        else -> AiSendResult.Err("En espera (${items.size}) · servidor devolvió $code", keepQueued = true)
    }
} catch (_: Exception) {
    AiSendResult.Err("En espera (${items.size}) · sin conexión con OEMB Cloud", keepQueued = true)
}
