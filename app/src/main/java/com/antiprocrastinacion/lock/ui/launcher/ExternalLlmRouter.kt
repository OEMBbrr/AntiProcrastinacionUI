package com.antiprocrastinacion.lock.ui.launcher

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.*
import com.antiprocrastinacion.lock.ui.theme.*
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale

internal data class LlmProviderCfg(
    val id: String,
    val label: String,
    val baseUrl: String,
    val apiKey: String,
    val model: String
)

private const val PREFS_NAME = "anti_procrastinacion_prefs"

internal object ExternalLlmRouter {
    private val gson = Gson()
    private val palette = listOf("#5A6E61", "#0366d6", "#6f42c1", "#d73a49", "#33ECAB", "#F4A261")

    const val URL_NVIDIA = "https://integrate.api.nvidia.com/v1"
    const val MODEL_NVIDIA = "nvidia/nemotron-3-ultra-550b-a55b"
    const val URL_OPENROUTER = "https://openrouter.ai/api/v1"
    const val MODEL_OPENROUTER = "openrouter/free"
    const val URL_GROQ = "https://api.groq.com/openai/v1"
    const val MODEL_GROQ = "llama-3.3-70b-versatile"
    const val URL_GEMINI = "https://generativelanguage.googleapis.com/v1beta/openai"
    const val MODEL_GEMINI = "gemini-2.5-flash"

    fun loadProviders(ctx: Context): List<LlmProviderCfg> {
        val p = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return listOf(
            LlmProviderCfg(
                id = "custom",
                label = "FreeLLMAPI / Custom",
                baseUrl = p.getString("llm_custom_url", "").orEmpty().trim(),
                apiKey = p.getString("llm_custom_key", "").orEmpty().trim(),
                model = p.getString("llm_custom_model", "").orEmpty().trim()
            ),
            LlmProviderCfg(
                id = "nvidia",
                label = "NVIDIA NIM",
                baseUrl = URL_NVIDIA,
                apiKey = p.getString("llm_nvidia_key", "").orEmpty().trim(),
                model = p.getString("llm_nvidia_model", MODEL_NVIDIA).orEmpty().ifBlank { MODEL_NVIDIA }
            ),
            LlmProviderCfg(
                id = "openrouter",
                label = "OpenRouter",
                baseUrl = URL_OPENROUTER,
                apiKey = p.getString("llm_openrouter_key", "").orEmpty().trim(),
                model = p.getString("llm_openrouter_model", MODEL_OPENROUTER).orEmpty().ifBlank { MODEL_OPENROUTER }
            ),
            LlmProviderCfg(
                id = "groq",
                label = "Groq",
                baseUrl = URL_GROQ,
                apiKey = p.getString("llm_groq_key", "").orEmpty().trim(),
                model = p.getString("llm_groq_model", MODEL_GROQ).orEmpty().ifBlank { MODEL_GROQ }
            ),
            LlmProviderCfg(
                id = "gemini",
                label = "Google Gemini",
                baseUrl = URL_GEMINI,
                apiKey = p.getString("llm_gemini_key", "").orEmpty().trim(),
                model = p.getString("llm_gemini_model", MODEL_GEMINI).orEmpty().ifBlank { MODEL_GEMINI }
            )
        )
    }

    fun saveProviders(
        ctx: Context,
        customUrl: String, customKey: String, customModel: String,
        nvidiaKey: String, nvidiaModel: String,
        openRouterKey: String, openRouterModel: String,
        groqKey: String, groqModel: String,
        geminiKey: String, geminiModel: String
    ) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("llm_custom_url", customUrl.trim().trimEnd('/'))
            .putString("llm_custom_key", customKey.trim())
            .putString("llm_custom_model", customModel.trim())
            .putString("llm_nvidia_key", nvidiaKey.trim())
            .putString("llm_nvidia_model", nvidiaModel.trim().ifBlank { MODEL_NVIDIA })
            .putString("llm_openrouter_key", openRouterKey.trim())
            .putString("llm_openrouter_model", openRouterModel.trim().ifBlank { MODEL_OPENROUTER })
            .putString("llm_groq_key", groqKey.trim())
            .putString("llm_groq_model", groqModel.trim().ifBlank { MODEL_GROQ })
            .putString("llm_gemini_key", geminiKey.trim())
            .putString("llm_gemini_model", geminiModel.trim().ifBlank { MODEL_GEMINI })
            .apply()
    }

    private fun hasInternet(ctx: Context): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun todayAndTomorrow(): Pair<String, String> {
        val c = Calendar.getInstance()
        val today = String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
        c.add(Calendar.DAY_OF_MONTH, 1)
        val tomorrow = String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
        return today to tomorrow
    }

    fun runWithFailover(ctx: Context, lockManager: LockManager?, batch: List<AiChatMsg>): AiChatSendRes {
        if (!hasInternet(ctx)) {
            return AiChatSendRes.Err("Sin internet · guardado en espera")
        }
        val active = loadProviders(ctx).filter { cfg ->
            if (cfg.id == "custom") cfg.baseUrl.startsWith("http")
            else cfg.apiKey.isNotBlank()
        }
        if (active.isEmpty()) {
            return AiChatSendRes.Err("Configura al menos una API Key en el icono ⚙ de arriba")
        }

        val (today, tomorrow) = todayAndTomorrow()
        val noteTitles = lockManager?.loadLocalNotes()?.mapNotNull { it.title.trim().takeIf { t -> t.isNotEmpty() } }?.take(30).orEmpty()
        val sysPrompt = buildString {
            append("Asistente personal AntiProcrastinación (Ponytail: breve y directo). Hoy=$today, manana=$tomorrow. ")
            append("Responde SOLO un objeto JSON válido sin markdown con claves: ")
            append("summary (string 1-2 lineas), ")
            append("notes ([{title,content,category:general|tarea|idea|reflexion,append:bool}]), ")
            append("tasks ([{date:YYYY-MM-DD,time:HH:MM o '',text,desc,priority:none|low|medium|high}]), ")
            append("nodes ([{ref,date:YYYY-MM-DD,type:checklist|numbered|bullets|text,title,items:[string],priority,time,color}]), ")
            append("connections ([{fromRef,toRef,type:FLOW|DEPENDENCY|HIERARCHY|DECOR}]). ")
            append("Respeta la fecha exacta dicha ('el 30'->YYYY-MM-30, 'manana'->$tomorrow). ")
            if (noteTitles.isNotEmpty()) append("NOTAS existentes: $noteTitles.")
        }
        val userText = batch.joinToString("\n") { "[base ${it.date}] ${it.text}" }
        val errs = mutableListOf<String>()

        for (cfg in active) {
            try {
                val raw = callOpenAiCompat(cfg, sysPrompt, userText)
                val parsed = parseJsonObject(raw) ?: throw IllegalStateException("JSON inválido")
                val (meta, firstDate) = applyLocally(ctx, lockManager, parsed, today)
                val fullMeta = if (meta.isBlank()) cfg.label else "${cfg.label} · $meta"
                return AiChatSendRes.Ok(
                    summary = parsed.optString("summary", "Listo.").ifBlank { "Listo." }.take(400),
                    meta = fullMeta,
                    targetDate = firstDate
                )
            } catch (e: Exception) {
                errs += "${cfg.label}: ${e.message?.take(60) ?: "error"}"
            }
        }
        return AiChatSendRes.Err("Ninguna API respondió (${errs.joinToString(" | ").take(180)})")
    }

    private fun callOpenAiCompat(cfg: LlmProviderCfg, sysPrompt: String, userText: String): String {
        val url = "${cfg.baseUrl.trimEnd('/')}/chat/completions"
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", sysPrompt))
            .put(JSONObject().put("role", "user").put("content", userText))
        val payload = JSONObject().apply {
            if (cfg.model.isNotBlank()) put("model", cfg.model)
            put("messages", messages)
            put("temperature", 0.2)
            put("max_tokens", 1500)
        }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10_000
            readTimeout = 45_000
            setRequestProperty("Content-Type", "application/json")
            if (cfg.apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer ${cfg.apiKey}")
            if (cfg.baseUrl.contains("openrouter.ai")) {
                setRequestProperty("HTTP-Referer", "https://github.com/OEMBbrr/AntiProcrastinacionUI")
                setRequestProperty("X-Title", "AntiProcrastinacion")
            }
        }
        conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) {
            val brief = body.replace(Regex("\\s+"), " ").trim().take(45)
            throw IllegalStateException("HTTP $code" + if (brief.isNotEmpty()) " $brief" else "")
        }
        val root = JSONObject(body)
        val choice = root.optJSONArray("choices")?.optJSONObject(0)
            ?: throw IllegalStateException("Sin choices")
        return choice.optJSONObject("message")?.optString("content").orEmpty()
    }

    private fun parseJsonObject(raw: String): JSONObject? {
        val clean = raw.trim()
            .removePrefix("```json").removePrefix("```JSON").removePrefix("```")
            .removeSuffix("```").trim()
        try { return JSONObject(clean) } catch (_: Exception) {}
        val s = clean.indexOf('{')
        val e = clean.lastIndexOf('}')
        if (s >= 0 && e > s) {
            try { return JSONObject(clean.substring(s, e + 1)) } catch (_: Exception) {}
        }
        return null
    }

    private fun cleanDate(s: String, fallback: String): String =
        if (Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(s.trim())) s.trim() else fallback

    private fun applyLocally(ctx: Context, lm: LockManager?, plan: JSONObject, defaultDate: String): Pair<String, String> {
        if (lm == null) return "" to ""
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        var nNotes = 0; var nTasks = 0; var nNodes = 0; var nConns = 0
        var firstDate = ""

        // 1) Notes
        val notesArr = plan.optJSONArray("notes")
        if (notesArr != null) {
            val existing = lm.loadLocalNotes()
            for (i in 0 until minOf(notesArr.length(), 10)) {
                val n = notesArr.optJSONObject(i) ?: continue
                val title = n.optString("title").trim()
                val content = n.optString("content").trim()
                val cat = n.optString("category", "general").ifBlank { "general" }
                if (title.isEmpty() && content.isEmpty()) continue
                val hit = if (n.optBoolean("append", false) && title.isNotEmpty()) {
                    existing.firstOrNull { it.title.equals(title, ignoreCase = true) }
                        ?: existing.firstOrNull { it.title.contains(title, ignoreCase = true) }
                } else null
                if (hit != null) {
                    val merged = listOf(hit.content.trimEnd(), content).filter { it.isNotEmpty() }.joinToString("\n")
                    lm.updateNote(hit.id, hit.title, merged, hit.image, hit.category)
                } else {
                    lm.addNote(content = content.ifEmpty { title }, category = cat, title = title)
                }
                nNotes++
            }
        }

        // 2) Calendar tasks
        val tasksArr = plan.optJSONArray("tasks")
        if (tasksArr != null) {
            for (i in 0 until minOf(tasksArr.length(), 15)) {
                val t = tasksArr.optJSONObject(i) ?: continue
                val text = t.optString("text").trim()
                val desc = t.optString("desc").trim()
                if (text.isEmpty() && desc.isEmpty()) continue
                val d = cleanDate(t.optString("date"), defaultDate)
                val tm = t.optString("time").trim().let { if (Regex("^\\d{2}:\\d{2}$").matches(it)) it else "" }
                lm.saveCalendarTask(CalendarTask(
                    id = "cal_llm_${System.currentTimeMillis()}_${(100..999).random()}",
                    date = d, time = tm, desc = desc,
                    priority = t.optString("priority", "none").ifBlank { "none" },
                    text = text.ifEmpty { desc }, color = "#5A6E61", timestamp = System.currentTimeMillis()
                ))
                nTasks++
            }
        }

        // 3) Planner nodes + connections (non-overlapping using shared plannerHeight)
        val nodesArr = plan.optJSONArray("nodes")
        if (nodesArr != null && nodesArr.length() > 0) {
            val baseTs = System.currentTimeMillis()
            val refToPair = mutableMapOf<String, Pair<String, Int>>()
            val byDate = linkedMapOf<String, MutableList<PlannerWidget>>()
            for (i in 0 until minOf(nodesArr.length(), 20)) {
                val n = nodesArr.optJSONObject(i) ?: continue
                val d = cleanDate(n.optString("date"), defaultDate)
                val list = byDate.getOrPut(d) { mutableListOf() }
                val rawType = n.optString("type", "checklist")
                val type = if (rawType in setOf("checklist", "numbered", "bullets", "text")) rawType else "checklist"
                val rawItems = n.optJSONArray("items")
                val items = if (rawItems != null) {
                    (0 until minOf(rawItems.length(), 40)).mapNotNull { j ->
                        val s = rawItems.optString(j).trim()
                        if (s.isNotEmpty()) PlannerItem(content = s, checked = false) else null
                    }
                } else emptyList()
                val colHex = n.optString("color").let { if (Regex("^#[0-9a-fA-F]{6}$").matches(it)) it else palette[i % palette.size] }
                val w = PlannerWidget(
                    id = "w_llm_${baseTs}_$i",
                    title = n.optString("title", "Cajón IA").ifBlank { "Cajón IA" }.take(120),
                    type = type, x = 80, y = 120, width = 336, height = 0,
                    items = items, color = colHex,
                    priority = n.optString("priority", "none").ifBlank { "none" },
                    time = n.optString("time").trim().let { if (Regex("^\\d{2}:\\d{2}$").matches(it)) it else "" },
                    connections = emptyList()
                )
                val idx = list.size
                list.add(w)
                val ref = n.optString("ref").trim()
                if (ref.isNotEmpty()) refToPair[ref] = d to idx
            }

            val connsArr = plan.optJSONArray("connections")
            if (connsArr != null) {
                for (i in 0 until minOf(connsArr.length(), 40)) {
                    val c = connsArr.optJSONObject(i) ?: continue
                    val src = refToPair[c.optString("fromRef").trim()] ?: continue
                    val dst = refToPair[c.optString("toRef").trim()] ?: continue
                    if (src.first != dst.first || src.second == dst.second) continue
                    val list = byDate[src.first] ?: continue
                    val dstId = list[dst.second].id
                    val ct = when (c.optString("type").uppercase(Locale.US)) {
                        "DEPENDENCY" -> ConnectionType.DEPENDENCY
                        "HIERARCHY" -> ConnectionType.HIERARCHY
                        "DECOR" -> ConnectionType.DECOR
                        else -> ConnectionType.FLOW
                    }
                    val cur = list[src.second]
                    list[src.second] = cur.copy(connections = cur.connections + WidgetConnection(targetId = dstId, type = ct, from = "right", to = "left"))
                    nConns++
                }
            }

            val typeToken = object : TypeToken<List<PlannerWidget>>() {}.type
            for ((d, newList) in byDate) {
                if (firstDate.isEmpty()) firstDate = d
                val existingJson = prefs.getString("planner_local_$d", null)
                val existing: List<PlannerWidget> = try {
                    if (existingJson != null) gson.fromJson(existingJson, typeToken) ?: emptyList() else emptyList()
                } catch (_: Exception) { emptyList() }
                val gapX = 72; val gapY = 72
                var rowY = if (existing.isEmpty()) 120 else (existing.maxOf { it.y + plannerHeight(it).toInt() } + gapY)
                var col = 0; var rowMaxH = 0
                val positioned = newList.map { nw ->
                    if (col >= 3) { col = 0; rowY += rowMaxH + gapY; rowMaxH = 0 }
                    val wh = plannerHeight(nw).toInt()
                    val res = nw.copy(x = 80 + col * (336 + gapX), y = rowY)
                    rowMaxH = maxOf(rowMaxH, wh)
                    col++
                    res
                }
                lm.savePlannerBlocks(d, existing + positioned)
                nNodes += positioned.size
            }
        }

        val parts = mutableListOf<String>()
        if (nNodes > 0) parts += "$nNodes nodo(s)"
        if (nConns > 0) parts += "$nConns conexión(es)"
        if (nNotes > 0) parts += "$nNotes nota(s)"
        if (nTasks > 0) parts += "$nTasks tarea(s)"
        return parts.joinToString(" · ") to firstDate
    }
}

@Composable
internal fun ExternalLlmConfigDialog(ctx: Context, onDismiss: () -> Unit) {
    val cur = remember { ExternalLlmRouter.loadProviders(ctx).associateBy { it.id } }
    var cUrl by remember { mutableStateOf(cur["custom"]?.baseUrl.orEmpty()) }
    var cKey by remember { mutableStateOf(cur["custom"]?.apiKey.orEmpty()) }
    var cMod by remember { mutableStateOf(cur["custom"]?.model.orEmpty()) }
    var nKey by remember { mutableStateOf(cur["nvidia"]?.apiKey.orEmpty()) }
    var nMod by remember { mutableStateOf(cur["nvidia"]?.model ?: ExternalLlmRouter.MODEL_NVIDIA) }
    var oKey by remember { mutableStateOf(cur["openrouter"]?.apiKey.orEmpty()) }
    var oMod by remember { mutableStateOf(cur["openrouter"]?.model ?: ExternalLlmRouter.MODEL_OPENROUTER) }
    var gKey by remember { mutableStateOf(cur["groq"]?.apiKey.orEmpty()) }
    var gMod by remember { mutableStateOf(cur["groq"]?.model ?: ExternalLlmRouter.MODEL_GROQ) }
    var mKey by remember { mutableStateOf(cur["gemini"]?.apiKey.orEmpty()) }
    var mMod by remember { mutableStateOf(cur["gemini"]?.model ?: ExternalLlmRouter.MODEL_GEMINI) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ZenWhite,
        title = { Text("APIs Externas (Failover)", fontWeight = FontWeight.Bold, color = ZenCharcoal, fontSize = 16.sp) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Se guardan solo en tu teléfono (nunca en GitHub). Si una da error o límite, salta a la siguiente.", fontSize = 11.sp, color = ZenSage)
                HorizontalDivider(color = ZenBorderLight)
                Text("FreeLLMAPI / Custom (Cerebras, Mistral…)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal)
                OutlinedTextField(cUrl, { cUrl = it }, label = { Text("Base URL (/v1)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
                OutlinedTextField(cKey, { cKey = it }, label = { Text("API Key (opcional)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
                OutlinedTextField(cMod, { cMod = it }, label = { Text("Modelo (opcional)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
                HorizontalDivider(color = ZenBorderLight)
                Text("NVIDIA NIM", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal)
                OutlinedTextField(nKey, { nKey = it }, label = { Text("nvapi-...") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
                OutlinedTextField(nMod, { nMod = it }, label = { Text("Modelo") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
                HorizontalDivider(color = ZenBorderLight)
                Text("OpenRouter", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal)
                OutlinedTextField(oKey, { oKey = it }, label = { Text("sk-or-...") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
                OutlinedTextField(oMod, { oMod = it }, label = { Text("Modelo") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
                HorizontalDivider(color = ZenBorderLight)
                Text("Groq", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal)
                OutlinedTextField(gKey, { gKey = it }, label = { Text("gsk_...") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
                OutlinedTextField(gMod, { gMod = it }, label = { Text("Modelo") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
                HorizontalDivider(color = ZenBorderLight)
                Text("Google Gemini (OpenAI-compat)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal)
                OutlinedTextField(mKey, { mKey = it }, label = { Text("AIza...") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
                OutlinedTextField(mMod, { mMod = it }, label = { Text("Modelo") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    ExternalLlmRouter.saveProviders(ctx, cUrl, cKey, cMod, nKey, nMod, oKey, oMod, gKey, gMod, mKey, mMod)
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = ZenOlive, contentColor = Color.White)
            ) { Text("Guardar") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar", color = ZenSage) }
        }
    )
}
