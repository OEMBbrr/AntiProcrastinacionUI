# Plan: Copiar Cajones + Selección Multi-Día + Cajones Recurrentes

**Estado:** Completado
**Inicio:** 2026-08-26
**Última actualización:** 2026-08-26

---

## Contexto y Objetivo

Actualmente en la extensión Chrome, el calendario muestra tareas por día y el planificador (day planner) muestra cajones/bloques por día individual. No hay forma de copiar cajones entre días, seleccionar múltiples días a la vez, ni crear cajones que se repitan automáticamente.

El objetivo es agregar tres funcionalidades relacionadas:

1. **Copiar cajones individuales** — duplicar un bloque existente dentro del mismo día o a otro día, ya sea con un botón en el bloque, Ctrl+C/V, o seleccionando un día en el calendario y copiando desde ahí.

2. **Selección multi-día en el calendario** — poder seleccionar varios días (Ctrl+click o Shift+click), entrar al planificador con todos esos días combinados, y crear/editar bloques que se apliquen a todos los días seleccionados. Cada día recibe su propia copia independiente del bloque.

3. **Cajones recurrentes (diario y semanal)** — poder configurar un bloque como "diario" (aparece en todos los días seleccionados dentro de un rango de fechas) o "semanal" (aparece en todos los días de la semana, lun-dom). Con fecha de fin configurable. El bloque se almacena una sola vez y se inyecta automáticamente en los días correspondientes.

### Decisiones de diseño del usuario

- Semanal cubre solo esa semana (lun-dom), no se repite la siguiente.
- Multi-día crea copias independientes por día (editar uno no afecta los demás).
- Recurrencia tiene fecha de fin.
- Diarios solo aparecen en días seleccionados, no se auto-generan.

---

## Modelo de Datos Extendido

El bloque (cajón) actual tiene estos campos: id, title, type, x, y, width, height, items, color, priority, time, connections. Se agregan tres campos nuevos opcionales:

```
recurrence:      "once" | "daily" | "weekly"    // default "once"
recurrenceStart: "YYYY-MM-DD" | null             // fecha de inicio de recurrencia
recurrenceEnd:   "YYYY-MM-DD" | null             // fecha de fin (requerido para daily)
```

Los campos son opcionales → retrocompatible con app Android y datos existentes.

---

## Fase 1: Modelo de Datos y Persistencia

- [x] `day_planner.js`: Extender esquema de bloque con recurrence, recurrenceStart, recurrenceEnd
- [x] `day_planner.js`: Default recurrence="once" al crear bloques nuevos
- [x] `day_planner.js`: Agregar dropdown "Recurrencia" en popover de propiedades del bloque (Una vez / Diario / Semanal)
- [x] `day_planner.js`: Para "Diario": date pickers de inicio y fin
- [x] `day_planner.js`: Para "Semanal": auto-calcular lunes-domingo, mostrar como rango
- [x] `day_planner.html`: Agregar elementos HTML del selector de recurrencia
- [x] `background.js`: getDayPlanner(date) buscar bloques recurrentes de días cercanos y mezclarlos
- [x] `background.js`: saveDayPlanner(date, blocks) guardar weekly en recurrenceStart (lunes), daily en recurrenceStart
- [x] `day_planner.css`: Estilos para selector de recurrencia y badges

---

## Fase 2: Copiar Cajones Individuales

- [x] `day_planner.js`: Agregar botón "copiar" (icono duplicar) en header de cada bloque
- [x] `day_planner.js`: Función duplicateWidget(sourceWidget) — clona campos, id nuevo, offset x+30 y+30, items checked=false, sin conexiones
- [x] `day_planner.js`: Atajos Ctrl+C (copiar bloque enfocado) / Ctrl+V (pegar copia con offset)
- [x] `calendar.js`: Ctrl+click en chips de tarea para marcar como seleccionados (borde azul)
- [x] `calendar.js`: Botón "Copiar seleccionados" en header del calendario
- [x] `calendar.html`: Botón "Copiar seleccionados"
- [x] `calendar.css`: Estilos para selección de tasks y botón copiar

---

## Fase 3: Selección Multi-Día en el Calendario

- [x] `calendar.js`: Ctrl+click en celdas del día → selección múltiple (toggle)
- [x] `calendar.js`: Shift+click → rango continuo (último seleccionado → actual)
- [x] `calendar.js`: Click normal → limpiar selección y abrir planificador de ese día
- [x] `calendar.js`: Variable `selectedDates: string[]` para almacenar fechas seleccionadas
- [x] `calendar.js`: Botón "Abrir planificador" visible cuando 2+ días seleccionados
- [x] `calendar.js`: Navegación a day_planner.html?dates=date1,date2,date3
- [x] `calendar.html`: Botón "Abrir planificador" multi-día
- [x] `day_planner.js`: Parsear parámetro dates (plural) del URL
- [x] `day_planner.js`: Modo multi-día: título "Planificador · 3 días" o "26-28 ago"
- [x] `day_planner.js`: loadWidgets(): cargar bloques de cada día, merge, deduplicar por id
- [x] `day_planner.js`: saveWidgets(): guardar en todos los días seleccionados (copias independientes para bloques nuevos)
- [x] `calendar.css`: Estilos para celdas seleccionadas, badge multi-día

---

## Fase 4: Cajones Recurrentes (Visual y Lógica)

- [x] `day_planner.js`: Icono de refresh en badges de bloques recurrentes
- [x] `day_planner.js`: Edición de bloque recurrente actualiza el original (recurrenceStart)
- [x] `day_planner.js`: Checkbox en bloque recurrente se refleja en todos los días
- [x] `background.js`: Inyección de bloques weekly al cargar cualquier día de esa semana
- [x] `background.js`: Inyección de bloques daily al cargar cualquier día entre start y end
- [x] `background.js`: Evitar duplicados si el bloque ya existe localmente
- [x] `day_planner.css`: Estilos para indicador de recurrencia

---

## Fase 5: Compatibilidad con Teléfono

- [x] Verificar que Android lee/escribe campos nuevos sin errores
- [x] Android: ver/crear/editar cajones recurrentes (campos en PlannerWidget)
- [x] Android: copiar cajones individuales (botón duplicar en WidgetCard)
- [ ] NO implementar selección multi-día en mobile (complejidad alta)

---

## Archivos a Modificar

### Extensión Chrome
| Archivo | Cambios principales |
|---|---|
| `day_planner.js` | Modelo extendido, botón copiar, Ctrl+C/V, recurrencia, multi-día |
| `day_planner.html` | Selector de recurrencia, badge multi-día |
| `calendar.js` | Selección multi-día, copiar tasks, botón abrir planificador |
| `calendar.html` | Botones multi-día y copiar |
| `background.js` | Lógica recurrencia en getDayPlanner/saveDayPlanner, soporte dates plural |
| `day_planner.css` | Estilos selección, recurrencia, popover date inputs |
| `calendar.css` | Estilos selección multi-día, botón abrir planificador |

### Android (Fase 5)
| Archivo | Cambios principales |
|---|---|
| `CalendarModels.kt` | Campos recurrence en PlannerWidget |
| `LockManager.kt` | widgetToMap serializa recurrence a Firebase |
| `DayPlannerScreen.kt` | Botón duplicar en WidgetCard |

---

## Vitácora (Log de Actualizaciones)

### [2026-08-26] — Creación del plan
- Se definieron los requisitos con el usuario
- Se respondieron preguntas de diseño (alcance semanal, copias independientes, fecha fin, diarios solo en seleccionados)
- Se creó este archivo PLAN_CAJONES.md

### [2026-08-26] — Fase 1 completada: Modelo de datos y persistencia
- **day_planner.js**: Extendido esquema de bloque con `recurrence`, `recurrenceStart`, `recurrenceEnd`
- **day_planner.js**: `getMeta()`, `createWidget()`, `collectWidgetsFromDom()`, `adoptRemoteBlocks()` actualizados
- **day_planner.js**: `stableBlockJSON()` incluye nuevos campos para serialización canónica
- **day_planner.js**: Selector de recurrencia (Una vez / Diario / Semanal) agregado al popover de propiedades
- **day_planner.js**: Date pickers de inicio/fin para recurrencia diaria
- **day_planner.js**: Función `formatDate()` y `refreshPropsRecurrence()` helpers
- **day_planner.js**: Parseo de URL soporta `?date=...` y `?dates=...` (multi-día)
- **day_planner.js**: Título de página adapta a multi-día ("26-28 ago · 3 días")
- **day_planner.js**: `targetDate` → `effectiveDate` en todas las referencias
- **background.js**: Helper `formatDateStr()` y `getMondayOfWeek()` agregados
- **background.js**: `getDayPlanner` reescrito con async/await, inyección de bloques recurrentes (weekly desde lunes, daily desde rango)
- **background.js**: `saveDayPlanner` separa bloques regulares de recurrentes, guarda recurrentes en `recurrenceStart`
- **background.js**: Soporte multi-día en save (guarda copies a otros días seleccionados)
- **day_planner.css**: Estilos para date inputs, recurrence badge (daily=verde, weekly=morado)
- **calendar.css**: Estilos para `.day-cell.selected`, `.task-chip.selected`, `.btn-open-multi`

### [2026-08-26] — Fase 2 completada: Copiar cajones individuales
- **day_planner.html**: Botón duplicar (icono copy) agregado al footer de cada bloque
- **day_planner.js**: `duplicateWidget(sourceId)` — clona bloque con id nuevo, offset +30px, items con checked=false, sin conexiones
- **day_planner.js**: `clipboardWidgetId` para Ctrl+C/Ctrl+V — copia bloque enfocado, pega con duplicar
- **day_planner.js**: `appendWidgetToDOM` — wiring del botón duplicar
- **day_planner.css**: Estilos `.widget-duplicate` (hover azul)
- **calendar.html**: Botón "Copiar" en header (visible solo con selección)
- **calendar.js**: `selectedTaskIds` Set para tracking de selección
- **calendar.js**: Ctrl+click en task chips toggle selección (borde blanco)
- **calendar.js**: Handler `btnCopySelected` — duplica tasks seleccionadas al mismo día
- **calendar.css**: Estilos `.task-chip.selected`, `.btn-copy-selected`

### [2026-08-26] — Fase 3 completada: Selección multi-día en calendario
- **calendar.js**: `selectedDates` array + `lastSelectedDate` para tracking de selección
- **calendar.js**: Ctrl+click en celdas — toggle selección individual
- **calendar.js**: Shift+click — selección de rango continuo entre lastSelectedDate y fecha clickeada
- **calendar.js**: Click normal — limpia selección y navega a day_planner.html
- **calendar.js**: `updateOpenPlannerBtn()` — muestra/oculta botón según cantidad de días seleccionados
- **calendar.js**: `btnOpenPlanner` — navega a day_planner.html?dates=date1,date2,...
- **calendar.html**: Botón "Abrir planificador" en header (hidden por defecto)
- **calendar.css**: Estilos `.day-cell.selected` (fondo azul claro, outline azul)

### [2026-08-26] — Fase 4 completada: Bloques recurrentes (lógica visual)
- **day_planner.html**: Badge `<span class="recurrence-badge">` agregado al template de widget
- **day_planner.js**: `applyWidgetVisuals()` actualizado — muestra badge "Diario" (verde) o "Semanal" (morado) con icono refresh
- **day_planner.css**: `.recurrence-badge` — display none por defecto, `.visible` muestra inline-flex
- **background.js**: Verificado — inyección weekly (mismo lunes), daily (rango start→end), duplicados evitados con `existingIds.has(b.id)`
- **background.js**: Save recursivo — guarda bloques recurrentes en `recurrenceStart`, no en fecha actual
- **Lógica confirmada**: Cada día recibe copia fresca de bloques recurrentes (items unchecked), edición actualiza original via saveDayPlanner

### Completado: PLAN CAJONES — Todas las fases 1-5

### [2026-08-26] — Fase 5 completada: Compatibilidad Android
- **CalendarModels.kt**: `PlannerWidget` — campos `recurrence`, `recurrenceStart`, `recurrenceEnd` agregados con defaults retrocompatibles
- **LockManager.kt**: `widgetToMap()` — serializa campos recurrence a Firebase cuando `recurrence != "once"`
- **DayPlannerScreen.kt**: `WidgetCard` — parámetro `onDuplicate` + botón `ContentCopy` en footer
- **DayPlannerScreen.kt**: Ambas llamadas a `WidgetCard` (list mode y canvas mode) implementan `onDuplicate`: crea copia con UUID nuevo y offset +20px
- **Build**: `assembleDebug` exitoso, solo warnings preexistentes
- **NO implementado**: selección multi-día en mobile (complejidad alta, fuera de alcance)

### [2026-08-26] — 6 fixes completados: Header, menú, copy/paste, Android
- **calendar.css**: Header compacto — height 52px, botones reducidos (padding 5px 12px, font 0.8rem), badge `.selected-count` para conteo de días, `.btn-ghost` transparente
- **calendar.css**: `.task-chip.selected` outline corregido de `#fff` a `var(--accent-color)`, eliminado dead code `.btn-open-multi`
- **calendar.html**: Badge `<span class="selected-count">` en botón Abrir planificador, botón menú vertical `#btn-menu`, dropdown `cal-dropdown` con "Copiar selección" y "Pegar bloques"
- **calendar.css**: `.cal-dropdown` — posicionamiento absoluto, shadow, items con hover
- **calendar.js**: `clipboardBlocks` variable para portapapeles entre días, handler dropdown open/close, copy handler (fetch bloques de todas las fechas seleccionadas, merge a clipboard), paste handler (clona cada bloque con UUID nuevo en cada fecha seleccionada)
- **background.js**: `saveDayPlanner` — fix multi-day: fetch existentes de cada otra fecha, filtrar bloques que se guardan, clonar con UUID nuevo, merge y guardar (sin sobreescribir)
- **background.js**: `getDayPlanner` — fix multi-day: fetch de TODAS las fechas seleccionadas, merge/deduplicar por ID antes de inyectar recurrentes
- **day_planner.html**: Botón `.widget-copy-block` (icono copy) en footer de cada bloque, botón `#btn-paste-block` en header (hidden por defecto)
- **day_planner.css**: `.widget-copy-block` hover verde, `.widget-duplicate` icono actualizado
- **day_planner.js**: `clipboardBlockData` variable, `copyWidgetData()` serializa bloque completo (title, type, width, items, color, priority, time), `pasteWidget()` crea bloque nuevo con UUID y offset +30px
- **day_planner.js**: Ctrl+C en widget card → copia datos al clipboard, Ctrl+Shift+V → pega bloque copiado, botón copiar en footer → mismo efecto, botón pegar en header → mismo efecto
- **DayPlannerScreen.kt**: `showContextMenu` state + largo-press via `detectTapGestures(onLongPress)` en el Box del WidgetCard
- **DayPlannerScreen.kt**: `DropdownMenu` contextual con "Duplicar" (icono ContentCopy) y "Eliminar" (icono Delete, rojo), respetando `hardLocked`
- **Build**: `assembleDebug` exitoso
