package com.antiprocrastinacion.lock

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.compose.setContent
import androidx.activity.addCallback
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialException
import androidx.fragment.app.FragmentActivity
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.antiprocrastinacion.lock.ui.screens.ConfigScreen
import com.antiprocrastinacion.lock.ui.screens.SettingsSection
import com.antiprocrastinacion.lock.ui.screens.ZenScreen
import com.antiprocrastinacion.lock.ui.launcher.AiChatScreen
import com.antiprocrastinacion.lock.ui.launcher.AppDrawerScreen
import com.antiprocrastinacion.lock.ui.launcher.LauncherScreen
import com.antiprocrastinacion.lock.ui.launcher.ModosScreen
import com.antiprocrastinacion.lock.ui.launcher.NotesAppScreen
import com.antiprocrastinacion.lock.ui.launcher.OnboardingScreen
import com.antiprocrastinacion.lock.ui.launcher.GotaZenIntro
import com.antiprocrastinacion.lock.ui.launcher.TutorialOverlay
import com.antiprocrastinacion.lock.ui.launcher.CalendarScreen
import com.antiprocrastinacion.lock.ui.launcher.DayPlannerScreen
import com.antiprocrastinacion.lock.ui.launcher.SleepCycleScreen
import com.antiprocrastinacion.lock.ui.theme.AntiProcrastinacionTheme
import com.antiprocrastinacion.lock.ui.theme.AccentPresets
import com.antiprocrastinacion.lock.ui.theme.ZenTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// V24 (Propuesta 4): FragmentActivity para poder usar BiometricPrompt (biometría/PIN)
class MainActivity : FragmentActivity() {

    private lateinit var lockManager: LockManager
    private var isLockedState by mutableStateOf(false)
    private var isTempUnlockedState by mutableStateOf(false)
    private var darkTheme by mutableStateOf(false)
    private var configVersion by mutableStateOf(0)
    // V29: estado del Modo Paseo (activa/desactiva a voluntad, sin temporizador)
    private var paseoActive by mutableStateOf(false)
    // V30: estado del Modo Sin Redes (activo con tiempo programado, no se puede cancelar)
    private var noSocialActive by mutableStateOf(false)
    // V30: toggle manual de la escala de grises PROPIA de la app (botón del home)
    private var appGrayscaleManual by mutableStateOf(false)
    // V25: pantalla actual del launcher ("launcher" | "drawer" | "notes" | "sleep" | "organizer" | "planner" | "config" | "zen" | "onboarding")
    private var currentScreen by mutableStateOf("launcher")
// V50-B F2: sección de Ajustes a abrir directamente (deep link desde Modos)
private var pendingConfigSection by mutableStateOf<SettingsSection?>(null)
    private var selectedPlannerDate by mutableStateOf("")
    // V24 (Propuesta 2): solicitud de tregua entrante desde el PC (null = ninguna)
    private var treguaRequest by mutableStateOf<String?>(null)
    // V24: código 2FA que el PC solicita para el Bloqueo Cruzado (null = ninguno)
    private var showGotaIntro by mutableStateOf(false)
    private var authCodeRequest by mutableStateOf<String?>(null)
    // V43: estado del sign-in
    private var signInLoading by mutableStateOf(false)
    private var signInError by mutableStateOf<String?>(null)
    // V43: tutorial interactivo
    private var showTutorial by mutableStateOf(false)

    // Web Client ID del google-services.json (Encriptado en Runtime)
    private val webClientId by lazy {
        String(android.util.Base64.decode("OTI3MTM0MTMwMDUyLTNsbWVsdnZuZnVrMWRnOG83MXZvc2pka2Y4czhrM3A1LmFwcHMuZ29vZ2xldXNlcmNvbnRlbnQuY29t", android.util.Base64.DEFAULT), Charsets.UTF_8).trim()
    }

    // V26: acciones del widget de escritorio (Modo Enfoque y Notas)
    private fun handleWidgetIntent(intent: Intent?) {
        when (intent?.action) {
            ZenWidgetProvider.ACTION_START_FOCUS -> {
                val minutes = intent.getIntExtra(ZenWidgetProvider.EXTRA_DURATION, 25)
                BiometricHelper.requireAuth(
                    this,
                    "Activar Modo Enfoque",
                    "Verifica tu identidad para iniciar sesión de enfoque"
                ) {
                    lockManager.startLock(minutes)
                    isLockedState = true
                    isTempUnlockedState = false
                    LockMonitoringService.startService(this)
                    ZenNotificationListenerService.requestRefresh(this)
                    currentScreen = "zen"
                }
            }
            ZenWidgetProvider.ACTION_OPEN_NOTES -> {
                currentScreen = "notes"
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // V26: al pulsar Inicio estando en otra pantalla (Notas, Organizador...),
        // el launcher debe volver a su pantalla principal.
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            currentScreen =
                if (lockManager.isLocked && !lockManager.isTempUnlocked) "zen" else "launcher"
            return
        }
        handleWidgetIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lockManager = LockManager.getInstance(this)
        // V43: mostrar onboarding si es la primera vez
        if (!lockManager.hasCompletedOnboarding) {
            currentScreen = "onboarding"
        }
        // V26: acciones lanzadas desde el widget de escritorio
        handleWidgetIntent(intent)

        onBackPressedDispatcher.addCallback(this) {
            if (lockManager.isLocked && !lockManager.isTempUnlocked) {
                // Bloqueado por completo: deshabilitar retroceso
            } else if (currentScreen == "onboarding") {
                // V43: deshabilitar retroceso durante onboarding
            } else if (currentScreen != "launcher" && currentScreen != "zen") {
                // V25: desde cualquier pantalla interna del launcher volver al home
                currentScreen = "launcher"
            } else {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        }

        isLockedState = lockManager.isLocked
        isTempUnlockedState = lockManager.isTempUnlocked
        // V43: detectar modo del sistema si el usuario nunca lo cambió
        if (lockManager.themeSetByUser) {
            darkTheme = lockManager.darkModeEnabled
        } else {
            val nightModeFlags = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
            darkTheme = nightModeFlags == android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        paseoActive = lockManager.paseoModeEnabled
        noSocialActive = lockManager.isNoSocialModeActive()
        appGrayscaleManual = lockManager.appGrayscaleManualEnabled
        // V26: cargar el acento del sistema elegido en Ajustes -> Colores
        ZenTheme.accent = AccentPresets.byKey(lockManager.accentPresetKey)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        // V20: el servicio se arranca siempre (modo escucha) para recibir
        // bloqueo cruzado desde la extensión de Chrome aunque la app esté
        // en segundo plano o cerrada
        LockMonitoringService.startService(this)

        // V20: escuchar bloqueo cruzado desde la extensión de Chrome
        lockManager.startLockStateListener { locked ->
            isLockedState = lockManager.isLocked
            isTempUnlockedState = lockManager.isTempUnlocked
            if (locked) {
                LockMonitoringService.startService(this)
            } else {
                finish()
            }
        }

        // V20.2: escuchar cambios de configuración remotos (desde la extensión)
        lockManager.startConfigListener { dark, _ ->
            darkTheme = dark
            configVersion++
        }

        // V24 (Propuesta 2): escuchar solicitudes de tregua desde la extensión de Chrome
        lockManager.startTreguaRequestListener { reqId, _ ->
            treguaRequest = reqId
        }

        // V24: escuchar el código 2FA que el PC solicita para el Bloqueo Cruzado
        lockManager.startAuthRequestListener { _, code ->
            authCodeRequest = code
        }

        setContent {
            LaunchedEffect(Unit) {
                val p = getSharedPreferences("anti_procrastinacion_prefs", MODE_PRIVATE)
                val force = intent?.getBooleanExtra("show_intro", false) == true
                if (force || !p.getBoolean("ap_intro_gota_seen_v1", false)) {
                    p.edit().putBoolean("ap_intro_gota_seen_v1", true).apply()
                    showGotaIntro = true
                }
            }
            AntiProcrastinacionTheme(darkTheme = darkTheme) {
                val scope = rememberCoroutineScope()

                // V25: el launcher se propaga al tema desaturado según modo claro/oscuro
                LaunchedEffect(darkTheme) {
                    com.antiprocrastinacion.lock.ui.launcher.LauncherTheme.isDark = darkTheme
                }

                // V42: activar/desactivar el Modo Paseo a voluntad (sin temporizador)
                // V42: requiere verificación biométrica solo al activar
                val togglePaseo: () -> Unit = {
                    val activating = !lockManager.paseoModeEnabled
                    val doToggle = {
                        lockManager.paseoModeEnabled = !lockManager.paseoModeEnabled
                        paseoActive = lockManager.paseoModeEnabled
                        ZenNotificationListenerService.requestRefresh(this@MainActivity)
                    }
                    if (activating) {
                        BiometricHelper.requireAuth(
                            this@MainActivity,
                            "Activar Modo Paseo",
                            "Verifica tu identidad para activar el modo"
                        ) { doToggle() }
                    } else {
                        doToggle()
                    }
                }

                // V42: iniciar el Modo Sin Redes (no se puede cancelar hasta que acabe)
                // V42: requiere verificación biométrica
                val startNoSocial: (Int) -> Unit = { minutes ->
                    BiometricHelper.requireAuth(
                        this@MainActivity,
                        "Activar Modo Sin Redes",
                        "Verifica tu identidad para activar el modo"
                    ) {
                        lockManager.startNoSocialMode(minutes)
                        noSocialActive = true
                        LockMonitoringService.startService(this@MainActivity)
                        ZenNotificationListenerService.requestRefresh(this@MainActivity)
                    }
                }
                val noSocialTregua: () -> Unit = {
                    lockManager.startNoSocialTregua()
                }

                // V30: refrescar cada segundo el estado del Modo Sin Redes (expira solo)
                LaunchedEffect(Unit) {
                    while (true) {
                        noSocialActive = lockManager.isNoSocialModeActive()
                        delay(1000)
                    }
                }

                // V30: toggle manual de la escala de grises PROPIA de la app (botón del home).
                // Desatura solo la interfaz de AntiProcrastinación; no toca otras apps.
                val toggleAppGrayscale: () -> Unit = {
                    lockManager.appGrayscaleManualEnabled = !lockManager.appGrayscaleManualEnabled
                    appGrayscaleManual = lockManager.appGrayscaleManualEnabled
                }

                // V30: la escala de grises PROPIA de la app se aplica al launcher, al cajón
                // y a la pantalla del Modo Enfoque (Sin Redes, Paseo, Escuela/Trabajo y toggle).
                val appGrayscale = lockManager.isAppGrayscaleActive()

                LaunchedEffect(isLockedState) {
                    if (currentScreen != "onboarding") {
                        currentScreen = if (isLockedState) "zen" else "launcher"
                    }
                }

                when (currentScreen) {
                    "onboarding" -> {
                        OnboardingScreen(
                            onGoogleSignIn = { scope.launch { signInWithGoogle() } },
                            signInLoading = signInLoading,
                            signInError = signInError,
                            onComplete = {
                                lockManager.hasCompletedOnboarding = true
                                currentScreen = "launcher"
                                if (!lockManager.hasCompletedTutorial) {
                                    showTutorial = true
                                }
                            }
                        )
                    }
                    "launcher" -> {
                        AppGrayscaleWrapper(enabled = appGrayscale) {
                            LauncherScreen(
                                lockManager = lockManager,
                                onOpenNotes = { currentScreen = "notes" },
                                onOpenSleepCycle = { currentScreen = "sleep" },
                                onOpenOrganizer = { currentScreen = "organizer" },
                                onOpenAppDrawer = { currentScreen = "drawer" },
                                onOpenSettings = { currentScreen = "config" },
                                onOpenModes = { currentScreen = "modos" },
                                onOpenAi = { currentScreen = "ai" },
                                onStartFocus = { minutes ->
                                    BiometricHelper.requireAuth(
                                        this@MainActivity,
                                        "Activar Modo Enfoque",
                                        "Verifica tu identidad para iniciar sesión de enfoque"
                                    ) {
                                        lockManager.startLock(minutes)
                                        isLockedState = true
                                        isTempUnlockedState = false
                                        LockMonitoringService.startService(this@MainActivity)
                                    }
                                },
                                paseoActive = paseoActive,
                                onTogglePaseo = togglePaseo,
                                noSocialActive = noSocialActive,
                                onStartNoSocial = startNoSocial,
                                onNoSocialTregua = noSocialTregua,
                                appGrayscaleManualEnabled = appGrayscaleManual,
                                onToggleAppGrayscale = toggleAppGrayscale
                            )
                        }
                    }
                    "modos" -> {
                        ModosScreen(
                            onBack = { currentScreen = "launcher" },
                            onStartFocus = { minutes, segments ->
                                BiometricHelper.requireAuth(
                                    this@MainActivity,
                                    "Activar Modo Enfoque",
                                    "Verifica tu identidad para iniciar sesión de enfoque"
                                ) {
                                    lockManager.startLock(minutes, segments)
                                    isLockedState = true
                                    isTempUnlockedState = false
                                    LockMonitoringService.startService(this@MainActivity)
                                }
                            },
                            paseoActive = paseoActive,
                            onTogglePaseo = togglePaseo,
                            lockManager = lockManager,
        // V50-B F2: el botón "Configurar horario" de Modo Trabajo abre MI CUENTA directamente
        onOpenSettings = {
            pendingConfigSection = SettingsSection.CUENTA
            currentScreen = "config"
        },
        noSocialActive = noSocialActive,
        onStartNoSocial = startNoSocial,
        onNoSocialTregua = noSocialTregua
    )
}
"drawer" -> {
                        AppGrayscaleWrapper(enabled = appGrayscale) {
                            AppDrawerScreen(
                                onBack = { currentScreen = "launcher" },
                                lockManager = lockManager,
                                workModeActive = lockManager.isWorkModeActive(),
                                noSocialActive = noSocialActive
                            )
                        }
                    }
                    "notes" -> {
                        NotesAppScreen(
                            lockManager = lockManager,
                            onBack = { currentScreen = "launcher" },
                            onPlanCreated = { dateStr ->
                                selectedPlannerDate = dateStr
                                currentScreen = "planner"
                            }
                        )
                    }
                    "sleep" -> {
                        SleepCycleScreen(
                            lockManager = lockManager,
                            onBack = { currentScreen = "launcher" }
                        )
                    }
                    "ai" -> {
                        AiChatScreen(
                            lockManager = lockManager,
                            onBack = { currentScreen = "launcher" },
                            onOpenPlanner = { dateStr ->
                                selectedPlannerDate = dateStr
                                currentScreen = "planner"
                            }
                        )
                    }
                    "organizer" -> {
                        CalendarScreen(
                            onBack = { currentScreen = "launcher" },
                            onDayClick = { dateStr ->
                                selectedPlannerDate = dateStr
                                currentScreen = "planner"
                            }
                        )
                    }
                    "planner" -> {
                        DayPlannerScreen(
                            date = selectedPlannerDate,
                            onBack = { currentScreen = "organizer" },
                            onGoToModos = { currentScreen = "modos" }
                        )
                    }
"config" -> {
// V50-B F2: consume el deep link una sola vez por entrada a Ajustes
val startSection = remember { pendingConfigSection.also { pendingConfigSection = null } }
ConfigScreen(
    lockManager = lockManager,
    configVersion = configVersion,
    initialSection = startSection,
                            onLockStarted = {
                                isLockedState = true
                                isTempUnlockedState = false
                                LockMonitoringService.startService(this@MainActivity)
                            },
                            onGoogleSignIn = {
                                scope.launch {
                                    signInWithGoogle()
                                }
                            },
                            darkTheme = darkTheme,
                            onDarkThemeChange = { newValue ->
                                darkTheme = newValue
                                lockManager.darkModeEnabled = newValue
                                lockManager.themeSetByUser = true
                            },
                            onAccentChange = { key ->
                                lockManager.accentPresetKey = key
                                ZenTheme.accent = AccentPresets.byKey(key)
                            },
                            onBackToLauncher = { currentScreen = "launcher" },
                            paseoActive = paseoActive,
                            onTogglePaseo = togglePaseo
                        )
                    }
                    "zen" -> {
                        AppGrayscaleWrapper(enabled = appGrayscale) {
                            ZenScreen(
                                lockManager = lockManager,
                                onUnlocked = {
                                    isLockedState = false
                                    isTempUnlockedState = false
                                    // V47 FIX: al terminar la sesión volvemos a NUESTRO
                                    // launcher interno. finish() mataba la actividad y
                                    // el sistema caía al HOME del fabricante (HiOS).
                                    currentScreen = "launcher"
                                }
                            )
                        }
                    }
                }

                // V43: tutorial interactivo superpuesto al launcher
                if (showTutorial && currentScreen == "launcher") {
                    TutorialOverlay(
                        onComplete = {
                            showTutorial = false
                            lockManager.hasCompletedTutorial = true
                        }
                    )
                }

                // Intro Gota Zen (solo primera vez o con extra show_intro=true)
                if (showGotaIntro) {
                    GotaZenIntro(
                        title = "Bienvenido a AntiProcrastinación",
                        onFinished = { showGotaIntro = false }
                    )
                }

                // V24: diálogo con el código de verificación que el PC debe introducir
                authCodeRequest?.let { code ->
                    AlertDialog(
                        onDismissRequest = { authCodeRequest = null },
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        textContentColor = MaterialTheme.colorScheme.onSurface,
                        title = { Text("Código de verificación") },
                        text = { Text("La extensión de Chrome solicita confirmación para el Bloqueo Cruzado.\n\nIntroduce este código en el PC:") },
                        confirmButton = {
                            Button(onClick = { authCodeRequest = null }) {
                                Text(code, style = androidx.compose.ui.text.TextStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { authCodeRequest = null }) { Text("Entendido") }
                        }
                    )
                }

                // V24 (Propuesta 2): diálogo de aprobación de tregua solicitada desde el PC
                treguaRequest?.let { _ ->
                    AlertDialog(
                        onDismissRequest = { treguaRequest = null },
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        textContentColor = MaterialTheme.colorScheme.onSurface,
                        title = { Text("Solicitud de tregua") },
                        text = { Text("El PC solicita 5 minutos de tregua. ¿Aprobar desde este teléfono?") },
                        confirmButton = {
                            Button(onClick = {
                                lockManager.respondTreguaRequest(true)
                                treguaRequest = null
                            }) { Text("Aprobar") }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                lockManager.respondTreguaRequest(false)
                                treguaRequest = null
                            }) { Text("Denegar") }
                        }
                    )
                }
            }
        }
    }

    /**
     * Flujo de Google Sign-In con Credential Manager → Firebase Auth
     */
    private suspend fun signInWithGoogle() {
        signInLoading = true
        signInError = null
        try {
            val credentialManager = CredentialManager.create(this)

            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(webClientId)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            val result: GetCredentialResponse = credentialManager.getCredential(
                request = request,
                context = this
            )

            val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(result.credential.data)
            val email = googleIdTokenCredential.id

            Log.d("Auth", "Google sign-in exitoso: $email")
            if (email.isNotEmpty()) {
                getSharedPreferences("anti_procrastinacion_prefs", MODE_PRIVATE)
                    .edit().putString("google_user_email", email).apply()
            }
            lockManager.pushUserProfile()
            lockManager.pushDeviceHeartbeat()
            lockManager.startExtensionPingListener()
            signInLoading = false
            signInError = null
        } catch (e: GetCredentialException) {
            Log.e("Auth", "Google Sign-In falló: ${e.message}", e)
            signInLoading = false
            signInError = e.message ?: "Error al obtener credencial de Google"
        } catch (e: Exception) {
            Log.e("Auth", "Error inesperado en sign-in: ${e.message}", e)
            signInLoading = false
            signInError = e.message ?: "Error inesperado"
        }
    }

    override fun onResume() {
        super.onResume()
        isLockedState = lockManager.isLocked
        isTempUnlockedState = lockManager.isTempUnlocked
        if (isLockedState) {
            enforceImmersiveLock()
        }

        // Arrancar siempre el servicio (modo escucha), el latido y el listener
        LockMonitoringService.startService(this)
        lockManager.startExtensionPingListener()
        lockManager.pushDeviceHeartbeat()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && lockManager.isLocked && !lockManager.isTempUnlocked) {
            try {
                @Suppress("DEPRECATION")
                val closeDialogs = Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
                sendBroadcast(closeDialogs)
            } catch (e: Exception) {
                Log.w("ZEN_LOCK", "Acción ACTION_CLOSE_SYSTEM_DIALOGS omitida por restricciones del sistema: ${e.message}")
            }
            enforceImmersiveLock()
        }
    }

    private fun enforceImmersiveLock() {
        if (lockManager.isLocked && !lockManager.isTempUnlocked) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
        }
    }
}
