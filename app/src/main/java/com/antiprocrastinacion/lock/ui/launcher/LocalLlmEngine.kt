package com.antiprocrastinacion.lock.ui.launcher

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.LockManager
import com.antiprocrastinacion.lock.ui.theme.*
import dev.ffmpegkit.llama.Llama
import dev.ffmpegkit.llama.LlamaConfig
import dev.ffmpegkit.llama.LlamaModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

internal data class LocalModelDef(
    val id: String,
    val label: String,
    val fileName: String,
    val url: String,
    val sizeHint: String
)

private const val LOCAL_PREFS = "anti_procrastinacion_prefs"
private const val KEY_LOCAL_MODEL = "llm_local_model_path"

internal object LocalLlmEngine {
    val catalog = listOf(
        LocalModelDef(
            id = "gemma3_1b",
            label = "Gemma 3 1B",
            fileName = "google_gemma-3-1b-it-Q4_K_M.gguf",
            url = "https://huggingface.co/bartowski/google_gemma-3-1b-it-GGUF/resolve/main/google_gemma-3-1b-it-Q4_K_M.gguf",
            sizeHint = "769 MB"
        ),
        LocalModelDef(
            id = "lfm25_12b",
            label = "LFM2.5 1.2B",
            fileName = "LFM2.5-1.2B-Instruct-Q4_K_M.gguf",
            url = "https://huggingface.co/LiquidAI/LFM2.5-1.2B-Instruct-GGUF/resolve/main/LFM2.5-1.2B-Instruct-Q4_K_M.gguf",
            sizeHint = "697 MB"
        ),
        LocalModelDef(
            id = "gemma4_e2b",
            label = "Gemma 4 E2B",
            fileName = "gemma-4-E2B-it-Q4_0.gguf",
            url = "https://huggingface.co/ggml-org/gemma-4-E2B-it-GGUF/resolve/main/gemma-4-E2B-it-Q4_0.gguf",
            sizeHint = "2.7 GB"
        )
    )

    private val mutex = Mutex()
    @Volatile private var loadedModel: LlamaModel? = null
    @Volatile private var loadedPath: String? = null

    fun modelsDir(ctx: Context): File =
        (ctx.getExternalFilesDir("models") ?: File(ctx.filesDir, "models")).apply { mkdirs() }

    fun listInstalled(ctx: Context): List<File> =
        modelsDir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".gguf", ignoreCase = true) && f.length() > 10_000_000L }
            ?.sortedBy { it.name.lowercase(Locale.US) }
            .orEmpty()

    fun activeFile(ctx: Context): File? {
        val saved = ctx.getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LOCAL_MODEL, "").orEmpty().trim()
        if (saved.isNotEmpty()) {
            val f = File(saved)
            if (f.exists() && f.canRead() && f.length() > 10_000_000L) return f
        }
        return listInstalled(ctx).firstOrNull()
    }

    fun selectFile(ctx: Context, path: String) {
        ctx.getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LOCAL_MODEL, path)
            .apply()
    }

    fun activeLabel(ctx: Context): String {
        val f = activeFile(ctx) ?: return "sin modelo"
        return catalog.firstOrNull { it.fileName == f.name }?.label ?: f.nameWithoutExtension.take(18)
    }

    fun release() {
        loadedModel?.let { runCatching { Llama.releaseModel(it) } }
        loadedModel = null
        loadedPath = null
    }

    suspend fun runLocal(ctx: Context, lockManager: LockManager?, batch: List<AiChatMsg>): AiChatSendRes {
        val file = activeFile(ctx)
            ?: return AiChatSendRes.Err("No hay modelo .gguf instalado. Abre ⚙ y descarga o importa uno.")
        val (today, tomorrow) = ExternalLlmRouter.todayAndTomorrow()
        val noteTitles = lockManager?.loadLocalNotes()
            ?.mapNotNull { it.title.trim().takeIf { t -> t.isNotEmpty() } }
            ?.take(12).orEmpty()
        val sysPrompt = ExternalLlmRouter.ponytailPrompt(today, tomorrow, noteTitles)
        val userText = batch.joinToString("\n") { "[${it.date}] ${it.text}" }.take(1200)

        return try {
            val res = mutex.withLock {
                val model = if (loadedModel?.isLoaded == true && loadedPath == file.absolutePath) {
                    loadedModel!!
                } else {
                    release()
                    Llama.loadModel(
                        modelPath = file.absolutePath,
                        config = LlamaConfig(
                            contextSize = 2048,
                            threads = 4, // 2xA76 + evita cuello en núcleos A55 (Helio G99)
                            gpuLayers = 0,
                            temperature = 0.1f,
                            topP = 0.9f,
                            topK = 20,
                            seed = -1
                        )
                    ).also {
                        loadedModel = it
                        loadedPath = file.absolutePath
                    }
                }
                Llama.complete(
                    model = model,
                    prompt = userText,
                    systemPrompt = sysPrompt,
                    maxTokens = 480
                )
            }
            val label = catalog.firstOrNull { it.fileName == file.name }?.label ?: file.nameWithoutExtension.take(14)
            val speed = String.format(Locale.US, "%.1f tok/s", res.tokensPerSecond)
            val parsed = ExternalLlmRouter.parseJsonObject(res.text)
            if (parsed != null) {
                val (meta, firstDate) = ExternalLlmRouter.applyLocally(ctx, lockManager, parsed, today)
                val fullMeta = listOf(label, speed, meta).filter { it.isNotBlank() }.joinToString(" · ")
                AiChatSendRes.Ok(
                    summary = parsed.optString("summary", "Listo.").ifBlank { "Listo." }.take(400),
                    meta = fullMeta,
                    targetDate = firstDate
                )
            } else {
                val cleanText = res.text.trim().ifBlank { "Sin respuesta del modelo local." }.take(400)
                AiChatSendRes.Ok(summary = cleanText, meta = "$label · $speed", targetDate = "")
            }
        } catch (e: Exception) {
            AiChatSendRes.Err("Error local: ${e.message?.take(140) ?: "fallo"}")
        }
    }

    suspend fun downloadModel(
        ctx: Context,
        def: LocalModelDef,
        onProgress: (Int, String) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = modelsDir(ctx)
        val target = File(dir, def.fileName)
        val part = File(dir, "${def.fileName}.part")
        var currentUrl = def.url
        var conn: HttpURLConnection? = null
        try {
            repeat(6) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 60_000
                }
                val code = conn!!.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = conn!!.getHeaderField("Location") ?: throw IllegalStateException("Redirect sin Location")
                    conn!!.disconnect()
                    currentUrl = if (loc.startsWith("http")) loc else URL(URL(currentUrl), loc).toString()
                } else if (code in 200..299) {
                    val total = conn!!.contentLengthLong
                    var done = 0L
                    var lastPct = -1
                    conn!!.inputStream.use { inp ->
                        FileOutputStream(part).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = inp.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                val pct = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else 0
                                if (pct != lastPct) {
                                    lastPct = pct
                                    val mb = done / (1024 * 1024)
                                    onProgress(pct, if (total > 0) "$mb / ${total / (1024 * 1024)} MB" else "$mb MB")
                                }
                            }
                        }
                    }
                    if (target.exists()) target.delete()
                    if (!part.renameTo(target)) throw IllegalStateException("No se pudo mover .part")
                    selectFile(ctx, target.absolutePath)
                    return@withContext target
                } else {
                    throw IllegalStateException("HTTP $code")
                }
            }
            throw IllegalStateException("Demasiados redirects")
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun importFromUri(ctx: Context, uri: Uri): File = withContext(Dispatchers.IO) {
        val rawName = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "modelo_local.gguf"
        val safeName = rawName.replace(Regex("[^a-zA-Z0-9._-]"), "_").let {
            if (it.endsWith(".gguf", ignoreCase = true)) it else "$it.gguf"
        }
        val target = File(modelsDir(ctx), safeName)
        ctx.contentResolver.openInputStream(uri)?.use { inp ->
            FileOutputStream(target).use { out -> inp.copyTo(out, 64 * 1024) }
        } ?: throw IllegalStateException("No se pudo abrir archivo")
        selectFile(ctx, target.absolutePath)
        target
    }
}

@Composable
internal fun LocalLlmSection(ctx: Context) {
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf(LocalLlmEngine.listInstalled(ctx)) }
    var activePath by remember { mutableStateOf(LocalLlmEngine.activeFile(ctx)?.absolutePath.orEmpty()) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var progressText by remember { mutableStateOf("") }
    var statusMsg by remember { mutableStateOf("") }

    fun refresh() {
        installed = LocalLlmEngine.listInstalled(ctx)
        activePath = LocalLlmEngine.activeFile(ctx)?.absolutePath.orEmpty()
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busyId = "import"
        progressText = "Copiando .gguf…"
        scope.launch {
            try {
                val f = LocalLlmEngine.importFromUri(ctx, uri)
                statusMsg = "Importado: ${f.name}"
                refresh()
            } catch (e: Exception) {
                statusMsg = "Error: ${e.message?.take(60)}"
            } finally {
                busyId = null
                progressText = ""
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("IA Local Offline (.gguf · Canagua)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal)
        Text("Usa Ponytail compacto. Se guarda aparte del APK (en Android/data/…/models).", fontSize = 10.5.sp, color = ZenSage)

        if (installed.isNotEmpty()) {
            installed.forEach { f ->
                val sel = f.absolutePath == activePath
                val mb = f.length() / (1024 * 1024)
                val title = LocalLlmEngine.catalog.firstOrNull { it.fileName == f.name }?.label ?: f.name.take(20)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (sel) ZenBgSoft else ZenWhite)
                        .border(1.dp, if (sel) ZenOlive else ZenBorderLight, RoundedCornerShape(10.dp))
                        .clickable {
                            LocalLlmEngine.selectFile(ctx, f.absolutePath)
                            refresh()
                        }
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(if (sel) "✓ $title" else title, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal)
                        Text("$mb MB · ${f.name}", fontSize = 9.5.sp, color = ZenSage, maxLines = 1)
                    }
                    Text(
                        "Borrar",
                        fontSize = 10.5.sp,
                        color = Color(0xFFD73A49),
                        modifier = Modifier.clickable(enabled = busyId == null) {
                            if (f.absolutePath == activePath) LocalLlmEngine.release()
                            f.delete()
                            refresh()
                        }.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        LocalLlmEngine.catalog.forEach { def ->
            val exists = installed.any { it.name == def.fileName }
            if (!exists) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("${def.label} (${def.sizeHint})", fontSize = 11.sp, color = ZenCharcoal, modifier = Modifier.weight(1f))
                    Text(
                        text = if (busyId == def.id) "Descargando…" else "Descargar",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (busyId == null) ZenOlive else ZenSage,
                        modifier = Modifier.clickable(enabled = busyId == null) {
                            busyId = def.id
                            progressText = "Conectando…"
                            statusMsg = ""
                            scope.launch {
                                try {
                                    LocalLlmEngine.downloadModel(ctx, def) { pct, lbl ->
                                        progressText = "$pct% ($lbl)"
                                    }
                                    statusMsg = "Listo: ${def.label}"
                                    refresh()
                                } catch (e: Exception) {
                                    statusMsg = "Error: ${e.message?.take(60)}"
                                } finally {
                                    busyId = null
                                    progressText = ""
                                }
                            }
                        }.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Importar .gguf",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (busyId == null) ZenOlive else ZenSage,
                modifier = Modifier.clickable(enabled = busyId == null) { picker.launch(arrayOf("*/*")) }
            )
            Text(
                "Liberar RAM",
                fontSize = 11.sp,
                color = ZenSage,
                modifier = Modifier.clickable {
                    LocalLlmEngine.release()
                    statusMsg = "RAM liberada"
                }
            )
        }

        if (progressText.isNotEmpty()) Text(progressText, fontSize = 10.5.sp, color = ZenOlive)
        if (statusMsg.isNotEmpty()) Text(statusMsg, fontSize = 10.5.sp, color = ZenCharcoal)
    }
}
