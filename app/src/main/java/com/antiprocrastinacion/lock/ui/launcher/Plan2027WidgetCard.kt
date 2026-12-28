package com.antiprocrastinacion.lock.ui.launcher

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.SyncGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale
import kotlin.math.ceil

private val W27_BG = Color(0xFF0B0E11)
private val W27_BORDER = Color(0xFF1F2830)
private val W27_TEXT = Color(0xFFEEF2F0)
private val W27_MUTED = Color(0xFF93A59E)
private val W27_OFF = Color(0xFF1C242B)
private val W27_MINT = Color(0xFF4ED9A6)
private val W27_MINT_DARK = Color(0xFF062117)
private val W27_MINT_CHIP = Color(0xFF17382D)
private val W27_DOT = Color(0xFFFFD166)

private val W27_TAGS = listOf("Entreno", "Lectura", "Estudio", "Ahorro")
private val W27_MONTHS = listOf("Ene", "Feb", "Mar", "Abr", "May", "Jun", "Jul", "Ago", "Sep", "Oct", "Nov", "Dic")
private val W27_MONTHS_FULL = listOf("Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre")

/**
 * Widget interno «Planificador 2027» sincronizado con OEMB Cloud (/api/plan2027/checkins):
 * 365 días (lunes->domingo), nave plataforma->luna según días hechos, cuenta atrás antes
 * del 1 de enero de 2027, botones Hecho/Deshacer/+ (Entreno, Lectura, Estudio, Ahorro)
 * y modo compacto (solo mes actual, contador y «Hecho»).
 */
@Composable
fun Plan2027WidgetCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("anti_procrastinacion_prefs", Context.MODE_PRIVATE) }

    var daysJson by remember { mutableStateOf(prefs.getString("plan2027_checkins_json", "{}") ?: "{}") }
    var compact by remember { mutableStateOf(prefs.getBoolean("plan2027_compact", false)) }
    var plusOpen by remember { mutableStateOf(false) }

    val daysObj = remember(daysJson) {
        try { JSONObject(daysJson) } catch (_: Exception) { JSONObject() }
    }
    val today = remember { w27TodayKey() }
    val daysUntil = remember { w27DaysUntil2027() }
    val doneCount = remember(daysObj) { w27CountDone(daysObj) }
    val todayObj = daysObj.optJSONObject(today)
    val todayDone = todayObj?.optBoolean("done", false) == true
    val todayTags = remember(todayObj) {
        val arr = todayObj?.optJSONArray("tags") ?: return@remember emptyList<String>()
        (0 until arr.length()).map { arr.optString(it) }
    }

    // Sincronizar al montar desde OEMB Cloud
    LaunchedEffect(Unit) {
        if (!SyncGuard.isNetworkAllowed(context)) return@LaunchedEffect
        val cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "") ?: ""
        val base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
        if (cookie.isEmpty()) return@LaunchedEffect
        val remote = withContext(Dispatchers.IO) { w27FetchCheckins(base, cookie) }
        if (remote != null) {
            daysJson = remote
            prefs.edit().putString("plan2027_checkins_json", remote).apply()
        }
    }

    fun mutate(done: Boolean?, toggleTag: String?) {
        val next = w27MutateLocal(daysObj, today, done, toggleTag)
        val raw = next.toString()
        daysJson = raw
        prefs.edit().putString("plan2027_checkins_json", raw).apply()
        val cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "") ?: ""
        val base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
        if (cookie.isNotEmpty() && SyncGuard.isNetworkAllowed(context)) {
            scope.launch(Dispatchers.IO) {
                val synced = w27PostCheckin(base, cookie, today, done, toggleTag)
                if (synced != null) {
                    withContext(Dispatchers.Main) {
                        daysJson = synced
                        prefs.edit().putString("plan2027_checkins_json", synced).apply()
                    }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(W27_BG)
            .border(1.dp, W27_BORDER, RoundedCornerShape(22.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Cabecera
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = if (compact) {
                    val m = if (today.startsWith("2027-")) today.substring(5, 7).toIntOrNull()?.minus(1)?.coerceIn(0, 11) ?: 0 else 0
                    "${W27_MONTHS_FULL[m]} 2027"
                } else "Planificador 2027",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = W27_TEXT,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (daysUntil > 0) "Faltan $daysUntil d" + if (todayDone) " · Hoy ✓" else "" else "$doneCount / 365",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (daysUntil > 0) W27_MUTED else W27_MINT
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (compact) "Año" else "Mes",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = W27_MUTED,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(W27_OFF)
                    .clickable {
                        compact = !compact
                        if (compact) plusOpen = false
                        prefs.edit().putBoolean("plan2027_compact", compact).apply()
                    }
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }

        // Nave desde plataforma a la luna con 12 marcas mensuales
        Canvas(modifier = Modifier.fillMaxWidth().height(26.dp)) {
            val y = size.height / 2f
            val x0 = 8.dp.toPx()
            val padX = x0 + 10.dp.toPx()
            val moonX = size.width - 14.dp.toPx()
            val prog = (doneCount / 365f).coerceIn(0f, 1f)
            val rx = padX + (moonX - padX) * prog

            drawLine(Color(0xFF232E36), Offset(padX, y), Offset(moonX, y), strokeWidth = 2.5.dp.toPx())
            if (prog > 0f) drawLine(W27_MINT, Offset(padX, y), Offset(rx, y), strokeWidth = 3.dp.toPx())
            for (i in 0..12) {
                val tx = padX + (moonX - padX) * (i / 12f)
                drawLine(
                    color = if (tx <= rx) W27_MINT else Color(0xFF394A54),
                    start = Offset(tx, y - 4.dp.toPx()),
                    end = Offset(tx, y + 4.dp.toPx()),
                    strokeWidth = 1.5.dp.toPx()
                )
            }
            // Plataforma
            drawRect(Color(0xFF7B8E87), Offset(x0 - 4.dp.toPx(), y - 5.dp.toPx()), Size(6.dp.toPx(), 12.dp.toPx()))
            drawRect(Color(0xFF7B8E87), Offset(x0 - 6.dp.toPx(), y + 5.dp.toPx()), Size(10.dp.toPx(), 2.5.dp.toPx()))
            // Luna
            drawCircle(Color(0xFFE7ECEA), radius = 8.dp.toPx(), center = Offset(moonX + 3.dp.toPx(), y))
            drawCircle(Color(0xFFB5C0BC), radius = 1.8.dp.toPx(), center = Offset(moonX + 1.dp.toPx(), y - 2.dp.toPx()))
            drawCircle(Color(0xFFB5C0BC), radius = 1.4.dp.toPx(), center = Offset(moonX + 5.dp.toPx(), y + 2.dp.toPx()))
            // Cohete
            val bp = Path().apply {
                moveTo(rx - 7.dp.toPx(), y - 4.dp.toPx())
                lineTo(rx + 3.dp.toPx(), y - 4.dp.toPx())
                lineTo(rx + 9.dp.toPx(), y)
                lineTo(rx + 3.dp.toPx(), y + 4.dp.toPx())
                lineTo(rx - 7.dp.toPx(), y + 4.dp.toPx())
                close()
            }
            drawPath(bp, color = W27_TEXT)
            drawRect(W27_MINT, Offset(rx - 7.dp.toPx(), y - 6.dp.toPx()), Size(4.dp.toPx(), 2.dp.toPx()))
            drawRect(W27_MINT, Offset(rx - 7.dp.toPx(), y + 4.dp.toPx()), Size(4.dp.toPx(), 2.dp.toPx()))
            drawCircle(W27_BG, radius = 1.6.dp.toPx(), center = Offset(rx + 0.5.dp.toPx(), y))
        }

        if (!compact && todayTags.isNotEmpty()) {
            Text("Hoy: ${todayTags.joinToString(" · ")}", fontSize = 11.sp, color = W27_MINT, fontWeight = FontWeight.Medium)
        }

        // Cuadrícula: 12 meses (365 días lunes->domingo) o solo mes actual en compacto
        if (compact) {
            val m = if (today.startsWith("2027-")) today.substring(5, 7).toIntOrNull()?.minus(1)?.coerceIn(0, 11) ?: 0 else 0
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                listOf("L", "M", "X", "J", "V", "S", "D").forEach { Text(it, fontSize = 10.sp, color = W27_MUTED) }
            }
            MonthGridCanvas(monthIndex = m, daysObj = daysObj, today = today, heightDp = 120)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in 0 until 3) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (col in 0 until 4) {
                            val m = row * 4 + col
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(W27_MONTHS[m], fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = W27_MUTED)
                                MonthGridCanvas(monthIndex = m, daysObj = daysObj, today = today, heightDp = 44)
                            }
                        }
                    }
                }
            }
        }

        // Opciones rápidas de «+» (Entreno, Lectura, Estudio, Ahorro)
        if (!compact && plusOpen) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                W27_TAGS.forEach { tag ->
                    val on = tag in todayTags
                    Text(
                        text = tag,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (on) W27_MINT else W27_TEXT,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (on) W27_MINT_CHIP else W27_OFF)
                            .border(1.dp, if (on) W27_MINT else W27_BORDER, RoundedCornerShape(999.dp))
                            .clickable { mutate(null, tag) }
                            .padding(vertical = 6.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }

        // Botones Hecho / Deshacer / +
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(W27_MINT)
                    .clickable { mutate(true, null) },
                contentAlignment = Alignment.Center
            ) {
                Text(if (todayDone) "Hecho ✓" else "Hecho", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = W27_MINT_DARK)
            }
            if (!compact) {
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(W27_OFF)
                        .border(1.dp, W27_BORDER, RoundedCornerShape(999.dp))
                        .clickable { mutate(false, null) }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Deshacer", fontSize = 11.5.sp, color = W27_TEXT)
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(W27_OFF)
                        .border(1.dp, W27_BORDER, RoundedCornerShape(999.dp))
                        .clickable { plusOpen = !plusOpen },
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (plusOpen) "×" else "+", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = W27_TEXT)
                }
            }
        }
    }
}

@Composable
private fun MonthGridCanvas(monthIndex: Int, daysObj: JSONObject, today: String, heightDp: Int) {
    Canvas(modifier = Modifier.fillMaxWidth().height(heightDp.dp)) {
        val cal = Calendar.getInstance().apply { set(2027, monthIndex, 1) }
        val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val firstMon = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7
        val gap = if (heightDp > 80) 4.dp.toPx() else 2.dp.toPx()
        val sqW = (size.width - gap * 6f) / 7f
        val sqH = (size.height - gap * 5f) / 6f
        val sq = minOf(sqW, sqH)
        val startX = (size.width - (sq * 7f + gap * 6f)) / 2f
        val rad = CornerRadius(if (heightDp > 80) 4.dp.toPx() else 2.dp.toPx())

        for (d in 1..daysInMonth) {
            val slot = firstMon + (d - 1)
            val gx = slot % 7
            val gy = slot / 7
            val x = startX + gx * (sq + gap)
            val y = gy * (sq + gap)
            val key = String.format(Locale.US, "2027-%02d-%02d", monthIndex + 1, d)
            val info = daysObj.optJSONObject(key)
            val done = info?.optBoolean("done", false) == true
            val hasTags = (info?.optJSONArray("tags")?.length() ?: 0) > 0
            drawRoundRect(color = if (done) W27_MINT else W27_OFF, topLeft = Offset(x, y), size = Size(sq, sq), cornerRadius = rad)
            if (hasTags) drawCircle(W27_DOT, radius = (sq * 0.16f).coerceAtLeast(1.5f), center = Offset(x + sq - sq * 0.22f, y + sq * 0.22f))
            if (key == today) drawRoundRect(color = W27_TEXT, topLeft = Offset(x, y), size = Size(sq, sq), cornerRadius = rad, style = Stroke(width = 1.6.dp.toPx()))
        }
    }
}

private fun w27TodayKey(): String {
    val c = Calendar.getInstance()
    return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
}

private fun w27DaysUntil2027(): Int {
    val now = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
    val target = Calendar.getInstance().apply { set(2027, Calendar.JANUARY, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0) }
    val diff = target.timeInMillis - now.timeInMillis
    return if (diff > 0) ceil(diff / 86_400_000.0).toInt() else 0
}

private fun w27CountDone(days: JSONObject): Int {
    var cnt = 0
    val it = days.keys()
    while (it.hasNext()) {
        val k = it.next()
        if (k.startsWith("2027-") && days.optJSONObject(k)?.optBoolean("done", false) == true) cnt++
    }
    return cnt
}

private fun w27MutateLocal(days: JSONObject, date: String, done: Boolean?, toggleTag: String?): JSONObject {
    val copy = try { JSONObject(days.toString()) } catch (_: Exception) { JSONObject() }
    val cur = copy.optJSONObject(date)
    var d = cur?.optBoolean("done", false) == true
    val tags = mutableListOf<String>()
    cur?.optJSONArray("tags")?.let { arr -> for (i in 0 until arr.length()) tags.add(arr.optString(i)) }
    if (done != null) d = done
    if (toggleTag != null) {
        if (!tags.remove(toggleTag)) tags.add(toggleTag)
    }
    if (!d && tags.isEmpty()) copy.remove(date)
    else copy.put(date, JSONObject().put("done", d).put("tags", JSONArray(tags)))
    return copy
}

private fun w27FetchCheckins(base: String, cookie: String): String? = try {
    val conn = (URL("$base/api/plan2027/checkins").openConnection() as HttpURLConnection).apply {
        connectTimeout = 4000; readTimeout = 6000
        setRequestProperty("Cookie", cookie)
    }
    val out = if (conn.responseCode == 200) {
        JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONObject("days")?.toString()
    } else null
    conn.disconnect()
    out
} catch (_: Exception) { null }

private fun w27PostCheckin(base: String, cookie: String, date: String, done: Boolean?, toggleTag: String?): String? = try {
    val payload = JSONObject().put("date", date).apply {
        if (done != null) put("done", done)
        if (toggleTag != null) put("toggleTag", toggleTag)
    }
    val conn = (URL("$base/api/plan2027/checkins").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"; doOutput = true
        connectTimeout = 4000; readTimeout = 6000
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty("Cookie", cookie)
    }
    conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
    val out = if (conn.responseCode == 200) {
        JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONObject("days")?.toString()
    } else null
    conn.disconnect()
    out
} catch (_: Exception) { null }
