package com.antiprocrastinacion.lock.ui.launcher

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.LockManager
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
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot

private data class P27Goal(
    val id: String,
    val title: String,
    val unit: String,
    val color: Color,
    val startValue: Double,
    val goalValue: Double,
    val currentValue: Double,
    val progress: Float
)

private val SPACE_BG = Color(0xFF080D16)
private val SPACE_BORDER = Color(0xFF1F2B3B)
private val SPACE_TEXT = Color(0xFFF1F5F9)
private val SPACE_MUTED = Color(0xFF94A3B8)
private val SPACE_CHIP = Color(0xFF141E2C)
private val SPACE_MINT = Color(0xFF4ED9A6)
private val SPACE_MONTHS = listOf("Ene", "Feb", "Mar", "Abr", "May", "Jun", "Jul", "Ago", "Sep", "Oct", "Nov", "Dic")
private val SPACE_COLORS = listOf("#5CB8D1", "#A78BFA", "#7DD3FC", "#E07A8C", "#33ECAB", "#F4A261")
private val SPACE_STARS = arrayOf(
    floatArrayOf(48f, 30f, 2.0f), floatArrayOf(95f, 64f, 1.5f), floatArrayOf(142f, 26f, 2.3f), floatArrayOf(198f, 54f, 1.5f),
    floatArrayOf(244f, 24f, 2.5f), floatArrayOf(288f, 76f, 1.4f), floatArrayOf(332f, 38f, 2.1f), floatArrayOf(386f, 22f, 1.5f),
    floatArrayOf(428f, 68f, 1.9f), floatArrayOf(472f, 30f, 2.2f), floatArrayOf(522f, 58f, 1.4f), floatArrayOf(568f, 26f, 1.7f),
    floatArrayOf(614f, 48f, 2.1f), floatArrayOf(664f, 28f, 1.5f), floatArrayOf(718f, 70f, 2.0f), floatArrayOf(762f, 34f, 2.4f),
    floatArrayOf(812f, 24f, 1.4f), floatArrayOf(844f, 94f, 1.8f), floatArrayOf(928f, 142f, 2.0f), floatArrayOf(962f, 174f, 1.5f),
    floatArrayOf(320f, 130f, 1.5f), floatArrayOf(398f, 148f, 1.7f), floatArrayOf(464f, 166f, 2.1f), floatArrayOf(548f, 156f, 1.4f),
    floatArrayOf(618f, 142f, 1.9f), floatArrayOf(694f, 170f, 1.6f), floatArrayOf(752f, 138f, 2.2f), floatArrayOf(824f, 160f, 1.4f),
    floatArrayOf(252f, 114f, 1.7f), floatArrayOf(496f, 108f, 1.3f)
)

/**
 * Widget espacial «Despegue 2027» (misma estética Tierra -> Luna que SpaceStageView en OEMB Cloud):
 * - Muestra todas tus metas como cohetes en órbita (o filtra 1, 2, 3 o todas).
 * - Permite registrar resultados reales (+ Resultado) y crear planes (+ Plan) directo en /api/planner.
 * - Modo Compacto / Completo configurable y guardado en prefs.
 */
@Composable
fun Plan2027WidgetCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("anti_procrastinacion_prefs", Context.MODE_PRIVATE) }

    var planRaw by remember { mutableStateOf(prefs.getString("plan2027_raw_json", "{}") ?: "{}") }
    var hiddenRaw by remember { mutableStateOf(prefs.getString("plan2027_hidden_goals", "[]") ?: "[]") }
    var compact by remember { mutableStateOf(prefs.getBoolean("plan2027_space_compact", false)) }
    var showLogDlg by remember { mutableStateOf(false) }
    var showPlanDlg by remember { mutableStateOf(false) }
    var syncMsg by remember { mutableStateOf("") }

    val allGoals = remember(planRaw) { parseP27Goals(planRaw) }
    val hiddenIds = remember(hiddenRaw) {
        val s = mutableSetOf<String>()
        try {
            val a = JSONArray(hiddenRaw)
            for (i in 0 until a.length()) s.add(a.optString(i))
        } catch (_: Exception) {}
        s
    }
    val visibleGoals = remember(allGoals, hiddenIds) {
        val v = allGoals.filterNot { it.id in hiddenIds }
        v.ifEmpty { allGoals.take(1) }
    }
    val daysLeft = remember { p27DaysUntil2027() }
    val avgPct = remember(visibleGoals) {
        if (visibleGoals.isEmpty()) 0 else Math.round((visibleGoals.sumOf { it.progress.toDouble() } / visibleGoals.size) * 100).toInt()
    }

    fun refreshFromServer() {
        if (!SyncGuard.isNetworkAllowed(context)) return
        val cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "") ?: ""
        val base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
        if (cookie.isEmpty()) return
        scope.launch {
            val fresh = withContext(Dispatchers.IO) { fetchP27Plan(base, cookie) }
            if (fresh != null) {
                planRaw = fresh
                prefs.edit().putString("plan2027_raw_json", fresh).apply()
            }
        }
    }

    val p27Version by LockManager.plan2027Version.collectAsState()
    LaunchedEffect(p27Version) { refreshFromServer() }

    fun toggleGoal(id: String) {
        val next = hiddenIds.toMutableSet()
        if (id in next) next.remove(id)
        else if (next.size < allGoals.size - 1) next.add(id)
        val raw = JSONArray(next.toList()).toString()
        hiddenRaw = raw
        prefs.edit().putString("plan2027_hidden_goals", raw).apply()
    }

    fun saveAllVisible() {
        hiddenRaw = "[]"
        prefs.edit().putString("plan2027_hidden_goals", "[]").apply()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(SPACE_BG)
            .border(1.dp, SPACE_BORDER, RoundedCornerShape(22.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Cabecera
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (daysLeft > 0) "Faltan $daysLeft días para el despegue" else "Despegue 2027",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = SPACE_TEXT,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (syncMsg.isNotBlank()) syncMsg else "${visibleGoals.size}/${allGoals.size.coerceAtLeast(visibleGoals.size)} navecitas · $avgPct%",
                    fontSize = 10.5.sp,
                    color = SPACE_MUTED
                )
            }
            Text(
                text = if (compact) "Expandir" else "Compacto",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = SPACE_MUTED,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(SPACE_CHIP)
                    .border(1.dp, SPACE_BORDER, RoundedCornerShape(999.dp))
                    .clickable {
                        compact = !compact
                        prefs.edit().putBoolean("plan2027_space_compact", compact).apply()
                    }
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            )
        }

        // Escenario espacial Tierra -> Luna: al tocar abre OEMB Cloud directo en Despegue 2027
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (compact) 118.dp else 148.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable {
                    val pm = context.packageManager
                    val pkg = listOf("com.oemb.cloud.debug", "com.oemb.cloud").firstOrNull {
                        try { pm.getPackageInfo(it, 0); true } catch (_: Exception) { false }
                    }
                    if (pkg != null) {
                        try {
                            val i = android.content.Intent().apply {
                                setClassName(pkg, "com.oemb.cloud.MainActivity")
                                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                putExtra("open_tab", 3)
                            }
                            context.startActivity(i)
                        } catch (_: Exception) {
                            refreshFromServer()
                        }
                    } else {
                        refreshFromServer()
                    }
                }
        ) {
            SpaceStageCanvas(goals = visibleGoals, compact = compact, modifier = Modifier.fillMaxSize())
        }

        // Selector de navecitas (ver 1, 2, 3 o todas)
        if (!compact && allGoals.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val allShown = hiddenIds.isEmpty()
                Text(
                    text = "Todas (${allGoals.size})",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (allShown) Color(0xFF062117) else SPACE_TEXT,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (allShown) SPACE_MINT else SPACE_CHIP)
                        .border(1.dp, if (allShown) SPACE_MINT else SPACE_BORDER, RoundedCornerShape(999.dp))
                        .clickable { saveAllVisible() }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
                allGoals.forEach { g ->
                    val on = g.id !in hiddenIds
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (on) g.color.copy(alpha = 0.20f) else SPACE_CHIP)
                            .border(1.dp, if (on) g.color else SPACE_BORDER, RoundedCornerShape(999.dp))
                            .clickable { toggleGoal(g.id) }
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(if (on) g.color else SPACE_MUTED.copy(alpha = 0.4f)))
                        Text(
                            text = if (g.title.length > 16) g.title.take(15) + "…" else g.title,
                            fontSize = 10.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (on) SPACE_TEXT else SPACE_MUTED,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Acciones rápidas directas desde el widget
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(33.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(SPACE_MINT)
                    .clickable { if (allGoals.isNotEmpty()) showLogDlg = true else refreshFromServer() },
                contentAlignment = Alignment.Center
            ) {
                Text("+ Resultado", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF062117))
            }
            if (!compact) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(33.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(SPACE_CHIP)
                        .border(1.dp, SPACE_BORDER, RoundedCornerShape(999.dp))
                        .clickable { if (allGoals.isNotEmpty()) showPlanDlg = true else refreshFromServer() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("+ Plan / Tarea", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = SPACE_TEXT)
                }
            }
        }
    }

    if (showLogDlg && allGoals.isNotEmpty()) {
        QuickGoalActionDialog(
            title = "Registrar resultado",
            goals = allGoals,
            isPlan = false,
            onDismiss = { showLogDlg = false },
            onSubmit = { goalId, textOrNum, note ->
                showLogDlg = false
                val cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "") ?: ""
                val base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
                val v = textOrNum.replace(",", ".").toDoubleOrNull() ?: return@QuickGoalActionDialog
                scope.launch {
                    val updated = withContext(Dispatchers.IO) { appendP27Log(base, cookie, planRaw, goalId, v, note) }
                    if (updated != null) {
                        planRaw = updated
                        prefs.edit().putString("plan2027_raw_json", updated).apply()
                        syncMsg = "Resultado guardado ✓"
                    } else {
                        syncMsg = "No se pudo guardar (revisa Wi-Fi)"
                    }
                }
            }
        )
    }

    if (showPlanDlg && allGoals.isNotEmpty()) {
        QuickGoalActionDialog(
            title = "Nuevo plan / tarea",
            goals = allGoals,
            isPlan = true,
            onDismiss = { showPlanDlg = false },
            onSubmit = { goalId, titleText, note ->
                showPlanDlg = false
                val cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "") ?: ""
                val base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
                if (titleText.isBlank()) return@QuickGoalActionDialog
                scope.launch {
                    val updated = withContext(Dispatchers.IO) { appendP27Plan(base, cookie, planRaw, goalId, titleText, note) }
                    if (updated != null) {
                        planRaw = updated
                        prefs.edit().putString("plan2027_raw_json", updated).apply()
                        syncMsg = "Plan añadido ✓"
                    } else {
                        syncMsg = "No se pudo guardar (revisa Wi-Fi)"
                    }
                }
            }
        )
    }
}

@Composable
private fun QuickGoalActionDialog(
    title: String,
    goals: List<P27Goal>,
    isPlan: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (goalId: String, valueOrTitle: String, note: String) -> Unit
) {
    var selectedId by remember { mutableStateOf(goals.first().id) }
    var primary by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SPACE_BG,
        titleContentColor = SPACE_TEXT,
        textContentColor = SPACE_TEXT,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    goals.forEach { g ->
                        val act = g.id == selectedId
                        Text(
                            text = if (g.title.length > 14) g.title.take(13) + "…" else g.title,
                            fontSize = 11.sp,
                            color = if (act) Color(0xFF062117) else SPACE_TEXT,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (act) g.color else SPACE_CHIP)
                                .clickable { selectedId = g.id }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                OutlinedTextField(
                    value = primary,
                    onValueChange = { primary = it },
                    label = { Text(if (isPlan) "Título de la tarea / plan" else "Nuevo valor acumulado", color = SPACE_MUTED) },
                    keyboardOptions = KeyboardOptions(keyboardType = if (isPlan) KeyboardType.Text else KeyboardType.Decimal),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = SPACE_TEXT, unfocusedTextColor = SPACE_TEXT, focusedBorderColor = SPACE_MINT, unfocusedBorderColor = SPACE_BORDER)
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Nota opcional", color = SPACE_MUTED) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = SPACE_TEXT, unfocusedTextColor = SPACE_TEXT, focusedBorderColor = SPACE_MINT, unfocusedBorderColor = SPACE_BORDER)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(selectedId, primary.trim(), note.trim()) },
                colors = ButtonDefaults.buttonColors(containerColor = SPACE_MINT, contentColor = Color(0xFF062117))
            ) { Text("Guardar", fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar", color = SPACE_MUTED) }
        }
    )
}

@Composable
private fun SpaceStageCanvas(goals: List<P27Goal>, compact: Boolean, modifier: Modifier) {
    // Interpola cada cohete cuando cambia plan.json vía SSE para que se deslice en vivo
    val shownProg = remember { mutableStateMapOf<String, Float>() }
    val progKey = remember(goals) { goals.map { it.id to it.progress } }
    LaunchedEffect(progKey) {
        goals.forEach { g ->
            val target = g.progress.coerceIn(0f, 1f)
            val cur = shownProg[g.id]
            if (cur == null) {
                shownProg[g.id] = target
            } else if (kotlin.math.abs(target - cur) > 0.001f) {
                launch {
                    Animatable(cur).animateTo(
                        targetValue = target,
                        animationSpec = tween(durationMillis = 1400, easing = FastOutSlowInEasing)
                    ) { shownProg[g.id] = value }
                }
            }
        }
    }
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF0B1628), Color(0xFF0A101D), Color(0xFF05080F)),
                start = Offset(0f, h),
                end = Offset(w, 0f)
            )
        )
        val lw = 1000f
        val lh = 248f
        val sc = minOf(w / lw, h / lh)
        val offX = (w - lw * sc) * 0.5f
        val offY = (h - lh * sc) * 0.5f

        val leadCol = goals.firstOrNull()?.color ?: Color(0xFF5CB8D1)
        translate(left = offX, top = offY) {
            scale(scaleX = sc, scaleY = sc, pivot = Offset.Zero) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(leadCol.copy(alpha = 0.22f), Color.Transparent),
                        center = Offset(720f, 80f),
                        radius = 420f
                    ),
                    radius = 420f,
                    center = Offset(720f, 80f)
                )

                // Estrellas
                SPACE_STARS.forEach { s -> drawCircle(Color(0xB8E2E8F0), radius = s[2], center = Offset(s[0], s[1])) }

                // Tierra abajo a la izquierda
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0x7838BDF8), Color.Transparent),
                        center = Offset(84f, 294f),
                        radius = 145f
                    ),
                    radius = 145f, center = Offset(84f, 294f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF3B9AE1), Color(0xFF1D5B96), Color(0xFF0D2949)),
                        center = Offset(64f, 246f),
                        radius = 130f
                    ),
                    radius = 114f, center = Offset(84f, 294f)
                )
                drawOval(Color(0xB82A9D8F), topLeft = Offset(22f, 212f), size = Size(70f, 30f))
                drawOval(Color(0xB82A9D8F), topLeft = Offset(96f, 190f), size = Size(56f, 26f))

                // Plataforma de despegue
                translate(left = 115f, top = 186f) {
                    rotate(12f, pivot = Offset.Zero) {
                        drawRoundRect(Color(0xFF94A3B8), Offset(-12f, 2f), Size(24f, 5f), CornerRadius(2f))
                        drawLine(Color(0xFFCBD5E1), Offset(-8f, 2f), Offset(-8f, -8f), strokeWidth = 1.8f)
                        drawLine(Color(0xFFCBD5E1), Offset(8f, 2f), Offset(8f, -6f), strokeWidth = 1.8f)
                        drawLine(Color(0xFFCBD5E1), Offset(-8f, -3f), Offset(8f, -3f), strokeWidth = 1.8f)
                    }
                }

                // Luna arriba a la derecha
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0x45E2E8F0), Color.Transparent),
                        center = Offset(924f, 74f), radius = 60f
                    ),
                    radius = 60f, center = Offset(924f, 74f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFF1F5F9), Color(0xFFCBD5E1), Color(0xFF64748B)),
                        center = Offset(910f, 60f), radius = 48f
                    ),
                    radius = 30f, center = Offset(924f, 74f)
                )
                drawCircle(Color(0x7894A3B8), 5.5f, Offset(914f, 66f))
                drawCircle(Color(0x7894A3B8), 4.5f, Offset(935f, 82f))
                drawCircle(Color(0x7894A3B8), 2.8f, Offset(926f, 60f))

                // Órbita punteada
                val arc = Path().apply {
                    for (i in 0..40) {
                        val pt = p27BezPoint(i / 40f)
                        if (i == 0) moveTo(pt[0], pt[1]) else lineTo(pt[0], pt[1])
                    }
                }
                drawPath(arc, Color(0x48E2E8F0), style = Stroke(width = 2.8f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))))

                // 12 marcas mensuales
                val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    textAlign = android.graphics.Paint.Align.CENTER
                    textSize = 18f
                    color = android.graphics.Color.argb(165, 226, 232, 240)
                }
                for (i in 0..11) {
                    val t = (i + 1) / 12f
                    val pt = p27BezPoint(t)
                    val dv = p27BezDeriv(t)
                    val len = hypot(dv[0], dv[1]).coerceAtLeast(1f)
                    val nx = -dv[1] / len
                    val ny = dv[0] / len
                    drawLine(Color(0x78E2E8F0), Offset(pt[0] - nx * 5.5f, pt[1] - ny * 5.5f), Offset(pt[0] + nx * 5.5f, pt[1] + ny * 5.5f), strokeWidth = 2.1f)
                    if (!compact || i % 2 == 0) {
                        drawContext.canvas.nativeCanvas.drawText(SPACE_MONTHS[i], pt[0] + nx * 24f, pt[1] + ny * 24f + 6f, textPaint)
                    }
                }

                // Cohetes separados perpendicularmente cuando coinciden (ordenados por posición animada)
                val posOf = { g: P27Goal -> (shownProg[g.id] ?: g.progress).coerceIn(0f, 1f) }
                val sorted = goals.sortedBy { posOf(it) }
                val offsets = mutableMapOf<String, Float>()
                for (i in sorted.indices) {
                    var lane = 0
                    for (j in 0 until i) {
                        if (kotlin.math.abs(posOf(sorted[i]) - posOf(sorted[j])) < 0.065f) lane++
                    }
                    val off = if (lane == 0) 0f else (if (lane % 2 == 1) -1f else 1f) * ceil(lane / 2.0).toFloat() * 28f
                    offsets[sorted[i].id] = off
                }

                sorted.forEach { g ->
                    val t = posOf(g)
                    val pt = p27BezPoint(t)
                    val dv = p27BezDeriv(t)
                    val len = hypot(dv[0], dv[1]).coerceAtLeast(1f)
                    val nx = -dv[1] / len
                    val ny = dv[0] / len
                    val off = offsets[g.id] ?: 0f
                    val rx = pt[0] + nx * off
                    val ry = pt[1] + ny * off
                    val ang = Math.toDegrees(atan2(dv[1].toDouble(), dv[0].toDouble())).toFloat()

                    if (t > 0.002f) {
                        val sub = Path().apply {
                            for (s in 0..24) {
                                val q = p27BezPoint(t * s / 24f)
                                if (s == 0) moveTo(q[0], q[1]) else lineTo(q[0], q[1])
                            }
                        }
                        drawPath(sub, g.color, style = Stroke(width = 4f))
                    }

                    translate(left = rx, top = ry) {
                        rotate(ang, pivot = Offset.Zero) {
                            scale(1.5f, 1.5f, pivot = Offset.Zero) {
                                drawCircle(g.color.copy(alpha = 0.2f), 15f, Offset.Zero)
                                if (t > 0.002f) {
                                    val flame = Path().apply { moveTo(-20f, 0f); lineTo(-10f, -4f); lineTo(-10f, 4f); close() }
                                    drawPath(flame, Color(0xFFFFB74D))
                                }
                                val fin1 = Path().apply { moveTo(-9f, -5f); lineTo(-15f, -10f); lineTo(-5f, -5f); close() }
                                val fin2 = Path().apply { moveTo(-9f, 5f); lineTo(-15f, 10f); lineTo(-5f, 5f); close() }
                                drawPath(fin1, Color(0xFFCBD5E1))
                                drawPath(fin2, Color(0xFFCBD5E1))
                                val body = Path().apply { moveTo(-10f, -5.5f); lineTo(4f, -5.5f); quadraticTo(15f, 0f, 4f, 5.5f); lineTo(-10f, 5.5f); close() }
                                drawPath(body, g.color)
                                val nose = Path().apply { moveTo(2f, -5.5f); lineTo(4f, -5.5f); quadraticTo(15f, 0f, 4f, 5.5f); lineTo(2f, 5.5f); close() }
                                drawPath(nose, Color(0xD8F8FAFC))
                                drawCircle(Color(0xFF0B1220), 2.5f, Offset(1f, 0f))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun p27BezPoint(t: Float): FloatArray {
    val u = 1f - t
    return floatArrayOf(
        u*u*u*118f + 3*u*u*t*268f + 3*u*t*t*548f + t*t*t*866f,
        u*u*u*178f + 3*u*u*t*156f + 3*u*t*t*66f + t*t*t*74f
    )
}

private fun p27BezDeriv(t: Float): FloatArray {
    val u = 1f - t
    return floatArrayOf(
        3*u*u*(268f - 118f) + 6*u*t*(548f - 268f) + 3*t*t*(866f - 548f),
        3*u*u*(156f - 178f) + 6*u*t*(66f - 156f) + 3*t*t*(74f - 66f)
    )
}

private fun p27DaysUntil2027(): Int {
    val now = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
    val target = Calendar.getInstance().apply { set(2027, Calendar.JANUARY, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0) }
    val diff = target.timeInMillis - now.timeInMillis
    return if (diff > 0) ceil(diff / 86_400_000.0).toInt() else 0
}

private fun p27TodayIso(): String {
    val c = Calendar.getInstance()
    return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
}

private fun parseP27Goals(raw: String): List<P27Goal> = try {
    val root = JSONObject(raw)
    val plan = if (root.has("plan")) root.optJSONObject("plan") else root
    val goals = plan?.optJSONArray("goals") ?: return emptyList()
    (0 until goals.length()).mapNotNull { i ->
        val g = goals.optJSONObject(i) ?: return@mapNotNull null
        val sv = g.optDouble("startValue", 0.0)
        val gv = g.optDouble("goalValue", 1.0)
        val logs = g.optJSONArray("logs")
        val cur = if (logs != null && logs.length() > 0) logs.optJSONObject(logs.length() - 1).optDouble("value", sv) else sv
        val span = gv - sv
        val prog = if (kotlin.math.abs(span) < 1e-9) 0f else ((cur - sv) / span).coerceIn(0.0, 1.0).toFloat()
        val col = try { Color(android.graphics.Color.parseColor(g.optString("color", SPACE_COLORS[i % SPACE_COLORS.size]))) }
        catch (_: Exception) { Color(android.graphics.Color.parseColor(SPACE_COLORS[i % SPACE_COLORS.size])) }
        P27Goal(g.optString("id"), g.optString("title", "Meta"), g.optString("unit", ""), col, sv, gv, cur, prog)
    }
} catch (_: Exception) { emptyList() }

private fun fetchP27Plan(base: String, cookie: String): String? = try {
    val c = (URL("$base/api/planner").openConnection() as HttpURLConnection).apply {
        connectTimeout = 4000; readTimeout = 6000
        setRequestProperty("Cookie", cookie)
    }
    val res = if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else null
    c.disconnect()
    res
} catch (_: Exception) { null }

private fun postP27Plan(base: String, cookie: String, planObj: JSONObject): String? = try {
    val c = (URL("$base/api/planner").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"; doOutput = true
        connectTimeout = 5000; readTimeout = 8000
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty("Cookie", cookie)
    }
    c.outputStream.use { it.write(JSONObject().put("plan", planObj).toString().toByteArray(Charsets.UTF_8)) }
    val res = if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else null
    c.disconnect()
    res
} catch (_: Exception) { null }

private fun appendP27Log(base: String, cookie: String, raw: String, goalId: String, value: Double, note: String): String? {
    val fresh = fetchP27Plan(base, cookie) ?: raw
    return try {
        val root = JSONObject(fresh)
        val plan = if (root.has("plan")) root.optJSONObject("plan") ?: return null else root
        val goals = plan.optJSONArray("goals") ?: return null
        for (i in 0 until goals.length()) {
            val g = goals.optJSONObject(i) ?: continue
            if (g.optString("id") == goalId) {
                val logs = g.optJSONArray("logs") ?: JSONArray().also { g.put("logs", it) }
                logs.put(JSONObject().put("date", p27TodayIso()).put("value", value).put("note", note))
                break
            }
        }
        postP27Plan(base, cookie, plan)
    } catch (_: Exception) { null }
}

private fun appendP27Plan(base: String, cookie: String, raw: String, goalId: String, title: String, note: String): String? {
    val fresh = fetchP27Plan(base, cookie) ?: raw
    return try {
        val root = JSONObject(fresh)
        val plan = if (root.has("plan")) root.optJSONObject("plan") ?: return null else root
        val plans = plan.optJSONArray("plans") ?: JSONArray().also { plan.put("plans", it) }
        val today = p27TodayIso()
        plans.put(
            JSONObject()
                .put("title", title)
                .put("start", today)
                .put("end", today)
                .put("goalId", goalId)
                .put("isPurpose", true)
                .put("done", false)
                .put("note", note)
        )
        postP27Plan(base, cookie, plan)
    } catch (_: Exception) { null }
}
