package com.antiprocrastinacion.lock.ui.launcher

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.AppInfo
import com.antiprocrastinacion.lock.LauncherUtils
import com.antiprocrastinacion.lock.LockManager
import com.antiprocrastinacion.lock.PhraseGenerator
import com.antiprocrastinacion.lock.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * V50-F4: Cajón de aplicaciones rediseñado como ÍNDICE del teléfono.
 * Iconos desnudos sobre el fondo crema (sin cajas blancas), sección de fijadas
 * arriba y buscador hundido. Misma paleta y física del resto de la app.
 * Comportamiento intacto: aviso al tocar una distractora sin modo activo,
 * bloqueo real en Escuela/Trabajo y Sin Redes, favoritos por pulsación larga.
 */
@Composable
fun AppDrawerScreen(
    onBack: () -> Unit,
    lockManager: LockManager? = null,
    workModeActive: Boolean = false,
    noSocialActive: Boolean = false
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<AppInfo>>(LauncherUtils.getCachedLauncherApps()) }
    var query by remember { mutableStateOf("") }
    var restrictedApp by remember { mutableStateOf<AppInfo?>(null) }
    var nudgeApp by remember { mutableStateOf<AppInfo?>(null) }
    var nudgeMessage by remember { mutableStateOf("") }
    var lastNudgeMessage by remember { mutableStateOf("") }
    var favoritesTick by remember { mutableIntStateOf(0) }

// V50-B F3: ayuda de Aplicaciones
var showHelp by remember { mutableStateOf(false) }
if (showHelp) {
    ZenHelpSheet(
        titulo = "Aplicaciones",
        items = listOf(
            HelpItem(null, "Fijadas", "Tus apps favoritas del inicio aparecen primero. Presión larga sobre una la suelta."),
            HelpItem(null, "Buscador", "Filtra al instante; el número de la cabecera dice cuántas apps coinciden."),
            HelpItem(null, "Apps grises", "Están bloqueadas por el modo activo (Escuela o Sin Redes). Al tocarlas decides si esperas o usas tregua."),
            HelpItem(null, "Insignias", "Estrella dorada: favorita del inicio. Candado rojo: bloqueada ahora mismo.")
        ),
        onDismiss = { showHelp = false }
    )
}

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val loaded = LauncherUtils.getLauncherApps(context)
            apps = loaded
            loaded.forEach { LauncherUtils.getAppIconBitmapCached(context, it.packageName) }
        }
    }

    // Qué hacer al tocar una app (compartido entre fijadas y grilla)
    val onTap: (AppInfo) -> Unit = { app ->
        val workTregua = lockManager?.isWorkTreguaActive() == true
        val workBlocked = !workTregua &&
            app.isDistraction &&
            workModeActive &&
            !LauncherUtils.isWorkModeAppAllowed(app.packageName)
        val noSocialBlocked = lockManager?.isNoSocialPackageBlockedNow(app.packageName) == true
        val blocked = workBlocked || noSocialBlocked
        when {
            blocked -> restrictedApp = app
            workModeActive && LauncherUtils.isWhatsApp(app.packageName) -> {
                // WhatsApp exento pero con límite de minutos seguidos
                val lm = lockManager
                if (lm != null && !lm.isWorkWhatsAppAvailable()) {
                    restrictedApp = app
                } else {
                    lm?.startWorkWhatsAppSessionIfNeeded()
                    LauncherUtils.launchApp(context, app.packageName)
                }
            }
            app.isDistraction -> {
                // Sin modo activo: aviso personalizado, el usuario decide
                nudgeMessage = PhraseGenerator.drawerNudge(app.label, lastNudgeMessage)
                lastNudgeMessage = nudgeMessage
                nudgeApp = app
            }
            else -> LauncherUtils.launchApp(context, app.packageName)
        }
    }

    val filtered = remember(apps, query) {
        if (query.isBlank()) apps
        else apps.filter { it.label.contains(query, ignoreCase = true) }
    }

    // Fijadas (favoritos del widget del inicio); se ocultan mientras se busca
    val favoritePkgs = remember(favoritesTick, apps) {
        lockManager?.homeFavorites().orEmpty()
    }
    val favoriteApps = remember(favoritePkgs, apps) {
        favoritePkgs.mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
    }

    Scaffold(
        containerColor = CreamBackground
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .ambientGradients()
                .padding(innerPadding)
                .padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Spacer(modifier = Modifier.height(24.dp)) // Dynamic Island

            // ---- Cabecera índice ----
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Volver",
                        tint = ZenCharcoal
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "APLICACIONES",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp,
                        color = ZenCharcoal
                    )
                    Text(
                        text = when {
                            noSocialActive ->
                                "Sin Redes activo: solo WhatsApp (30 min) y llamadas"
                            workModeActive ->
                                "Escuela activo: WhatsApp y videollamadas disponibles"
                            else ->
                                "Toca una app que distrae y tú decides si abrirla"
                        },
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = ZenSage
                    )
                }
                // V50-B F3: ayuda
    IconButton(onClick = { showHelp = true }) {
        Icon(
            imageVector = Icons.Outlined.HelpOutline,
            contentDescription = "Ayuda",
            tint = ZenCharcoal.copy(alpha = 0.55f)
        )
    }
    // Conteo del índice
                Text(
                    text = "${filtered.size}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ZenSage.copy(alpha = 0.7f),
                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(end = 6.dp)
                )
            }

            // ---- Buscador hundido ----
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Buscar aplicación...", fontSize = 13.sp, color = ZenSage) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = ZenSage) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = ZenBgSoft,
                    unfocusedContainerColor = ZenBgSoft,
                    cursorColor = ZenOlive,
                    focusedTextColor = ZenCharcoal,
                    unfocusedTextColor = ZenCharcoal
                )
            )

            // V42: Banner AdMob con fallback de frases
            AdBannerWidget()

            // ---- Fijadas: acceso rápido a lo esencial ----
            if (favoriteApps.isNotEmpty() && query.isBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "FIJADAS · MANTÉN PULSADA UNA APP PARA QUITARLA",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        color = ZenSage.copy(alpha = 0.8f)
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(favoriteApps, key = { it.packageName }) { app ->
                            AppTile(
                                app = app,
                                isBlocked = false,
                                isFavorite = true,
                                iconSizeDp = 46,
                                showLabel = true,
                                onClick = { onTap(app) },
                                onLongPress = {
                                    lockManager?.toggleHomeFavorite(app.packageName)
                                    favoritesTick++
                                }
                            )
                        }
                    }
                }
            }

            // ---- Grilla desnuda ----
            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No hay aplicaciones que coincidan.",
                        fontSize = 13.sp,
                        color = ZenSage,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    // Regla Pinterest conservada: separación interna = margen al borde
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    items(filtered, key = { it.packageName }) { app ->
                        val workTregua = lockManager?.isWorkTreguaActive() == true
                        val workBlocked = !workTregua &&
                            app.isDistraction &&
                            workModeActive &&
                            !LauncherUtils.isWorkModeAppAllowed(app.packageName)
                        val noSocialBlocked = lockManager?.isNoSocialPackageBlockedNow(app.packageName) == true
                        val blocked = workBlocked || noSocialBlocked
                        favoritesTick
                        val isFavorite = lockManager?.isHomeFavorite(app.packageName) == true
                        AppTile(
                            app = app,
                            isBlocked = blocked,
                            isFavorite = isFavorite,
                            iconSizeDp = 52,
                            showLabel = true,
                            onClick = { onTap(app) },
                            onLongPress = {
                                lockManager?.toggleHomeFavorite(app.packageName)
                                favoritesTick++
                            }
                        )
                    }
                }
            }
        }
    }

    // Diálogo cuando se intenta abrir una app restringida
    restrictedApp?.let { app ->
        AlertDialog(
            onDismissRequest = { restrictedApp = null },
            containerColor = ZenWhite,
            shape = RoundedCornerShape(28.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = Icons.Default.Block,
                        contentDescription = null,
                        tint = ZenCoral,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "App restringida",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = ZenCharcoal
                    )
                }
            },
            text = {
                val isWhatsAppTimeout = workModeActive && LauncherUtils.isWhatsApp(app.packageName)
                val isNoSocialBlock = lockManager?.isNoSocialPackageBlockedNow(app.packageName) == true
                // V41: mostrar tiempo restante de cooldown o de ventana
                val timeInfo = when {
                    isWhatsAppTimeout -> {
                        val cd = lockManager?.workWhatsAppCooldownRemainingMs() ?: 0L
                        val rem = lockManager?.workWhatsAppRemainingMs() ?: 0L
                        when {
                            cd > 0 -> "Cooldown: ${(cd / 60_000L).coerceAtLeast(1)} min restantes."
                            rem > 0 -> "Quedan ${(rem / 60_000L).coerceAtLeast(1)} min de ventana."
                            else -> ""
                        }
                    }
                    isNoSocialBlock -> {
                        val rem = lockManager?.noSocialRemainingMs() ?: 0L
                        if (rem > 0) "Quedan ${(rem / 60_000L).coerceAtLeast(1)} min del modo." else ""
                    }
                    else -> ""
                }
                Text(
                    text = when {
                        isWhatsAppTimeout ->
                            "Agotaste el tiempo de WhatsApp en el Modo Escuela/Trabajo.\n\n${timeInfo}\nVuelve a tus clases o trabajo; podrás usarla de nuevo en el próximo bloque."
                        isNoSocialBlock ->
                            "${app.label} no está disponible durante el Modo Sin Redes.\n\n${timeInfo}\nVuelve cuando termine, o pide una tregua de 5 minutos desde Modos."
                        else ->
                            "${app.label} está atenuada porque distrae.\n\n¿De verdad la necesitas ahora o solo buscas perder el tiempo?"
                    },
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = ZenSage
                )
            },
            confirmButton = {
                Button(
                    onClick = { restrictedApp = null },
                    colors = ButtonDefaults.buttonColors(containerColor = ZenOlive),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Entendido", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // Diálogo de aviso personalizado al tocar una app distractora sin modo activo
    nudgeApp?.let { app ->
        AlertDialog(
            onDismissRequest = { nudgeApp = null },
            containerColor = ZenWhite,
            shape = RoundedCornerShape(28.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = ZenOlive,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "¿Abrir ${app.label}?",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = ZenCharcoal
                    )
                }
            },
            text = {
                Text(
                    text = nudgeMessage,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = ZenSage
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { nudgeApp = null },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, ZenBorderLight)
                    ) {
                        Text("Cancelar", fontSize = 13.sp, color = ZenCharcoal)
                    }
                    Button(
                        onClick = {
                            nudgeApp = null
                            LauncherUtils.launchApp(context, app.packageName)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ZenOlive),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Abrir", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        )
    }
}

/**
 * V50-F4: tile DESNUDO — el icono flota directo sobre el fondo, sin caja.
 * `isBlocked`: icono en grises y atenuado con punto coral de candado abajo.
 * `isFavorite`: punto dorado de estrella arriba (fijada en el inicio).
 * La pulsación larga fija/quita la app del widget de favoritos.
 */
@Composable
private fun AppTile(
    app: AppInfo,
    isBlocked: Boolean,
    isFavorite: Boolean,
    iconSizeDp: Int,
    showLabel: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit
) {
    val context = LocalContext.current
    val bitmap = remember(app.packageName) {
        LauncherUtils.getAppIconBitmapCached(context, app.packageName)
    }
    val badge = iconSizeDp * 0.30f

    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .pressScale(onClick = onClick, onLongClick = onLongPress),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = app.label,
                    modifier = Modifier
                        .size(iconSizeDp.dp)
                        .alpha(if (isBlocked) 0.55f else 1f)
                        .clip(CircleShape),
                    colorFilter = if (isBlocked) {
                        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
                    } else {
                        null
                    }
                )
            } else {
                // Inicial de reserva sobre círculo suave (sin blanco)
                Box(
                    modifier = Modifier
                        .size(iconSizeDp.dp)
                        .alpha(if (isBlocked) 0.55f else 1f)
                        .clip(CircleShape)
                        .background(ZenBgSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = app.label.take(1).uppercase(),
                        fontSize = (iconSizeDp * 0.32f).sp,
                        fontWeight = FontWeight.Bold,
                        color = ZenOlive
                    )
                }
            }

            // Estrella de favorita
            if (isFavorite) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(badge.dp)
                        .clip(CircleShape)
                        .background(ZenGold),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Star,
                        contentDescription = "Favorita en el inicio",
                        tint = Color.White,
                        modifier = Modifier.size((badge * 0.62f).dp)
                    )
                }
            }

            // Candado de restringida
            if (isBlocked) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(badge.dp)
                        .clip(CircleShape)
                        .background(ZenCoral),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Block,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size((badge * 0.62f).dp)
                    )
                }
            }
        }

        if (showLabel) {
            Text(
                text = app.label,
                fontSize = 10.sp,
                color = if (isBlocked) ZenSage else ZenCharcoal,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp)
            )
        }
    }
}

