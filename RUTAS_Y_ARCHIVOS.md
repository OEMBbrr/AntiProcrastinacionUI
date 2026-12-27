# RUTAS Y ARCHIVOS — AntiProcrastinación Android

Referencia rápida para no gastar tokens leyendo archivos completos.
Actualizado: V41 (26.3.9 / versionCode 253)

---

## ESTRUCTURA DEL PROYECTO

```
AntiProcrastinacion-NuevoUI/
├── app/
│   ├── build.gradle.kts              ← versionCode / versionName
│   ├── build/
│   │   ├── outputs/apk/debug/        ← APK generado (app-debug.apk)
│   │   └── simulacion_whatsapp_work.txt  ← log de la simulación WhatsApp
│   └── src/
│       ├── main/java/com/antiprocrastinacion/lock/
│       │   ├── LockManager.kt         ← NÚCLEO: modos, treguas, límites, Firebase
│       │   ├── LockMonitoringService.kt ← Vigilante en background (bucle 500ms)
│       │   ├── LauncherUtils.kt       ← getForegroundPackage, isDistractionApp, etc.
│       │   ├── ZenNotificationListenerService.kt ← Bloqueo de notificaciones
│       │   ├── WorkWhatsAppGate.kt    ← Lógica pura del límite WhatsApp (testable)
│       │   ├── GrayscaleManager.kt    ← Escala de grises del sistema y de la app
│       │   ├── PhraseGenerator.kt     ← Frases: mediumTemp(), drawerNudge(), etc.
│       │   ├── MotivationalPhrases.kt ← 150 frases motivacionales
│       │   ├── MainActivity.kt        ← Activity principal, estado de modos
│       │   ├── LanServer.kt           ← Servidor LAN/WebSocket
│       │   ├── CalendarModels.kt      ← Modelos de datos del planificador
│       │   ├── SleepAlarm*.kt         ← Alarmas de sueño (6 archivos)
│       │   ├── BootReceiver.kt        ← Receiver para reanudar tras reinicio
│       │   ├── ZenWidgetProvider.kt   ← Widget del home (4x1)
│       │   └── ui/
│       │       ├── launcher/
│       │       │   ├── LauncherScreen.kt   ← HOME: reloj, widgets, favoritos
│       │       │   ├── AppDrawerScreen.kt  ← Cajón de apps
│       │       │   └── ModosScreen.kt      ← Tarjetas de Modos (Sin Redes, Paseo, Escuela)
│       │       ├── screens/
│       │       │   ├── ZenScreen.kt        ← PANTALLA ENFOQUE: temporizador + retos
│       │       │   ├── ConfigScreen.kt     ← Ajustes generales
│       │       │   ├── DayPlannerScreen.kt ← Planificador diario
│       │       │   ├── NotesAppScreen.kt   ← Notas
│       │       │   └── SleepCycleScreen.kt ← Ciclo de sueño
│       │       └── theme/
│       │           └── Theme.kt            ← Colores (ZenGreen, ZenCoral, etc.)
│       └── test/java/com/antiprocrastinacion/lock/
│           └── WorkWhatsAppGateSimulationTest.kt  ← Simulación WhatsApp (6 tests)
│           └── SleepAlarmCalculatorTest.kt
├── cambios y reportes/               ← Reportes de cambios por versión
├── RUTAS_Y_ARCHIVOS.md              ← ESTE ARCHIVO
└── AntiProcrastinacion_v26.3.9.apk  ← APK en la raíz (regla del usuario)
```

---

## ARCHIVOS CLAVE — DESCRIPCIÓN Y LÍNEAS IMPORTANTES

### `LockManager.kt` (~2330 líneas)
El cerebro de la app. Todo el estado persistido en SharedPreferences.

| Sección | Líneas | Descripción |
|---------|--------|-------------|
| Constantes modos | 180-230 | `WORK_*`, `NOSOCIAL_*`, `PASEO_*` constantes |
| Prefs keys | 100-180 | `KEY_*` para SharedPreferences |
| **Modo Enfoque** | 340-470 | `startLock()`, `stopLock()`, `timeRemaining`, `unlockForRest()` |
| **Pomodoro** | 380-450 | `computePomodoroLimits()`, `buildPomodoroSchedule()`, `currentPomodoroPhase()` |
| **Modo Escuela/Trabajo** | 490-655 | Horario, WhatsApp limit, tregua, cooldown |
| → WhatsApp gate | 546-617 | `isWorkWhatsAppAvailable()`, `startWorkWhatsAppCooldown()`, `startWorkWhatsAppSessionIfNeeded()` |
| → Tregua trabajo | 625-654 | `startWorkTregua()` (**SIN RETO** — solo presiona botón) |
| **Favoritos home** | 660-690 | `homeFavorites()`, `toggleHomeFavorite()` |
| **Modo Paseo** | 695-830 | `paseoLimitMs()`, `blockPaseoApp()`, `isPaseoBlocked()`, `resetPaseoState()` |
| **Modo Sin Redes** | 835-1070 | `startNoSocialMode()`, tregua, cooldown, `isNoSocialAppBlocked()` |
| **Ahorro batería** | 1070-1225 | `syncBatterySaver()` |
| **Bloqueo Enfoque (refuerzo)** | 1387-1480 | `relaunchLockScreenInstant()` en servicio |
| **Firebase sync** | 1225-1385 | `pushLockStateToFirebase()`, `startLockStateListener()` |

### `LockMonitoringService.kt` (~680 líneas)
Vigilante en background. Bucle principal cada 500ms.

| Sección | Líneas | Descripción |
|---------|--------|-------------|
| Variables | 20-32 | `paseoTrackedPkg`, `workFg` (V41), `noSocialTrackedPkg` |
| **Loop principal** | 230-390 | Prioridad: noSocial > work > paseo > enfoque |
| → monitorWorkModeLoop | 505-552 | V41: fallback `workFg` con pantalla encendida |
| → monitorPaseoLoop | 413-472 | Contador de uso con fallback pantalla |
| → monitorNoSocialLoop | 563-634 | Contador WhatsApp + expulsión |
| **Notificación** | 162-230 | `buildNotification()` — texto según modo |
| **Refresco notificación** | 210-230 | `refreshUi()` — SOLO se llama en transiciones |

### `LauncherUtils.kt` (~530 líneas)
Utilidades de detección y clasificación.

| Función | Línea | Descripción |
|---------|-------|-------------|
| `getForegroundPackage()` | 169 | Ventana 3s (usa en enfoque) |
| `getCurrentForegroundPackage()` | 200 | Ventana 60s con distinción abrir/cerrar (V39) |
| `isScreenOn()` | 228 | Estado de pantalla |
| `isDistractionPackage()` | varies | RRSS/juegos/navegadores (NO incluye YouTube/Discord/Threads) |
| `isDopamineWalkPackage()` | varies | Paseo: SÍ incluye YouTube/Discord/Threads |
| `isWorkModeAppAllowed()` | varies | WhatsApp + videollamadas |
| `isMusicPackage()` | varies | Apps de música |

### `WorkWhatsAppGate.kt` (~60 líneas)
Lógica pura (sin Android) para testear en JVM.

### `ZenScreen.kt` (~924 líneas)
Pantalla de Enfoque. Aquí están los retos.

| Sección | Líneas | Descripción |
|---------|--------|-------------|
| Retos matemáticos | 139-155 | `prepareMathChallenge()` — multiplicación o suma/resta |
| Reto frase mediana | 158-162 | `preparePhraseChallenge()` — `PhraseGenerator.mediumTemp()` |
| Modal tregua | 350+ | Selector: "Resolver operación" o "Escribir frase" |
| **Tregua de Enfoque** | — | **SÍ tiene reto**: frase o matemáticas antes de conceder |

### `ModosScreen.kt` (~1067 líneas)
Tarjetas de modos en la pantalla de configuración.

| Tarjeta | Líneas | Descripción |
|---------|--------|-------------|
| NoSocialModeCard | 665-823 | Tregua: botón directo **SIN RETO** |
| WorkModeCard | 910-1020 | Tregua: botón directo **SIN RETO** |
| ModeToggleCard (Paseo) | 837-908 | Toggle on/off |

### `LauncherScreen.kt` (~1260 líneas)
Home / launcher principal.

| Widget | Líneas | Descripción |
|--------|--------|-------------|
| NoSocialModeWidget | 622-730 | Widget Sin Redes en home: tregua directa **SIN RETO** |
| Favoritos | 961-1004 | Apps fijadas, launch con restricciones |
| **NO HAY** WorkModeWidget | — | **Escuela/Trabajo NO tiene widget en el home** |

---

## COMPARACIÓN DE TREGUAS POR MODO

| Modo | ¿Tiene tregua? | ¿Requiere reto? | Tipo de reto | Cooldown |
|------|-----------------|-------------------|--------------|----------|
| **Enfoque** | Sí | **SÍ** | Frase mediana O operación matemática | 15 min |
| **Sin Redes** | Sí | **SÍ** (V41) | Frase corta O suma | 10 min |
| **Escuela/Trabajo** | Sí | **SÍ** (V41) | Frase corta O suma | 10 min |
| **Paseo** | No (sin tregua) | — | — | — |

---

## ESTADO ACTUAL (V41) — BUGS CONOCIDOS

### V41 (26.3.9) — CAMBIOS YA APLICADOS
1. **[FIXED] Punto ciego Escuela/Trabajo**: `monitorWorkModeLoop` ahora usa fallback `workFg` con pantalla encendida
2. **[FIXED] Cooldown WhatsApp se renovaba**: `onLimitExpired` ahora no extiende cooldown activo
3. **[FIXED] Tregua Sin Redes y Escuela/Trabajo sin reto**: Ahora requieren frase o matemáticas (`ModosScreen.kt` → `TreguaChallengeDialog`)

### PENDIENTES (orden de prioridad)
1. **[ALTO] WhatsApp en Escuela/Trabajo: no muestra tiempo restante en UI** — Solo dice "App restringida"
2. **[MEDIO] Tregua de Sin Redes en el home (widget) también sin reto** — LauncherScreen.kt:708
3. **[MEDIO] Notificación con countdown congelado** — No se refresca cada minuto
4. **[MEDIO] YouTube/Discord libres en Escuela/Trabajo** — `isDistractionApp` no los incluye
5. **[BAJO] No hay widget de Escuela/Trabajo en el home** — Solo en ModosScreen
6. **[BAJO] Enfoque relanza cada 80ms con pantalla apagada** — Gasto de batería

---

## adb
- **Ruta**: `F:\codigo\A\android-sdk\platform-tools\adb.exe`
- **Dispositivo**: `114593744B102019`
- **APK regla**: Solo a la raíz del proyecto, nunca a Documents. Nombre: `AntiProcrastinacion_v<version>.apk`
- **Gradle**: `.\gradlew.bat --no-daemon :app:assembleDebug`
- **Tests**: `.\gradlew.bat --no-daemon :app:testDebugUnitTest --tests "com.antiprocrastinacion.lock.WorkWhatsAppGateSimulationTest"`
