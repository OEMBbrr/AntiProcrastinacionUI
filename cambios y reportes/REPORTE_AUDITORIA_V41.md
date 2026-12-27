# REPORTE DE AUDITORÍA COMPLETA — V41 (26.3.9)

- **Fecha de Auditoría**: 16 de Agosto de 2026
- **Versión del Código**: 26.3.9 (`versionCode = 253`)
- **Alcance**: Análisis completo de funcionamiento vs. visión del usuario
- **Ubicación del Reporte**: `cambios y reportes/REPORTE_AUDITORIA_V41.md`
- **Referencia de rutas**: `RUTAS_Y_ARCHIVOS.md`

---

## 1. Resumen Ejecutivo

Se identificaron **12 problemas** clasificados por severidad. Los dos más críticos son:
- La **tregua de Sin Redes y Escuela/Trabajo se concede sin reto** (frase/mat), mientras que Enfoque sí lo requiere
- **WhatsApp en Escuela/Trabajo no muestra el tiempo restante** al usuario (solo "App restringida")

Ya se corrigieron en V41: el punto ciego de uso continuo en Escuela/Trabajo y la renovación del cooldown de WhatsApp.

---

## 2. Problemas Encontrados (por severidad)

### ALTA — 2 problemas

#### P1: Tregua Sin Redes y Escuela/Trabajo sin reto de verificación

**Estado antes**: Solo Modo Enfoque tiene reto (frase mediana o matemática) al pedir tregua (`ZenScreen.kt:350+`). Sin Redes y Escuela/Trabajo conceden tregua con solo presionar un botón.

**Dónde está**:
- `ModosScreen.kt:988` → `lockManager.startWorkTregua()` directo, sin modal
- `ModosScreen.kt:753` → `onTregua()` directo (Sin Redes)
- `LauncherScreen.kt:708` → `onNoSocialTregua` directo (widget home Sin Redes)

**Qué debería pasar**: Al menos una frase corta u operación matemática, igual que en Enfoque. Esto evita que el usuario pida tregua por impulso.

**Archivos a modificar**: `LockManager.kt` (nuevo método de verificación), `ModosScreen.kt` (modal de reto para ambas treguas), posiblemente `LauncherScreen.kt` (widget Sin Redes).

---

#### P2: WhatsApp en Escuela/Trabajo no muestra tiempo restante

**Estado antes**: Cuando WhatsApp se bloquea por agotar su límite, el usuario solo ve "App restringida" sin saber cuánto tiempo queda de cooldown.

**Dónde está**:
- `LockMonitoringService.kt:533-541` → el mensaje `msg` sí calcula el cooldown pero solo se muestra como Toast (se pierde en 3 seg)
- `AppDrawerScreen.kt:198` → `restrictedApp = app` sin info de tiempo
- `LauncherScreen.kt:990` → `restrictedPkg = pkg` sin info de tiempo

**Qué debería pasar**: El diálogo "App restringida" debería mostrar el tiempo restante del cooldown y/o del límite.

**Archivos a modificar**: `AppDrawerScreen.kt`, `LauncherScreen.kt` (diálogo restrictedApp/restrictedPkg).

---

### MEDIA — 5 problemas

#### P3: Notificación con cuenta regresiva congelada

**Dónde está**: `LockMonitoringService.kt:162-230` → `buildNotification()` calcula el tiempo una vez. `refreshUi()` solo se llama en transiciones de modo (líneas 266, 287, 307, etc.), no cada minuto.

**Efecto**: "Termina en ~120 min" queda estático durante todo el modo.

**Solución**: Añadir un refresh periódico de la notificación (cada 60s) cuando hay un modo activo.

---

#### P4: Clasificación inconsistente entre modos

**Dónde está**: `LauncherUtils.kt` tiene dos listas que divergen:
- `isDistractionApp` (Escuela/Trabajo y cajón): **NO incluye** YouTube, Discord, Threads, casino
- `isDopamineWalkPackage` (Paseo y Sin Redes): **SÍ incluye** YouTube, Discord, Threads

**Efecto**: YouTube se muestra como "no distracción" en el cajón, queda libre en Escuela/Trabajo, pero se bloquea en Sin Redes. Discord se trata como videollamada.

**Solución**: Unificar la clasificación o al menos alinear Escuela/Trabajo con Sin Redes.

---

#### P5: Sin hay widget de Escuela/Trabajo en el home

**Dónde está**: `LauncherScreen.kt` → hay widgets para Sin Redes (`NoSocialModeWidget:622`), Paseo (`PaseoModeWidget`), pero NO para Escuela/Trabajo.

**Efecto**: El usuario no ve el estado de Escuela/Trabajo ni puede pedir tregua desde el home.

**Solución**: Añadir `WorkModeWidget` en el home, igual que Sin Redes.

---

#### P6: Tregua de Sin Redes en el home también sin reto

**Dónde está**: `LauncherScreen.kt:708` → `onNoSocialTregua` se llama directo desde el widget del home.

**Efecto**: Incluso si se añade reto en ModosScreen, el home permite pedir tregua sin reto.

**Solución**: Reutilizar el mismo modal de reto que se añada en P1.

---

#### P7: Cooldown de WhatsApp en Sin Redes y tregua de Sin Redes: mismos problemas

**Dónde está**: `LockManager.kt:835-1070` → `startNoSocialTregua()` también es directo sin reto.

**Efecto**: Mismo problema que P1 pero para Sin Redes.

**Solución**: Se resuelve junto con P1/P6.

---

### BAJA — 5 problemas

#### P8: Enfoque relanza la app cada 80ms con pantalla apagada

**Dónde está**: `LockMonitoringService.kt:359` → `if (fgPackage == null && !isTempUnlocked)` llama `relaunchLockScreenInstant()` aunque la pantalla esté apagada.

**Efecto**: Gasto de batería y previene doze mode.

**Solución**: Añadir `&& LauncherUtils.isScreenOn(applicationContext)`.

---

#### P9: Prefs se escriben cada 500ms en Paseo/Sin Redes

**Dónde está**: `LockManager.kt` → `addPaseoUsage()` y `addNoSocialUsage()` usan `.apply()` + Gson cada tick.

**Efecto**: Presión de disco innecesaria.

**Solución**: Acumular en memoria y persistir cada 5-10 seg.

---

#### P10: Tracking viejo al re-activar modos (latente)

**Dónde está**: `LockMonitoringService.kt` → `paseoTrackedPkg`/`noSocialTrackedPkg` no se limpian al desactivar el modo.

**Efecto**: Si se reactiva con la misma app en fg, el delta sería enorme → bloqueo inmediato.

**Probabilidad**: Baja (se limpia al pasar por el launcher).

**Solución**: Resetear al desactivar el modo (en el handler `wasPaseoOn`/`wasNoSocialOn`).

---

#### P11: `getCurrentForegroundPackage` cuenta hasta 60s con pantalla apagada

**Dónde está**: `LauncherUtils.kt:200-225` → si el usuario bloquea la pantalla, sigue contando hasta 60s.

**Efecto**: Sobre-contaje menor de uso.

---

#### P12: `paseoBlockedRemainingMs` para música devuelve `Long.MAX_VALUE`

**Dónde está**: `LockManager.kt` → en la rama de cooldown de Paseo, música tiene `Long.MAX_VALUE` pero la UI no la muestra (rama muerta).

---

## 3. Lo que SÍ funciona correctamente

| Función | Estado |
|---------|--------|
| Límite WhatsApp Escuela/Trabajo (20 min + cooldown 15) | ✅ Verificado por simulación (6/6 tests) |
| Paseo: RRSS 15 min, WhatsApp 20 min, música bloqueada | ✅ Contador robusto con fallback V39 |
| Sin Redes: RRSS bloqueadas, WhatsApp 30 min, cooldown 5 min | ✅ Funcional |
| Enfoque: bloqueo total reforzado cada 80ms | ✅ Funcional |
| Tregua de Enfoque con reto (frase/mat) | ✅ Funcional |
| Pomodoro sincronizado | ✅ Funcional |
| Bloqueo de notificaciones por modo | ✅ Funcional |
| Favoritos del home | ✅ Funcional |
| Clasificación de apps en cajón | ✅ Funcional |
| Punto ciego de uso continuo (Paseo/Sin Redes) | ✅ Arreglado V39 |
| Punto ciego de uso continuo (Escuela/Trabajo) | ✅ Arreglado V41 |
| Cooldown WhatsApp que se renovaba | ✅ Arreglado V41 |

---

## 4. Plan de Acción (orden de ejecución)

1. **P1+P6+P7**: Añadir modal de reto (frase corta o mat) a treguas de Sin Redes y Escuela/Trabajo
2. **P2**: Mostrar tiempo restante en diálogo "App restringida" de WhatsApp
3. **P3**: Refresh periódico de notificación (cada 60s)
4. **P4**: Revisar/unificar clasificación YouTube/Discord
5. **P5**: Añadir widget de Escuela/Trabajo en el home
6. **P8**: Añadir isScreenOn al relanzamiento de Enfoque con pantalla apagada

---

## 5. Archivos a Modificar (resumen)

| Cambio | Archivos |
|--------|----------|
| P1 (reto treguas) | `ModosScreen.kt`, `LockManager.kt`, `LauncherScreen.kt` |
| P2 (tiempo WhatsApp) | `AppDrawerScreen.kt`, `LauncherScreen.kt` |
| P3 (notif refresh) | `LockMonitoringService.kt` |
| P4 (clasificación) | `LauncherUtils.kt` |
| P5 (widget trabajo) | `LauncherScreen.kt` |
| P8 (pantalla apagada) | `LockMonitoringService.kt` |
