package com.antiprocrastinacion.lock

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Cliente REST del backend Neon (reemplaza Firebase RTDB + Auth).
 * Todas las llamadas son síncronas y DEBEN ejecutarse fuera del hilo principal
 * (Dispatchers.IO). Mismos payloads que la extensión Chrome (api.ts).
 */
object NeonApi {
    const val BASE_URL =
        "https://br-floral-moon-aehdhdsb-api.compute.c-2.us-east-2.aws.neon.tech"

    private val gson = Gson()

    private fun request(method: String, path: String, body: String? = null): String? {
        if (!SyncGuard.isNetworkAllowed()) {
            return null
        }
        // Prioridad automática: OEMB Cloud local -> Tailscale -> Neon (solo si ninguno responde)
        val oemb = OembClient.tryRoute(method, path, body)
        if (oemb.handled) {
            return oemb.body
        }
        val conn = URL(BASE_URL + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 8000
            conn.readTimeout = 10000
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { os ->
                    os.write(body.toByteArray(Charsets.UTF_8))
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let {
                try {
                    BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
                } catch (_: Exception) {
                    ""
                }
            } ?: ""
            if (code !in 200..299) {
                throw RuntimeException("HTTP $code $method $path: $text")
            }
            return text.ifBlank { null }
        } catch (e: Exception) {
            Log.e("NEON", "$method $path -> ${e.message}")
            throw e
        } finally {
            conn.disconnect()
        }
    }

    fun get(path: String): JsonObject? = runCatching {
        val txt = request("GET", path) ?: return@runCatching null
        gson.fromJson(txt, JsonObject::class.java)
    }.getOrNull()

    fun put(path: String, payload: Any): JsonObject? = runCatching {
        val txt = request("PUT", path, gson.toJson(payload)) ?: return@runCatching null
        gson.fromJson(txt, JsonObject::class.java)
    }.getOrNull()

    fun delete(path: String): Boolean = runCatching {
        request("DELETE", path) != null
    }.getOrDefault(false)

    fun post(path: String, payload: Any? = null): JsonObject? = runCatching {
        val txt = request("POST", path, if (payload != null) gson.toJson(payload) else null) ?: return@runCatching null
        gson.fromJson(txt, JsonObject::class.java)
    }.getOrNull()

    // ---------------------------------------------------------------- helpers
    fun safeStr(obj: JsonElement?, def: String = ""): String =
        if (obj != null && !obj.isJsonNull) obj.asString else def

    fun safeLong(obj: JsonElement?, def: Long = 0L): Long =
        if (obj != null && !obj.isJsonNull && obj.isJsonPrimitive) obj.asLong else def

    fun safeBool(obj: JsonElement?, def: Boolean = false): Boolean =
        if (obj != null && !obj.isJsonNull && obj.isJsonPrimitive && (obj.asJsonPrimitive.isBoolean)) obj.asBoolean else def

    fun encode(s: String): String = URLEncoder.encode(s, "UTF-8")

    fun jsonArray(input: Any?): JsonElement =
        if (input != null) gson.toJsonTree(input) else gson.toJsonTree(emptyList<Any>())

    /** URL base para un usuario (target key). */
    fun userBase(key: String): String = "/api/users/$key"
}