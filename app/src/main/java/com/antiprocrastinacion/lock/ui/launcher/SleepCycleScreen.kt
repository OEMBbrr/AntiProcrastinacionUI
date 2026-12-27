package com.antiprocrastinacion.lock.ui.launcher

import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.antiprocrastinacion.lock.ui.theme.HairlineGradient
import com.antiprocrastinacion.lock.ui.theme.ambientGradients
import com.antiprocrastinacion.lock.ui.theme.pressScale
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.LockManager
import com.antiprocrastinacion.lock.SleepAlarmCalculator
import com.antiprocrastinacion.lock.SleepSounds
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * V50-F2b: "Sueño" como app propia dentro de AntiProcrastinación.
 * Identidad visual: noche editorial sobre la misma paleta del launcher,
 * SIN cajones ni tarjetas. Firma única: el hipnograma vivo (los ciclos de
 * esta noche dibujados de verdad, con la ventana de despertar en fase ligera)
 * y, cuando la alarma está puesta, el anillo lunar con la cuenta regresiva.
 */
@Composable
fun SleepCycleScreen(
    lockManager: LockManager,
    onBack: () -> Unit
) {
    var wakeHour by remember { mutableIntStateOf(lockManager.sleepAlarmWakeHour) }
    var wakeMinute by remember { mutableIntStateOf(lockManager.sleepAlarmWakeMinute) }
    var windowMin by remember { mutableIntStateOf(lockManager.sleepAlarmWindowMinutes) }
    var soundKey by remember { mutableStateOf(lockManager.sleepAlarmSound) }
    var maxVolPct by remember { mutableIntStateOf(lockManager.sleepAlarmMaxVolumePercent) }
    var boostPct by remember { mutableIntStateOf(lockManager.sleepAlarmBoostPercent) }
    var active by remember { mutableStateOf(lockManager.isSleepAlarmActive) }
    var bedtimeMs by remember { mutableStateOf(lockManager.sleepAlarmBedtimeMs) }
    var alarmMs by remember { mutableStateOf(lockManager.sleepAlarmTimeMs) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }

    // V50-B F3: ayuda de Sueño
    var showHelp by remember { mutableStateOf(false) }
    if (showHelp) {
        ZenHelpSheet(
            titulo = "Sueño",
            items = listOf(
                HelpItem(null, "Despertar", "Elige la hora y una ventana; la alarma busca despertarte dentro de ese rango."),
                HelpItem(null, "Sonido", "Toca el botón de reproducir para probarlo antes de confiar en él."),
                HelpItem(null, "Volumen y refuerzo", "Define un volumen máximo y un empujón extra si no te levantas a la primera."),
                HelpItem(null, "Hora de acostarse", "Se calcula para completar ciclos de sueño antes de tu alarma.")
            ),
            onDismiss = { showHelp = false }
        )
    }

    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }

    val context = LocalContext.current
    val previewSound: (String) -> Unit = { key ->
        try {
            val p = MediaPlayer.create(context, SleepSounds.find(key).resId)
            if (p != null) {
                p.isLooping = false
                p.setVolume(0.7f, 0.7f)
                p.start()
                Handler(Looper.getMainLooper()).postDelayed({
                    try { p.release() } catch (_: Exception) {}
                }, 5000)
            }
        } catch (_: Exception) {
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = LchBg
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .ambientGradients(oliveAlpha = 0.08f, coralAlpha = 0.06f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Spacer(modifier = Modifier.height(24.dp))

    // ---- Cabecera ----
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
                Spacer(modifier = Modifier.width(4.dp))
                Column {
                    Text(
                        text = "SUEÑO",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp,
                        color = LchText
                    )
                    Text(
            text = "Despertar en sueño ligero",
            fontSize = 11.sp,
            color = LchMuted
        )
    }
    Spacer(modifier = Modifier.weight(1f))
    IconButton(onClick = { showHelp = true }) {
        Icon(
            imageVector = Icons.Outlined.HelpOutline,
            contentDescription = "Ayuda",
            tint = LchMuted
        )
    }
}

if (!active) {
                // ================= NOCHE POR PLANEAR =================
                WakeHeroSection(
                    wakeHour = wakeHour,
                    wakeMinute = wakeMinute,
                    windowMin = windowMin,
                    soundKey = soundKey,
                    volumePct = maxVolPct,
                    now = now,
                    onWakeHourChange = {
                        wakeHour = it
                        lockManager.sleepAlarmWakeHour = it
                    },
                    onWakeMinuteChange = {
                        wakeMinute = it
                        lockManager.sleepAlarmWakeMinute = it
                    },
                    onWindowChange = {
                        windowMin = it
                        lockManager.sleepAlarmWindowMinutes = it
                    },
                    onActivate = {
                        alarmMs = lockManager.activateSleepAlarm()
                        bedtimeMs = lockManager.sleepAlarmBedtimeMs
                        active = true
                    }
                )
            } else {
                // ================= NOCHE EN CURSO =================
                NightInProgressSection(
                    bedtimeMs = bedtimeMs,
                    alarmMs = alarmMs,
                    windowMin = windowMin,
                    now = now,
                    onCancel = {
                        lockManager.cancelSleepAlarm()
                        active = false
                    }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            HairlineGradient()

            // ================= SONIDO =================
            SoundSection(
                selectedKey = soundKey,
                maxVolumePct = maxVolPct,
                boostPct = boostPct,
                onSelectSound = {
                    soundKey = it
                    lockManager.sleepAlarmSound = it
                },
                onMaxVolumeChange = {
                    maxVolPct = it
                    lockManager.sleepAlarmMaxVolumePercent = it
                },
                onBoostChange = {
                    boostPct = it
                    lockManager.sleepAlarmBoostPercent = it
                },
                onPreview = previewSound
            )

            Spacer(modifier = Modifier.height(10.dp))
            HairlineGradient()

            // ================= LA CIENCIA =================
            ScienceSection(windowMin = windowMin)

            Spacer(modifier = Modifier.height(26.dp))
        }
    }
}

// ---------------------------------------------------------------- Sección héroe

@Composable
private fun WakeHeroSection(
    wakeHour: Int,
    wakeMinute: Int,
    windowMin: Int,
    soundKey: String,
    volumePct: Int,
    now: Long,
    onWakeHourChange: (Int) -> Unit,
    onWakeMinuteChange: (Int) -> Unit,
    onWindowChange: (Int) -> Unit,
    onActivate: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "LA ALARMA SUENA AL FINAL DE UN CICLO, CUANDO DESPERTAR ES FÁCIL",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.2.sp,
            color = LchMuted,
            lineHeight = 15.sp
        )

        // ---- Hora gigante: toca HH o MM para elegir qué mueven las flechas ----
        var editHour by remember { mutableStateOf(false) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SideArrow(icon = Icons.Default.Remove, onClick = {
                if (editHour) onWakeHourChange((wakeHour - 1).let { if (it < 0) 23 else it })
                else onWakeMinuteChange((wakeMinute - 1).let { if (it < 0) 59 else it })
            })
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier.padding(horizontal = 14.dp)
            ) {
                HeroDigit(
                    value = String.format(Locale.getDefault(), "%02d", wakeHour),
                    dimmed = !editHour,
                    onClick = { editHour = true }
                )
                Text(
                    text = ":",
                    fontSize = 58.sp,
                    lineHeight = 80.sp,
                    fontWeight = FontWeight.Thin,
                    color = LchMuted.copy(alpha = 0.7f),
                    modifier = Modifier.padding(horizontal = 2.dp)
                )
                HeroDigit(
                    value = String.format(Locale.getDefault(), "%02d", wakeMinute),
                    dimmed = editHour,
                    onClick = { editHour = false }
                )
            }
            SideArrow(icon = Icons.Default.Add, onClick = {
                if (editHour) onWakeHourChange((wakeHour + 1) % 24)
                else onWakeMinuteChange((wakeMinute + 1) % 60)
            })
        }

        // ---- Atajo por ciclos: fija la hora para dormir n ciclos completos ----
        Text(
            text = "O DUERME CICLOS COMPLETOS DESDE AHORA",
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            color = LchMuted,
            modifier = Modifier.padding(top = 2.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
        ) {
            listOf(4 to "6 h", 5 to "7½ h", 6 to "9 h").forEach { (n, durLabel) ->
                CycleChip(cycles = n, duration = durLabel) {
                    val target = now +
                        (SleepAlarmCalculator.SLEEP_LATENCY_MINUTES +
                            n * SleepAlarmCalculator.CYCLE_MINUTES) * 60_000L
                    val rounded = (target / 300_000L + 1) * 300_000L // próximo múltiplo de 5 min
                    val t = Instant.ofEpochMilli(rounded).atZone(ZoneId.systemDefault())
                    onWakeHourChange(t.hour)
                    onWakeMinuteChange(t.minute)
                }
            }
        }

        // ---- Línea meta: ventana · sonido · volumen ----
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StepIcon(
                icon = Icons.Default.Remove,
                onClick = { onWindowChange((windowMin - 5).coerceAtLeast(5)) },
                tint = if (windowMin > 5) LchAccent else LchMuted.copy(alpha = 0.4f),
                compact = true
            )
            Text(
                text = "ventana $windowMin min",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = LchText,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            StepIcon(
                icon = Icons.Default.Add,
                onClick = { onWindowChange((windowMin + 5).coerceAtMost(SleepAlarmCalculator.MAX_WINDOW_MINUTES)) },
                tint = if (windowMin < SleepAlarmCalculator.MAX_WINDOW_MINUTES) LchAccent else LchMuted.copy(alpha = 0.4f),
                compact = true
            )
            Text(text = "·", fontSize = 14.sp, color = LchMuted.copy(alpha = 0.6f))
            Icon(
                imageVector = Icons.Default.VolumeUp,
                contentDescription = null,
                tint = LchAccent,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = "${SleepSounds.find(soundKey).name} · vol $volumePct%",
                fontSize = 12.sp,
                color = LchMuted,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }

        // ---- FIRMA: hipnograma vivo de esta noche ----
        val zone = ZoneId.systemDefault()
        val fmt = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
        val ts = { ms: Long -> fmt.format(Instant.ofEpochMilli(ms).atZone(zone).toLocalTime()) }
        val wakeMs = nextWakeTimeMs(now, wakeHour, wakeMinute)
        val cycles = maxOf(1, SleepAlarmCalculator.cyclesTo(now, wakeMs))
        val spanMs = (wakeMs - now).coerceAtLeast(60_000L)
        val windowFrac = (windowMin * 60_000f / spanMs).coerceIn(0.03f, 1f)

        HypnogramChart(
            cycles = cycles,
            windowFrac = windowFrac,
            progress = null
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = "ligero · REM", fontSize = 9.sp, letterSpacing = 0.6.sp, color = LchMuted.copy(alpha = 0.75f))
            Text(text = "profundo", fontSize = 9.sp, letterSpacing = 0.6.sp, color = LchMuted.copy(alpha = 0.75f))
        }
        Text(
            text = "Te duermes ~${ts(now + SleepAlarmCalculator.SLEEP_LATENCY_MINUTES * 60_000L)}, completas $cycles ciclos y suena entre ${ts(wakeMs - windowMin * 60_000L)} y ${ts(wakeMs)}, en la parte clara de la curva.",
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = LchMuted
        )

        Button(
            onClick = onActivate,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(20.dp),
            colors = ButtonDefaults.buttonColors(containerColor = LchAccent, contentColor = LchOnAccent)
        ) {
            Icon(Icons.Default.Bedtime, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Activar para esta noche", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// ---------------------------------------------------------------- Dígito y chips

/** Dígito del héroe; apagado cuando no es la unidad que mueven las flechas. */
@Composable
private fun HeroDigit(value: String, dimmed: Boolean, onClick: () -> Unit) {
    Text(
        text = value,
        fontSize = 76.sp,
        lineHeight = 80.sp,
        fontWeight = FontWeight.Thin,
        color = if (dimmed) LchText.copy(alpha = 0.38f) else LchText,
        letterSpacing = (-2).sp,
        style = TextStyle(fontFeatureSettings = "tnum"),
        modifier = Modifier.clickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
            indication = null,
            onClick = onClick
        )
    )
}

/** Atajo de ciclos: píldora abierta con borde fino, sin fondo. */
@Composable
private fun CycleChip(cycles: Int, duration: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .border(1.dp, LchBorder.copy(alpha = 0.7f), RoundedCornerShape(50))
            .pressScale(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = duration,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = LchText,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
        Text(
            text = "$cycles ciclos",
            fontSize = 10.sp,
            color = LchMuted
        )
    }
}

// ---------------------------------------------------------------- Noche en curso

@Composable
private fun NightInProgressSection(
    bedtimeMs: Long,
    alarmMs: Long,
    windowMin: Int,
    now: Long,
    onCancel: () -> Unit
) {
    val zone = ZoneId.systemDefault()
    val fmt = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
    val ts = { ms: Long -> fmt.format(Instant.ofEpochMilli(ms).atZone(zone).toLocalTime()) }
    val remaining = alarmMs - now
    val sounding = remaining <= 0

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = if (sounding) "¡ESTÁ SONANDO!" else "ALARMA PUESTA PARA ESTA NOCHE",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.4.sp,
            color = if (sounding) LchWarm else LchMuted
        )

        if (sounding) {
            Text(
                text = ts(alarmMs),
                fontSize = 64.sp,
                lineHeight = 68.sp,
                fontWeight = FontWeight.Thin,
                color = LchWarm,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            Text(
                text = "Abre la notificación para apagarla.",
                fontSize = 12.sp,
                color = LchWarm,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        } else {
            val total = (alarmMs - bedtimeMs).coerceAtLeast(1L)
            val progress = ((now - bedtimeMs).toFloat() / total).coerceIn(0f, 1f)
            val h = remaining / 3_600_000
            val m = (remaining % 3_600_000) / 60_000
            val s = (remaining % 60_000) / 1_000

            MoonRing(progress = progress, sizeDp = 216)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (h > 0) "$h h $m min" else "$m min $s s",
                    fontSize = 40.sp,
                    lineHeight = 44.sp,
                    fontWeight = FontWeight.Thin,
                    color = LchText,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                Text(
                    text = "para sonar · entre ${ts(alarmMs - windowMin * 60_000L)} y ${ts(alarmMs)}",
                    fontSize = 12.sp,
                    color = LchMuted
                )
            }
            Text(
                text = "El anillo se llena con la noche; suena cuando está completo, en fase ligera.",
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = LchMuted.copy(alpha = 0.85f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }

        Button(
            onClick = onCancel,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            shape = RoundedCornerShape(20.dp),
            colors = ButtonDefaults.buttonColors(containerColor = LchSurfaceHi, contentColor = LchWarm)
        ) {
            Text("Cancelar alarma", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** Anillo lunar: la noche llenándose; el punto brillante es tu posición. */
@Composable
private fun MoonRing(progress: Float, sizeDp: Int) {
    Box(contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(sizeDp.dp)) {
            val stroke = 3.dp.toPx()
            val inset = stroke + 2.dp.toPx()
            val arcDim = size.minDimension - inset * 2
            drawArc(
                color = LchBorder.copy(alpha = 0.55f),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                size = androidx.compose.ui.geometry.Size(arcDim, arcDim),
                style = Stroke(width = stroke)
            )
            drawArc(
                color = LchAccent,
                startAngle = -90f,
                sweepAngle = 360f * progress,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                size = androidx.compose.ui.geometry.Size(arcDim, arcDim),
                style = Stroke(width = stroke)
            )
            // Luna en la punta del arco recorrido
            val angle = Math.toRadians((-90 + 360 * progress).toDouble())
            val r = arcDim / 2
            val cx = center.x + r * kotlin.math.cos(angle).toFloat()
            val cy = center.y + r * kotlin.math.sin(angle).toFloat()
            drawCircle(color = LchAccent.copy(alpha = 0.22f), radius = 17f, center = androidx.compose.ui.geometry.Offset(cx, cy))
            drawCircle(color = LchAccent, radius = 9f, center = androidx.compose.ui.geometry.Offset(cx, cy))
        }
    }
}

// ---------------------------------------------------------------- Hipnograma (firma)

/**
 * La curva de esta noche: cada valle es sueño profundo, cada cresta REM.
 * La banda marca la ventana donde sonará la alarma (siempre en zona clara);
 * si [progress] no es nulo, dibuja la luna-punto avanzando por la curva.
 */
@Composable
private fun HypnogramChart(
    cycles: Int,
    windowFrac: Float,
    progress: Float?
) {
    Canvas(modifier = Modifier.fillMaxWidth().height(120.dp)) {
        val n = cycles.coerceIn(1, 12)
        val pts = mutableListOf(0.55f)
        for (i in 1..n) {
            val t = i.toFloat() / n
            pts.add(0.95f - 0.15f * t)   // valle profundo (más superficial hacia el alba)
            pts.add(0.45f - 0.32f * t)   // pico ligero/REM (sube hacia la mañana)
        }
        pts[pts.lastIndex] = 0.12f       // despiertas en la cresta clara

        val m = pts.size
        val xs = FloatArray(m) { size.width * it / (m - 1) }
        val ys = FloatArray(m) { pts[it] * size.height }

        // Banda de la ventana (zona clara al amanecer)
        val bandLeft = size.width * (1f - windowFrac)
        drawRect(
            color = LchAccent.copy(alpha = 0.08f),
            topLeft = androidx.compose.ui.geometry.Offset(bandLeft, 0f),
            size = androidx.compose.ui.geometry.Size(size.width - bandLeft, size.height)
        )
        drawLine(
            color = LchAccent.copy(alpha = 0.35f),
            start = androidx.compose.ui.geometry.Offset(bandLeft, 0f),
            end = androidx.compose.ui.geometry.Offset(bandLeft, size.height),
            strokeWidth = 1.dp.toPx()
        )

        // Curva suave por puntos medios
        fun curve(): Path {
            val p = Path()
            p.moveTo(xs[0], ys[0])
            var px = xs[0]; var py = ys[0]
            for (i in 1 until m) {
                val cx = (px + xs[i]) / 2f
                val cy = (py + ys[i]) / 2f
                p.quadraticBezierTo(px, py, cx, cy)
                px = xs[i]; py = ys[i]
            }
            p.lineTo(px, py)
            return p
        }

        // Relleno bajo la curva
        val area = curve()
        area.lineTo(size.width, size.height)
        area.lineTo(0f, size.height)
        area.close()
        drawPath(area, color = LchAccent.copy(alpha = 0.06f))

        drawPath(curve(), color = LchAccent, style = Stroke(width = 2.5.dp.toPx()))

        // Luna-punto de progreso (noche en curso)
        if (progress != null) {
            val pClamped = progress.coerceIn(0f, 1f)
            val seg = pClamped * (m - 1)
            val i0 = seg.toInt().coerceAtMost(m - 2)
            val frac = seg - i0
            val yy = ys[i0] + (ys[i0 + 1] - ys[i0]) * frac
            val xx = size.width * pClamped
            drawCircle(color = LchText.copy(alpha = 0.15f), radius = 15f, center = androidx.compose.ui.geometry.Offset(xx, yy))
            drawCircle(color = LchText, radius = 7f, center = androidx.compose.ui.geometry.Offset(xx, yy))
        }
    }
}

// ---------------------------------------------------------------- Sonido

@Composable
private fun SoundSection(
    selectedKey: String,
    maxVolumePct: Int,
    boostPct: Int,
    onSelectSound: (String) -> Unit,
    onMaxVolumeChange: (Int) -> Unit,
    onBoostChange: (Int) -> Unit,
    onPreview: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "SONIDO",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp,
            color = LchText
        )
        Text(
            text = "Con qué te despierta: suave, subiendo muy lento.",
            fontSize = 11.sp,
            color = LchMuted
        )

        Spacer(modifier = Modifier.height(4.dp))

        SleepSounds.all.forEachIndexed { index, snd ->
            val selected = snd.key == selectedKey
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectSound(snd.key); onPreview(snd.key) }
                    .padding(horizontal = 2.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = if (selected) Icons.Default.Check else Icons.Default.VolumeUp,
                    contentDescription = null,
                    tint = if (selected) LchAccent else LchMuted.copy(alpha = 0.55f),
                    modifier = Modifier.size(17.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = snd.name,
                        fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) LchText else LchText.copy(alpha = 0.82f)
                    )
                    Text(
                        text = snd.desc,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        color = LchMuted,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Probar ${snd.name}",
                    tint = LchAccent.copy(alpha = 0.85f),
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .size(24.dp)
                .clickable { onPreview(snd.key) }
                )
            }
            if (index < SleepSounds.all.lastIndex) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(
                            Brush.horizontalGradient(
                                0f to Color.Transparent,
                                0.5f to LchBorder.copy(alpha = 0.55f),
                                1f to Color.Transparent
                            )
                        )
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        SleepSlider(
            label = "VOLUMEN MÁXIMO",
            valueText = "$maxVolumePct%",
            value = maxVolumePct.toFloat(),
            range = 30f..100f,
            steps = 13,
            tint = LchAccent,
            helper = "Hasta dónde sube el volumen al sonar (el punto máximo de la rampa).",
            onChange = { onMaxVolumeChange(it.toInt()) }
        )
        SleepSlider(
            label = "AMPLIFICADOR",
            valueText = "+$boostPct%",
            value = boostPct.toFloat(),
            range = 0f..50f,
            steps = 9,
            tint = LchWarm,
            helper = if (boostPct > 0)
                "Aumenta la ganancia del audio para sonar un $boostPct% más fuerte que el volumen máximo del teléfono (por defecto +20%)."
            else
                "Sin amplificador: usa únicamente el volumen máximo del teléfono.",
            onChange = { onBoostChange(it.toInt()) }
        )
    }
}

@Composable
private fun SleepSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    tint: Color,
    helper: String,
    onChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = label, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = LchMuted, letterSpacing = 0.8.sp)
            Text(text = valueText, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = tint, style = TextStyle(fontFeatureSettings = "tnum"))
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = tint,
                activeTrackColor = tint,
                inactiveTrackColor = LchBorder
            )
        )
        Text(text = helper, fontSize = 10.sp, lineHeight = 13.sp, color = LchMuted)
    }
}

// ---------------------------------------------------------------- Ciencia

@Composable
private fun ScienceSection(windowMin: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "LA CIENCIA DEL CICLO",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp,
            color = LchText
        )
        listOf(
            "Un ciclo dura ~90 minutos. Despertar en el borde cae en sueño ligero o REM: la fase más fácil, sin aturdimiento.",
            "El sueño profundo (N3) cuesta despertarse y deja inercia; por eso la alarma nunca suena en medio de un ciclo.",
            "Se asume una latencia media de ~14 minutos para conciliar el sueño.",
            "La alarma elige la última frontera de ciclo dentro de tu ventana de $windowMin min; si no hay ninguna, suena justo a la hora puesta."
        ).forEach { fact ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "◍",
                    fontSize = 13.sp,
                    color = LchAccent.copy(alpha = 0.8f),
                    modifier = Modifier.padding(top = 1.dp)
                )
                Text(
                    text = fact,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = LchMuted
                )
            }
        }
        Text(
            text = "Fuentes: Kleitman (1963); McCarley, Sleep Medicine (2007); Åkerstedt et al., Sleep Medicine Reviews (2002). Sin micrófonos: solo matemática del ciclo.",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = LchMuted.copy(alpha = 0.8f)
        )
    }
}

// ---------------------------------------------------------------- Piezas compartidas

/** V50-F2: flecha lateral grande del héroe (objetivo táctil 56dp). */
@Composable
private fun SideArrow(
    icon: ImageVector,
    onClick: () -> Unit,
    tint: Color = LchAccent
) {
    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(CircleShape)
            .border(1.dp, tint.copy(alpha = 0.35f), CircleShape)
            .pressScale(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
    }
}

@Composable
private fun StepIcon(
    icon: ImageVector,
    onClick: () -> Unit,
    tint: Color,
    compact: Boolean = false
) {
    val circle = if (compact) 28.dp else 34.dp
    val glyph = if (compact) 15.dp else 17.dp
    Box(
        modifier = Modifier
            .size(circle)
            .clip(CircleShape)
            .border(1.dp, tint.copy(alpha = 0.35f), CircleShape)
            .pressScale(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(glyph))
    }
}

/** Siguiente ocurrencia (hoy o mañana) de una hora HH:mm tras `fromMs`. */
private fun nextWakeTimeMs(fromMs: Long, hour: Int, minute: Int): Long {
    val zone = ZoneId.systemDefault()
    val from = Instant.ofEpochMilli(fromMs).atZone(zone)
    var w = java.time.LocalDateTime.of(from.toLocalDate(), java.time.LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))).atZone(zone)
    if (w.toInstant().toEpochMilli() <= fromMs) {
        w = w.plusDays(1)
    }
    return w.toInstant().toEpochMilli()
}

