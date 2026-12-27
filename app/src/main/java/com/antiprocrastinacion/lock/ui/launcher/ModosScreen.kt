package com.antiprocrastinacion.lock.ui.launcher

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.FreeBreakfast
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.FocusPlan
import com.antiprocrastinacion.lock.FocusSegment
import com.antiprocrastinacion.lock.LockManager
import com.antiprocrastinacion.lock.maxInternalBreakBudgetMinutes
import com.antiprocrastinacion.lock.validateFocusPlan
import com.antiprocrastinacion.lock.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * V28: Pantalla de Modos — el lugar central donde se activan los distintos
 * modos de AntiProcrastinación. Cada modo tiene su propio stepper de horas y
 * minutos (sin presets fijos) y un botón de inicio, con tarjetas Zen.
 */
@Composable
fun ModosScreen(
    onBack: () -> Unit,
    onStartFocus: (Int, List<FocusSegment>?) -> Unit,
    paseoActive: Boolean,
    onTogglePaseo: () -> Unit,
    lockManager: LockManager,
    onOpenSettings: () -> Unit,
    noSocialActive: Boolean = false,
    onStartNoSocial: (Int) -> Unit = {},
    onNoSocialTregua: () -> Unit = {}
    ) {
        // V41: Estado del diálogo de reto para treguas de Sin Redes y Escuela/Trabajo
        var showTreguaChallenge by remember { mutableStateOf(false) }
        var pendingTreguaAction by remember { mutableStateOf<(() -> Unit)?>(null) }

        Scaffold(
            containerColor = CreamBackground
        ) { innerPadding ->
            Column(
            modifier = Modifier
                .fillMaxSize()
                .ambientGradients()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 12.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // V32: plan de actividades del Modo Enfoque (persistido en LockManager)
            var focusPlan by remember { mutableStateOf(lockManager.focusActivityPlan) }
            // V42: plan de acción personalizado vinculado a la próxima sesión
            var selectedActionPlanId by remember { mutableStateOf(lockManager.selectedFocusPlanId) }
            // V42.1: horario generado desde los pasos pendientes del plan vinculado.
            // Se recalcula al CAMBIAR de plan; las ediciones del usuario viven solo
            // en sessionEdits y mueren con la sesión (R2).
            var sessionLinkedPlan by remember(selectedActionPlanId) {
                mutableStateOf(
                    if (selectedActionPlanId.isBlank()) emptyList()
                    else lockManager.buildSessionScheduleForSelectedPlan()
                )
            }
            var sessionEdits by remember { mutableStateOf<List<FocusSegment>?>(null) }
            // R3-guarda: plan sin checks pendientes hoy
            var showPlanComplete by remember { mutableStateOf<String?>(null) }

            val isLinked = selectedActionPlanId.isNotBlank()
            val effectiveFocusPlan = if (isLinked) (sessionEdits ?: sessionLinkedPlan) else focusPlan
            // Cabecera estilo iOS
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Volver",
                        tint = ZenCharcoal
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Modos",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = ZenCharcoal,
                        letterSpacing = (-0.5).sp
                    )
                    Text(
                        text = "Elige un modo y configura su duración",
                        fontSize = 13.sp,
                        color = ZenSage
                    )
                }
            }

            ModeCard(
                icon = Icons.Default.Timer,
                name = "Modo Enfoque",
                description = "Bloquea distracciones y trabaja a fondo.",
    accent = ZenOlive,
    defaultMinutes = 25,
                plan = effectiveFocusPlan,
                isLinked = isLinked,
                onPlanChange = { p ->
                    if (isLinked) {
                        // R2: ediciones sobre el horario generado = solo esta sesión
                        sessionEdits = p
                    } else {
                        focusPlan = p
                        lockManager.focusActivityPlan = p
                    }
                },
                savedPlans = lockManager.focusPlans,
                selectedPlanId = selectedActionPlanId,
                onSelectPlan = { id ->
                    // R3-guarda: sin checks pendientes hoy → aviso y no se vincula
                    if (id.isNotBlank() && lockManager.pendingStepsForPlan(id).isEmpty()) {
                        showPlanComplete = lockManager.focusPlans.find { it.id == id }?.name ?: ""
                    } else {
                        selectedActionPlanId = id
                        lockManager.selectedFocusPlanId = id
                    }
                },
                onDeletePlan = { id ->
                    lockManager.deleteFocusPlan(id)
                    selectedActionPlanId = ""
                    sessionEdits = null
                }
            ) { minutes, segments -> onStartFocus(minutes, segments) }

            // V47: apartado ÚNICO del plan vinculado — línea de tiempo interactiva
            // (ver tiempo total y secuencia, EDITAR cada paso e INICIAR aquí mismo).
            if (isLinked && effectiveFocusPlan.isNotEmpty()) {
                val planError = validateFocusPlan(effectiveFocusPlan)
                val planTotal = effectiveFocusPlan.sumOf { it.durationMinutes.coerceAtLeast(1) }
                PlanActividadesCard(
                    lockManager = lockManager,
                    segments = effectiveFocusPlan,
                    onPlanChange = { newList ->
                        // V46: persistir el MODO elegido por tarea en el
                        // plan guardado (antes moría con la sesión).
                        newList.forEach { seg ->
                            if (seg.type != "rest") {
                                val prev = effectiveFocusPlan.firstOrNull {
                                    it.type != "rest" && it.title == seg.title
                                }
                                if (prev != null && prev.lockLevel != seg.lockLevel) {
                                    lockManager.setFocusPlanStepLockMode(
                                        selectedActionPlanId, seg.title, seg.lockLevel
                                    )
                                }
                            }
                        }
                        // R2: duraciones y demás ediciones siguen siendo solo sesión
                        sessionEdits = newList
                    },
                    planError = planError,
                    onStart = {
                        if (planTotal > 0 && planError == null) onStartFocus(planTotal, effectiveFocusPlan)
                    }
                )
            }

            // Aviso de plan completo (R3): invita al modo manual
            showPlanComplete?.let { planNameDone ->
                AlertDialog(
                    onDismissRequest = { showPlanComplete = null },
                    title = { Text("Este plan ya está completo") },
                    text = {
                        Text(
                            "Todos los checks de \"$planNameDone\" están marcados. Configura tu plan de actividades manual para enfocarte en otra cosa.",
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { showPlanComplete = null }) { Text("Entendido") }
                    }
                )
            }

            HairlineGradient()

            NoSocialModeCard(
                lockManager = lockManager,
                active = noSocialActive,
                onStart = onStartNoSocial,
                onTregua = {
                    pendingTreguaAction = { onNoSocialTregua() }
                    showTreguaChallenge = true
                }
            )

            HairlineGradient()

            ModeToggleCard(
                icon = Icons.Default.DirectionsWalk,
                name = "Modo Paseo",
                description = "Se activa y desactiva a voluntad, sin temporizador. RRSS, juegos y apps dopamínicas con límite de 15 min seguidos (se bloquea solo esa app), WhatsApp 20 min, música bloqueada. Cámara, llamadas, SMS y maps siempre libres.",
    accent = ZenGreen,
    active = paseoActive,
    onToggle = onTogglePaseo
            )

            HairlineGradient()

            WorkModeCard(
                lockManager = lockManager,
                onOpenSettings = onOpenSettings,
                onTregua = {
                    pendingTreguaAction = { lockManager.startWorkTregua() }
                    showTreguaChallenge = true
                }
            )

            Spacer(modifier = Modifier.height(8.dp))
        }

        // V41: Diálogo de reto para treguas de Sin Redes y Escuela/Trabajo
        if (showTreguaChallenge) {
            TreguaChallengeDialog(
                onDismiss = { showTreguaChallenge = false; pendingTreguaAction = null },
                onSuccess = {
                    showTreguaChallenge = false
                    pendingTreguaAction?.invoke()
                    pendingTreguaAction = null
                }
            )
        }
    }
}

/** Tarjeta de un modo con steppers de horas/minutos y botón de inicio. */
@Composable
private fun ModeCard(
    icon: ImageVector,
    name: String,
    description: String,
    accent: Color,
    defaultMinutes: Int,
    plan: List<FocusSegment>,
    isLinked: Boolean = false,
    onPlanChange: (List<FocusSegment>) -> Unit,
    savedPlans: List<FocusPlan> = emptyList(),
    selectedPlanId: String = "",
    onSelectPlan: (String) -> Unit = {},
    onDeletePlan: (String) -> Unit = {},
    onStart: (Int, List<FocusSegment>?) -> Unit
) {
    var hours by remember { mutableIntStateOf(0) }
    var minutes by remember { mutableIntStateOf(defaultMinutes) }

    val totalMinutes = hours * 60 + minutes
    val hasPlan = plan.isNotEmpty()
    val planTotal = plan.sumOf { it.durationMinutes.coerceAtLeast(1) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ModuleHeader(
                kicker = name.uppercase(),
                status = if (totalMinutes > 0) {
                    if (hours > 0) "Listo para sellar · $hours h $minutes min" else "Listo para sellar · $minutes min"
                } else "Elige la duración",
                statusAccent = totalMinutes > 0,
                icon = icon,
                accent = accent
            )
            Text(
                text = description,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = ZenSage
            )

            if (hasPlan) {
                // V32/V33: plan de actividades definido — el plan manda sobre los steppers
                val planWork = plan.filter { it.type != "rest" }.sumOf {
                    val n = it.internalBreakCount.coerceAtLeast(0)
                    val bm = it.internalBreakMinutes.coerceAtLeast(1)
                    (it.durationMinutes - n * bm).coerceAtLeast(0)
                }
                val planError = validateFocusPlan(plan)
                if (isLinked) {
                    // V44: el editor del plan vive en su PROPIA sección fuera de esta
                    // tarjeta, para poder configurar el modo de cada tarea por separado.
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Generado desde tu plan de acción ($planTotal min).",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ZenCharcoal,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "Configura duración, descansos y el modo de cada tarea en la línea de tiempo «PLAN DE ACTIVIDADES» más abajo.",
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            color = ZenCharcoal.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    // V47: misma línea de tiempo interactiva que el plan vinculado
                    PlanActividadesCard(
                        lockManager = null,
                        segments = plan,
                        accent = accent,
                        onPlanChange = onPlanChange
                    )
                    if (planError != null) {
                        Text(
                            text = planError,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = ZenCoral,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
            Column {
                SlideToCommit(
                    label = if (planTotal > 0) "DESLIZA PARA SELLAR · $planTotal MIN" else "EL PLAN ESTÁ VACÍO",
                    accent = accent,
                    enabled = planTotal > 0 && planError == null
                ) {
                    if (planTotal > 0) onStart(planTotal, if (isLinked) plan else null)
                }
            }
            }
            } else {
                // V50-F3: cápsula hundida única − HH:MM + con botones de 48dp
                ModeTimeStepper(
                    hours = hours,
                    minutes = minutes,
                    accent = accent
                ) { h, m ->
                    hours = h
                    minutes = m
                }

            SlideToCommit(
                label = if (hours > 0) "DESLIZA PARA INICIAR · $hours H $minutes MIN" else "DESLIZA PARA INICIAR · $minutes MIN",
                accent = accent,
                enabled = totalMinutes > 0
            ) {
                if (totalMinutes > 0) onStart(totalMinutes, null)
            }

                // V32: crear el plan a partir de la duración elegida en los steppers
                GhostButton(
                    text = "Crear plan de actividades",
                    icon = Icons.Default.Add,
                    iconTint = accent,
                    contentColor = accent,
                    borderColor = accent.copy(alpha = 0.45f),
                    height = 46.dp
                ) {
                    onPlanChange(
                        listOf(FocusSegment("work", "Actividad 1", totalMinutes.coerceAtLeast(1)))
                    )
                }
            }

            // V42: plan de acción personalizado (armado en el planificador) vinculado
            // a la próxima sesión. Al iniciar, cada bloque de trabajo marca el
            // siguiente check del plan — SOLO esos checks.
            if (savedPlans.isNotEmpty()) {
                HairlineGradient(tint = accent)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "PLAN DE ACCIÓN VINCULADO",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = ZenSage,
                        letterSpacing = 0.8.sp
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        FilterChip(
                            selected = selectedPlanId.isEmpty(),
                            onClick = { onSelectPlan("") },
                            label = { Text("Ninguno", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = ZenBgSoft,
                                selectedContainerColor = accent.copy(alpha = 0.25f),
                                selectedLabelColor = ZenCharcoal
                            )
                        )
                        savedPlans.forEach { p ->
                            FilterChip(
                                selected = selectedPlanId == p.id,
                                onClick = { onSelectPlan(p.id) },
                                label = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(p.name, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Spacer(modifier = Modifier.width(4.dp))
                                        // R3: borrar el plan guardado
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Eliminar ${p.name}",
                                            tint = ZenCharcoal.copy(alpha = 0.55f),
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .size(14.dp)
                .clickable { onDeletePlan(p.id) }
                                        )
                                    }
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = ZenBgSoft,
                                    selectedContainerColor = accent.copy(alpha = 0.25f),
                                    selectedLabelColor = ZenCharcoal
                                )
                            )
                        }
                    }
                    if (selectedPlanId.isNotEmpty()) {
                        val sel = savedPlans.find { it.id == selectedPlanId }
                        Text(
                            text = "Al iniciar: cada bloque de trabajo marcará el siguiente check de \"${sel?.name ?: ""}\" en el planificador.",
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = ZenCharcoal.copy(alpha = 0.7f)
                        )
                        if (!hasPlan) {
                            Text(
                                text = "⚠️ \"${sel?.name ?: ""}\" no tiene checks pendientes hoy: se iniciará con la duración manual.",
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = ZenCoral
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * V33: Editor del plan de actividades.
 * - Actividades: título + duración + descansos INTERNOS (se restan, la actividad se
 *   divide en bloques iguales).
 * - Descansos EXTERNOS: van entre actividades y se SUMAN al total. Solo se pueden
 *   añadir si la última fila es una actividad.
 */
@Composable
private fun FocusPlanEditor(
    plan: List<FocusSegment>,
    planTotal: Int,
    planWork: Int,
    accent: Color,
    onPlanChange: (List<FocusSegment>) -> Unit
) {
    var showHelp by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.08f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "EDITAR SECUENCIA",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    letterSpacing = 0.5.sp
                )
                Text(
                    text = "Duración, descansos internos y modo de cada paso.",
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    color = ZenSage
                )
            }
            // Botón de ayuda "!"
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(30.dp)
            .clip(CircleShape)
            .border(1.dp, accent.copy(alpha = 0.6f), CircleShape)
            .clickable { showHelp = true },
        contentAlignment = Alignment.Center
    ) {
        Text(text = "!", color = accent, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            TextButton(onClick = { onPlanChange(emptyList()) }) {
                Text(text = "Quitar", fontSize = 12.sp, color = ZenSage)
            }
        }

        plan.forEachIndexed { index, seg ->
            if (seg.type == "rest") {
                FocusBreakRow(
                    seg = seg,
                    onUpdate = { updated ->
                        onPlanChange(plan.toMutableList().also { it[index] = updated })
                    },
                    onDelete = {
                        onPlanChange(plan.toMutableList().also { it.removeAt(index) })
                    }
                )
            } else {
                FocusActivityRow(
                    seg = seg,
                    accent = accent,
                    onUpdate = { updated ->
                        onPlanChange(plan.toMutableList().also { it[index] = updated })
                    },
                    onDelete = {
                        onPlanChange(plan.toMutableList().also { it.removeAt(index) })
                    }
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val workCount = plan.count { it.type != "rest" }
            OutlinedButton(
                onClick = {
                    onPlanChange(plan + FocusSegment("work", "Actividad ${workCount + 1}", 25))
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
            ) {
                Icon(Icons.Default.Add, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                Text(text = "Actividad", fontSize = 12.sp, color = accent)
            }
            OutlinedButton(
                onClick = { onPlanChange(plan + FocusSegment("rest", "", 5)) },
                enabled = plan.isNotEmpty() && plan.last().type != "rest",
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                border = BorderStroke(1.dp, ZenGreen.copy(alpha = 0.5f))
            ) {
                Icon(Icons.Default.Add, contentDescription = null, tint = if (plan.isNotEmpty() && plan.last().type != "rest") ZenGreen else ZenSage.copy(alpha = 0.4f), modifier = Modifier.size(16.dp))
                Text(text = "Descanso", fontSize = 12.sp, color = if (plan.isNotEmpty() && plan.last().type != "rest") ZenGreen else ZenSage.copy(alpha = 0.6f))
            }
        }
    }

    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = {
                Text("Cómo funciona el plan", fontWeight = FontWeight.Bold, color = ZenCharcoal)
            },
            text = {
                Text(
                    text = "• DESCANSO DENTRO de una actividad: se resta de su tiempo y la actividad se divide en bloques iguales.\nEj: actividad de 2 h con 2 descansos de 20 min → 3 bloques de ~26 min + 2 descansos.\n\n• DESCANSO ENTRE actividades: se suma al total.\nEj: actividad 50 min + descanso 10 + actividad 20 min = 80 min de enfoque.\n\nUn descanso exterior necesita una actividad después. Si queda al final, el plan no se puede iniciar.\n\nCada cambio de actividad o descanso suena una alarma automática de 5 s.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = ZenCharcoal
                )
            },
            confirmButton = {
                TextButton(onClick = { showHelp = false }) {
                    Text("Entendido", color = ZenOlive, fontWeight = FontWeight.Bold)
                }
            },
            containerColor = ZenWhite
        )
    }
}

/** Control compacto "− valor +" con etiqueta, para steppers de duración y descansos. */
@Composable
private fun MiniStepper(
    label: String,
    value: Int,
    tint: Color,
    onDec: () -> Unit,
    onInc: () -> Unit,
    unit: String = "min",
    decEnabled: Boolean = true,
    incEnabled: Boolean = true
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(text = label, fontSize = 9.sp, fontWeight = FontWeight.Medium, color = ZenSage, maxLines = 1)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(9.dp))
                .background(tint.copy(alpha = 0.10f))
        ) {
            IconButton(onClick = onDec, enabled = decEnabled, modifier = Modifier.size(30.dp)) {
                Icon(
                    Icons.Default.Remove,
                    contentDescription = "Quitar",
                    tint = if (decEnabled) tint else ZenSage.copy(alpha = 0.4f),
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = if (unit.isEmpty()) "$value" else "$value $unit",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = ZenCharcoal,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
            IconButton(onClick = onInc, enabled = incEnabled, modifier = Modifier.size(30.dp)) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = "Añadir",
                    tint = if (incEnabled) tint else ZenSage.copy(alpha = 0.4f),
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

/** Fila de actividad: título, duración total, descansos internos y vista previa de bloques. */
@Composable
private fun FocusActivityRow(
    seg: FocusSegment,
    accent: Color,
    onUpdate: (FocusSegment) -> Unit,
    onDelete: () -> Unit
) {
    val n = seg.internalBreakCount.coerceIn(0, 6)
    val bm = seg.internalBreakMinutes.coerceIn(1, 60)
    val workPerBlock = if (n == 0) seg.durationMinutes else (seg.durationMinutes - n * bm) / (n + 1)
    val budget = maxInternalBreakBudgetMinutes(seg.durationMinutes)
    val maxCount = if (bm > 0) minOf(6, budget / bm) else 0
    val maxBm = if (n > 0) (budget / n).coerceIn(1, 30) else 30

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.06f))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            OutlinedTextField(
                value = seg.title,
                onValueChange = { onUpdate(seg.copy(title = it)) },
                modifier = Modifier.weight(1f),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                singleLine = true,
                placeholder = { Text("Nombre de la actividad", fontSize = 12.sp) },
                shape = RoundedCornerShape(10.dp)
            )
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Eliminar actividad", tint = ZenSage, modifier = Modifier.size(18.dp))
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MiniStepper(
                label = "DURACIÓN",
                value = seg.durationMinutes,
                tint = accent,
                onDec = { onUpdate(seg.copy(durationMinutes = (seg.durationMinutes - 1).coerceAtLeast(1))) },
                onInc = { onUpdate(seg.copy(durationMinutes = (seg.durationMinutes + 1).coerceAtMost(480))) }
            )
            MiniStepper(
                label = "DESCANSOS DENTRO",
                value = n,
                unit = "",
                tint = ZenGreen,
                onDec = { onUpdate(seg.copy(internalBreakCount = (n - 1).coerceAtLeast(0))) },
                onInc = { onUpdate(seg.copy(internalBreakCount = (n + 1).coerceAtMost(maxCount))) },
                incEnabled = n < maxCount
            )
        }

        // V44: modo de bloqueo de ESTA tarea (independiente del resto del plan).
        // "total" | "work_study" | "no_social" | "none"
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "MODO DE ESTA TAREA",
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = ZenSage,
                letterSpacing = 0.5.sp
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val currentLevel = seg.lockLevel ?: "total"
                listOf("total" to "Total", "work_study" to "Trabajo", "no_social" to "Redes", "none" to "Libre").forEach { (level, label) ->
                    val sel = currentLevel == level
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (sel) accent else Color.Transparent)
                            .border(1.dp, if (sel) accent else accent.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                            .clickable { onUpdate(seg.copy(lockLevel = level)) }
                            .padding(vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 10.sp,
                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                            color = if (sel) Color.White else ZenSage,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        if (n > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.05f))
                    .padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MiniStepper(
                    label = "CADA DESCANSO",
                    value = bm,
                    tint = ZenGreen,
                    onDec = { onUpdate(seg.copy(internalBreakMinutes = (bm - 1).coerceAtLeast(1))) },
                    onInc = { onUpdate(seg.copy(internalBreakMinutes = (bm + 1).coerceAtMost(maxBm))) },
                    incEnabled = bm < maxBm
                )
                Text(
                    text = "→ ${n + 1} bloques de ~${workPerBlock} min",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = ZenSage,
                    textAlign = TextAlign.End
                )
            }
            Text(
                text = "Máximo de descansos internos: $budget min en total (15% del tiempo de la actividad).",
                fontSize = 10.sp,
                color = ZenSage,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** Fila de descanso exterior: va entre dos actividades y suma al total. */
@Composable
private fun FocusBreakRow(
    seg: FocusSegment,
    onUpdate: (FocusSegment) -> Unit,
    onDelete: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(ZenSoftGreen)
            .border(1.dp, ZenGreen.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(ZenGreen)
            )
            Text(
                text = "Descanso (entre actividades)",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = ZenCharcoal,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Eliminar descanso", tint = ZenSage, modifier = Modifier.size(18.dp))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            MiniStepper(
                label = "DURACIÓN",
                value = seg.durationMinutes,
                tint = ZenGreen,
                onDec = { onUpdate(seg.copy(durationMinutes = (seg.durationMinutes - 1).coerceAtLeast(1))) },
                onInc = { onUpdate(seg.copy(durationMinutes = (seg.durationMinutes + 1).coerceAtMost(120))) }
            )
        }
    }
}

/**
 * V30: Tarjeta del Modo Sin Redes. Bloquea RRSS/juegos/navegadores salvo WhatsApp
 * (límite 30 min seguidos; al superarlo, cooldown de 5 min con TODAS las apps
 * bloqueadas y sin tregua). Tregua propia de 5 min (cooldown de 10 min entre
 * treguas). No se puede desactivar hasta que acabe el tiempo programado.
 */
@Composable
private fun NoSocialModeCard(
    lockManager: LockManager,
    active: Boolean,
    onStart: (Int) -> Unit,
    onTregua: () -> Unit
) {
    var hours by remember { mutableIntStateOf(0) }
    var minutes by remember { mutableIntStateOf(lockManager.noSocialDefaultMinutes) }
    val totalMinutes = hours * 60 + minutes
    var tick by remember { mutableIntStateOf(0) }

    // Refrescar cada segundo mientras el modo esté activo (cuenta atrás).
    LaunchedEffect(active) {
        while (active) {
            delay(1_000)
            tick++
        }
    }

    val remainingMs = lockManager.noSocialRemainingMs()
    val inCooldown = lockManager.isNoSocialAllBlocked()
    val inTregua = lockManager.isNoSocialTempUnlocked()
    val treguaCooldown = lockManager.isNoSocialTreguaCooldown()

    val accent = if (active) ZenCoral else ZenSage

    val statusText = when {
        !active -> "Inactivo - elige la duración y desliza para sellar"
        inCooldown -> "Cooldown de ${LockManager.NOSOCIAL_ALL_BLOCKED_MINUTES} min: TODAS las apps bloqueadas (sin tregua). Superaste el límite de WhatsApp."
        inTregua -> "Tregua de ${LockManager.NOSOCIAL_TREGUA_MINUTES} min ACTIVA - todo abierto. Quedan ${formatDuration(lockManager.noSocialTreguaRemainingMs())}"
        else -> "ACTIVO - RRSS, juegos y navegadores bloqueados. Quedan ${formatDuration(remainingMs)}"
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ModuleHeader(
                kicker = "SIN REDES",
                status = statusText,
                statusAccent = active,
                icon = Icons.Default.VisibilityOff,
                accent = accent
            )
            Text(
                text = "Sin RRSS, juegos ni navegadores. WhatsApp permitido 30 min seguidos. No se puede desactivar hasta que acabe.",
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = ZenSage
            )
            if (active) {
                Text(
                    text = formatDuration(remainingMs),
                    fontSize = 46.sp,
                    lineHeight = 50.sp,
                    fontWeight = FontWeight.ExtraLight,
                    color = if (inTregua) ZenOlive else ZenCoral,
                    textAlign = TextAlign.Center,
                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!inCooldown) {
                    GhostButton(
                        text = when {
                            inTregua -> "Tregua activa (${formatDuration(lockManager.noSocialTreguaRemainingMs())})"
                            treguaCooldown -> "Tregua en cooldown (10 min entre treguas)"
                            else -> "Pedir tregua (${LockManager.NOSOCIAL_TREGUA_MINUTES} min)"
                        },
                        icon = Icons.Default.Timer,
                        iconTint = ZenCoral,
                        contentColor = ZenCoral,
                        borderColor = ZenCoral.copy(alpha = 0.45f),
                        pill = true,
                        height = 44.dp,
                        enabled = !treguaCooldown
                    ) { onTregua() }
                }
            } else {
                ModeTimeStepper(
                    hours = hours,
                    minutes = minutes,
                    accent = ZenCoral
                ) { h, m ->
                    hours = h
                    minutes = m
                }
                SlideToCommit(
                    label = if (hours > 0) "DESLIZA PARA SELLAR · $hours H $minutes MIN" else "DESLIZA PARA SELLAR · $minutes MIN",
                    accent = ZenCoral,
                    enabled = totalMinutes > 0
                ) {
                    if (totalMinutes > 0) onStart(totalMinutes)
                }
            }
        }
    }
}

/** Formatea milisegundos como "1 h 5 min" / "35 min". */
private fun formatDuration(millis: Long): String {
    val totalMin = (millis / 60_000L).coerceAtLeast(0)
    val h = totalMin / 60
    val m = totalMin % 60
    return when {
        h > 0 && m > 0 -> "$h h $m min"
        h > 0 -> "$h h"
        else -> "$m min"
    }
}
@Composable
private fun ModeToggleCard(
    icon: ImageVector,
    name: String,
    description: String,
    accent: Color,
    active: Boolean,
    onToggle: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ModuleHeader(
                kicker = name.uppercase(),
                status = if (active) "ON · se desactiva a voluntad" else "OFF · toca el interruptor para activarlo",
                statusAccent = active,
                icon = icon,
                accent = if (active) accent else ZenSage
            )
            Text(
                text = description,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = ZenSage
            )
            RockerSwitch(active = active, accent = accent, onToggle = onToggle)
        }
    }
}


@Composable
private fun WorkModeCard(
    lockManager: LockManager,
    onOpenSettings: () -> Unit,
    onTregua: () -> Unit = {}
) {
    var workActiveNow by remember { mutableStateOf(lockManager.isWorkModeActive()) }
    val configuredDays = lockManager.workSchedule.size

    LaunchedEffect(Unit) {
        while (true) {
            workActiveNow = lockManager.isWorkModeActive()
            delay(1_000)
        }
    }

    val accent = if (workActiveNow) ZenGreen else ZenSage

    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ModuleHeader(
                kicker = "ESCUELA · TRABAJO",
                status = when {
                    workActiveNow -> "ACTIVO ahora · distracciones bloqueadas"
                    configuredDays == 0 -> "Sin horario configurado"
                    else -> "Automático según tu horario ($configuredDays días)"
                },
                statusAccent = workActiveNow,
                icon = Icons.Default.School,
                accent = accent
            )
            Text(
                text = "Se activa y desactiva SOLO por horario (Lunes a Viernes). Sin botón físico: mientras estás en clase o trabajo, las apps que distraen quedan bloqueadas automáticamente.",
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = ZenSage
            )

            if (workActiveNow) {
                val inTregua = lockManager.isWorkTreguaActive()
                val treguaCooldown = lockManager.isWorkTreguaCooldown()
                GhostButton(
                    text = when {
                        inTregua -> "Tregua activa (${(lockManager.workTreguaRemainingMs() / 60_000L).coerceAtLeast(1)} min)"
                        treguaCooldown -> "Tregua en cooldown (10 min entre treguas)"
                        else -> "Pedir tregua (5 min)"
                    },
                    icon = Icons.Default.Timer,
                    iconTint = ZenOlive,
                    contentColor = ZenOlive,
                    borderColor = ZenOlive.copy(alpha = 0.45f),
                    pill = true,
                    height = 44.dp,
                    enabled = !inTregua && !treguaCooldown
                ) {
                    onTregua()
                }
            }

            GhostButton(
                text = "Configurar horario en Ajustes",
                icon = Icons.Default.Settings,
                iconTint = ZenOlive,
                contentColor = ZenOlive,
                borderColor = ZenOlive.copy(alpha = 0.45f),
                pill = true,
                height = 44.dp
            ) {
                onOpenSettings()
            }
        }
    }
}


/**
 * V50-F3: steppers de duración unificados — UNA cápsula hundida `− HH:MM +`.
 * Botones de 48dp (los de 32dp no respondían bien); tocar HH o MM elige qué
 * unidad mueven las flechas (misma física que el héroe de Sueño).
 */
@Composable
private fun ModeTimeStepper(
    hours: Int,
    minutes: Int,
    accent: Color,
    onSet: (h: Int, m: Int) -> Unit
) {
    var editHour by remember { mutableStateOf(false) }

    fun apply(deltaMin: Int) {
        val total = hours * 60 + minutes + deltaMin
        if (total < 0 || total > 23 * 60 + 59) return
        onSet(total / 60, total % 60)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        ModeStepButton(icon = Icons.Default.Remove, accent = accent) { apply(if (editHour) -60 else -1) }
        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.padding(horizontal = 14.dp)
        ) {
            ModeUnitDigit(
                value = String.format(Locale.getDefault(), "%02d", hours),
                active = editHour,
                accent = accent,
                onClick = { editHour = true }
            )
            Text(
                text = ":",
                fontSize = 40.sp,
                lineHeight = 52.sp,
                fontWeight = FontWeight.ExtraLight,
                color = ZenCharcoal.copy(alpha = 0.35f),
                modifier = Modifier.padding(horizontal = 2.dp)
            )
            ModeUnitDigit(
                value = String.format(Locale.getDefault(), "%02d", minutes),
                active = !editHour,
                accent = accent,
                onClick = { editHour = false }
            )
        }
        ModeStepButton(icon = Icons.Default.Add, accent = accent) { apply(if (editHour) 60 else 1) }
    }
}

/** Dígito de la cápsula; la unidad inactiva va atenuada. */
@Composable
private fun ModeUnitDigit(value: String, active: Boolean, accent: Color, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            fontSize = 44.sp,
            lineHeight = 50.sp,
            fontWeight = FontWeight.ExtraLight,
            color = if (active) accent else ZenCharcoal.copy(alpha = 0.32f),
            textAlign = TextAlign.Center,
            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
            modifier = Modifier.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .size(width = 22.dp, height = 3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (active) accent else Color.Transparent)
        )
    }
}

/**
 * V50-B F4: cabecera de módulo de modo - espina de color vertical + kicker
 * editorial en mayúsculas + estado vivo con punto, sin círculo de icono.
 */
@Composable
private fun ModuleHeader(
    kicker: String,
    status: String,
    statusAccent: Boolean,
    icon: ImageVector,
    accent: Color
) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp, end = 14.dp)
                .size(width = 4.dp, height = 38.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(accent)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = kicker,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.5.sp,
                color = accent
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(if (statusAccent) accent else ZenSage.copy(alpha = 0.55f))
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = status,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    fontWeight = if (statusAccent) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (statusAccent) accent else ZenSage
                )
            }
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent.copy(alpha = 0.5f),
            modifier = Modifier
                .padding(start = 10.dp, top = 2.dp)
                .size(18.dp)
        )
    }
}

/**
 * V50-B F4: sello deslizante para iniciar una sesión - arrastrar la perilla
 * hasta el final sella el inicio; soltar antes hace que vuelva con spring.
 * La fricción del gesto ES el ritual de compromiso.
 */
@Composable
private fun SlideToCommit(
    label: String,
    accent: Color,
    enabled: Boolean = true,
    onCommit: () -> Unit
) {
    var fired by remember { mutableStateOf(false) }
    val frac = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(29.dp))
            .background(ZenBgSoft)
    ) {
        val density = LocalDensity.current
        val knobSize = 50.dp
        val maxTravelPx = with(density) { (maxWidth - knobSize - 8.dp).toPx() }.coerceAtLeast(1f)

        Text(
            text = label,
            fontSize = 10.sp,
            letterSpacing = 2.sp,
            fontWeight = FontWeight.SemiBold,
            color = ZenSage,
            modifier = Modifier.align(Alignment.Center)
        )

        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 4.dp)
                .offset(x = with(density) { (frac.value * maxTravelPx).toDp() })
                .size(knobSize)
                .shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(if (enabled) accent else ZenSage.copy(alpha = 0.5f))
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            scope.launch {
                                if (frac.value >= 0.92f && !fired) {
                                    fired = true
                                    onCommit()
                                }
                                frac.animateTo(0f, tween(durationMillis = 260))
                                fired = false
                            }
                        },
                        onDragCancel = {
                            scope.launch { frac.animateTo(0f, tween(durationMillis = 260)) }
                        }
                    ) { change, dragAmount ->
                        change.consume()
                        scope.launch {
                            frac.snapTo((frac.value + dragAmount / maxTravelPx).coerceIn(0f, 1f))
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (frac.value >= 0.85f) Icons.Default.Check else Icons.Default.KeyboardArrowRight,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

/**
 * V50-B F4: interruptor físico para el Modo Paseo - pista ancha con perilla
 * de muelle y etiqueta ON/OFF, en lugar del Switch de Material.
 */
@Composable
private fun RockerSwitch(active: Boolean, accent: Color, onToggle: () -> Unit) {
    val x = remember { Animatable(if (active) 1f else 0f) }
    LaunchedEffect(active) {
        x.animateTo(if (active) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 390f))
    }
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(width = 74.dp, height = 38.dp)
            .clip(RoundedCornerShape(19.dp))
            .background(if (active) accent else ZenBgSoft)
            .then(
                if (active) Modifier else Modifier.border(
                    BorderStroke(1.dp, ZenSage.copy(alpha = 0.35f)),
                    RoundedCornerShape(19.dp)
                )
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onToggle() },
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            text = if (active) "ON" else "OFF",
            fontSize = 9.sp,
            letterSpacing = 1.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (active) Color.White.copy(alpha = 0.85f) else ZenSage,
            modifier = Modifier
                .align(if (active) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 11.dp)
        )
        Box(
            modifier = Modifier
                .offset(x = 4.dp + (36.dp * x.value))
                .size(30.dp)
                .shadow(3.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (x.value > 0.5f) Icons.Default.Check else Icons.Default.Close,
                contentDescription = null,
                tint = if (x.value > 0.5f) accent else ZenSage,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
private fun ModeStepButton(icon: ImageVector, accent: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(Color.Transparent)
            .border(1.dp, accent.copy(alpha = 0.35f), CircleShape)
            .pressScale(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
    }
}

// ================================================================================
// V47 · PLAN DE ACTIVIDADES — interfaz ÚNICA del plan vigente.
// Línea de tiempo con: tiempo general destacado, tiempo por tarea/descanso,
// qué sigue tras cada paso, modo de bloqueo por tarea y estado en vivo.
// =================================================================================

/** Número de fases Pomodoro que genera un segmento al expandirse:
 *  descanso=1; tarea con N descansos internos = 2N+1 bloques de trabajo. */
private fun segmentPhaseCount(seg: FocusSegment): Int =
    if (seg.type == "rest") 1 else seg.internalBreakCount.coerceAtLeast(0) * 2 + 1

/** "4 h 05 min" / "37 min" para el total destacado de la cabecera. */
private fun fmtTotalMin(min: Int): String {
    val h = min / 60
    val m = min % 60
    return if (h > 0) "$h h ${"%02d".format(Locale.US, m)} min" else "$min min"
}

@Composable
private fun PlanActividadesCard(
    lockManager: LockManager?,
    segments: List<FocusSegment>,
    accent: Color = ZenOlive,
    onPlanChange: ((List<FocusSegment>) -> Unit)? = null,
    planError: String? = null,
    onStart: (() -> Unit)? = null
) {
    // Reloj vivo: refresca cada segundo para el resaltado y la cuenta regresiva
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000)
        }
    }

    val lm = lockManager
    val sessionOn = lm != null && lm.isLocked
    val phases = if (lm != null && lm.isLocked) lm.pomodoroPhases else emptyList()
    val livePhaseIdx = phases.indexOfFirst { it.startTime <= nowMs && nowMs < it.endTime }

    // Editable solo cuando NO hay sesión activa y hay callback de edición
    val editable = onPlanChange != null && !sessionOn
    var showHelp by remember { mutableStateOf(false) }

    // Mapear la fase viva → fila del plan replicando la expansión de buildPlanSchedule
    var accPhases = 0
    var liveRow = -1
    var rowsDoneBeforeLive = 0
    if (livePhaseIdx >= 0) {
        for ((i, seg) in segments.withIndex()) {
            val count = segmentPhaseCount(seg)
            if (livePhaseIdx < accPhases + count) { liveRow = i; break }
            accPhases += count
            rowsDoneBeforeLive++
        }
    }
    val livePhase = phases.getOrNull(livePhaseIdx)

    val totalMin = segments.sumOf { it.durationMinutes.coerceAtLeast(1) }
    val restMin = segments.filter { it.type == "rest" }.sumOf { it.durationMinutes.coerceAtLeast(1) }
    val taskCount = segments.count { it.type != "rest" }
    // Numeración consecutiva SOLO de tareas (los descansos no llevan número)
    val taskNumbers = remember(segments) {
        var n = 0
        segments.map { if (it.type == "rest") 0 else ++n }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 6.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 0.dp, vertical = 0.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // ─────────────── Cabecera: título + TIEMPO GENERAL ───────────────
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(ZenOlive.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Timer, contentDescription = null, tint = ZenOlive, modifier = Modifier.size(22.dp))
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PLAN DE ACTIVIDADES",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = ZenCharcoal,
                        letterSpacing = 0.3.sp
                    )
                    Text(
                        text = "$taskCount ${if (taskCount == 1) "tarea" else "tareas"} · $restMin min de descanso",
                        fontSize = 12.sp,
                        color = ZenSage
                    )
                }
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(28.dp)
            .clip(CircleShape)
            .border(1.dp, accent.copy(alpha = 0.55f), CircleShape)
            .clickable { showHelp = true },
        contentAlignment = Alignment.Center
    ) {
        Text(text = "?", color = accent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = fmtTotalMin(totalMin),
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = ZenOlive
                    )
                    Text(
                        text = "TIEMPO TOTAL",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = ZenSage,
                        letterSpacing = 1.sp
                    )
                }
            }

            // ─────────────── Estado en vivo: progreso + paso actual ───────────────
            if (sessionOn && livePhase != null && phases.isNotEmpty()) {
                val frac = runCatching {
                    val s0 = phases.first().startTime
                    val sN = phases.last().endTime
                    ((nowMs - s0).toFloat() / (sN - s0).coerceAtLeast(1)).coerceIn(0.02f, 1f)
                }.getOrDefault(0.02f)
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(ZenSage.copy(alpha = 0.20f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(frac)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(3.dp))
                                .background(ZenGreen)
                        )
                    }
                    Text(
                        text = "● En curso: " +
                            livePhase.title.ifBlank { if (livePhase.type == "rest") "Descanso" else "Enfoque" } +
                            " · quedan " + fmtMmSs((livePhase.endTime - nowMs).coerceAtLeast(0)),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = ZenGreen
                    )
                }
            }

            // ─────────────── Línea de tiempo ───────────────
            segments.forEachIndexed { i, seg ->
                val next = segments.getOrNull(i + 1)
                val nextLabel = when {
                    next == null -> "fin del plan"
                    next.type == "rest" -> "descanso de ${next.durationMinutes.coerceAtLeast(1)} min"
                    else -> "tarea «" + next.title.take(18).let { if (next.title.length > 18) "$it…" else it } + "»"
                }
                if (editable) {
                    PlanEditRow(
                        seg = seg,
                        number = taskNumbers.getOrElse(i) { i + 1 },
                        accent = accent,
                        isFirst = i == 0,
                        isLast = i == segments.lastIndex,
                        onUpdate = { updated ->
                            onPlanChange?.invoke(segments.toMutableList().also { it[i] = updated })
                        },
                        onDelete = {
                            onPlanChange?.invoke(segments.toMutableList().also { it.removeAt(i) })
                        }
                    )
                } else {
                    TimelineStepRow(
                        number = taskNumbers.getOrElse(i) { i + 1 },
                        seg = seg,
                        state = when {
                            i == liveRow -> StepState.LIVE
                            liveRow >= 0 && i < rowsDoneBeforeLive -> StepState.DONE
                            else -> StepState.PENDING
                        },
                        nextLabel = nextLabel,
                        isFirst = i == 0,
                        isLast = i == segments.lastIndex,
                        accent = accent
                    )
                }
            }
            if (segments.isEmpty()) {
                Text(
                    text = "Sin pasos todavía. Añade tu primera actividad abajo.",
                    fontSize = 12.sp,
                    color = ZenSage,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // ─────────────── Pie: añadir pasos / error / iniciar ───────────────
            if (editable) {
                val canAddRest = segments.isNotEmpty() && segments.last().type != "rest"
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onPlanChange?.invoke(segments + FocusSegment("work", "Actividad ${taskCount + 1}", 25)) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                        Text(text = "Actividad", fontSize = 12.sp, color = accent)
                    }
                    OutlinedButton(
                        onClick = { onPlanChange?.invoke(segments + FocusSegment("rest", "", 5)) },
                        enabled = canAddRest,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        border = BorderStroke(1.dp, ZenGreen.copy(alpha = if (canAddRest) 0.5f else 0.2f))
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = if (canAddRest) ZenGreen else ZenSage.copy(alpha = 0.4f), modifier = Modifier.size(16.dp))
                        Text(text = "Descanso", fontSize = 12.sp, color = if (canAddRest) ZenGreen else ZenSage.copy(alpha = 0.6f))
                    }
                }
            }
            if (planError != null) {
                Text(
                    text = planError,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = ZenCoral,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (onStart != null) {
                Button(
                    onClick = onStart,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent,
                        contentColor = if (accent.luminance() > 0.5f) Color(0xFF1B252E) else Color.White
                    ),
                    enabled = totalMin > 0 && planError == null
                ) {
                    Text(
                        text = "Iniciar plan ($totalMin min)",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = {
                Text("Cómo funciona el plan", fontWeight = FontWeight.Bold, color = ZenCharcoal)
            },
            text = {
                Text(
                    text = "• DESCANSO DENTRO de una actividad: se resta de su tiempo y la actividad se divide en bloques iguales.\nEj: actividad de 2 h con 2 descansos de 20 min → 3 bloques de ~26 min + 2 descansos.\n\n• DESCANSO ENTRE actividades: se suma al total.\nEj: actividad 50 min + descanso 10 + actividad 20 min = 80 min de enfoque.\n\nUn descanso exterior necesita una actividad después. Si queda al final, el plan no se puede iniciar.\n\nToca el título de una tarea para renombrarla. Cada cambio de paso suena una alarma automática de 5 s.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = ZenCharcoal
                )
            },
            confirmButton = {
                TextButton(onClick = { showHelp = false }) {
                    Text("Entendido", color = accent, fontWeight = FontWeight.Bold)
                }
            },
            containerColor = ZenWhite
        )
    }
}

private enum class StepState { PENDING, LIVE, DONE }

@Composable
private fun TimelineStepRow(
    number: Int,
    seg: FocusSegment,
    state: StepState,
    nextLabel: String,
    isFirst: Boolean,
    isLast: Boolean,
    accent: Color = ZenOlive
) {
    val isRest = seg.type == "rest"
    val stepAccent = if (isRest) ZenSage else accent

    Row(
        modifier = Modifier.height(IntrinsicSize.Min),
        verticalAlignment = Alignment.Top
    ) {
        // ── Riel vertical: línea arriba + nodo + línea abajo ──
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxHeight().width(32.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(if (isFirst) 6.dp else 14.dp)
                    .background(ZenSage.copy(alpha = 0.35f))
            )
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(
                        when (state) {
                            StepState.DONE, StepState.LIVE -> ZenGreen
                            else -> stepAccent
                        }
                    )
                    .then(
                        if (state == StepState.LIVE)
                            Modifier.border(2.dp, ZenGreen.copy(alpha = 0.30f), CircleShape)
                        else Modifier
                    ),
                contentAlignment = Alignment.Center
            ) {
                when {
                    state == StepState.DONE -> Icon(
                        Icons.Default.Check, contentDescription = null,
                        tint = Color.White, modifier = Modifier.size(15.dp)
                    )
                    isRest -> Icon(
                        Icons.Default.FreeBreakfast, contentDescription = null,
                        tint = Color.White, modifier = Modifier.size(13.dp)
                    )
                    else -> Text(
                        text = "$number",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            if (!isLast) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .weight(1f)
                        .background(ZenSage.copy(alpha = 0.35f))
                )
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        // ── Tarjeta del paso ──
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    when (state) {
                        StepState.LIVE -> ZenSoftBlue.copy(alpha = 0.50f)
                        StepState.DONE -> Color(0xFFF1F5F1)
                        else -> CreamBackground
                    }
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Fila 1: título + estado + duración
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = seg.title.ifBlank { if (isRest) "Descanso" else "Actividad" },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (state == StepState.PENDING) ZenCharcoal else ZenCharcoal.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (state == StepState.LIVE) {
                    Text(
                        text = "AHORA",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(ZenGreen)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = "${seg.durationMinutes.coerceAtLeast(1)} min",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = stepAccent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(stepAccent.copy(alpha = 0.12f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            // Fila 2: modo + descansos internos + qué sigue
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                if (!isRest) {
                    val (label, dotColor, chipBg) = modeChipFor(seg.lockLevel)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(chipBg)
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(dotColor))
                        Text(text = label, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = ZenCharcoal)
                    }
                    if (seg.internalBreakCount > 0) {
                        Text(
                            text = "+${seg.internalBreakCount} descanso(s) de ${seg.internalBreakMinutes} min",
                            fontSize = 10.sp,
                            color = ZenSage
                        )
                    }
                } else {
                    Text(
                        text = "DESCANSO",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = ZenSage,
                        letterSpacing = 0.8.sp
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "→ luego: $nextLabel",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = ZenSage
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(8.dp))
}

/** Modo → (etiqueta, color del punto, fondo del chip). */
private fun modeChipFor(level: String?): Triple<String, Color, Color> = when (level) {
    "work_study" -> Triple("TRABAJO", Color(0xFF4C7DD9), Color(0xFFEAF1FC))
    "no_social" -> Triple("REDES", Color(0xFFE09B3D), Color(0xFFFDF3E3))
    "none" -> Triple("LIBRE", Color(0xFF58A66A), Color(0xFFEBF5EC))
    else -> Triple("TOTAL", Color(0xFFD95A63), Color(0xFFFBEBEC))
}

private fun fmtMmSs(ms: Long): String {
    val totalSec = ms / 1000
    return "%d:%02d".format(Locale.US, totalSec / 60, totalSec % 60)
}

// ================================================================================
// V47 · Fila EDITABLE de la línea de tiempo (solo fuera de sesión).
// Mismo riel visual que TimelineStepRow, pero con controles: renombrar (toca el
// título), duración, descansos internos, modo por tarea y eliminar.
// =================================================================================
@Composable
private fun PlanEditRow(
    seg: FocusSegment,
    number: Int,
    accent: Color,
    isFirst: Boolean,
    isLast: Boolean,
    onUpdate: (FocusSegment) -> Unit,
    onDelete: () -> Unit
) {
    val isRest = seg.type == "rest"
    val stepAccent = if (isRest) ZenSage else accent
    val n = seg.internalBreakCount.coerceIn(0, 6)
    val bm = seg.internalBreakMinutes.coerceIn(1, 60)
    val workPerBlock = if (n == 0) seg.durationMinutes else (seg.durationMinutes - n * bm) / (n + 1)
    val budget = maxInternalBreakBudgetMinutes(seg.durationMinutes)
    val maxCount = if (bm > 0) minOf(6, budget / bm) else 0
    val maxBm = if (n > 0) (budget / n).coerceIn(1, 30) else 30

    var showRename by remember { mutableStateOf(false) }
    var renameText by remember(seg.title) { mutableStateOf(seg.title) }

    Row(
        modifier = Modifier.height(IntrinsicSize.Min),
        verticalAlignment = Alignment.Top
    ) {
        // ── Riel vertical idéntico al de la vista en vivo ──
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxHeight().width(32.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(if (isFirst) 6.dp else 14.dp)
                    .background(ZenSage.copy(alpha = 0.35f))
            )
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(stepAccent),
                contentAlignment = Alignment.Center
            ) {
                if (isRest) {
                    Icon(Icons.Default.FreeBreakfast, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
                } else {
                    Text(text = "$number", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (!isLast) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .weight(1f)
                        .background(ZenSage.copy(alpha = 0.35f))
                )
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        // ── Controles del paso ──
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(CreamBackground)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = seg.title.ifBlank { if (isRest) "Descanso (entre actividades)" else "Actividad" },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ZenCharcoal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(enabled = !isRest) { renameText = seg.title; showRename = true }
                )
                IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Eliminar paso", tint = ZenSage, modifier = Modifier.size(17.dp))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MiniStepper(
                    label = "DURACIÓN",
                    value = seg.durationMinutes,
                    tint = stepAccent,
                    onDec = { onUpdate(seg.copy(durationMinutes = (seg.durationMinutes - 1).coerceAtLeast(1))) },
                    onInc = { onUpdate(seg.copy(durationMinutes = (seg.durationMinutes + 1).coerceAtMost(480))) }
                )
                if (!isRest) {
                    MiniStepper(
                        label = "DESCANSOS DENTRO",
                        value = n,
                        unit = "",
                        tint = ZenGreen,
                        onDec = { onUpdate(seg.copy(internalBreakCount = (n - 1).coerceAtLeast(0))) },
                        onInc = { onUpdate(seg.copy(internalBreakCount = (n + 1).coerceAtMost(maxCount))) },
                        incEnabled = n < maxCount
                    )
                }
            }

            if (!isRest) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "MODO DE ESTA TAREA",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = ZenSage,
                        letterSpacing = 0.5.sp
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        val currentLevel = seg.lockLevel ?: "total"
                        listOf("total" to "Total", "work_study" to "Trabajo", "no_social" to "Redes", "none" to "Libre").forEach { (level, label) ->
                            val sel = currentLevel == level
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (sel) stepAccent else Color.Transparent)
                                    .border(1.dp, if (sel) stepAccent else stepAccent.copy(alpha = 0.35f), RoundedCornerShape(7.dp))
                                    .clickable { onUpdate(seg.copy(lockLevel = level)) }
                                    .padding(vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 9.5.sp,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                    color = if (sel) Color.White else ZenSage,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                if (n > 0) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            MiniStepper(
                                label = "CADA DESCANSO",
                                value = bm,
                                tint = ZenGreen,
                                onDec = { onUpdate(seg.copy(internalBreakMinutes = (bm - 1).coerceAtLeast(1))) },
                                onInc = { onUpdate(seg.copy(internalBreakMinutes = (bm + 1).coerceAtMost(maxBm))) },
                                incEnabled = bm < maxBm
                            )
                            Text(
                                text = "→ ${n + 1} bloques de ~$workPerBlock min",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = ZenSage,
                                textAlign = TextAlign.End
                            )
                        }
                        Text(
                            text = "Máximo de descansos internos: $budget min en total (15% del tiempo de la actividad).",
                            fontSize = 10.sp,
                            color = ZenSage,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }

    if (showRename) {
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text("Renombrar tarea", fontWeight = FontWeight.Bold, color = ZenCharcoal) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onUpdate(seg.copy(title = renameText.trim().ifEmpty { seg.title }))
                    showRename = false
                }) { Text("Guardar", color = accent, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showRename = false }) { Text("Cancelar", color = ZenSage) }
            },
            containerColor = ZenWhite
        )
    }
}
