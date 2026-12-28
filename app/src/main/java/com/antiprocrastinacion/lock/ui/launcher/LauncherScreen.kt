package com.antiprocrastinacion.lock.ui.launcher

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.HomeAlign
import com.antiprocrastinacion.lock.HomeLayoutDefaults
import com.antiprocrastinacion.lock.HomeWidgetItem
import com.antiprocrastinacion.lock.HomeWidgetSize
import com.antiprocrastinacion.lock.HomeWidgetType
import com.antiprocrastinacion.lock.LauncherUtils
import com.antiprocrastinacion.lock.LockManager
import com.antiprocrastinacion.lock.PhraseGenerator
import com.antiprocrastinacion.lock.R
import com.antiprocrastinacion.lock.ZenNote
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatAlignLeft
import androidx.compose.material.icons.filled.FormatAlignRight
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.painterResource
import kotlin.math.abs
import com.antiprocrastinacion.lock.ui.theme.GhostButton
import com.antiprocrastinacion.lock.ui.theme.PrimaryButton
import com.antiprocrastinacion.lock.ui.theme.ZenBgSoft
import com.antiprocrastinacion.lock.ui.theme.ZenOlive
import com.antiprocrastinacion.lock.ui.theme.ZenSage
import com.antiprocrastinacion.lock.ui.theme.CreamBackground
import com.antiprocrastinacion.lock.ui.theme.ambientGradients
import com.antiprocrastinacion.lock.ui.theme.dotGrid
import com.antiprocrastinacion.lock.ui.theme.editLongPress
import com.antiprocrastinacion.lock.ui.theme.editOutline
import com.antiprocrastinacion.lock.ui.theme.pressScale
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Home del launcher.
 * - Reloj real en vivo.
 * - Widgets con aspecto translúcido de material (esquinas redondeadas, cabecera de widget).
 * - Widget de Modo Enfoque con steppers de horas y minutos (sin presets fijos).
 * - Grid de apps propias + Dock inferior.
 * - Acceso a la pantalla de Modos.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun LauncherScreen(
    lockManager: LockManager,
    onOpenNotes: () -> Unit,
    onOpenSleepCycle: () -> Unit,
    onOpenOrganizer: () -> Unit,
    onOpenAppDrawer: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenModes: () -> Unit,
    onOpenAi: () -> Unit = {},
    onStartFocus: (Int) -> Unit,
    paseoActive: Boolean,
    onTogglePaseo: () -> Unit,
    noSocialActive: Boolean = false,
    onStartNoSocial: (Int) -> Unit = {},
    onNoSocialTregua: () -> Unit = {},
    appGrayscaleManualEnabled: Boolean = false,
    onToggleAppGrayscale: () -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var recentNotes by remember { mutableStateOf<List<ZenNote>>(emptyList()) }

    var isDefaultHome by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        isDefaultHome = withContext(kotlinx.coroutines.Dispatchers.IO) {
            LauncherUtils.isDefaultHome(context)
        }
    }

    LaunchedEffect(Unit) {
        lockManager.observeNotes { updated ->
            recentNotes = updated.take(3)
        }
    }

    // Reloj en vivo (se actualiza cada segundo)
    var now by remember { mutableStateOf(LocalTime.now()) }
    val launcherScrollState = rememberScrollState()
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalTime.now()
            delay(1_000)
        }
    }

    LaunchedEffect(launcherScrollState.value) {
        TutorialPositionState.scrollY = launcherScrollState.value.toFloat()
        TutorialPositionState.maxScrollY = launcherScrollState.maxValue.toFloat()
    }
    LaunchedEffect(Unit) {
        TutorialPositionState.scrollState = launcherScrollState
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBackground)
            .ambientGradients()
            .dotGrid(color = LchText.copy(alpha = 0.04f))
    ) {
        // V41: Estado del diálogo de reto para tregua de Sin Redes
        var showTreguaChallenge by remember { mutableStateOf(false) }
        var pendingTreguaAction by remember { mutableStateOf<(() -> Unit)?>(null) }

        // V49: lienzo personalizable (orden/tamaño/visibilidad persistidos)
        var homeLayout by remember {
            mutableStateOf(
                lockManager.homeLayout().filterNot { it.type == HomeWidgetType.GRIS }
            )
        }
        var homeEditing by remember { mutableStateOf(false) }
        var homeAlign by remember { mutableStateOf(lockManager.homeAlign()) }
        var showAddSheet by remember { mutableStateOf(false) }

        // V50-F1: tap en cualquier zona vacía del fondo sale del modo edición
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { if (homeEditing) homeEditing = false }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(launcherScrollState)
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(16.dp)) // Dynamic Island

            // ---- Reloj (widget principal del home) ----
            Box(modifier = Modifier.tutorialAnchor("clock")) {
                ClockWidget(now = now, align = homeAlign)
            }

            Spacer(modifier = Modifier.height(14.dp))

            // ---- V49: lienzo de widgets (reordenables en modo edición) ----
            HomeCanvas(
                lockManager = lockManager,
                recentNotes = recentNotes,
                isEditing = homeEditing,
                layout = homeLayout,
                align = homeAlign,
                onLayoutChange = { newLayout ->
                    homeLayout = newLayout
                    lockManager.saveHomeLayout(newLayout)
                },
                paseoActive = paseoActive,
                onTogglePaseo = onTogglePaseo,
                noSocialActive = noSocialActive,
                onStartFocus = onStartFocus,
                onStartNoSocial = onStartNoSocial,
                onNoSocialTregua = {
                    pendingTreguaAction = onNoSocialTregua
                    showTreguaChallenge = true
                },
                onOpenModes = onOpenModes,
                onOpenNotes = onOpenNotes,
                onOpenOrganizer = onOpenOrganizer,
                onOpenSleepCycle = onOpenSleepCycle,
                scrollState = launcherScrollState,
                onEnterEdit = { homeEditing = true }
            )
            Spacer(modifier = Modifier.height(14.dp))

            // ---- Paso 6 & 11: Música en 2º plano (OEMB/Lark) + Planificador 2027 + widgets externos ----
            MusicWidgetCard()
            Spacer(modifier = Modifier.height(12.dp))
            Plan2027WidgetCard()
            Spacer(modifier = Modifier.height(12.dp))
            ExternalWidgetsSection(isEditing = homeEditing, onEnterEdit = { homeEditing = true })
            Spacer(modifier = Modifier.height(14.dp))

            // ---- Widget: Modo Paseo (activa/desactiva a voluntad) ----

            // ---- V39: Widgets en mosaico (Notas, Tareas, Sueño, Modos) -> ahora en el lienzo ----

            // ---- Aviso: convertir en Inicio real ----
            if (!isDefaultHome) {
                Spacer(modifier = Modifier.height(16.dp))
                HomeRoleCard(onRequest = { LauncherUtils.requestHomeRole(context) })
            }

            Spacer(modifier = Modifier.height(20.dp))

            // ---- Grid de apps propias ----
            Box(modifier = Modifier.tutorialAnchor("appgrid")) {
                AppGrid(
                    onOpenNotes = onOpenNotes,
                    onOpenSleepCycle = onOpenSleepCycle,
                    onOpenOrganizer = onOpenOrganizer,
                    onOpenModes = onOpenModes,
                    onOpenAi = onOpenAi
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // ---- Dock ----
            Box(modifier = Modifier.tutorialAnchor("dock")) {
                Dock(onOpenAppDrawer = onOpenAppDrawer, onOpenSettings = onOpenSettings)
            }

            Spacer(modifier = Modifier.height(8.dp))
        }

        // V49: logo de la app siempre visible, discreto, esquina superior derecha
        Image(
            painter = painterResource(R.drawable.app_logo),
            contentDescription = null,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 24.dp, end = 20.dp)
                .size(20.dp)
                .alpha(0.55f)
                .clip(RoundedCornerShape(5.dp))
        )

        // V50-F1: controles del modo edición (la entrada es por long-press en un bloque)
        if (homeEditing) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 112.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AlignPill(
                    icon = Icons.Default.FormatAlignLeft,
                    selected = homeAlign == HomeAlign.LEFT
                ) {
                    homeAlign = HomeAlign.LEFT; lockManager.saveHomeAlign(homeAlign)
                }
                AlignPill(
                    icon = Icons.Default.FormatAlignCenter,
                    selected = homeAlign == HomeAlign.CENTER
                ) {
                    homeAlign = HomeAlign.CENTER; lockManager.saveHomeAlign(homeAlign)
                }
                AlignPill(
                    icon = Icons.Default.FormatAlignRight,
                    selected = homeAlign == HomeAlign.RIGHT
                ) {
                    homeAlign = HomeAlign.RIGHT; lockManager.saveHomeAlign(homeAlign)
                }
                EditPill(label = "Restablecer", primary = false) {
                    homeLayout = HomeLayoutDefaults.list()
                        .filterNot { it.type == HomeWidgetType.GRIS }
                    lockManager.resetHomeLayout()
                }
                EditPill(label = "Agregar", primary = false) { showAddSheet = true }
                // V50-F1c: solo la palomita (el texto "Listo" parecía un acróstico)
                AlignPill(icon = Icons.Default.Check, selected = true) {
                    homeEditing = false
                }
            }
        }

        // V50-F1: hoja para rescatar widgets ocultos sin rehacer el diseño
        if (showAddSheet) {
            ModalBottomSheet(
                onDismissRequest = { showAddSheet = false },
                containerColor = LchSurface,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 30.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Agregar",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = LchText,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    val ocultos = HomeWidgetType.values().filter { t ->
                        t != HomeWidgetType.GRIS && homeLayout.none { it.type == t && it.visible }
                    }
                    if (ocultos.isEmpty()) {
                        Text(text = "No hay nada oculto.", fontSize = 13.sp, color = LchMuted)
                    } else {
                        ocultos.forEach { t ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        homeLayout = homeLayout.map {
                                            if (it.type == t) it.copy(visible = true) else it
                                        }
                                        lockManager.saveHomeLayout(homeLayout)
                                        showAddSheet = false
                                    }
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    tint = ZenOlive,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(text = homeWidgetLabel(t), fontSize = 14.sp, color = LchText)
                            }
                        }
                    }
                }
            }
        }

        // V41: Diálogo de reto para tregua de Sin Redes
        if (showTreguaChallenge) {
            TreguaChallengeDialog(
                onDismiss = {
                    showTreguaChallenge = false
                    pendingTreguaAction = null
                },
                onSuccess = {
                    showTreguaChallenge = false
                    pendingTreguaAction?.invoke()
                    pendingTreguaAction = null
                }
            )
        }
    }
}

/** V50-F1: cabecera editorial — hora gigante, fecha debajo, alineación configurable. */
@Composable
private fun ClockWidget(now: LocalTime, align: HomeAlign) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp, bottom = 6.dp),
        horizontalAlignment = when (align) {
            HomeAlign.LEFT -> Alignment.Start
            HomeAlign.CENTER -> Alignment.CenterHorizontally
            HomeAlign.RIGHT -> Alignment.End
        }
    ) {
        Text(
            text = now.format(DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())),
            fontSize = 88.sp,
            lineHeight = 90.sp,
            fontWeight = FontWeight.Thin,
            color = LchText,
            letterSpacing = (-3).sp,
            textAlign = when (align) {
                HomeAlign.LEFT -> TextAlign.Left
                HomeAlign.CENTER -> TextAlign.Center
                HomeAlign.RIGHT -> TextAlign.Right
            },
            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(2.dp))
        val dayLabel = java.time.LocalDate.now()
            .format(DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", Locale.getDefault()))
        Text(
            text = dayLabel.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() },
            fontSize = 14.sp,
            color = LchMuted,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.3.sp,
            textAlign = when (align) {
                HomeAlign.LEFT -> TextAlign.Left
                HomeAlign.CENTER -> TextAlign.Center
                HomeAlign.RIGHT -> TextAlign.Right
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** V30: píldora compacta para activar a voluntad la escala de grises PROPIA de la app
 *  (desatura solo la interfaz del launcher). `lockedOn` bloquea el switch: no se puede
 *  apagar mientras haya un modo activo que fuerce el gris. */
@Composable
private fun AppGrayscalePill(
    enabled: Boolean,
    lockedOn: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(if (enabled) LchAccent.copy(alpha = 0.10f) else LchWidgetBg)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(LchAccent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Palette,
                contentDescription = null,
                tint = LchAccent,
                modifier = Modifier.size(17.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Escala de grises",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = LchText
            )
            Text(
                text = when {
                    lockedOn -> "Forzado por un modo activo"
                    enabled -> "Solo la interfaz de la app"
                    else -> "Solo la interfaz de la app"
                },
                fontSize = 10.sp,
                color = if (enabled) LchAccent else LchMuted
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = { if (!lockedOn) onToggle() },
            enabled = !lockedOn,
            modifier = Modifier.scale(0.8f)
        )
    }
}

/** Widget de Modo Enfoque: selector de modo + steppers de horas y minutos. */
@Composable
private fun FocusModeWidget(
    onStartFocus: (Int) -> Unit,
    onOpenModes: () -> Unit
) {
    var hours by remember { mutableIntStateOf(0) }
    var minutes by remember { mutableIntStateOf(25) }

    val totalMinutes = hours * 60 + minutes

    Column(
        modifier = Modifier.widgetCard(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ModeWidgetHeader(
            icon = Icons.Default.Timer,
            title = "MODO ENFOQUE",
            subtitle = "Tiempo de concentración sin distracciones",
            trailing = {
                IconButton(onClick = onOpenModes) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "Ver todos los modos",
                        tint = LchMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        )

        Spacer(modifier = Modifier.height(14.dp))

        // Steppers: horas | minutos
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TimeStepColumn(
                label = "HORAS",
                value = hours,
                onDec = { if (hours > 0) hours-- },
                onInc = { if (hours < 23) hours++ }
            )
            Text(
                text = ":",
                fontSize = 40.sp,
                fontWeight = FontWeight.Light,
                color = LchMuted,
                modifier = Modifier.padding(top = 18.dp)
            )
            TimeStepColumn(
                label = "MINUTOS",
                value = minutes,
                onDec = {
                    if (minutes > 0) minutes-- else if (hours > 0) { minutes = 59; hours-- }
                },
                onInc = {
                    if (minutes < 59) minutes++ else if (hours < 23) { minutes = 0; hours++ }
                }
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Botón iniciar
        PrimaryButton(
            text = if (hours > 0) "Iniciar · $hours h $minutes min" else "Iniciar · $minutes min",
            icon = Icons.Default.Timer,
            enabled = totalMinutes > 0,
            height = 52.dp,
            onClick = { if (totalMinutes > 0) onStartFocus(totalMinutes) }
        )
    }
}

/** Widget de Modo Paseo: interruptor físico de activación voluntaria sin temporizador. */
@Composable
private fun PaseoModeWidget(
    paseoActive: Boolean,
    onTogglePaseo: () -> Unit
) {
    Column(
        modifier = Modifier.widgetCard(isActive = paseoActive),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ModeWidgetHeader(
            icon = Icons.Default.DirectionsWalk,
            title = "MODO PASEO",
            subtitle = if (paseoActive) "Activo: vive el momento" else "RRSS 15 min · WhatsApp 20 min · música bloqueada",
            trailing = {
                PaseoRockerSwitch(active = paseoActive, onToggle = onTogglePaseo)
            }
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (paseoActive)
                "ACTIVO · se desactiva a voluntad"
            else
                "Sin temporizador. Al pasear, solo las apps con límite se bloquearán al alcanzarlo.",
            fontSize = 11.sp,
            fontWeight = if (paseoActive) FontWeight.Bold else FontWeight.Normal,
            color = if (paseoActive) LchAccent else LchMuted,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * V50-B F5: interruptor físico del widget Paseo — misma lengua que el Panel
 * de Sellado de Modos: pista ancha, perilla con muelle y micro-etiqueta ON/OFF.
 */
@Composable
private fun PaseoRockerSwitch(active: Boolean, onToggle: () -> Unit) {
    val x = remember { Animatable(if (active) 1f else 0f) }
    LaunchedEffect(active) {
        x.animateTo(if (active) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 390f))
    }
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(width = 64.dp, height = 34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(if (active) LchAccent else LchWidgetBg)
            .then(
                if (active) Modifier else Modifier.border(
                    BorderStroke(1.dp, LchWidgetBorder),
                    RoundedCornerShape(17.dp)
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
            fontSize = 8.sp,
            letterSpacing = 1.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (active) LchOnAccent.copy(alpha = 0.85f) else LchMuted,
            modifier = Modifier
                .align(if (active) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 9.dp)
        )
        Box(
            modifier = Modifier
                .offset(x = 4.dp + (26.dp * x.value))
                .size(26.dp)
                .shadow(3.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (x.value > 0.5f) Icons.Default.Check else Icons.Default.Close,
                contentDescription = null,
                tint = if (x.value > 0.5f) LchAccent else LchMuted,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

/**
 * V30: Widget del Modo Sin Redes. Muestra el estado en vivo (activo, cooldown,
 * tregua) con un botón de tregua. Cuando está inactivo, abre la pantalla de
 * Modos para configurar la duración.
 */
@Composable
private fun NoSocialModeWidget(
    lockManager: LockManager,
    active: Boolean,
    onStartNoSocial: (Int) -> Unit,
    onNoSocialTregua: () -> Unit,
    onOpenModes: () -> Unit
) {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(active) {
        while (active) {
            delay(1_000)
            tick++
        }
    }

    val inCooldown = lockManager.isNoSocialAllBlocked()
    val inTregua = lockManager.isNoSocialTempUnlocked()
    val treguaCooldown = lockManager.isNoSocialTreguaCooldown()

    val subtitle = when {
        !active -> "Sin RRSS 30 min · tregua 5 min"
        inCooldown -> "Cooldown ${LockManager.NOSOCIAL_ALL_BLOCKED_MINUTES} min: todo bloqueado"
        inTregua -> "Tregua activa: quedan ${(lockManager.noSocialTreguaRemainingMs() / 60_000L).coerceAtLeast(1)} min"
        else -> "Activo: quedan ${(lockManager.noSocialRemainingMs() / 60_000L).coerceAtLeast(1)} min"
    }

    Column(
        modifier = Modifier.widgetCard(isActive = active, activeTint = LchWarm),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ModeWidgetHeader(
            icon = Icons.Default.VisibilityOff,
            title = "MODO SIN REDES",
            subtitle = subtitle,
            iconTint = LchWarm
        )
        Spacer(modifier = Modifier.height(10.dp))

        if (active) {
            Text(
                text = when {
                    inCooldown -> "Superaste el límite de 30 min de WhatsApp. Sin tregua disponible."
                    else -> "WhatsApp permitido (30 min). RRSS, juegos y navegadores bloqueados."
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = LchWarm,
                textAlign = TextAlign.Center
            )
            if (!inCooldown) {
                PrimaryButton(
                    text = when {
                        inTregua -> "Tregua activa"
                        treguaCooldown -> "Tregua en cooldown"
                        else -> "Pedir tregua (5 min)"
                    },
                    enabled = !treguaCooldown,
                    height = 42.dp,
                    fontSize = 13,
                    containerColor = LchWarm,
                    onClick = onNoSocialTregua
                )
            }
        } else {
            Text(
                text = "No se puede desactivar una vez iniciado. Toca para configurar la duración.",
                fontSize = 11.sp,
                color = LchMuted,
                textAlign = TextAlign.Center
            )
            GhostButton(
                text = "Configurar en Modos",
                height = 42.dp,
                onClick = onOpenModes
            )
        }
    }
}

/**
 * V41: Widget del Modo Escuela/Trabajo en el home.
 * Muestra estado en vivo (activo con countdown, WhatsApp restante, próximo bloque).
 */
@Composable
private fun WorkModeWidget(lockManager: LockManager) {
    val active = lockManager.isWorkModeActive()
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(active) {
        while (active) {
            delay(1_000)
            tick++
        }
    }

    val endMs = lockManager.workModeEndMillis()
    val remainingMin = if (active && endMs > 0) ((endMs - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1) else 0
    val whatsAppRemaining = lockManager.workWhatsAppRemainingMs()
    val whatsAppCooldown = lockManager.isWorkWhatsAppCooldown()

    val subtitle = when {
        !active -> {
            val sched = lockManager.workSchedule
            if (sched.isNotEmpty()) {
                val dayNames = listOf("", "Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom")
                val today = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK)
                val todayIso = when (today) { java.util.Calendar.MONDAY -> 1; java.util.Calendar.TUESDAY -> 2; java.util.Calendar.WEDNESDAY -> 3; java.util.Calendar.THURSDAY -> 4; java.util.Calendar.FRIDAY -> 5; java.util.Calendar.SATURDAY -> 6; else -> 7 }
                val todaySched = sched.firstOrNull { it.day == todayIso }
                if (todaySched != null) {
                    val startH = todaySched.startMinute / 60
                    val startM = todaySched.startMinute % 60
                    val endH = todaySched.endMinute / 60
                    val endM = todaySched.endMinute % 60
                    "Hoy: ${String.format("%02d:%02d", startH, startM)}–${String.format("%02d:%02d", endH, endM)}"
                } else "Sin horario hoy"
            } else "Sin horario configurado"
        }
        whatsAppCooldown -> "Activo · WhatsApp en cooldown"
        active -> "Activo · quedan ~$remainingMin min"
        else -> ""
    }

    Column(
        modifier = Modifier.widgetCard(isActive = active),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ModeWidgetHeader(
            icon = Icons.Default.School,
            title = "MODO ESCUELA/TRABAJO",
            subtitle = subtitle
        )

        if (active && whatsAppRemaining > 0) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "WhatsApp: ${(whatsAppRemaining / 60_000L).coerceAtLeast(1)} min restantes",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = LchAccent
            )
        }
    }
}

/** Columna de stepper (label + botones −/valor/+) estilo contador de iOS. */
@Composable
private fun TimeStepColumn(
    label: String,
    value: Int,
    onDec: () -> Unit,
    onInc: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = LchMuted,
            letterSpacing = 0.8.sp
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            StepButton(icon = Icons.Default.Remove, onClick = onDec)
            Text(
                text = String.format(Locale.getDefault(), "%02d", value),
                fontSize = 40.sp,
                fontWeight = FontWeight.Light,
                color = LchText,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(64.dp)
            )
            StepButton(icon = Icons.Default.Add, onClick = onInc)
        }
    }
}

@Composable
private fun StepButton(icon: ImageVector, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(40.dp)
            .clip(CircleShape)
            .background(LchAccent.copy(alpha = 0.12f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = LchAccent,
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * V39: Mosaico tipo Pinterest. Reparte los widgets en columnas empaquetando cada
 * tarjeta en la columna que en ese momento va más corta, con un hueco fijo e igual
 * (máximo = mínimo) igual que el grid de notas. Así una tarjeta baja no deja un
 * hueco grande hasta la siguiente.
 */
@Composable
private fun PinterestMasonry(
    modifier: Modifier = Modifier,
    columns: Int = 2,
    spacing: Dp = 14.dp,
    items: List<@Composable () -> Unit>
) {
    val spacingPx = with(LocalDensity.current) { spacing.toPx() }
    SubcomposeLayout(modifier = modifier) { constraints ->
        if (items.isEmpty()) {
            return@SubcomposeLayout layout(0, 0) {}
        }

        val itemWidth = (constraints.maxWidth - (spacingPx * (columns - 1)).roundToInt()) / columns
        val itemConstraints = constraints.copy(minWidth = itemWidth, maxWidth = itemWidth)
        val placeables = items.mapIndexed { i, item ->
            subcompose("widget$i", item)[0].measure(itemConstraints)
        }

        val columnHeights = FloatArray(columns)
        val placements = Array(placeables.size) { IntArray(2) } // [columna, top]

        placeables.forEachIndexed { idx, placeable ->
            var shortest = 0
            for (c in 1 until columns) {
                if (columnHeights[c] < columnHeights[shortest]) shortest = c
            }
            placements[idx][0] = shortest
            placements[idx][1] = columnHeights[shortest].roundToInt()
            columnHeights[shortest] += placeable.height.toFloat() + spacingPx
        }

        val totalHeight = (columnHeights.maxOrNull() ?: 0f) - spacingPx
        layout(constraints.maxWidth, totalHeight.roundToInt().coerceAtLeast(0)) {
            placeables.forEachIndexed { idx, placeable ->
                val col = placements[idx][0]
                placeable.place(
                    x = (col * (itemWidth + spacingPx)).roundToInt(),
                    y = placements[idx][1]
                )
            }
        }
    }
}

/** V50-F1: bloque editorial abierto — kicker (icono + título) + contenido, sin caja. */
@Composable
private fun ZenWidgetCard(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val clickModifier = if (onClick != null) modifier.pressScale(onClick = onClick) else modifier
    val a = LocalHomeAlign.current
    Column(
        modifier = clickModifier.padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = alignH(a)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(LchAccent.copy(alpha = 0.13f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = LchAccent,
                    modifier = Modifier.size(12.dp)
                )
            }
            Text(
                text = title.uppercase(Locale.getDefault()),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = LchMuted,
                letterSpacing = 1.6.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        content()
    }
}

/** Tarjeta para establecer la app como Inicio real del dispositivo. */
@Composable
private fun HomeRoleCard(onRequest: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(LchWidgetBg.copy(alpha = 0.55f))
            .border(1.dp, LchWidgetBorder, RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(imageVector = Icons.Default.Home, contentDescription = null, tint = LchAccent, modifier = Modifier.size(18.dp))
            Text(text = "Hazme tu Inicio", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = LchText)
        }
        Text(
            text = "Pulsa Inicio en tu teléfono y este launcher (reloj, notas, frases y modos) aparecerá de inmediato, sin distracciones.",
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = LchMuted
        )
        PrimaryButton(
            text = "Establecer como Inicio",
            height = 42.dp,
            fontSize = 13,
            onClick = onRequest
        )
    }
}

/** V38: Widget de acceso directo a las apps favoritas fijadas por el usuario
 *  (se fijan con pulsación larga desde el cajón de aplicaciones). */
@Composable
private fun FavoritesWidget(lockManager: LockManager) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var favorites by remember { mutableStateOf(lockManager.homeFavorites()) }
    var appsByPkg by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    // V39: mismo aviso que el cajón al abrir apps distractoras o restringidas por un modo.
    var restrictedPkg by remember { mutableStateOf<String?>(null) }
    var nudgePkg by remember { mutableStateOf<String?>(null) }
    var lastNudgeMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            val map = LauncherUtils.getLauncherApps(context)
                .associate { it.packageName to it.label }
            appsByPkg = map
        }
    }

    // Se actualiza cada segundo para reflejar cambios hechos desde el cajón.
    LaunchedEffect(Unit) {
        while (true) {
            favorites = lockManager.homeFavorites()
            delay(1_000)
        }
    }

    ZenWidgetCard(icon = Icons.Default.Star, title = "Favoritos") {
        if (favorites.isEmpty()) {
            Text(
                text = "Mantén pulsada una app en el cajón para fijarla aquí.",
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = LchMuted,
                textAlign = alignT(LocalHomeAlign.current)
            )
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                items(favorites, key = { it }) { pkg ->
                    FavoriteAppTile(
                        pkg = pkg,
                        label = appsByPkg[pkg] ?: pkg,
                        onClick = {
                            val label = appsByPkg[pkg] ?: pkg
                            val workTregua = lockManager.isWorkTreguaActive()
                            val workBlocked = !workTregua &&
                                LauncherUtils.isDistractionPackage(pkg) &&
                                lockManager.isWorkModeActive() &&
                                !LauncherUtils.isWorkModeAppAllowed(pkg)
                            val noSocialBlocked = lockManager.isNoSocialPackageBlockedNow(pkg)
                            when {
                                workBlocked || noSocialBlocked -> restrictedPkg = pkg
                                lockManager.isWorkModeActive() && LauncherUtils.isWhatsApp(pkg) -> {
                                    if (lockManager.isWorkWhatsAppAvailable()) {
                                        lockManager.startWorkWhatsAppSessionIfNeeded()
                                        LauncherUtils.launchApp(context, pkg)
                                    } else {
                                        restrictedPkg = pkg
                                    }
                                }
                                LauncherUtils.isDistractionPackage(pkg) -> {
                                    lastNudgeMessage = PhraseGenerator.drawerNudge(label, lastNudgeMessage)
                                    nudgePkg = pkg
                                }
                                else -> LauncherUtils.launchApp(context, pkg)
                            }
                        }
                    )
                }
            }
        }
    }

    // V39: diálogo de app restringida por un modo (igual que en el cajón)
    restrictedPkg?.let { pkg ->
        val label = appsByPkg[pkg] ?: pkg
        AlertDialog(
            onDismissRequest = { restrictedPkg = null },
            containerColor = LchWidgetBg,
            shape = RoundedCornerShape(24.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = Icons.Default.Block,
                        contentDescription = null,
                        tint = LchWarm,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "App restringida",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = LchText
                    )
                }
            },
            text = {
                val isWhatsAppTimeout = lockManager.isWorkModeActive() && LauncherUtils.isWhatsApp(pkg)
                val isNoSocialBlock = lockManager.isNoSocialPackageBlockedNow(pkg)
                // V41: mostrar tiempo restante de cooldown o de ventana
                val timeInfo = when {
                    isWhatsAppTimeout -> {
                        val cd = lockManager.workWhatsAppCooldownRemainingMs()
                        val rem = lockManager.workWhatsAppRemainingMs()
                        when {
                            cd > 0 -> "Cooldown: ${(cd / 60_000L).coerceAtLeast(1)} min restantes."
                            rem > 0 -> "Quedan ${(rem / 60_000L).coerceAtLeast(1)} min de ventana."
                            else -> ""
                        }
                    }
                    isNoSocialBlock -> {
                        val rem = lockManager.noSocialRemainingMs()
                        if (rem > 0) "Quedan ${(rem / 60_000L).coerceAtLeast(1)} min del modo." else ""
                    }
                    else -> ""
                }
                Text(
                    text = when {
                        isWhatsAppTimeout ->
                            "Agotaste el tiempo de WhatsApp en el Modo Escuela/Trabajo.\n\n${timeInfo}\nVuelve a tus clases o trabajo; podrás usarla de nuevo en el próximo bloque."
                        isNoSocialBlock ->
                            "$label no está disponible durante el Modo Sin Redes.\n\n${timeInfo}\nVuelve cuando termine, o pide una tregua de 5 minutos desde Modos."
                        else ->
                            "$label está atenuada porque distrae.\n\n¿De verdad la necesitas ahora o solo buscas perder el tiempo?"
                    },
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = LchMuted
                )
            },
            confirmButton = {
                Button(
                    onClick = { restrictedPkg = null },
                    colors = ButtonDefaults.buttonColors(containerColor = LchAccent),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Entendido", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // V39: diálogo de aviso personalizado al tocar una app distractora sin modo activo
    nudgePkg?.let { pkg ->
        val label = appsByPkg[pkg] ?: pkg
        AlertDialog(
            onDismissRequest = { nudgePkg = null },
            containerColor = LchWidgetBg,
            shape = RoundedCornerShape(24.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = LchAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "¿Abrir $label?",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = LchText
                    )
                }
            },
            text = {
                Text(
                    text = lastNudgeMessage ?: "Esta app suele robarte tiempo.",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = LchMuted
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { nudgePkg = null },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, LchWidgetBorder)
                    ) {
                        Text("Cancelar", fontSize = 13.sp, color = LchText)
                    }
                    Button(
                        onClick = {
                            nudgePkg = null
                            LauncherUtils.launchApp(context, pkg)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = LchAccent),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Abrir", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        )
    }
}

@Composable
private fun FavoriteAppTile(pkg: String, label: String, onClick: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val bitmap = remember(pkg) { LauncherUtils.getAppIconBitmapCached(context, pkg) }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(LchWidgetBg),
            contentAlignment = Alignment.Center
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = label,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            } else {
                Text(
                    text = label.take(1).uppercase(Locale.getDefault()),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = LchMuted
                )
            }
        }
        Text(
            text = label,
            fontSize = 10.sp,
            color = LchText,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(58.dp),
            textAlign = TextAlign.Center
        )
    }
}

/** Grid de iconos de apps propias con etiqueta (estilo home de iOS). */
@Composable
private fun AppGrid(
    onOpenNotes: () -> Unit,
    onOpenSleepCycle: () -> Unit,
    onOpenOrganizer: () -> Unit,
    onOpenModes: () -> Unit,
    onOpenAi: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        AppIconTile(icon = Icons.Default.EditNote, label = "Notas", onClick = onOpenNotes)
        AppIconTile(icon = Icons.Default.Bedtime, label = "Sueño", onClick = onOpenSleepCycle)
        AppIconTile(icon = Icons.Default.Checklist, label = "Tareas", onClick = onOpenOrganizer)
        AppIconTile(icon = Icons.Default.Tune, label = "Modos", onClick = onOpenModes)
        AppIconTile(icon = Icons.Default.AutoAwesome, label = "IA", onClick = onOpenAi)
    }
}

@Composable
private fun AppIconTile(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .pressScale(onClick = onClick)
            .clip(RoundedCornerShape(18.dp))
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(LchAccent, LchAccent.copy(alpha = 0.78f))
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = LchOnAccent,
                modifier = Modifier.size(28.dp)
            )
        }
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = LchText,
            maxLines = 1
        )
    }
}

/** Dock inferior con acceso al cajón de apps y a los ajustes. */
@Composable
private fun Dock(onOpenAppDrawer: () -> Unit, onOpenSettings: () -> Unit) {
    val shape = RoundedCornerShape(26.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(10.dp, shape, spotColor = androidx.compose.ui.graphics.Color(0x1A2C302E))
            .clip(shape)
            .background(LchWidgetBg)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        DockTile(icon = Icons.Default.Apps, label = "Aplicaciones", onClick = onOpenAppDrawer)
        DockTile(icon = Icons.Default.Settings, label = "Ajustes", onClick = onOpenSettings)
    }
}

@Composable
private fun DockTile(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(LchAccent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(imageVector = icon, contentDescription = label, tint = LchAccent, modifier = Modifier.size(24.dp))
        }
        Text(text = label, fontSize = 10.sp, color = LchMuted, fontWeight = FontWeight.Medium)
    }
}

// ===========================================================================
// V49 — Lienzo del inicio
// Lista ordenada de widgets; dos mitades consecutivas comparten fila con la
// misma altura (IntrinsicSize.Min) y una mitad solitaria se promueve a ancho
// completo: jamás queda media fila huérfana. En modo edición los toques
// internos se bloquean con un overlay y cada widget muestra su barra:
// asa de arrastre, ciclo de tamaño y ojo para ocultar.
// ===========================================================================

/** V50-F1c: alineación del lienzo visible para TODOS los widgets (texto incluido). */
val LocalHomeAlign = compositionLocalOf { HomeAlign.CENTER }

/** Alineación horizontal de contenedores según el modo del lienzo. */
private fun alignH(a: HomeAlign): Alignment.Horizontal = when (a) {
    HomeAlign.LEFT -> Alignment.Start
    HomeAlign.CENTER -> Alignment.CenterHorizontally
    HomeAlign.RIGHT -> Alignment.End
}

/** Alineación de texto según el modo del lienzo. */
private fun alignT(a: HomeAlign): TextAlign = when (a) {
    HomeAlign.LEFT -> TextAlign.Left
    HomeAlign.CENTER -> TextAlign.Center
    HomeAlign.RIGHT -> TextAlign.Right
}

@Composable
private fun HomeCanvas(
    lockManager: LockManager,
    recentNotes: List<ZenNote>,
    isEditing: Boolean,
    layout: List<HomeWidgetItem>,
    align: HomeAlign,
    onLayoutChange: (List<HomeWidgetItem>) -> Unit,
    paseoActive: Boolean,
    onTogglePaseo: () -> Unit,
    noSocialActive: Boolean,
    onStartFocus: (Int) -> Unit,
    onStartNoSocial: (Int) -> Unit,
    onNoSocialTregua: () -> Unit,
    onOpenModes: () -> Unit,
    onOpenNotes: () -> Unit,
    onOpenOrganizer: () -> Unit,
    onOpenSleepCycle: () -> Unit,
    scrollState: androidx.compose.foundation.ScrollState,
    onEnterEdit: () -> Unit
) {
    // V50-F1: snapshot INMUTABLE de centros/alturas al iniciar el arrastre.
    // Causa raíz del bug anterior: estados sin limpiar y métricas mutando
    // durante el mismo frame del intercambio.
    data class Snap(val center: Float, val half: Float)
    val metrics = remember { mutableStateMapOf<String, Pair<Float, Float>>() }
    var snap by remember { mutableStateOf<Map<String, Snap>>(emptyMap()) }

    var dragType by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableStateOf(0f) }
    var dragPointerY by remember { mutableStateOf(0f) }
    // V50-F1c: destino tentativo mientras se arrastra; SOLO se aplica al soltar.
    var hoverKey by remember { mutableStateOf<String?>(null) }

    // Última lista/callback visibles para los gestos (evita closures viejos)
    val currentLayout by rememberUpdatedState(layout)
    val currentOnChange by rememberUpdatedState(onLayoutChange)

    fun beginDrag(t: String) {
        dragType = t
        dragOffsetY = 0f
        hoverKey = null
        metrics[t]?.let { dragPointerY = it.first }
        snap = metrics.mapValues { (_, v) -> Snap(v.first, v.second / 2f) }
    }

    fun endDrag(commit: Boolean) {
        val t = dragType
        val hov = hoverKey
        if (commit && t != null && hov != null && t != hov) {
            val list = currentLayout
            val from = list.indexOfFirst { it.type.name == t }
            val to = list.indexOfFirst { it.type.name == hov }
            if (from >= 0 && to >= 0 && from != to) {
                currentOnChange(list.toMutableList().also { it.add(to, it.removeAt(from)) })
            }
        }
        dragType = null
        dragOffsetY = 0f
        hoverKey = null
        snap = emptyMap()
    }

    /** V50-F1c: marca el vecino más cercano como destino (sin mover nada aún). */
    fun updateHover(t: String) {
        val s = snap
        if (s.isEmpty()) { hoverKey = null; return }
        var bestType: String? = null
        var bestDelta = Float.MAX_VALUE
        s.forEach { (key, value) ->
            if (key != t) {
                val delta = value.center - dragPointerY
                if (abs(delta) < abs(bestDelta)) { bestDelta = delta; bestType = key }
            }
        }
        val target = bestType ?: run { hoverKey = null; return }
        val half = s[target]?.half ?: 0f
        hoverKey = if (abs(bestDelta) <= half * 0.75f) target else null
    }

    // V50-F1: auto-scroll suave cerca de los bordes mientras se arrastra
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    LaunchedEffect(dragType) {
        if (dragType == null) return@LaunchedEffect
        val screenH = appContext.resources.displayMetrics.heightPixels
        val edge = screenH * 0.12f
        while (true) {
            val before = scrollState.value
            when {
                dragPointerY < edge -> scrollState.scrollBy(-screenH * 0.018f)
                dragPointerY > screenH - edge -> scrollState.scrollBy(screenH * 0.018f)
            }
            val scrolled = scrollState.value - before
            if (scrolled != 0) {
                snap = snap.mapValues { (_, v) -> Snap(v.center - scrolled, v.half) }
            }
            delay(16)
        }
    }

    @Composable
    fun WidgetContent(type: HomeWidgetType) {
        when (type) {
            // V50-F1b: la píldora de grises ya no vive en el inicio
            HomeWidgetType.GRIS -> {}
            HomeWidgetType.ENFOQUE -> Box(modifier = Modifier.tutorialAnchor("focus")) {
                FocusModeWidget(onStartFocus = onStartFocus, onOpenModes = onOpenModes)
            }
            HomeWidgetType.PASEO -> Box(modifier = Modifier.tutorialAnchor("paseo")) {
                PaseoModeWidget(paseoActive = paseoActive, onTogglePaseo = onTogglePaseo)
            }
            HomeWidgetType.SINREDES -> Box(modifier = Modifier.tutorialAnchor("nosocial")) {
                NoSocialModeWidget(
                    lockManager = lockManager,
                    active = noSocialActive,
                    onStartNoSocial = onStartNoSocial,
                    onNoSocialTregua = onNoSocialTregua,
                    onOpenModes = onOpenModes
                )
            }
            HomeWidgetType.ESCUELA -> WorkModeWidget(lockManager = lockManager)
            HomeWidgetType.FRASE -> AdBannerWidget()
            HomeWidgetType.NOTAS -> ZenWidgetCard(
                icon = Icons.Default.EditNote,
                title = "Notas",
                onClick = onOpenNotes
            ) {
                if (recentNotes.isEmpty()) {
                    Text(
                        text = "Tu primera nota aparece aquí.",
                        fontSize = 12.sp,
                        color = LchMuted,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = alignT(LocalHomeAlign.current)
                    )
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalAlignment = alignH(LocalHomeAlign.current)
                    ) {
                        recentNotes.forEach { note ->
                            Text(
                                text = note.content,
                                fontSize = 12.sp,
                                color = LchText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = alignT(LocalHomeAlign.current)
                            )
                        }
                    }
                }
            }
            HomeWidgetType.TAREAS -> ZenWidgetCard(
                icon = Icons.Default.Checklist,
                title = "Tareas",
                onClick = onOpenOrganizer
            ) {
                Text(
                    text = "Planificador\ndiario",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = LchMuted,
                    textAlign = alignT(LocalHomeAlign.current)
                )
            }
            HomeWidgetType.SUENO -> ZenWidgetCard(
                icon = Icons.Default.Bedtime,
                title = "Sueño",
                onClick = onOpenSleepCycle
            ) {
                Text(
                    text = "Ciclos de descanso",
                    fontSize = 12.sp,
                    color = LchMuted,
                    textAlign = alignT(LocalHomeAlign.current)
                )
            }
            HomeWidgetType.MODOS -> ZenWidgetCard(
                icon = Icons.Default.Tune,
                title = "Modos",
                onClick = onOpenModes
            ) {
                Text(
                    text = "Enfoque, paseo,\nsin redes",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = LchMuted,
                    textAlign = alignT(LocalHomeAlign.current)
                )
            }
            HomeWidgetType.FAVORITOS -> FavoritesWidget(lockManager = lockManager)
        }
    }

    @Composable
    fun WidgetSlot(item: HomeWidgetItem, slotModifier: Modifier) {
        val keyName = item.type.name
        val isHoverTarget = dragType != null && hoverKey == keyName && dragType != keyName
        Box(
            modifier = slotModifier
                .onGloballyPositioned { coords ->
                    // centro Y en coordenadas de ventana: consistente entre hermanos
                    metrics[keyName] =
                        (coords.positionInWindow().y + coords.size.height / 2f) to
                            coords.size.height.toFloat()
                }
                .editLongPress(onEnter = onEnterEdit)
                .editOutline(enabled = isEditing, color = if (isHoverTarget) LchAccent else ZenSage)
                .graphicsLayer {
                    translationY = if (dragType == keyName) dragOffsetY else 0f
                    scaleX = if (dragType == keyName) 1.03f else 1f
                    scaleY = if (dragType == keyName) 1.03f else 1f
                },
            propagateMinConstraints = true,
            contentAlignment = when (align) {
                HomeAlign.LEFT -> Alignment.TopStart
                HomeAlign.CENTER -> Alignment.TopCenter
                HomeAlign.RIGHT -> Alignment.TopEnd
            }
        ) {
            WidgetContent(item.type)
            if (isEditing) {
                // Bloquea todo toque interno: cero conflictos con clickables
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {}
                )
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SlotTool(
                        icon = Icons.Default.DragHandle,
                        label = "Mover",
                        onStart = { beginDrag(keyName) },
                        onEnd = { endDrag(commit = true) }
                    ) { change, amount ->
                        change.consume()
                        dragPointerY += amount.y
                        dragOffsetY += amount.y
                        updateHover(keyName)
                    }
                    SlotTap(icon = Icons.Default.UnfoldMore, label = "Cambiar tamaño") {
                        val idx = currentLayout.indexOfFirst { it.type == item.type }
                        if (idx >= 0) {
                            val cur = currentLayout[idx]
                            val newSize =
                                if (cur.size == HomeWidgetSize.HALF) HomeWidgetSize.FULL
                                else HomeWidgetSize.HALF
                            currentOnChange(
                                currentLayout.toMutableList().also { it[idx] = cur.copy(size = newSize) }
                            )
                        }
                    }
                    SlotTap(icon = Icons.Default.VisibilityOff, label = "Ocultar") {
                        val idx = currentLayout.indexOfFirst { it.type == item.type }
                        if (idx >= 0) {
                            currentOnChange(
                                currentLayout.toMutableList().also {
                                    it[idx] = it[idx].copy(visible = false)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = alignH(align)
    ) {
        CompositionLocalProvider(LocalHomeAlign provides align) {
            val visible = layout.filter { it.visible }
            var i = 0
            while (i < visible.size) {
                val item = visible[i]
                val next = visible.getOrNull(i + 1)
                if (item.size == HomeWidgetSize.HALF && next?.size == HomeWidgetSize.HALF) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        WidgetSlot(item, Modifier.weight(1f).fillMaxHeight())
                        WidgetSlot(next, Modifier.weight(1f).fillMaxHeight())
                    }
                    i += 2
                } else {
                    WidgetSlot(item, Modifier.fillMaxWidth())
                    i += 1
                }
            }
        }
    }
}

/** Botón circular compacto de la barra de edición (solo tap). */
@Composable
private fun SlotTap(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(26.dp)
            .shadow(2.dp, CircleShape)
            .clip(CircleShape)
            .background(LchWidgetBg)
            .pressScale(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = LchText, modifier = Modifier.size(14.dp))
    }
}

/** Asa de arrastre: ciclo completo con reset garantizado al soltar/cancelar. */
@Composable
private fun SlotTool(
    icon: ImageVector,
    label: String,
    onStart: () -> Unit,
    onEnd: () -> Unit,
    onDrag: (change: PointerInputChange, amount: Offset) -> Unit
) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .shadow(2.dp, CircleShape)
            .clip(CircleShape)
            .background(LchAccent)
            .pointerInput(label) {
                detectDragGestures(
                    onDragStart = { onStart() },
                    onDrag = onDrag,
                    onDragEnd = { onEnd() },
                    onDragCancel = { onEnd() }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(14.dp))
    }
}

/** Nombre legible de cada tipo de bloque (solo funciones, sin palabras de estilo). */
private fun homeWidgetLabel(t: HomeWidgetType): String = when (t) {
    HomeWidgetType.GRIS -> "Escala de grises"
    HomeWidgetType.ENFOQUE -> "Enfoque"
    HomeWidgetType.PASEO -> "Paseo"
    HomeWidgetType.SINREDES -> "Sin redes"
    HomeWidgetType.ESCUELA -> "Escuela y trabajo"
    HomeWidgetType.FRASE -> "Frase"
    HomeWidgetType.NOTAS -> "Notas"
    HomeWidgetType.TAREAS -> "Tareas"
    HomeWidgetType.SUENO -> "Sueño"
    HomeWidgetType.MODOS -> "Modos"
    HomeWidgetType.FAVORITOS -> "Favoritos"
}

/** Botón redondo de alineación del lienzo (izquierda/centro/derecha). */
@Composable
private fun AlignPill(icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(34.dp)
            .shadow(3.dp, CircleShape)
            .clip(CircleShape)
            .background(if (selected) LchAccent else LchWidgetBg)
            .pressScale(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) Color.White else LchText,
            modifier = Modifier.size(16.dp)
        )
    }
}

/** Píldora flotante Listo/Agregar/Restablecer. */
@Composable
private fun EditPill(
    label: String,
    primary: Boolean,
    icon: ImageVector? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .shadow(4.dp, RoundedCornerShape(50))
            .clip(RoundedCornerShape(50))
            .background(if (primary) LchAccent else LchWidgetBg)
            .pressScale(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (icon != null && primary) {
            Icon(imageVector = icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
        }
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (primary) Color.White else LchText
        )
    }
}
