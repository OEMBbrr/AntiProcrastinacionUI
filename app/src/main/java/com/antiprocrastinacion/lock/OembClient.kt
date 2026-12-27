package com.antiprocrastinacion.lock

import android.content.Context
import android.util.Base64
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Cliente OEMB Cloud para AntiProcrastinación (paridad con extension_chrome/background.js).
 * Prioridad automática con regreso cada 30 s:
 *   customOembUrl (opcional) -> LAN (192.168.1.14:8080) -> Tailscale (100.125.169.25:8080) -> Neon.
 * Usa ETag en /api/notes/sync, /api/ap/calendar, /api/ap/planner y /api/ap/state.
 */
object OembClient {
    private const val TAG = "OEMB_SYNC"
    private const val PREFS = "anti_procrastinacion_prefs"
    private const val KEY_CUSTOM_URL = "sync_custom_oemb_url"
    private const val KEY_ACTIVE_BACKEND = "sync_active_backend" // oemb_lan | oemb_ts | neon
    private const val KEY_USERNAME = "sync_oemb_username"

    const val LAN_URL = "http://192.168.1.14:8080"
    const val TS_URL = "http://100.125.169.25:8080"
    private const val PROBE_INTERVAL_MS = 30_000L
    private const val STATE_CACHE_MS = 2_000L

    private val gson = Gson()
    private val probeLock = Any()
    private val stateLock = Any()

    @Volatile var activeBackend: String = "oemb_lan"
        private set
    @Volatile var activeBaseUrl: String = LAN_URL
        private set
    @Volatile var authRequired: Boolean = false
        private set
    @Volatile private var lastProbeAt: Long = 0L

    private val noteFolderMap = ConcurrentHashMap<String, String>()
    @Volatile private var notesEtag: String = ""
    @Volatile private var notesCacheJson: JsonObject? = null
    @Volatile private var calEtag: String = ""
    @Volatile private var calCacheJson: JsonObject? = null
    @Volatile private var plannerEtag: String = ""
    private val plannerDayCache = ConcurrentHashMap<String, JsonObject>()
    @Volatile private var stateEtag: String = ""
    @Volatile private var stateCache: JsonObject? = null
    @Volatile private var stateFetchedAt: Long = 0L
    @Volatile private var streamStarted: Boolean = false
    @Volatile private var streamListener: ((String, String?) -> Unit)? = null

    /** Inicia el canal SSE /api/sync/stream ("susurritos") en un solo hilo daemon. */
    fun startStream(onEvent: (scope: String, date: String?) -> Unit) {
        streamListener = onEvent
        if (streamStarted) return
        synchronized(this) {
            if (streamStarted) return
            streamStarted = true
        }
        Thread({
            while (true) {
                var conn: HttpURLConnection? = null
                try {
                    if (!SyncGuard.isNetworkAllowed() || !SyncGuard.isScreenOn()) {
                        Thread.sleep(5_000L)
                        continue
                    }
                    val cookie = savedCookie()
                    if (cookie.isEmpty() || authRequired) {
                        Thread.sleep(8_000L)
                        continue
                    }
                    val backend = resolveBackend(force = false)
                    if (backend == "neon") {
                        Thread.sleep(15_000L)
                        continue
                    }
                    conn = (URL("$activeBaseUrl/api/sync/stream").openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 5_000
                        readTimeout = 45_000
                        useCaches = false
                        setRequestProperty("Accept", "text/event-stream")
                        setRequestProperty("Cookie", cookie)
                    }
                    val code = conn.responseCode
                    if (code == 401) {
                        authRequired = true
                        Thread.sleep(10_000L)
                        continue
                    }
                    if (code !in 200..299) {
                        Thread.sleep(5_000L)
                        continue
                    }
                    Log.d(TAG, "SSE conectado a $activeBaseUrl")
                    BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                        while (SyncGuard.isNetworkAllowed() && SyncGuard.isScreenOn() && activeBackend != "neon") {
                            val line = reader.readLine() ?: break
                            if (!line.startsWith("data:")) continue
                            val raw = line.removePrefix("data:").trim()
                            val obj = parseObj(raw) ?: continue
                            val scope = obj.get("scope")?.takeIf { !it.isJsonNull }?.asString ?: continue
                            val date = obj.get("date")?.takeIf { !it.isJsonNull }?.asString
                            invalidateScope(scope, date)
                            streamListener?.invoke(scope, date)
                        }
                    }
                } catch (_: Exception) {
                    // Reconexión silenciosa tras breve pausa
                } finally {
                    try { conn?.disconnect() } catch (_: Exception) {}
                }
                try { Thread.sleep(4_000L) } catch (_: InterruptedException) { break }
            }
        }, "oemb-sse").apply {
            isDaemon = true
            start()
        }
    }

    private fun invalidateScope(scope: String, date: String?) {
        when (scope) {
            "notes" -> notesEtag = ""
            "apCalendar" -> calEtag = ""
            "apPlanner" -> {
                plannerEtag = ""
                if (date != null) plannerDayCache.remove(date) else plannerDayCache.clear()
            }
            "apState" -> synchronized(stateLock) {
                stateEtag = ""
                stateFetchedAt = 0L
            }
        }
    }

    private fun prefs(ctx: Context? = SyncGuard.context()) =
        ctx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun customUrl(ctx: Context? = SyncGuard.context()): String =
        prefs(ctx)?.getString(KEY_CUSTOM_URL, "")?.trim()?.trimEnd('/').orEmpty()

    fun savedCookie(ctx: Context? = SyncGuard.context()): String =
        prefs(ctx)?.getString(SyncGuard.KEY_OEMB_COOKIE, "").orEmpty()

    fun savedUsername(ctx: Context? = SyncGuard.context()): String =
        prefs(ctx)?.getString(KEY_USERNAME, "").orEmpty()

    fun isLoggedIn(ctx: Context? = SyncGuard.context()): Boolean =
        savedCookie(ctx).isNotBlank() && !authRequired

    fun statusLabel(): String = when (activeBackend) {
        "oemb_lan" -> "OEMB local"
        "oemb_ts" -> "Tailscale"
        else -> "Neon (respaldo)"
    }

    fun setCustomUrl(ctx: Context, rawUrl: String) {
        val clean = rawUrl.trim().trimEnd('/')
        prefs(ctx)?.edit()?.putString(KEY_CUSTOM_URL, clean)?.apply()
        lastProbeAt = 0L
        clearCaches()
    }

    fun logout(ctx: Context) {
        prefs(ctx)?.edit()
            ?.remove(SyncGuard.KEY_OEMB_COOKIE)
            ?.remove(KEY_USERNAME)
            ?.apply()
        authRequired = false
        clearCaches()
    }

    private fun clearCaches() {
        notesEtag = ""
        notesCacheJson = null
        calEtag = ""
        calCacheJson = null
        plannerEtag = ""
        plannerDayCache.clear()
        stateEtag = ""
        stateCache = null
        stateFetchedAt = 0L
    }

    private fun persistBackend(backend: String, baseUrl: String) {
        val changed = baseUrl != activeBaseUrl
        activeBackend = backend
        if (baseUrl.isNotEmpty()) activeBaseUrl = baseUrl
        if (changed) clearCaches()
        prefs()?.edit()
            ?.putString(KEY_ACTIVE_BACKEND, backend)
            ?.putString(SyncGuard.KEY_BACKEND, if (backend == "neon") "neon" else "oemb")
            ?.apply { if (baseUrl.isNotEmpty()) putString(SyncGuard.KEY_OEMB_URL, baseUrl) }
            ?.apply()
    }

    private fun probeHealth(baseUrl: String, timeoutMs: Int): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$baseUrl/health").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                useCaches = false
            }
            conn.responseCode in 200..299
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    /** Resuelve backend activo: custom -> LAN -> Tailscale -> Neon. */
    fun resolveBackend(force: Boolean = false): String {
        if (!SyncGuard.isNetworkAllowed()) return activeBackend
        val now = System.currentTimeMillis()
        if (!force && lastProbeAt > 0L && (now - lastProbeAt) < PROBE_INTERVAL_MS) {
            return activeBackend
        }
        synchronized(probeLock) {
            val now2 = System.currentTimeMillis()
            if (!force && lastProbeAt > 0L && (now2 - lastProbeAt) < PROBE_INTERVAL_MS) {
                return activeBackend
            }
            lastProbeAt = now2
            val custom = customUrl()
            if (custom.isNotEmpty() && probeHealth(custom, 1600)) {
                val b = if (custom.contains("100.") || custom.contains(".ts.net")) "oemb_ts" else "oemb_lan"
                persistBackend(b, custom)
                return b
            }
            if (probeHealth(LAN_URL, 1400)) {
                persistBackend("oemb_lan", LAN_URL)
                return "oemb_lan"
            }
            if (probeHealth(TS_URL, 2000)) {
                persistBackend("oemb_ts", TS_URL)
                return "oemb_ts"
            }
            persistBackend("neon", "")
            return "neon"
        }
    }

    data class LoginResult(val ok: Boolean, val backend: String, val message: String)

    /** Inicia sesión en OEMB Cloud (POST /api/auth/login) y guarda minube_sid + URL. */
    fun login(ctx: Context, rawCustomUrl: String, username: String, password: String): LoginResult {
        if (!SyncGuard.isNetworkAllowed(ctx)) {
            return LoginResult(false, activeBackend, "Solo Wi-Fi activo: conéctate a Wi-Fi o activa datos móviles.")
        }
        val cleanCustom = rawCustomUrl.trim().trimEnd('/')
        prefs(ctx)?.edit()?.putString(KEY_CUSTOM_URL, cleanCustom)?.apply()
        val backend = resolveBackend(force = true)
        if (backend == "neon") {
            return LoginResult(false, backend, "No se alcanzó OEMB Cloud (ni LAN ni Tailscale).")
        }
        val base = activeBaseUrl
        var conn: HttpURLConnection? = null
        return try {
            val payload = gson.toJson(mapOf("username" to username.trim(), "password" to password))
            conn = (URL("$base/api/auth/login").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5000
                readTimeout = 8000
                doOutput = true
                useCaches = false
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
            }
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = readStream(if (code in 200..299) conn.inputStream else conn.errorStream)
            if (code !in 200..299) {
                val msg = runCatching { gson.fromJson(text, JsonObject::class.java)?.get("error")?.asString }.getOrNull()
                return LoginResult(false, backend, msg ?: "HTTP $code al iniciar sesión")
            }
            val setCookies = conn.headerFields["Set-Cookie"] ?: conn.headerFields["set-cookie"] ?: emptyList()
            val sid = setCookies.firstNotNullOfOrNull { h ->
                val pair = h.substringBefore(";").trim()
                if (pair.contains("=")) pair else null
            }.orEmpty()
            if (sid.isEmpty()) {
                return LoginResult(false, backend, "El servidor no devolvió cookie de sesión.")
            }
            prefs(ctx)?.edit()
                ?.putString(SyncGuard.KEY_OEMB_URL, base)
                ?.putString(SyncGuard.KEY_OEMB_COOKIE, sid)
                ?.putString(KEY_USERNAME, username.trim())
                ?.apply()
            authRequired = false
            clearCaches()
            LoginResult(true, backend, "Conectado a ${statusLabel()} ($base)")
        } catch (e: Exception) {
            LoginResult(false, backend, "Error de conexión: ${e.message ?: "sin respuesta"}")
        } finally {
            conn?.disconnect()
        }
    }

    private data class RawResp(val code: Int, val body: String, val etag: String)

    private fun httpRaw(
        base: String,
        method: String,
        path: String,
        bodyBytes: ByteArray? = null,
        contentType: String = "application/json",
        ifNoneMatch: String = "",
        timeoutMs: Int = 8000
    ): RawResp {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$base$path").openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 5000
                readTimeout = timeoutMs
                useCaches = false
                setRequestProperty("Accept", "application/json")
                val cookie = savedCookie()
                if (cookie.isNotEmpty()) setRequestProperty("Cookie", cookie)
                if (ifNoneMatch.isNotEmpty()) setRequestProperty("If-None-Match", ifNoneMatch)
                if (bodyBytes != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", contentType)
                    outputStream.use { it.write(bodyBytes) }
                }
            }
            val code = conn.responseCode
            val etag = conn.getHeaderField("ETag").orEmpty()
            val text = if (code == 304) "" else readStream(if (code in 200..299) conn.inputStream else conn.errorStream)
            if (code == 401) {
                authRequired = true
            } else if (code in 200..299 || code == 304) {
                authRequired = false
            }
            return RawResp(code, text, etag)
        } finally {
            conn?.disconnect()
        }
    }

    private fun readStream(stream: java.io.InputStream?): String = stream?.let {
        try {
            BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
        } catch (_: Exception) {
            ""
        }
    } ?: ""

    private fun parseObj(text: String): JsonObject? =
        if (text.isBlank()) null else runCatching { gson.fromJson(text, JsonObject::class.java) }.getOrNull()

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
    private fun dec(s: String): String = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    private fun okObj(): JsonObject = JsonObject().apply { addProperty("ok", true) }

    /**
     * Resultado de intentar enrutar una llamada por OEMB Cloud:
     * - handled = false -> ni LAN ni Tailscale responden; usar Neon como respaldo.
     * - handled = true  -> OEMB manejó la petición (o pidió login 401); NO llamar a Neon.
     */
    data class RouteResult(val handled: Boolean, val body: String?)

    fun tryRoute(method: String, neonPath: String, bodyJson: String?): RouteResult {
        if (!SyncGuard.isNetworkAllowed()) return RouteResult(true, null)
        val backend = resolveBackend(force = false)
        if (backend == "neon") return RouteResult(false, null)
        return try {
            val out = routeOnOemb(activeBaseUrl, method.uppercase(), neonPath, bodyJson)
            RouteResult(true, out?.let { gson.toJson(it) })
        } catch (e: Exception) {
            Log.w(TAG, "$method $neonPath falló en $activeBaseUrl: ${e.message}")
            val next = resolveBackend(force = true)
            if (next == "neon") return RouteResult(false, null)
            return try {
                val retry = routeOnOemb(activeBaseUrl, method.uppercase(), neonPath, bodyJson)
                RouteResult(true, retry?.let { gson.toJson(it) })
            } catch (e2: Exception) {
                Log.w(TAG, "Reintento falló en $activeBaseUrl: ${e2.message}")
                RouteResult(true, null)
            }
        }
    }

    private fun routeOnOemb(base: String, method: String, rawPath: String, bodyJson: String?): JsonObject? {
        val qIdx = rawPath.indexOf('?')
        val pathOnly = if (qIdx >= 0) rawPath.substring(0, qIdx) else rawPath
        val query = if (qIdx >= 0) rawPath.substring(qIdx + 1) else ""
        val seg = pathOnly.trim('/').split('/').filter { it.isNotEmpty() }
        if (seg.size < 4 || seg[0] != "api" || seg[1] != "users") return null

        val res = seg[3]
        val sub = if (seg.size >= 5) dec(seg[4]) else null

        if (savedCookie().isEmpty()) {
            authRequired = true
            return null
        }

        return when (res) {
            "profile" -> okObj()
            "notes" -> handleNotes(base, method, sub, bodyJson)
            "calendar" -> handleCalendar(base, method, sub, bodyJson)
            "planner" -> handlePlanner(base, method, sub, query, bodyJson)
            "config", "lock_state", "device_info", "auth_request", "tregua_request", "focus_plans" ->
                handleState(base, method, res, sub, bodyJson)
            else -> null
        }
    }

    private fun fetchNotesSynced(base: String): JsonObject? {
        val r = httpRaw(base, "GET", "/api/notes/sync", ifNoneMatch = notesEtag)
        if (r.code == 401) return null
        if (r.code == 304) return notesCacheJson
        if (r.code !in 200..299) return null
        val obj = parseObj(r.body) ?: return null
        val arr = obj.getAsJsonArray("notes") ?: JsonArray()
        val mapped = JsonArray()
        noteFolderMap.clear()
        for (el in arr) {
            if (!el.isJsonObject) continue
            val n = el.asJsonObject
            val id = n.get("id")?.takeIf { !it.isJsonNull }?.asString ?: continue
            val folderId = n.get("folderId")?.takeIf { !it.isJsonNull }?.asString ?: id
            noteFolderMap[id] = folderId
            val imgUrl = n.get("imageUrl")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            mapped.add(JsonObject().apply {
                addProperty("id", id)
                addProperty("title", n.get("title")?.takeIf { !it.isJsonNull }?.asString.orEmpty())
                addProperty("content", n.get("content")?.takeIf { !it.isJsonNull }?.asString.orEmpty())
                addProperty("image", if (imgUrl.isNotEmpty()) "$base$imgUrl" else "")
                addProperty("category", n.get("category")?.takeIf { !it.isJsonNull }?.asString ?: "general")
                addProperty("timestamp", n.get("timestamp")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L)
                addProperty("deviceSource", n.get("deviceSource")?.takeIf { !it.isJsonNull }?.asString ?: "oemb")
                val pd = n.get("plannedDates")
                if (pd != null && pd.isJsonArray) add("plannedDates", pd)
            })
        }
        val out = JsonObject().apply { add("notes", mapped) }
        if (r.etag.isNotEmpty()) notesEtag = r.etag
        notesCacheJson = out
        return out
    }

    private fun handleNotes(base: String, method: String, sub: String?, bodyJson: String?): JsonObject? {
        if (sub == null && method == "GET") return fetchNotesSynced(base)
        if (sub != null && method == "PUT") {
            val p = parseObj(bodyJson.orEmpty()) ?: JsonObject()
            if (noteFolderMap.isEmpty()) fetchNotesSynced(base)
            val existingFolder = noteFolderMap[sub]
            val rawTitle = p.get("title")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            val content = p.get("content")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            val fallbackTitle = rawTitle.ifBlank { content.lineSequence().firstOrNull()?.take(60) ?: sub }
            val payload = JsonObject().apply {
                if (!existingFolder.isNullOrEmpty()) addProperty("id", existingFolder)
                addProperty("noteId", sub)
                addProperty("title", existingFolder ?: fallbackTitle)
                addProperty("rawTitle", rawTitle)
                addProperty("content", content)
                addProperty("category", p.get("category")?.takeIf { !it.isJsonNull }?.asString ?: "general")
                addProperty("deviceSource", p.get("deviceSource")?.takeIf { !it.isJsonNull }?.asString ?: "android")
                p.get("timestamp")?.takeIf { it.isJsonPrimitive }?.asLong?.let { addProperty("timestamp", it) }
                p.get("plannedDates")?.takeIf { it.isJsonArray }?.let { add("plannedDates", it) }
            }
            val r = httpRaw(base, "POST", "/api/notes/save", gson.toJson(payload).toByteArray(Charsets.UTF_8))
            if (r.code !in 200..299) return null
            val savedFolder = parseObj(r.body)?.getAsJsonObject("note")?.get("id")?.takeIf { !it.isJsonNull }?.asString
            if (!savedFolder.isNullOrEmpty()) {
                noteFolderMap[sub] = savedFolder
                val img = p.get("image")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                if (img.startsWith("data:image/")) uploadNoteDataUrl(base, savedFolder, img)
            }
            notesEtag = ""
            return okObj().apply { addProperty("id", sub) }
        }
        if (sub != null && method == "DELETE") {
            if (noteFolderMap.isEmpty()) fetchNotesSynced(base)
            val folderId = noteFolderMap.remove(sub) ?: sub
            val r = httpRaw(base, "DELETE", "/api/notes/delete?id=${enc(folderId)}")
            notesEtag = ""
            return if (r.code in 200..299) okObj() else null
        }
        return null
    }

    private fun uploadNoteDataUrl(base: String, folderId: String, dataUrl: String) {
        val m = Regex("^data:image/(jpeg|jpg|png|webp);base64,([\\s\\S]+)$").find(dataUrl.trim()) ?: return
        val ext = if (m.groupValues[1] == "jpeg") "jpg" else m.groupValues[1]
        val mime = "image/${if (ext == "jpg") "jpeg" else ext}"
        val bytes = try {
            Base64.decode(m.groupValues[2].replace(Regex("\\s+"), ""), Base64.DEFAULT)
        } catch (_: Exception) {
            return
        }
        val up = httpRaw(
            base,
            "POST",
            "/api/notes/upload?id=${enc(folderId)}&name=imagen-1.$ext",
            bytes,
            contentType = mime,
            timeoutMs = 15_000
        )
        if (up.code !in 200..299) return
        val fname = parseObj(up.body)?.get("filename")?.takeIf { !it.isJsonNull }?.asString ?: return
        val meta = JsonObject().apply {
            addProperty("folderId", folderId)
            addProperty("imageFile", fname)
        }
        httpRaw(base, "POST", "/api/notes/meta", gson.toJson(meta).toByteArray(Charsets.UTF_8))
    }

    private fun handleCalendar(base: String, method: String, sub: String?, bodyJson: String?): JsonObject? {
        if (sub == null && method == "GET") {
            val r = httpRaw(base, "GET", "/api/ap/calendar", ifNoneMatch = calEtag)
            if (r.code == 401) return null
            if (r.code == 304) return calCacheJson
            if (r.code !in 200..299) return null
            val obj = parseObj(r.body) ?: return null
            if (r.etag.isNotEmpty()) calEtag = r.etag
            calCacheJson = obj
            return obj
        }
        if (sub != null && method == "PUT") {
            val task = parseObj(bodyJson.orEmpty()) ?: JsonObject()
            if (!task.has("id") || task.get("id").isJsonNull) task.addProperty("id", sub)
            val body = JsonObject().apply { add("task", task) }
            val r = httpRaw(base, "POST", "/api/ap/calendar", gson.toJson(body).toByteArray(Charsets.UTF_8))
            calEtag = ""
            return if (r.code in 200..299) okObj() else null
        }
        if (sub != null && method == "DELETE") {
            val r = httpRaw(base, "DELETE", "/api/ap/calendar?id=${enc(sub)}")
            calEtag = ""
            return if (r.code in 200..299) okObj() else null
        }
        return null
    }

    private fun handlePlanner(base: String, method: String, sub: String?, query: String, bodyJson: String?): JsonObject? {
        if (sub == null && method == "GET" && query.startsWith("dates=")) {
            val r = httpRaw(base, "GET", "/api/ap/planner?$query")
            return if (r.code in 200..299) parseObj(r.body) else null
        }
        if (sub != null && Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(sub)) {
            if (method == "GET") {
                val cached = plannerDayCache[sub]
                val ifNone = if (cached != null) plannerEtag else ""
                val r = httpRaw(base, "GET", "/api/ap/planner?date=$sub", ifNoneMatch = ifNone)
                if (r.code == 401) return null
                if (r.code == 304) return cached
                if (r.code !in 200..299) return null
                val obj = parseObj(r.body) ?: return null
                if (r.etag.isNotEmpty() && r.etag != plannerEtag) {
                    plannerEtag = r.etag
                    plannerDayCache.clear()
                }
                plannerDayCache[sub] = obj
                return obj
            }
            if (method == "PUT") {
                val p = parseObj(bodyJson.orEmpty()) ?: JsonObject()
                val req = JsonObject().apply {
                    addProperty("date", sub)
                    if (p.has("lockMode")) add("lockMode", p.get("lockMode"))
                    if (p.has("widgets")) add("widgets", p.get("widgets"))
                }
                val r = httpRaw(base, "POST", "/api/ap/planner", gson.toJson(req).toByteArray(Charsets.UTF_8))
                if (r.code !in 200..299) return null
                plannerEtag = ""
                plannerDayCache.remove(sub)
                val out = parseObj(r.body) ?: okObj()
                // LockManager.savePlannerBlocks espera "success": true (no solo "ok": true)
                out.addProperty("success", true)
                return out
            }
        }
        return null
    }

    private fun fetchState(base: String, forceFresh: Boolean): JsonObject? {
        synchronized(stateLock) {
            val now = System.currentTimeMillis()
            if (!forceFresh && stateCache != null && (now - stateFetchedAt) < STATE_CACHE_MS) {
                return stateCache
            }
            val r = httpRaw(base, "GET", "/api/ap/state", ifNoneMatch = if (forceFresh) "" else stateEtag)
            if (r.code == 401) return null
            if (r.code == 304 && stateCache != null) {
                stateFetchedAt = now
                return stateCache
            }
            if (r.code !in 200..299) return null
            val st = parseObj(r.body)?.getAsJsonObject("state") ?: JsonObject()
            stateEtag = r.etag
            stateCache = st
            stateFetchedAt = now
            return st
        }
    }

    private fun handleState(base: String, method: String, section: String, sub: String?, bodyJson: String?): JsonObject? {
        val state = fetchState(base, forceFresh = method != "GET") ?: return null
        val curSection = state.get(section)?.takeIf { it.isJsonObject }?.asJsonObject?.deepCopy() ?: JsonObject()

        if (method == "GET") {
            if (sub == null) return curSection
            val v = curSection.get(sub)
            return if (v != null && v.isJsonObject) v.asJsonObject else JsonObject().apply {
                if (v != null && !v.isJsonNull) add("value", v)
            }
        }

        if (method == "PUT" || method == "POST") {
            val incoming = if (!bodyJson.isNullOrBlank()) {
                runCatching { gson.fromJson(bodyJson, JsonElement::class.java) }.getOrNull()
            } else null

            val nextSection: JsonObject = if (sub != null) {
                val valToStore: JsonElement? = if (section == "config" && incoming != null && incoming.isJsonObject && incoming.asJsonObject.has("value") && incoming.asJsonObject.size() == 1) {
                    incoming.asJsonObject.get("value")
                } else incoming
                if (valToStore != null && !valToStore.isJsonNull) curSection.add(sub, valToStore)
                else curSection.remove(sub)
                curSection
            } else if (section == "device_info" && incoming != null && incoming.isJsonObject) {
                // Preserva extension_last_ping y challenge_code escritos por la extensión Chrome
                incoming.asJsonObject.entrySet().forEach { (k, v) -> curSection.add(k, v) }
                curSection
            } else if (incoming != null && incoming.isJsonObject) {
                incoming.asJsonObject
            } else curSection

            val payload = JsonObject().apply { add(section, nextSection) }
            val r = httpRaw(base, "POST", "/api/ap/state", gson.toJson(payload).toByteArray(Charsets.UTF_8))
            if (r.code !in 200..299) return null
            synchronized(stateLock) {
                stateEtag = ""
                stateCache?.add(section, nextSection)
                stateFetchedAt = 0L
            }
            return okObj()
        }

        if (method == "DELETE") {
            val nextSection = if (sub != null) {
                curSection.remove(sub)
                curSection
            } else JsonObject()
            val payload = JsonObject().apply { add(section, nextSection) }
            val r = httpRaw(base, "POST", "/api/ap/state", gson.toJson(payload).toByteArray(Charsets.UTF_8))
            if (r.code !in 200..299) return null
            synchronized(stateLock) {
                stateEtag = ""
                stateCache?.add(section, nextSection)
                stateFetchedAt = 0L
            }
            return okObj()
        }

        return null
    }
}
