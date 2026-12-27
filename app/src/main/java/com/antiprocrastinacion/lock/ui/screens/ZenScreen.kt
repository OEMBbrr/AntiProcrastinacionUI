package com.antiprocrastinacion.lock.ui.screens

import android.content.Intent
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.HelpOutline
import com.antiprocrastinacion.lock.ui.launcher.HelpItem
import com.antiprocrastinacion.lock.ui.launcher.ZenHelpSheet
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.LockManager
import com.antiprocrastinacion.lock.ui.launcher.AppDrawerScreen
import com.antiprocrastinacion.lock.ui.launcher.CalendarScreen
import com.antiprocrastinacion.lock.PhraseGenerator
import com.antiprocrastinacion.lock.ui.theme.*
import kotlinx.coroutines.delay

import com.antiprocrastinacion.lock.MotivationalPhrases

@Composable
fun ZenScreen(
    lockManager: LockManager,
    onUnlocked: () -> Unit
) {
    val context = LocalContext.current
    var timeRemaining by remember { mutableStateOf(lockManager.timeRemaining) }
    var tempUnlockTimeRemaining by remember { mutableStateOf(if (lockManager.isTempUnlocked) lockManager.tempUnlockEndTime - System.currentTimeMillis() else 0L) }
    var cooldownTimeRemaining by remember { mutableStateOf(lockManager.cooldownTimeRemaining) }
    // V24: cuenta regresiva de la fase de descanso Pomodoro (tregua libre)
    var restTimeRemaining by remember { mutableStateOf(0L) }
    var isRestPhase by remember { mutableStateOf(lockManager.isPomodoroRestPhase) }
    // V32: actividad actual del plan (título que el usuario definió)
    var activityTitle by remember { mutableStateOf("") }
    // V46: modo de bloqueo del segmento activo ("total"|"work_study"|"no_social"|"none"|null)
    var segmentMode by remember { mutableStateOf<String?>(null) }

    // Índice para carrusel de 150 frases motivacionales y de reflexión (60 segundos por frase)
    var phraseIndex by remember { mutableIntStateOf((0..149).random()) }

    // V50-B F3: ayuda de la pantalla bloqueada
    var showHelp by remember { mutableStateOf(false) }
    if (showHelp) {
        ZenHelpSheet(
            titulo = "Sesión de enfoque",
            items = listOf(
                HelpItem(null, "Tiempo restante", "Lo que queda de tu sesión de enfoque actual."),
                HelpItem(null, "Actividad", "El paso del plan que estás cumpliendo; márcalo al terminarlo para avanzar."),
                HelpItem(null, "Tregua", "Descanso antes de tiempo: se gana con una operación matemática o una frase de memoria."),
                HelpItem(null, "Frases", "Rotan cada minuto como recordatorio silencioso de por qué empezaste.")
            ),
            onDismiss = { showHelp = false }
        )
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(60000) // 60 segundos por cada frase
            phraseIndex = (phraseIndex + 1) % MotivationalPhrases.PHRASES.size
        }
    }

    // Modal para "Ya terminé mi actividad" (Frase LARGA 100-200 palabras)
    var showLongChallengeModal by remember { mutableStateOf(false) }
    var longUserInput by remember { mutableStateOf("") }
    val targetLongPhrase = lockManager.longPhrase

    // Modal para la Tregua Temporal (2 Opciones: Matemáticas o Frase Mediana de 100)
    var showTempChallengeModal by remember { mutableStateOf(false) }
    var tempChallengeType by remember { mutableStateOf("") } // "math" o "phrase"

    // FASE 2: mensaje de recompensa al terminar una actividad antes de tiempo
    var showRewardModal by remember { mutableStateOf(false) }
    var rewardMinutes by remember { mutableIntStateOf(0) }
    var rewardNextTitle by remember { mutableStateOf("") }
    // FASE 3: recompensa completa (historial acumulado de la sesión)
    var rewardCompletedTitles by remember { mutableStateOf(listOf<String>()) }
    var rewardTotalGranted by remember { mutableIntStateOf(0) }

    // FASE 3: selector de método del reto de fin anticipado
    var showFinishMethodModal by remember { mutableStateOf(false) }
    var extConnectedLive by remember { mutableStateOf(false) }
    var showHardMathModal by remember { mutableStateOf(false) }
    var hardMathText by remember { mutableStateOf("") }
    var hardMathAnswer by remember { mutableIntStateOf(0) }
    var hardMathInput by remember { mutableStateOf("") }
    var showExtCodeModal by remember { mutableStateOf(false) }
    var extCodeInput by remember { mutableStateOf("") }
    var extCodeMsg by remember { mutableStateOf("") }
    var extCodeSecondsLeft by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            extConnectedLive = lockManager.isExtensionConnected
            delay(5000)
        }
    }
    
    // Desafío matemático
    var mathProblemText by remember { mutableStateOf("") }
    var mathCorrectAnswer by remember { mutableIntStateOf(0) }
    var mathUserInput by remember { mutableStateOf("") }

    // Desafío de Frase Mediana
    var mediumPhraseText by remember { mutableStateOf("") }
    var mediumPhraseUserInput by remember { mutableStateOf("") }

    // Desafío cuando el tiempo expiró (Frase CORTA 1 oración)
    var shortUserInput by remember { mutableStateOf("") }
    val targetShortPhrase = lockManager.shortPhrase

    // Hilo de actualización de temporizadores
    LaunchedEffect(Unit) {
        while (lockManager.isLocked) {
            timeRemaining = lockManager.timeRemaining
            cooldownTimeRemaining = lockManager.cooldownTimeRemaining
            tempUnlockTimeRemaining = if (lockManager.isTempUnlocked) {
                lockManager.tempUnlockEndTime - System.currentTimeMillis()
            } else {
                0L
            }
            // V24: fase de descanso Pomodoro = tregua libre automática
            val now = System.currentTimeMillis()
            val phase = lockManager.currentPomodoroPhase(now)
            activityTitle = phase?.title ?: ""
            segmentMode = phase?.lockLevel // V46: modo de bloqueo del segmento activo
            isRestPhase = phase?.type == "rest"
            if (isRestPhase) {
                restTimeRemaining = phase?.endTime?.minus(now) ?: 0L
                lockManager.unlockForRest()
            } else {
                restTimeRemaining = 0L
            }
            if (timeRemaining <= 0) {
                lockManager.stopLock()
                onUnlocked()
                break
            }
            delay(1000)
        }
        timeRemaining = 0
    }

    // Formateador de tiempo (HH:MM:SS)
    fun formatDuration(ms: Long): String {
        val totalSecs = ms / 1000
        val hrs = totalSecs / 3600
        val mins = (totalSecs % 3600) / 60
        val secs = totalSecs % 60
        return if (hrs > 0) {
            String.format("%02d:%02d:%02d", hrs, mins, secs)
        } else {
            String.format("%02d:%02d", mins, secs)
        }
    }

    // Contar palabras
    fun countWords(text: String): Int {
        if (text.isBlank()) return 0
        return text.trim().split("\\s+".toRegex()).size
    }

    // Generar desafío matemático
    fun prepareMathChallenge() {
        val type = (1..2).random()
        if (type == 1) {
            val a = (12..49).random()
            val b = (11..35).random()
            mathProblemText = "$a × $b"
            mathCorrectAnswer = a * b
        } else {
            val a = (200..899).random()
            val b = (100..499).random()
            val c = (50..299).random()
            mathProblemText = "$a + $b − $c"
            mathCorrectAnswer = a + b - c
        }
        mathUserInput = ""
        tempChallengeType = "math"
    }

    // Generar desafío de Frase Mediana (generador combinatorio, miles de variantes)
    fun preparePhraseChallenge() {
        mediumPhraseText = PhraseGenerator.mediumTemp()
        mediumPhraseUserInput = ""
        tempChallengeType = "phrase"
    }

    // FASE 3: reto MATEMÁTICO DIFÍCIL para fin anticipado (más duro que la tregua)
    fun prepareHardMathChallenge() {
        val type = (1..2).random()
        if (type == 1) {
            val a = (101..899).random()
            val b = (11..99).random()
            hardMathText = "$a × $b"
            hardMathAnswer = a * b
        } else {
            val a = (300..999).random()
            val b = (400..999).random()
            val c = (200..800).random()
            hardMathText = "$a + $b − $c"
            hardMathAnswer = a + b - c
        }
        hardMathInput = ""
    }

    // FASE 3: éxito del reto → cierra la actividad actual y arma la recompensa
    fun handleEarlyFinishSuccess() {
        val res = lockManager.finishCurrentActivityEarly()
        if (res.finishedAll) {
            onUnlocked()
        } else {
            rewardMinutes = res.minutesGranted
            rewardNextTitle = res.nextTitle
            rewardCompletedTitles = res.completedTitles
            rewardTotalGranted = res.totalGrantedSoFar
            showRewardModal = true
        }
    }

    // Resaltador de texto para verificación de errores
    @Composable
    fun buildHighlightedText(userInput: String, targetPhrase: String): AnnotatedString {
        return remember(userInput, targetPhrase) {
            buildAnnotatedString {
                for (i in targetPhrase.indices) {
                    val expectedChar = targetPhrase[i]
                    if (i < userInput.length) {
                        val actualChar = userInput[i]
                        if (actualChar == expectedChar) {
                            withStyle(style = SpanStyle(color = ZenGreen, fontWeight = FontWeight.Medium)) {
                                append(expectedChar)
                            }
                        } else {
                            withStyle(style = SpanStyle(color = ZenCoral, fontWeight = FontWeight.Bold)) {
                                append(expectedChar)
                            }
                        }
                    } else {
                        withStyle(style = SpanStyle(color = ZenSage.copy(alpha = 0.5f))) {
                            append(expectedChar)
                        }
                    }
                }
            }
        }
    }

    var showNotesModal by remember { mutableStateOf(false) }

    // V47: superposiciones permitidas durante el bloqueo (Calendario / Cajón de apps)
    var zenOverlay by remember { mutableStateOf<String?>(null) }
    val drawerUnlocked = segmentMode != null && segmentMode != "total"

    // ═══ V47.1 Rediseño visual Zen — lenguaje de la página web ═══
    // Papel cálido + dot-grid oliva + badge salvia + anillo con glow respirando.
    val zenBtnShape = RoundedCornerShape(14.dp)

    // Respiración del glow (intro-glow-breathe de la web: 5.2s ease-in-out)
    val breathTransition = rememberInfiniteTransition(label = "breath")
    val glowAlpha by breathTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Reverse),
        label = "glowAlpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBackground)
            .drawBehind {
                // Textura dot-grid de la web: puntos oliva sutiles cada 22px
                val step = 22.dp.toPx()
                val r = 1.dp.toPx()
                var y = step
                while (y < size.height) {
                    var x = step
                    while (x < size.width) {
                        drawCircle(ZenOlive.copy(alpha = 0.10f), r, Offset(x, y))
                        x += step
                    }
                    y += step
                }
            }
) {
    // V50-B F3: ayuda flotante discreta
    IconButton(
        onClick = { showHelp = true },
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(top = 34.dp, end = 12.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.HelpOutline,
            contentDescription = "Ayuda",
            tint = ZenOlive.copy(alpha = 0.5f),
            modifier = Modifier.size(22.dp)
        )
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // ── Cabecera: badge píldora + logo + frase flotante ──
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 40.dp)
            ) {
                // Badge estilo .badge de la web: fondo salvia tenue + borde salvia
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(ZenSage.copy(alpha = 0.14f))
                        .border(1.dp, ZenSage.copy(alpha = 0.38f), RoundedCornerShape(50))
                        .padding(horizontal = 16.dp, vertical = 7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (timeRemaining > 0) ZenGreen else ZenOlive)
                    )
                    Text(
                        text = if (timeRemaining > 0) "SESIÓN EN CURSO" else "¡TIEMPO COMPLETADO!",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 2.2.sp,
                        color = ZenCharcoal
                    )
                }

                Spacer(modifier = Modifier.height(22.dp))
                Image(
                    painter = painterResource(id = com.antiprocrastinacion.lock.R.drawable.app_logo),
                    contentDescription = "Logo",
                    modifier = Modifier
                        .size(58.dp)
                        .clip(CircleShape)
                        .border(BorderStroke(1.dp, ZenSage.copy(alpha = 0.35f)), CircleShape)
                )

                Spacer(modifier = Modifier.height(18.dp))
                // Frase motivacional SIN tarjeta pesada: texto flotante estilo hero-subtitle
                AnimatedContent(
                    targetState = phraseIndex,
                    transitionSpec = {
                        (slideInHorizontally(animationSpec = androidx.compose.animation.core.tween(800)) { fullWidth -> fullWidth } + fadeIn(animationSpec = androidx.compose.animation.core.tween(800)))
                            .togetherWith(slideOutHorizontally(animationSpec = androidx.compose.animation.core.tween(800)) { fullWidth -> -fullWidth } + fadeOut(animationSpec = androidx.compose.animation.core.tween(800)))
                    },
                    label = "MotivationalPhraseCarousel"
                ) { targetIdx ->
                    val currentPhrase = MotivationalPhrases.PHRASES[targetIdx % MotivationalPhrases.PHRASES.size]
                    Text(
                        text = currentPhrase,
                        fontSize = 13.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.Medium,
                        color = ZenSage,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (showNotesModal) {
                ZenNotesModal(
                    lockManager = lockManager,
                    onDismiss = { showNotesModal = false }
                )
            }

            // ── Bloque central monumental: actividad + anillo de progreso ──
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (timeRemaining > 0) {
                    Spacer(modifier = Modifier.height(8.dp))

                    // Título de la actividad: protagonista absoluto, sin prefijos
                    Text(
                        text = when {
                            isRestPhase -> "Descanso libre"
                            activityTitle.isNotBlank() -> activityTitle.replaceFirstChar { it.uppercase() }
                            else -> "Sesión de enfoque"
                        },
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp,
                        color = ZenCharcoal,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    // Chip de modo (estilo .badge de la web, teñido según modo)
                    val modePair: Pair<String, Color>? = when {
                        isRestPhase -> "DESCANSO" to ZenGreen
                        segmentMode == "work_study" -> "MODO TRABAJO" to Color(0xFF7B68A6)
                        segmentMode == "no_social" -> "SIN REDES" to Color(0xFFD73A49)
                        segmentMode == "none" -> "MODO LIBRE" to ZenGreen
                        segmentMode != null -> "MODO TOTAL" to ZenOlive
                        else -> null
                    }
                    if (modePair != null) {
                        val (modeLabel, modeTint) = modePair
                        Text(
                            text = modeLabel,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.8.sp,
                            color = modeTint,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(modeTint.copy(alpha = 0.12f))
                                .border(1.dp, modeTint.copy(alpha = 0.35f), RoundedCornerShape(50))
                                .padding(horizontal = 14.dp, vertical = 5.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(26.dp))
                    Box(contentAlignment = Alignment.Center) {
                        // Glow oliva que respira detrás del anillo
                        Box(
                            modifier = Modifier
                                .size(232.dp)
                                .graphicsLayer { this.alpha = glowAlpha }
                                .background(Brush.radialGradient(listOf(ZenOlive.copy(alpha = 0.20f), Color.Transparent)))
                        )
                        Canvas(modifier = Modifier.size(240.dp)) {
                            val strokeW = 6.dp.toPx()
                            val diameter = minOf(size.width, size.height) - strokeW
                            val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
                            val arcSize = Size(diameter, diameter)
                            // Pista completa
                            drawArc(
                                color = ZenOlive.copy(alpha = 0.12f),
                                startAngle = 0f, sweepAngle = 360f, useCenter = false,
                                topLeft = topLeft, size = arcSize,
                                style = Stroke(width = strokeW, cap = StrokeCap.Round)
                            )
                            // Progreso: fase actual del plan pomodoro si existe
                            val nowMs = System.currentTimeMillis()
                            val phase = lockManager.currentPomodoroPhase(nowMs)
                            val frac = if (phase != null && phase.endTime > phase.startTime) {
                                ((nowMs - phase.startTime).toFloat() / (phase.endTime - phase.startTime)).coerceIn(0f, 1f)
                            } else 0f
                            if (frac > 0f) {
                                drawArc(
                                    color = if (isRestPhase) ZenGreen else ZenOlive,
                                    startAngle = -90f, sweepAngle = 360f * frac, useCenter = false,
                                    topLeft = topLeft, size = arcSize,
                                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                                )
                            }
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = formatDuration(if (isRestPhase) restTimeRemaining else timeRemaining),
                                fontSize = 52.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = (-1).sp,
                                color = ZenCharcoal,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (isRestPhase) "DE TREGUA" else "RESTANTES",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 2.sp,
                                color = ZenSage
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))
                    Text(
                        text = if (isRestPhase) "Respira. Volverás al foco al terminar la tregua."
                        else "Respira profundo y mantén el foco.",
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        color = ZenSage,
                        textAlign = TextAlign.Center
                    )

                    // Estado y Launcher de Apps Permitidas durante Tregua Temporal
                    if (lockManager.isTempUnlocked) {
                        Spacer(modifier = Modifier.height(16.dp))
                        Card(
                            colors = CardDefaults.cardColors(containerColor = ZenSoftGreen),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, ZenGreen.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = ZenGreen)
                                    Text(
                                        text = "Tregua activa: ${formatDuration(tempUnlockTimeRemaining)}",
                                        fontSize = 14.sp,
                                        color = ZenGreen,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "Acceso a tus aplicaciones permitidas:",
                                    fontSize = 12.sp,
                                    color = ZenCharcoal
                                )
                                Spacer(modifier = Modifier.height(8.dp))

                                val allowedApps = lockManager.allowedPackages.toList()
                                if (allowedApps.isEmpty()) {
                                    Text(
                                        text = "No has agregado apps en el menú de configuración.",
                                        fontSize = 11.sp,
                                        color = ZenSage
                                    )
                                } else {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        allowedApps.forEach { pkg ->
                                            val pm = context.packageManager
                                            val appName = try {
                                                val info = pm.getApplicationInfo(pkg, 0)
                                                pm.getApplicationLabel(info).toString()
                                            } catch (e: Exception) {
                                                pkg
                                            }

                                            Button(
                                                onClick = {
                                                    val intent = pm.getLaunchIntentForPackage(pkg)
                                                    if (intent != null) {
                                                        context.startActivity(intent)
                                                    }
                                                },
                                                modifier = Modifier.weight(1f),
                                                colors = ButtonDefaults.buttonColors(containerColor = ZenOlive),
                                                shape = RoundedCornerShape(10.dp),
                                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                                            ) {
                                                Text(
                                                    text = appName,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    color = Color.White
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // TIEMPO FINALIZADO — celebración monumental sin tarjeta
                    Spacer(modifier = Modifier.height(24.dp))
                    Icon(
                        Icons.Default.EmojiEvents,
                        contentDescription = null,
                        tint = ZenGreen,
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "¡Sesión completada!",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp,
                        color = ZenCharcoal,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Buen trabajo. Vuelve cuando quieras.",
                        fontSize = 13.sp,
                        color = ZenSage,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(26.dp))
                    Button(
                        onClick = {
                            lockManager.stopLock()
                            onUnlocked()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ZenGreen),
                        shape = zenBtnShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .shadow(8.dp, zenBtnShape, spotColor = ZenGreen)
                    ) {
                        Text("Finalizar y volver", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // ── Zona de acciones: 1 primario + ghosts simétricos + emergencia discreta ──
            if (timeRemaining > 0) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // PRIMARIO — gradiente oliva + sombra de color (.btn-primary de la web)
                    if (isRestPhase) {
                        Button(
                            onClick = {
                                lockManager.endPomodoroRestNow()
                                isRestPhase = false
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ZenGreen),
                            shape = zenBtnShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .shadow(8.dp, zenBtnShape, spotColor = ZenGreen)
                        ) {
                            Icon(Icons.Default.FreeBreakfast, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Terminar descanso y volver al foco", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    } else {
                        val canFinish = activityTitle.isNotBlank()
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .shadow(10.dp, zenBtnShape, spotColor = ZenOlive)
                                .clip(zenBtnShape)
                                .background(Brush.linearGradient(listOf(ZenOlive, Color(0xFF4A5C50))))
                                .clickable(enabled = canFinish) { showFinishMethodModal = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.TaskAlt, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "Ya terminé mi actividad",
                                    color = if (canFinish) Color.White else Color.White.copy(alpha = 0.55f),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp
                                )
                            }
                        }
                    }

                    // GHOSTS simétricos: Notas · Calendario · Cajón
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showNotesModal = true },
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = zenBtnShape,
                            border = BorderStroke(1.dp, ZenSage.copy(alpha = 0.45f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = ZenCharcoal),
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) {
                            Image(
                                painter = painterResource(id = com.antiprocrastinacion.lock.R.drawable.memo_3d),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Notas", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { zenOverlay = "organizer" },
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = zenBtnShape,
                            border = BorderStroke(1.dp, ZenSage.copy(alpha = 0.45f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = ZenCharcoal),
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) {
                            Icon(Icons.Default.DateRange, contentDescription = null, tint = ZenOlive, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Calendario", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { if (drawerUnlocked) zenOverlay = "drawer" },
                            enabled = drawerUnlocked,
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = zenBtnShape,
                            border = BorderStroke(1.dp, ZenSage.copy(alpha = 0.45f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = ZenCharcoal),
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) {
                            Icon(Icons.Default.Apps, contentDescription = null, tint = ZenOlive, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cajón", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }

                    // TREGUA — píldora fantasma ligera
                    val canRequestTempUnlock = !lockManager.isTempUnlocked && !lockManager.isCooldownActive
                    OutlinedButton(
                        onClick = {
                            tempChallengeType = ""
                            showTempChallengeModal = true
                        },
                        enabled = canRequestTempUnlock,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, ZenSage.copy(alpha = 0.35f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ZenCharcoal),
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Icon(Icons.Default.Timer, contentDescription = null, tint = ZenSage, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = when {
                                lockManager.isTempUnlocked -> "Tregua en curso · ${formatDuration(tempUnlockTimeRemaining)}"
                                lockManager.isCooldownActive -> "Enfriamiento: ${formatDuration(cooldownTimeRemaining)}"
                                else -> "Pedir tregua (5 min)"
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    // EMERGENCIA — micro-sección discreta al fondo
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "ACCESO DE EMERGENCIA",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.8.sp,
                            color = ZenSage.copy(alpha = 0.85f),
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val dialerIntent = Intent(Intent.ACTION_DIAL).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(dialerIntent)
                                },
                                modifier = Modifier.weight(1f).height(42.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, ZenSage.copy(alpha = 0.30f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = ZenCharcoal)
                            ) {
                                Icon(Icons.Default.Call, contentDescription = null, tint = ZenOlive, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Teléfono", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                            OutlinedButton(
                                onClick = {
                                    val smsPackage = com.antiprocrastinacion.lock.LauncherUtils.getDefaultSmsPackage(context)
                                    val smsIntent = if (smsPackage != null) {
                                        context.packageManager.getLaunchIntentForPackage(smsPackage)
                                    } else {
                                        Intent(Intent.ACTION_MAIN).apply {
                                            addCategory(Intent.CATEGORY_APP_MESSAGING)
                                        }
                                    }
                                    if (smsIntent != null) {
                                        smsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        context.startActivity(smsIntent)
                                    }
                                },
                                modifier = Modifier.weight(1f).height(42.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, ZenSage.copy(alpha = 0.30f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = ZenCharcoal)
                            ) {
                                Icon(Icons.Default.Sms, contentDescription = null, tint = ZenOlive, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Mensajes", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }

    // V47: overlays a pantalla completa sobre la pantalla de bloqueo
    when (zenOverlay) {
        "organizer" -> {
            CalendarScreen(
                onBack = { zenOverlay = null },
                onDayClick = { _ -> zenOverlay = null } // sin salto al planificador durante el bloqueo
            )
        }
        "drawer" -> {
            AppDrawerScreen(
                onBack = { zenOverlay = null },
                lockManager = lockManager,
                workModeActive = segmentMode == "work_study",
                noSocialActive = segmentMode == "no_social"
            )
        }
    }
    } // Box V47

    // MODAL 1: RETO LARGO (100 - 200 palabras) para "Ya terminé mi actividad"
    if (showLongChallengeModal) {
        AlertDialog(
            onDismissRequest = { showLongChallengeModal = false },
            confirmButton = {
                Button(
                    onClick = {
                        if (longUserInput == targetLongPhrase) {
                            longUserInput = ""
                            showLongChallengeModal = false
                            handleEarlyFinishSuccess()
                        }
                    },
                    enabled = longUserInput == targetLongPhrase,
                    colors = ButtonDefaults.buttonColors(containerColor = ZenOlive),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Desbloquear Ahora")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLongChallengeModal = false }) {
                    Text("Volver al Temporizador", color = ZenSage)
                }
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.EditNote, contentDescription = null, tint = ZenOlive)
                    Text("Verificación de Finalización", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Escribe el siguiente texto exactamente (con acentos, comas y puntos). Consta de ${countWords(targetLongPhrase)} palabras:",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                        color = ZenSage
                    )

                    // V43: texto copiable con SelectionContainer
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CreamBackground),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = buildHighlightedText(longUserInput, targetLongPhrase),
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 18.sp),
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = longUserInput,
                        onValueChange = { longUserInput = it },
                        placeholder = { Text("Empieza a escribir el texto aquí...", fontSize = 12.sp) },
                        modifier = Modifier.fillMaxWidth().height(140.dp),
                        shape = RoundedCornerShape(10.dp)
                    )
                }
            },
            shape = RoundedCornerShape(20.dp),
            containerColor = ZenWhite
        )
    }

    // FASE 2: MODAL DE RECOMPENSA (tiempo sobrante regalado a la siguiente actividad)
    if (showRewardModal) {
        AlertDialog(
            onDismissRequest = { showRewardModal = false },
            confirmButton = {
                Button(
                    onClick = { showRewardModal = false },
                    colors = ButtonDefaults.buttonColors(containerColor = ZenOlive),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("¡Vamos!")
                }
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Star, contentDescription = null, tint = ZenOlive)
                    Text("¡Actividad completada!", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "🎉 Terminaste esta actividad ${rewardMinutes.coerceAtLeast(0)} min antes de tiempo.",
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp
                    )
                    if (rewardNextTitle.isNotBlank()) {
                        Text(
                            text = "Los minutos sobrantes se sumaron a \"$rewardNextTitle\".",
                            fontSize = 13.sp
                        )
                    }
                    // FASE 3: recompensa completa con el historial de la sesión
                    if (rewardCompletedTitles.size > 1) {
                        Text("Actividades completadas antes de tiempo:", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        rewardCompletedTitles.forEachIndexed { idx, t ->
                            Text("• $t", fontSize = 12.sp)
                        }
                        Text(
                            text = "⏱️ Tiempo total ganado en la sesión: $rewardTotalGranted min",
                            fontWeight = FontWeight.Bold,
                            color = ZenOlive,
                            fontSize = 13.sp
                        )
                    }
                    Text(
                        text = MotivationalPhrases.REWARDS.random(),
                        fontSize = 12.sp,
                        color = ZenSage,
                        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                    )
                }
            },
            shape = RoundedCornerShape(20.dp),
            containerColor = ZenWhite
        )
    }

    // FASE 3: SELECTOR DE MÉTODO DEL RETO DE FIN ANTICIPADO
    if (showFinishMethodModal) {
        AlertDialog(
            onDismissRequest = { showFinishMethodModal = false },
            confirmButton = {},
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.TaskAlt, contentDescription = null, tint = ZenOlive)
                    Text("Elige tu reto de verificación", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Estos retos son más difíciles que una tregua: demuestran que realmente terminaste.", fontSize = 11.sp, color = ZenSage)
                    OutlinedButton(
                        onClick = {
                            showFinishMethodModal = false
                            prepareHardMathChallenge()
                            showHardMathModal = true
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ZenOlive),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ZenOlive)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Calculate, contentDescription = null)
                            Text("Operación matemática (difícil)", fontSize = 13.sp)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            showFinishMethodModal = false
                            longUserInput = ""
                            showLongChallengeModal = true
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ZenOlive),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ZenOlive)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.EditNote, contentDescription = null)
                            Text("Escribir la frase de verificación", fontSize = 13.sp)
                        }
                    }
                    OutlinedButton(
                        enabled = extConnectedLive,
                        onClick = {
                            showFinishMethodModal = false
                            extCodeInput = ""
                            extCodeMsg = "Enviando código a tu extensión…"
                            lockManager.generateExtensionChallenge { ok ->
                                extCodeMsg = if (ok) "" else "No se pudo enviar el código."
                                if (ok) {
                                    extCodeSecondsLeft = 120
                                    showExtCodeModal = true
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, if (extConnectedLive) ZenOlive else ZenSage.copy(alpha = 0.4f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = if (extConnectedLive) ZenOlive else ZenSage)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Key, contentDescription = null)
                            Column(horizontalAlignment = Alignment.Start) {
                                Text("Código de la extensión", fontSize = 13.sp)
                                Text(
                                    if (extConnectedLive) "Llega como notificación en Chrome" else "Requiere extensión conectada",
                                    fontSize = 9.sp
                                )
                            }
                        }
                    }
                }
            },
            shape = RoundedCornerShape(20.dp),
            containerColor = ZenWhite
        )
    }

    // FASE 3: RETO MATEMÁTICO DIFÍCIL
    if (showHardMathModal) {
        AlertDialog(
            onDismissRequest = { showHardMathModal = false },
            confirmButton = {
                Button(
                    onClick = {
                        if (hardMathInput.trim() == hardMathAnswer.toString()) {
                            showHardMathModal = false
                            handleEarlyFinishSuccess()
                        }
                    },
                    enabled = hardMathInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = ZenOlive),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("Validar y avanzar") }
            },
            dismissButton = {
                TextButton(onClick = { showHardMathModal = false }) { Text("Volver al Temporizador", color = ZenSage) }
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Calculate, contentDescription = null, tint = ZenOlive)
                    Text("Reto difícil: resuelve sin calculadora", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(hardMathText, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = ZenCharcoal)
                    OutlinedTextField(
                        value = hardMathInput,
                        onValueChange = { hardMathInput = it.filter { ch -> ch.isDigit() } },
                        placeholder = { Text("Tu respuesta", fontSize = 13.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )
                }
            },
            shape = RoundedCornerShape(20.dp),
            containerColor = ZenWhite
        )
    }

    // FASE 3: RETO POR CÓDIGO DE LA EXTENSIÓN (llega como notificación en Chrome)
    if (showExtCodeModal) {
        LaunchedEffect(Unit) {
            while (extCodeSecondsLeft > 0) {
                delay(1000)
                extCodeSecondsLeft--
            }
            if (showExtCodeModal) {
                showExtCodeModal = false
                lockManager.clearExtensionChallenge()
                extCodeMsg = "El código expiró. Solicita otro."
            }
        }
        AlertDialog(
            onDismissRequest = {
                showExtCodeModal = false
                lockManager.clearExtensionChallenge()
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (lockManager.validateExtensionChallenge(extCodeInput)) {
                            showExtCodeModal = false
                            lockManager.clearExtensionChallenge()
                            handleEarlyFinishSuccess()
                        } else {
                            extCodeMsg = "Código incorrecto. Revisa la notificación de Chrome."
                        }
                    },
                    enabled = extCodeInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = ZenOlive),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("Validar código") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showExtCodeModal = false
                    lockManager.clearExtensionChallenge()
                }) { Text("Cancelar", color = ZenSage) }
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Key, contentDescription = null, tint = ZenOlive)
                    Text("Ingresa el código de Chrome", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Mira la notificación de tu extensión de Chrome y teclea aquí el código de 6 dígitos.", fontSize = 12.sp)
                    OutlinedTextField(
                        value = extCodeInput,
                        onValueChange = { extCodeInput = it.filter { ch -> ch.isDigit() }.take(6) },
                        placeholder = { Text("● ● ● ● ● ●", fontSize = 14.sp, letterSpacing = 2.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )
                    Text(
                        text = if (extCodeSecondsLeft > 0) "Expira en ${extCodeSecondsLeft / 60}:${String.format("%02d", extCodeSecondsLeft % 60)}" else "",
                        fontSize = 11.sp,
                        color = ZenSage
                    )
                    if (extCodeMsg.isNotBlank()) {
                        Text(extCodeMsg, fontSize = 11.sp, color = ZenCoral)
                    }
                }
            },
            shape = RoundedCornerShape(20.dp),
            containerColor = ZenWhite
        )
    }

    // MODAL 2: TREGUA TEMPORAL (Con selector de 2 Opciones: Matemáticas o Frase de 100)
    if (showTempChallengeModal) {
        AlertDialog(
            onDismissRequest = { showTempChallengeModal = false },
            confirmButton = {
                if (tempChallengeType == "math") {
                    Button(
                        onClick = {
                            if (mathUserInput.trim() == mathCorrectAnswer.toString()) {
                                lockManager.startTempUnlock()
                                showTempChallengeModal = false
                            }
                        },
                        enabled = mathUserInput.trim() == mathCorrectAnswer.toString(),
                        colors = ButtonDefaults.buttonColors(containerColor = ZenCoral),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Verificar Respuesta")
                    }
                } else if (tempChallengeType == "phrase") {
                    Button(
                        onClick = {
                            if (mediumPhraseUserInput == mediumPhraseText) {
                                lockManager.startTempUnlock()
                                showTempChallengeModal = false
                            }
                        },
                        enabled = mediumPhraseUserInput == mediumPhraseText,
                        colors = ButtonDefaults.buttonColors(containerColor = ZenCoral),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Obtener 5 min de Tregua")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showTempChallengeModal = false }) {
                    Text("Cancelar", color = ZenSage)
                }
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.HourglassTop, contentDescription = null, tint = ZenCoral)
                    Text("Desafío de Tregua (5 Minutos)", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (tempChallengeType == "") {
                        Text(
                            text = "Elige el tipo de desafío que deseas resolver para obtener 5 minutos de acceso a tus aplicaciones permitidas:",
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                            color = ZenSage
                        )

                        // Opción 1: Problema Matemático
                        Button(
                            onClick = { prepareMathChallenge() },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = ZenOlive),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.Calculate, contentDescription = null)
                                Text("Problema Matemático Complejo")
                            }
                        }

                        // Opción 2: Frase de Enfoque (1 de 100)
                        Button(
                            onClick = { preparePhraseChallenge() },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = ZenCoral),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.FormatQuote, contentDescription = null)
                                Text("Frase de Enfoque")
                            }
                        }
                    } else if (tempChallengeType == "math") {
                        Text(
                            text = "Resuelve la siguiente operación matemática:",
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                            color = ZenSage
                        )

                        Text(
                            text = mathProblemText,
                            style = MaterialTheme.typography.displayMedium.copy(
                                fontSize = 32.sp,
                                fontWeight = FontWeight.Bold,
                                color = ZenCharcoal
                            ),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                        )

                        OutlinedTextField(
                            value = mathUserInput,
                            onValueChange = { mathUserInput = it },
                            placeholder = { Text("Ingresa el resultado numérico", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        )

                        TextButton(
                            onClick = { tempChallengeType = "" },
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        ) {
                            Text("← Cambiar tipo de desafío", fontSize = 12.sp, color = ZenSage)
                        }
                    } else if (tempChallengeType == "phrase") {
                        Text(
                            text = "Escribe la siguiente frase (${countWords(mediumPhraseText)} palabras) con acentos y comas:",
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                            color = ZenSage
                        )

                        // V43: texto copiable con SelectionContainer
                        androidx.compose.foundation.text.selection.SelectionContainer {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = CreamBackground),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    text = buildHighlightedText(mediumPhraseUserInput, mediumPhraseText),
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 18.sp),
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }

                        OutlinedTextField(
                            value = mediumPhraseUserInput,
                            onValueChange = { mediumPhraseUserInput = it },
                            placeholder = { Text("Escribe la frase aquí...", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth().height(100.dp),
                            shape = RoundedCornerShape(10.dp)
                        )

                        TextButton(
                            onClick = { tempChallengeType = "" },
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        ) {
                            Text("← Cambiar tipo de desafío", fontSize = 12.sp, color = ZenSage)
                        }
                    }
                }
            },
            shape = RoundedCornerShape(20.dp),
            containerColor = ZenWhite
        )
    }
}
