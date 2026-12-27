package com.antiprocrastinacion.lock.ui.launcher

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.ui.theme.CreamBackground
import com.antiprocrastinacion.lock.ui.theme.ZenCharcoal
import com.antiprocrastinacion.lock.ui.theme.ZenOlive
import com.antiprocrastinacion.lock.ui.theme.ZenSage
import com.antiprocrastinacion.lock.ui.theme.ZenWhite
import kotlinx.coroutines.launch

/**
 * V43: Pantalla de onboarding para nuevos usuarios.
 *
 * 5 páginas deslizables:
 * 1. Bienvenida (logo + tagline)
 * 2. ¿Qué hace la app? (4 features)
 * 3. Configuración rápida
 * 4. Permisos necesarios (launcher, notificaciones, uso)
 * 5. Iniciar sesión (Google)
 * 6. Tutorial (dónde está cada cosa)
 */
@Composable
fun OnboardingScreen(
    onGoogleSignIn: () -> Unit = {},
    signInLoading: Boolean = false,
    signInError: String? = null,
    onComplete: () -> Unit = {}
) {
    val pagerState = rememberPagerState(pageCount = { 6 })
    val isLastPage = pagerState.currentPage == 5
    val scope = rememberCoroutineScope()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBackground)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Pager
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                userScrollEnabled = true
            ) { page ->
                when (page) {
                    0 -> WelcomePage()
                    1 -> FeaturesPage()
                    2 -> ConfigPage()
                    3 -> PermissionsPage()
                    4 -> SignInPage(
                        onGoogleSignIn = onGoogleSignIn,
                        isLoading = signInLoading,
                        error = signInError
                    )
                    5 -> TutorialPage()
                }
            }

            // Indicator dots
            Row(
                modifier = Modifier.padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                repeat(6) { index ->
                    Box(
                        modifier = Modifier
                            .size(if (index == pagerState.currentPage) 10.dp else 8.dp)
                            .clip(CircleShape)
                            .background(
                                if (index == pagerState.currentPage) ZenOlive
                                else ZenSage.copy(alpha = 0.3f)
                            )
                    )
                }
            }

            // Button
            AnimatedVisibility(
                visible = true,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Button(
                    onClick = {
                        if (isLastPage) {
                            onComplete()
                        } else {
                            scope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage + 1)
                            }
                        }
                    },
                    modifier = Modifier
                        .padding(horizontal = 32.dp, vertical = 16.dp)
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ZenOlive,
                        contentColor = Color.White
                    )
                ) {
                    if (isLastPage) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Entendido",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Text(
                            text = "Siguiente",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

// ─── Page 1: Welcome ────────────────────────────────────────────────────────

@Composable
private fun WelcomePage() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(100.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(ZenOlive.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = ZenOlive,
                modifier = Modifier.size(48.dp)
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "AntiProcrastinación",
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = ZenCharcoal,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Tu centro de productividad.\nEnfócate en lo que importa.",
            fontSize = 16.sp,
            color = ZenSage,
            textAlign = TextAlign.Center,
            lineHeight = 24.sp
        )
    }
}

// ─── Page 2: Features ───────────────────────────────────────────────────────

@Composable
private fun FeaturesPage() {
    data class Feature(val icon: ImageVector, val title: String, val desc: String)

    val features = listOf(
        Feature(Icons.Default.CenterFocusStrong, "Modo Enfoque", "Bloquea apps y notificaciones\npara concentrarte"),
        Feature(Icons.Default.DirectionsWalk, "Modo Paseo", "Camina sin distracciones.\nReduce el tiempo de pantalla"),
        Feature(Icons.Default.VisibilityOff, "Sin Redes", "Bloquea redes sociales\ncon tiempo limitado"),
        Feature(Icons.Default.EventNote, "Planificador", "Organiza tu día por horas\ny tareas")
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "¿Qué hace?",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = ZenCharcoal,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(24.dp))

        features.forEach { feature ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(ZenOlive.copy(alpha = 0.1f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = feature.icon,
                        contentDescription = null,
                        tint = ZenOlive,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column {
                    Text(
                        text = feature.title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = ZenCharcoal
                    )
                    Text(
                        text = feature.desc,
                        fontSize = 14.sp,
                        color = ZenSage,
                        lineHeight = 20.sp
                    )
                }
            }
        }
    }
}

// ─── Page 3: Config ─────────────────────────────────────────────────────────

@Composable
private fun ConfigPage() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(ZenOlive.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = null,
                tint = ZenOlive,
                modifier = Modifier.size(32.dp)
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "Configura a tu gusto",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = ZenCharcoal,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(12.dp))

        listOf(
            "Activa los modos desde la pantalla de inicio",
            "Configura horarios en Ajustes > Escuela/Trabajo",
            "Personaliza colores en Ajustes > Colores",
            "Establece la app como launcher predeterminado"
        ).forEach { tip ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = ZenOlive,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = tip,
                    fontSize = 14.sp,
                    color = ZenSage
                )
            }
        }
    }
}

// ─── Page 4: Sign In ────────────────────────────────────────────────────────

@Composable
private fun SignInPage(onGoogleSignIn: () -> Unit, isLoading: Boolean = false, error: String? = null) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(ZenOlive.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Notifications,
                contentDescription = null,
                tint = ZenOlive,
                modifier = Modifier.size(32.dp)
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "Conecta tu cuenta",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = ZenCharcoal,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Inicia sesión con Google para sincronizar\nnotas, configuración y bloqueo entre dispositivos.",
            fontSize = 14.sp,
            color = ZenSage,
            textAlign = TextAlign.Center,
            lineHeight = 20.sp
        )

        Spacer(modifier = Modifier.height(24.dp))

        Button(
            onClick = { if (!isLoading) onGoogleSignIn() },
            enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF4285F4),
                contentColor = Color.White,
                disabledContainerColor = Color(0xFF4285F4).copy(alpha = 0.6f)
            )
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = Color.White,
                    strokeWidth = 2.dp
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = if (isLoading) "Conectando..." else "Iniciar sesión con Google",
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
        }

        if (error != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = error,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "Puedes hacer esto después desde Ajustes",
            fontSize = 13.sp,
            color = ZenSage,
            textAlign = TextAlign.Center
        )
    }
}

// ─── Page 5: Permissions ────────────────────────────────────────────────────

@Composable
private fun PermissionsPage() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val pm = context.packageManager

    data class PermInfo(
        val title: String,
        val desc: String,
        val granted: Boolean,
        val action: (() -> Unit)?
    )

    val notifEnabled = try {
        val cn = android.content.ComponentName(context, "com.antiprocrastinacion.lock.ZenNotificationListenerService")
        val flat = android.provider.Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        flat?.contains(cn.flattenToString()) == true
    } catch (_: Exception) { false }

    val usageGranted = try {
        val appOps = context.getSystemService(android.app.AppOpsManager::class.java)
        val mode = appOps.unsafeCheckOpNoThrow(
            android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
            android.os.Process.myUid(),
            context.packageName
        )
        mode == android.app.AppOpsManager.MODE_ALLOWED
    } catch (_: Exception) { false }

    val isDefaultLauncher = try {
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
            addCategory(android.content.Intent.CATEGORY_HOME)
        }
        val resolveInfo = pm.resolveActivity(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        resolveInfo?.activityInfo?.packageName == context.packageName
    } catch (_: Exception) { false }

    val postNotifGranted = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.POST_NOTIFICATIONS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    } else true

    val perms = listOf(
        PermInfo(
            "Launcher predeterminado",
            "Para que la app reemplace tu pantalla de inicio",
            isDefaultLauncher,
            { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_HOME_SETTINGS)) }
        ),
        PermInfo(
            "Notificaciones",
            "Para bloqueos y recordatorios",
            notifEnabled,
            { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        ),
        PermInfo(
            "Uso de apps",
            "Para monitorear el tiempo en redes sociales",
            usageGranted,
            { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        ),
        PermInfo(
            "Notificaciones push",
            "Para avisos importantes de la app",
            postNotifGranted,
            null
        )
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(ZenOlive.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = ZenOlive,
                modifier = Modifier.size(32.dp)
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "Permisos necesarios",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = ZenCharcoal,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "La app necesita algunos permisos para funcionar correctamente.",
            fontSize = 14.sp,
            color = ZenSage,
            textAlign = TextAlign.Center,
            lineHeight = 20.sp
        )

        Spacer(modifier = Modifier.height(16.dp))

        perms.forEach { perm ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (perm.granted) Icons.Default.CheckCircle else Icons.Default.Lock,
                    contentDescription = null,
                    tint = if (perm.granted) ZenOlive else ZenSage,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = perm.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = ZenCharcoal
                    )
                    Text(
                        text = perm.desc,
                        fontSize = 12.sp,
                        color = ZenSage
                    )
                }
                if (!perm.granted && perm.action != null) {
                    TextButton(onClick = { perm.action() }) {
                        Text("Otorgar", fontSize = 12.sp, color = ZenOlive)
                    }
                }
            }
        }
    }
}

// ─── Page 6: Tutorial ───────────────────────────────────────────────────────

@Composable
private fun TutorialPage() {
    data class TutorialItem(val icon: ImageVector, val title: String, val desc: String)

    val items = listOf(
        TutorialItem(Icons.Default.CenterFocusStrong, "Modo Enfoque", "Desde el reloj en home, elige horas/minutos y toca ▶"),
        TutorialItem(Icons.Default.Schedule, "Escuela/Trabajo", "En Ajustes, configura días y horarios. Se activa solo"),
        TutorialItem(Icons.Default.EditNote, "Notas", "Toca el ícono de Notas en home para crear y organizar"),
        TutorialItem(Icons.Default.VisibilityOff, "Cajón de Apps", "Toca Aplicaciones en el dock para ver todas tus apps"),
        TutorialItem(Icons.Default.Settings, "Ajustes", "Toca el ícono de Settings para personalizar todo")
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "¿Dónde está todo?",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = ZenCharcoal,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(20.dp))

        items.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ZenOlive.copy(alpha = 0.1f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = ZenOlive,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = item.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = ZenCharcoal
                    )
                    Text(
                        text = item.desc,
                        fontSize = 13.sp,
                        color = ZenSage,
                        lineHeight = 18.sp
                    )
                }
            }
        }
    }
}
