# REPORTE DE CAMBIOS — V41.1 (Sesión 2026-08-16)

## Resumen
Completados todos los puntos de la auditoría V41 + mejoras adicionales (biometría, retos matemáticos). APK compilada e instalada.

---

## Cambios realizados

### Retos matemáticos complejos (Tregua)
**Archivo:** `ui/launcher/TreguaChallengeDialog.kt`
- Retos ahora replican el Modo Enfoque:
  - **Multiplicación**: `12–49 × 11–35` (hasta ~1700)
  - **Suma + Resta**: `200–899 + 100–499 − 50–299` (hasta ~1300)
- Sin divisiones. Resolvibles sin calculadora pero con esfuerzo real.

### Verificación biométrica al activar modos
**Archivos:**
- `BiometricHelper.kt` — **nuevo**: helper compartido con `BiometricPrompt` (huella, rostro o PIN).
- `MainActivity.kt` — 4 puntos protegidos:
  - **Enfoque**: Home widget lambda, ModosScreen lambda, widget de escritorio
  - **Paseo**: Solo al activar (desactivar no requiere auth)
  - **Sin Redes**: Home widget lambda y ModosScreen lambda
  - **Escuela/Trabajo**: NO requiere auth (se activa solo por horario)

### P6: Reto tregua Sin Redes en LauncherScreen (widget home)
**Archivos:**
- `ui/launcher/TreguaChallengeDialog.kt` — **nuevo**: diálogo de reto (matemáticas/frase) extraído de ModosScreen para reutilización compartida.
- `ui/launcher/ModosScreen.kt` — eliminado `TreguaChallengeDialog` privado duplicado; ahora usa el de `TreguaChallengeDialog.kt`.
- `ui/launcher/LauncherScreen.kt` — `NoSocialModeWidget` ahora pasa por el diálogo de reto en vez de llamar directo a `onNoSocialTregua`.

### P2: Tiempo restante en diálogo WhatsApp restringido
**Archivos:**
- `ui/launcher/AppDrawerScreen.kt` — diálogo `restrictedApp` muestra cooldown o tiempo restante de ventana.
- `ui/launcher/LauncherScreen.kt` — diálogo `restrictedPkg` muestra cooldown o tiempo restante de ventana + tiempo de Sin Redes si aplica.

### P3: Refresh periódico de notificación
**Archivo:** `LockMonitoringService.kt`
- Nuevo contador `notifRefreshTick` que llama `updateNotification()` cada 120 ticks (60 segundos).
- Solo refresca si hay algún modo activo (evita refresh innecesario).

### P5: Widget Escuela/Trabajo en el home
**Archivo:** `ui/launcher/LauncherScreen.kt`
- Nuevo composable `WorkModeWidget`:
  - Muestra "MODO ESCUELA/TRABAJO" con icono de escuela.
  - Cuando activo: countdown y tiempo restante de WhatsApp.
  - Cuando inactivo: horario del día actual si existe.
  - Ticker cada segundo para countdown en vivo.
  - Colores: `LchAccent` (diferenciado de Sin Redes que usa `LchWarm`).

---

## Archivos modificados en esta sesión
| Archivo | Cambio |
|---------|--------|
| `BiometricHelper.kt` | **Nuevo** — helper biométrico compartido |
| `TreguaChallengeDialog.kt` | **Nuevo** — diálogo compartido de reto (extraído de ModosScreen) |
| `MainActivity.kt` | Biométrico en Enfoque, Paseo, Sin Redes + retos complejos |
| `ModosScreen.kt` | Eliminado duplicado privado del diálogo |
| `LauncherScreen.kt` | P6 (reto Sin Redes), P2 (tiempo restante), P5 (widget Escuela/Trabajo) |
| `AppDrawerScreen.kt` | P2 (tiempo restante en diálogo) |
| `LockMonitoringService.kt` | P3 (refresh periódico notificación) |

## Estado
- **Compilación**: OK
- **APK**: `AntiProcrastinacion_v26.3.9.apk` (34.1 MB) — instalada
- **Instalación**: ✅ Completada + prefs restauradas
