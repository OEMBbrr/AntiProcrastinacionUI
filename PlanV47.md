# PLAN V47 — Plan de Actividades funcional (22 ago 2026)

## Contexto
Los modos por tarea no se aplicaban en vivo: el vigilante usa un solo loop de
80 ms sin WakeLock ni alarmas, y bajo Doze/HiOS queda congelado. Además, al
terminar una sesión la app caía al launcher del sistema en vez del propio.

## Paso 0 — Limpieza de documentación
- Crear `PlanV47.md` (este archivo).
- Borrar de la raíz: INFORME_V26.md, PLAN_DE_IMPLEMENTACION_V24_1.md,
  REPORTE_V27.md, PLAN_V31_ARMAR_PLAN_ACCION.md,
  PLAN_DE_ACCION_Y_ESPECIFICACIONES.md, FASES_PLAN_DE_ACCION.md,
  REPORTE_ANALISIS_DISENO.md.
- Conservar docs de estructura/contexto (Estructura, RUTAS, Arquitectura,
  CONTEXTO_*, PLAN_SEGURIDAD, INSTRUCCIONES_IOS) y subcarpeta "cambios y reportes".

## 1. Motor confiable — alarma exacta por frontera
- Nuevo `PhaseAlarmReceiver` (patrón SleepAlarmReceiver; permiso
  SCHEDULE_EXACT_ALARM ya existe). Llama `lockManager.onPhaseBoundary()`.
- `startLock()` agenda `setExactAndAllowWhileIdle` en cada frontera del plan
  (fallback `setAndAllowWhileIdle` sin permiso exacto); `stopLock()` cancela todo.
- Instrumentación ZEN_LOOP: log cuando una iteración tarda >1 s.

## 2. Sonidos — fuera los tipo alerta sísmica
- Eliminar res/raw: alarm_beep.ogg, alarm_clock.ogg, alarm_bugle.ogg,
  alarm_digital_long.ogg y sus referencias en playSegmentAlarm.
- Solo quedan tonos suaves: chime_soft/warm/bright + pop_soft.

## 3. Apartado «PLAN DE ACTIVIDADES» (dentro de Modos)
- Línea de tiempo completa: tiempo total, fila por tarea/descanso con duración,
  badge de modo (TOTAL/TRABAJO/REDES/LIBRE) y qué sigue («→ luego: …»).
- Con sesión activa: paso actual resaltado + cuenta regresiva.

## 4. Candado del día al armar plan (hasta completarlo)
- Cajones conectados al plan activo: NO renombrar/borrar/editar items/cambiar o
  borrar conexiones. SÍ mover, SÍ crear conexiones DECOR, SÍ marcar checks.
- Cajones sueltos: libres. Se libera al completar todos los checks o al
  borrar/deseleccionar el plan.

## 5. Pantalla zen — Calendario + Cajón de apps
- Notas: ya existe. Calendario: nuevo botón, siempre disponible en sesión de plan.
- Cajón de apps: habilitado solo fuera de modos masivos (segmentMode != "total" y != null).

## 6. Fin de sesión → launcher propio
- MainActivity onUnlocked: finish() → currentScreen = "launcher".
