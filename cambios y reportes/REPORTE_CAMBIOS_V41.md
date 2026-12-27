# REPORTE DE CAMBIOS — V41 (PUNTO CIEGO TRABAJO + COOLDOWN + RETO TREGUA)

- **Fecha de Modificación**: 16 de Agosto de 2026
- **Versión del Código**: 26.3.9 (`versionCode = 253`)
- **Ubicación del Reporte**: `cambios y reportes/REPORTE_CAMBIOS_V41.md`

---

## 1. Lo que se pidió

1. Corregir que el modo Escuela/Trabajo tiene el mismo punto ciego de "uso continuo" que ya se arregló en Paseo/Sin Redes (V39)
2. Corregir que el cooldown de WhatsApp en Escuela/Trabajo se renueva cada vez que el usuario reintenta
3. Añadir reto de verificación (frase u operación matemática) a las treguas de Sin Redes y Escuela/Trabajo, igual que en Modo Enfoque
4. Hacer una auditoría completa encontrando todos los problemas similares
5. Crear un archivo de rutas/referencia (`RUTAS_Y_ARCHIVOS.md`)

---

## 2. Estado anterior

- `monitorWorkModeLoop` usaba `getCurrentForegroundPackage` (ventana 60s) pero sin fallback de pantalla encendida → si una app distractora estaba abierta más de 60s sin eventos, el vigilante no la detectaba
- `startWorkWhatsAppCooldown()` se llamaba en cada pasada del vigilante (500ms) → cada reintento sumaba 15 min al cooldown
- Las treguas de Sin Redes y Escuela/Trabajo se concedían con solo presionar un botón, sin reto
- No existía `RUTAS_Y_ARCHIVOS.md`

---

## 3. Cambios realizados

### `LockMonitoringService.kt`
- **V41**: Nuevo campo `workFg` (última app en primer plano detectada en Escuela/Trabajo)
- **V41**: `monitorWorkModeLoop` ahora usa fallback `workFg` cuando `getCurrentForegroundPackage` devuelve `null` con pantalla encendida (mismo patrón que Paseo/Sin Redes)
- Todos los branches del loop ahora actualizan `workFg` para mantener el tracking

### `WorkWhatsAppGate.kt`
- **V41**: `onLimitExpired(nowMs, cooldownUntilMs)` ahora acepta el cooldown actual como parámetro
- Si el cooldown ya está vigente, NO lo renueva (antes reiniciaba los 15 min en cada llamada)

### `LockManager.kt`
- `startWorkWhatsAppCooldown()` ahora pasa el cooldown actual al gate para que no se renueve

### `ModosScreen.kt` (NUEVO — Tregua con reto)
- **V41**: Nuevo composable `TreguaChallengeDialog` con dos opciones:
  - **Matemáticas**: suma de dos números aleatorios (10-50)
  - **Frase**: frase corta generada por `PhraseGenerator.shortFinished()`
- El usuario debe resolver correctamente antes de que se conceda la tregua
- `NoSocialModeCard`: el botón "Pedir tregua" ahora abre el diálogo de reto en vez de llamar directo
- `WorkModeCard`: ahora recibe callback `onTregua` (antes llamaba `lockManager.startWorkTregua()` directo)
- El callback se intermedia con el diálogo de reto

### `WorkWhatsAppGateSimulationTest.kt`
- Test #3 actualizado: verifica que el cooldown NO se renueva en cada intento
- Test #2(b) actualizado para la nueva firma de `onLimitExpired`

### `RUTAS_Y_ARCHIVOS.md` (NUEVO)
- Referencia completa de rutas, descripciones de archivos, líneas clave
- Tabla comparativa de treguas por modo
- Lista de bugs conocidos y estado

### `REPORTE_AUDITORIA_V41.md` (NUEVO)
- Auditoría completa: 12 problemas encontrados, 2 altos, 5 medios, 5 bajos
- Tabla de lo que SÍ funciona correctamente
- Plan de acción priorizado

---

## 4. Archivos modificados

1. `app/src/main/java/com/antiprocrastinacion/lock/LockMonitoringService.kt`
2. `app/src/main/java/com/antiprocrastinacion/lock/WorkWhatsAppGate.kt`
3. `app/src/main/java/com/antiprocrastinacion/lock/LockManager.kt`
4. `app/src/main/java/com/antiprocrastinacion/lock/ui/launcher/ModosScreen.kt`
5. `app/src/test/java/com/antiprocrastinacion/lock/WorkWhatsAppGateSimulationTest.kt`
6. `RUTAS_Y_ARCHIVOS.md` (NUEVO)
7. `cambios y reportes/REPORTE_AUDITORIA_V41.md` (NUEVO)

---

## 5. Verificaciones

- `.\gradlew.bat :app:compileDebugKotlin` → **BUILD SUCCESSFUL** (solo warnings preexistentes)
- `.\gradlew.bat :app:testDebugUnitTest` → **BUILD SUCCESSFUL** (6/6 tests pasan)
- `.\gradlew.bat :app:assembleDebug` → **BUILD SUCCESSFUL** (APK 34.1 MB)
- APK copiado a la raíz: `AntiProcrastinacion_v26.3.9.apk`

---

## 6. Pendientes (próximos pasos)

| ID | Prioridad | Descripción |
|----|-----------|-------------|
| P2 | Alta | Mostrar tiempo restante en diálogo WhatsApp restringido |
| P6 | Media | Añadir reto a tregua de Sin Redes en LauncherScreen (widget home) |
| P3 | Media | Refresh periódico de notificación (cada 60s) |
| P5 | Media | Añadir widget de Escuela/Trabajo en el home |
| P4 | Baja | Revisar/unificar clasificación YouTube/Discord |
| P8 | Baja | Añadir isScreenOn al relanzamiento de Enfoque con pantalla apagada |
