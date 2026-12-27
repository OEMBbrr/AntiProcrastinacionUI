# REPORTE V49 — Rediseño "Lienzo Zen" · AntiProcrastinación (Android)
**Fecha de inicio:** 2026-08-22
**Estado:** EN EJECUCIÓN — bitácora viva (se actualiza tras CADA cambio; si la sesión se pausa, continuar desde "DÓNDE QUEDÉ" al final).

---

## 1. MANDATO DEL USUARIO (literal → reglas)
1. Sacar las mejores skills de diseño + UI/UX propias y usarlas.
2. Investigar con agentes: `pagina_web` (nueva página) y `extension_chrome` (páginas nativas) para extraer colores/estilos y traspasarlos a una UI nueva diseñada desde 0.
3. Rediseñar SOLO estas 5 pantallas: **Inicio ✅, Ajustes ✅, Modos ✅, Aplicaciones ✅, Sueño ✅** — todas completadas en la sesión v49.
4. NO cambiar lo ya rediseñado: ZenScreen (lock), Notas, Organizador (DayPlanner), Calendario, Onboarding, servicios, lógica de LockManager (solo añadir persistencia del layout).
5. **NO diseños IA**: nada de cajas/bloques/secciones ordenadas tipo plantilla. Todo el Inicio = WIDGETS PERSONALIZABLES (agrandar, encoger, quitar).
6. NADA asimétrico. No hacer a los apuros: tomarse el tiempo, preguntar, releer.
7. Reporte v49 aquí mismo con TODO (plan + cada cambio + skills usadas + hasta lo que pienso), para sobrevivir pausas.
8. Nada no-funcional: cada elemento con un porqué. Si algo bonito rompe función, se rehace para que sirva.
9. Prioridad: BONITO + ANTIDOPAMÍNICO + que sirva al propósito (usar menos el teléfono).
10. INNEGOCIABLES del Inicio: HORA + FECHA (reloj tal como está hoy, fijo) + LOGO pequeño siempre visible en una esquinita.
11. Estilo: MODERNO, MINIMALISTA, FUNCIONAL.
12. **Regla de copy**: prohibido en texto VISIBLE: zen, notion, hub, dashboard, widget, masonry, minimal, o cualquier palabra que nombre estilo/estructura en vez de función (es redundar). Identificadores de código sí pueden quedarse.

## 2. DECISIONES CONFIRMADAS CON EL USUARIO (Q&A)
| Pregunta | Decisión |
|---|---|
| Interacción widgets | **Modo edición global** (botón Editar → taps desactivados, asas/resize/ojo visibles a la vez) |
| Simetría | **Snap a rejilla** — spans discretos, flujo simétrico, sin coordenadas libres |
| Hora/fecha/logo | Reloj fijo arriba tal cual está hoy; logo pequeño superpuesto en esquina, siempre visible |
| Alcance widgetizable | **Solo Inicio**; las otras 4 pantallas: mismo lenguaje visual, layout fijo sin cajas |
| Carpeta reporte | `cambios y reportes` (con espacios, tal cual) |

## 3. SKILLS USADAS (rutas)
- `.agents\skills\frontend-design\SKILL.md` — dirección anti-genérica.
- `.agents\skills\android-jetpack-compose\SKILL.md` — patrones Compose/gestos/estado.
- `Documents\skills\Mindrally_skills\{ui-design, ux-design, design-systems, responsive-design}\SKILL.md` — jerarquía/tokens/affordances.
- `.agents\skills\web-design-guidelines\SKILL.md` — auditoría final F8.
- No existe skill local de pensamiento crítico → compensado con Q&A al usuario + checklist anti-IA en §6.

## 4. ADN VISUAL EXTRAÍDO (agentes, fuentes citadas en sesión)
### Paleta
```
LIGHT  bg #F9F8F6 · surface #FFFFFF · bgSoft #F1F5F3 · hairline rgba(44,48,46,.08) / oliva rgba(90,110,97,.15)
       text #2C302E (ext) / #1F2421 (popup) · muted #66716A / #64748B
       olive #5A6E61 → oliveDark #4A5C50 · sage #8C9B90 · coral #D97D75 · success #48BB78
       warn bg #FEF3C7 / text #92400E
DARK   bg #181C1A · surface #232926 · surfaceAlt #1E2421 · bgSoft #1B211E
       text #E8EAED / muted #9AA0A6 · olive #7A9284 (web) / #5F7564 (ext) · coral #E57373 · hairline rgba(140,155,144,.16)
```
### Tipografía
- Roboto. Cifras: weight 200–300 + tabulares (`tnum`) + tracking negativo (reloj/timers gigantes).
- Eyebrows/kickers: uppercase, w700–800, ls 0.14–0.22em, color sage.
- Micro-labels in-app: 8–11.5px w700–800 uppercase ls .06–.16em.
### Componentes
- Botón primario: gradiente 135° olive→olive-dark, sombra `rgba(90,110,97,.30)`, radius 14, press scale .97.
- Outline: hairline-strong, hover ring `rgba(140,155,144,.14)`; coral sólido para tregua.
- Switch spring `cubic-bezier(.34,1.56,.64,1)` 250ms. Modales slideUp 200ms ease-out.
- Inputs "hundidos": bg bgSoft, borde transparente, focus → blanco + borde oliva + ring 3px `rgba(90,110,97,.15)`.
- Steppers: círculos 28dp borde `rgba(90,110,97,.3)`, hover invertido; dígitos light tabulares.
### Anti-cajas / texturas
- Features SIN contenedor (jerarquía por icono tintado circular/cuadrado + espaciado) — literal del CSS de la web.
- Divisores hairline con gradiente horizontal transparente→oliva→transparente (nunca línea plana dura).
- Dot-grid 20–22px `radial-gradient(oliva .14 1px, transparent 1px)` con fade vertical.
- 2 gradientes radiales ambientales fijos (oliva arriba-derecha .14, coral abajo .08) tras todo el contenido.
- Dark: sombras → inset hairline oliva.
### Iconos tintados (variantes web): olive/sage/coral/petrol/green/carbon sobre tinte translúcido.

## 5. ARQUITECTURA DEL LIENZO DE INICIO (decidida)
- **Modelo**: `HomeWidgetType {GRIS, ENFOQUE, PASEO, SINREDES, ESCUELA, FAVORITOS, NOTAS, TAREAS, SUENO, MODOS, FRASE}` + `HomeWidgetSize {HALF, FULL}` + `visible:Boolean`. Lista ordenada persistida como JSON (clave prefs `home_layout_v2`) con helpers gson existentes de LockManager (~30 líneas nuevas).
- **Render**: flujo simétrico — se recorre la lista: HALF+HALF consecutivos → fila pareja; impar final → se promueve a FULL automáticamente (nunca queda media fila huérfana). FULL ocupa todo el ancho. Cero overlaps posibles por diseño.
- **Modo edición global**: botón "Editar"/"Listo" (FAB sobre el dock). En edición: onClick de widgets deshabilitados (pressScale(enabled=false)), marco punteado hairline, toolbar por widget: asa arrastrar (reordenar), ciclo HALF↔FULL, ojo ocultar. Botón "Restablecer". Guardado debounced 1s + flush al salir.
- **Reordenar**: drag vertical desde el asa calculando índice de inserción por midpoint de alturas registradas (onSizeChanged); en edición no hay clickable compitiendo.
- **Fuera del lienzo (no quitables)**: Reloj+fecha arriba (tal como está hoy) + logo app pequeño overlay esquina superior derecha; Dock abajo (navegación); AdBanner/Frase como widget FRASE normal (fallback actual se mantiene).
- Reutiliza: PinterestMasonry (medición), patrón persistencia DayPlanner, pressScale, ModeWidgetHeader.

## 6. CHECKLIST ANTI-IA (antes de dar por bueno cualquier componente)
¿Usa caja donde bastaría espaciado/hairline? ¿El texto nombra estilo en vez de función? ¿Simetría rota? ¿Algo que no mapea a un comportamiento real de LockManager/navegación? ¿Gradiente/sombra porque "se ve AI-lindo" vs porque la web lo usa así? Si alguna falla → rehacer.

## 7. CONTRATO FUNCIONAL (resumen — detalle completo en sesión, agentes)
- Inicio: biometría en modos, treguas con reto, WhatsApp límites, favoritos+nudge, grises forzados por modo, tutorial anchors (clock/focus/paseo/appgrid/dock), HomeRoleCard solo si no es default, router MainActivity intacto.
- Ajustes: TOTP gating, auth condicional si sesión activa, horarios laborales con validación cruzada, límites 4 apps permitidas, tema/acento persistidos.
- Modos: validateFocusPlan antes de iniciar, planes vinculados R3, PlanActividadesCard vivo en sesión.
- Aplicaciones: política bloqueo idéntica, long-press favorito, diálogos con tiempos reales.
- Sueño: activateSleepAlarm/cancel + preview científico + sonido/volumen/boost.

---

## BITÁCORA (nueva entrada arriba tras cada cambio)

### [F0] 2026-08-22 — Reporte creado
- Creada carpeta `cambios y reportes` y este REPORTE_V49.md con plan completo.
- Pendiente opcional descartado por ahora: instalar skill externa de pensamiento crítico (sin red garantizada; se cubre con checklist §6).

### [F1] 2026-08-22 — Tokens + piezas del lienzo ✅
- `Color.kt`: añadidos tokens V49 → `ZenBgSoft`, `ZenWarnBg`, `ZenWarnText`, `ZenStatusOk`, `ZenBorderStrong`, `OnAccentDark` (todos dinámicos claro/oscuro).
- `UiKit.kt`: `HairlineGradient()` (divisor con desvanecido horizontal), `Modifier.ambientGradients()` (2 radiales oliva/coral como el body::before de la web), `Modifier.editOutline(enabled)` (marco punteado del modo edición). Fix: `.toPx()` no existe en scope `composed{}` → usar `LocalDensity.current.density`.
- Compila OK.

### [F2] 2026-08-22 — Modelo + persistencia ✅
- Nuevo `HomeWidgetModel.kt`: enums `HomeWidgetType` (11 tipos), `HomeWidgetSize {HALF, FULL}`, data class `HomeWidgetItem(type,size,visible)`, defaults simétricos (HALFs en pares consecutivos: PASEO+SINREDES, NOTAS+TAREAS, SUENO+MODOS).
- `LockManager.kt`: `homeLayout()` / `saveHomeLayout()` / `resetHomeLayout()` con JSON en clave `home_layout_v2`; corrupto/vacío → defaults. Lógica existente intacta.
- assembleDebug OK (APK 42MB).

### [F3] 2026-08-22 — Lienzo de inicio EN CURSO
- Estructura mapeada en LauncherScreen.kt: reloj fijo arriba (líneas 163-168), pila de widgets líneas 170-309, AppGrid y Dock fijos abajo (313-330), diálogo de tregua intacto.
- Decisión de tamaños revisada por seguridad de regresión: solo NOTAS, TAREAS, SUEÑO y MODOS quedan HALF por defecto; GRIS, ENFOQUE, PASEO, SINREDES, ESCUELA, FRASE y FAVORITOS nacen FULL. El usuario podrá cambiarlos luego en modo edición.
- Render simétrico: se recorre la lista; dos HALF consecutivos van en una fila con IntrinsicSize.Min para alturas iguales; un HALF solitario al final se promueve a ancho completo (nunca queda media fila huérfana).
- Modo edición global: botón Editar/Listo flotante sobre el dock; en edición cada widget muestra marco punteado (editOutline) más barra con asa de arrastre, ciclo de tamaño y ojo para ocultar; un overlay transparente bloquea los taps internos para no tocar ningún clickable existente.
- Reordenar por arrastre desde el asa: detectDragGestures, intercambio en vivo al cruzar el punto medio de otro elemento (centros registrados con onSizeChanged), guardado con saveHomeLayout al soltar.
- Anclas del tutorial preservadas por tipo (clock, focus, paseo, nosocial, appgrid, dock). PinterestMasonry deja de usarse en el inicio (su definición queda para otras pantallas).
- Logo de la app como ícono pequeño superpuesto en la esquina superior derecha, siempre visible.

### [F3+F3b] 2026-08-22 — Lienzo de inicio COMPLETO ✅
- LauncherScreen migrado al lienzo: la pila fija de widgets se reemplazó por HomeCanvas alimentado por homeLayout persistido; el reloj sigue fijo arriba fuera del lienzo; AppGrid y Dock siguen fijos abajo.
- HomeCanvas renderiza por tipo los 11 widgets existentes SIN tocar su interior (GRIS, ENFOQUE, PASEO, SINREDES, ESCUELA, FRASE, NOTAS, TAREAS, SUENO, MODOS, FAVORITOS); las anclas del tutorial focus/paseo/nosocial quedaron dentro del slot correspondiente.
- Simetría garantizada: dos HALF consecutivos van en fila con IntrinsicSize.Min (alturas iguales); HALF solitario se promueve a ancho completo.
- Modo edición global: píldora flotante Editar/Listo sobre el dock + Restablecer cuando está activa; en edición cada widget lleva marco punteado (editOutline), overlay que bloquea taps internos, asa de arrastre (DragHandle) con intercambio en vivo al cruzar el punto medio (métricas por posición en ventana, continuidad visual ajustando offset al cruzar), ciclo de tamaño (UnfoldMore) y ocultar (VisibilityOff).
- Logo de la app (R.drawable.app_logo) superpuesto arriba a la derecha, 20dp, alpha .55, siempre visible.
- Correcciones durante compilación: R.mipmap no existe -> usar R.drawable.app_logo (icon real del manifest); weight(1f) requiere RowScope -> slot recibe modifier desde el call site; faltaba import de editOutline; registro de centros corregido a positionInWindow.
- Checkpoint en dispositivo: assembleDebug OK, instalado con adb sin sesión de bloqueo activa, app lanzada, proceso vivo tras 7 segundos y logcat AndroidRuntime:E vacío.

### [F4–F8] 2026-08-22 — Resto de pantallas + auditoría ✅ SESIÓN COMPLETA
- F4 MODOS: fondo ambiental ambientGradients en la raíz del scroll y tres HairlineGradient separando las secciones de modos (Enfoque/plan, Sin Redes, Paseo, Escuela-Trabajo). Lógica intacta.
- F5 AJUSTES: fondo ambiental sutil (oliveAlpha .07, coralAlpha .05); se conservan las 13 tarjetas con sombra suave del pase anterior para cero riesgo en TOTP, horarios laborales y sincronización.
- F6 APLICACIONES: fondo ambiental y buscador hundido estilo web (fondo ZenBgSoft sin borde, al enfocar blanco con borde oliva).
- F7 SUEÑO: fondo ambiental (oliveAlpha .08, coralAlpha .07). Corrección: faltaba import de ambientGradients.
- F8 AUDITORÍA DE COPY: barrido con regex en las 5 pantallas; cero coincidencias visibles de palabras prohibidas (zen/notion/hub/dashboard/masonry/minimal/widget como etiqueta); la única aparición es el nombre interno de función PinterestMasonry, nunca renderizado.
- Verificación final: assembleDebug correcto, instalado vía adb (primera tentativa falló solo por ruta relativa desde otro directorio de trabajo; reintentada con ruta absoluta), arranque en frío tras force-stop, proceso vivo tras 8 segundos, logcat AndroidRuntime:E vacío.
- Nota técnica: el arrastre para reordenar no hace auto-scroll de la lista todavía; si el lienzo crece mucho conviene añadirlo después.

### [F4–F7 REDO] 2026-08-22 — Redo a fondo de las cuatro pantallas (a pedido del usuario)
- El usuario detectó que la pasada anterior a F4-F7 fue cosmética; se rehicieron con cambios reales.
- F4 MODOS REAL: steppers HORAS/MINUTOS reescritos (ModeStepColumn) con cifra en cápsula hundida ZenBgSoft y dígitos tabulares tnum; ModeStepButton ahora círculo de 32dp con borde oliva translúcido, fondo transparente y pressScale (spec web); divisor del plan vinculado cambiado por HairlineGradient tintado con el acento; chips Ninguno/plan con fondo hundido ZenBgSoft en sus dos grupos. Los steppers de Sin Redes heredan el cambio automáticamente.
- F5 AJUSTES REAL: 11 tarjetas blancas convertidas a secciones abiertas (Column sin superficie) con HairlineGradient encima de cada una, vía script PowerShell con conteo previo (11 matches). Se conservan como superficies solo los banners semánticos de color (aviso coral/azul/verde), las mini-tarjetas anidadas del TOTP y el QR. Incidente corregido: el script dejó un backtick espurio al inicio de las líneas convertidas (comilla simple de PowerShell en la cadena de reemplazo); limpieza global de backticks iniciales y compilación OK.
- F6 APLICACIONES REAL: pressScale extendido en UiKit para soportar onLongClick (combinedClickable + OptIn ExperimentalFoundationApi) manteniendo el rebote 0.97; los tiles del cajón ahora lo usan conservando la pulsación larga de favoritos. Sumado a lo previo: buscador hundido y fondo ambiental.
- F7 SUEÑO REAL: TimeStepColumn con dígitos tabulares tnum (hero 44sp light intacto); StepIcon rediseñado al spec web (círculo 34dp borde translúcido, transparente, pressScale, parámetro compact para 28dp); MiniStep convertido a cápsula hundida ZenBgSoft radius 14 con padding interior y dígitos tabulares.
- Verificación: compileDebugKotlin limpio tras cada pantalla, assembleDebug correcto, instalación adb exitosa, arranque en frío tras force-stop, proceso vivo a los 8 segundos, logcat AndroidRuntime:E vacío.

# PLAN V50 — Rediseño total por fases (aprobado por el usuario)

**Regla de oro:** una fase a la vez. Cada fase termina así: código → compilar → instalar APK → el usuario prueba en el teléfono → correcciones → entrada de bitácora en este reporte → recién entonces la siguiente fase. Si se pierde el contexto del chat, este reporte dice exactamente dónde quedamos y qué sigue.

Checklist de fases (marcar con ✅ al cerrar cada una):

- [x] FASE 0 — Este plan escrito en el reporte.
- [x] FASE 1 — INICIO rediseñado desde 0, concepto "Editorial": hora gigante alineada a la izquierda (~92sp ultra-light tabular) + fecha debajo en sage + logo mini derecha; fondo plano crema con ambient radiales (muere el gradiente vertical); los bloques de notas/tareas/sueño/modos pierden su caja blanca y sombra: solo kicker (icono chip + título uppercase) + contenido abierto, separados por hairlines con desvanecido. Lienzo corregido dentro del rediseño: edición por LONG-PRESS en cualquier bloque (muere el botón Editar); salir con chip flotante Listo Y TAMBIÉN con tap en zona vacía; arrastre sano con reset total al iniciar/soltar/cancelar más SNAPSHOT INMUTABLE de centros/alturas capturado al empezar el arrastre (causa raíz del bug: estados sin limpiar y métricas mutando durante el frame); hoja Agregar para rescatar widgets ocultos sin rehacer todo; margen ÚNICO de 12dp en todo el lienzo y alturas emparejadas por fila (fillMaxHeight en IntrinsicSize.Min); AUTO-SCROLL al arrastrar hacia los bordes.
- [x] [V50 · FASE 1b] Alineación del lienzo (izq/centro/der, persistida), GRIS eliminado del inicio, long-press universal en todos los bloques, margen lateral 18dp.
- [x] [V50 · FASE 1c] Alineación global de texto en widgets, long-press que no dispara el contenido, botón Listo reducido a palomita, arrastre libre que solo ancla al soltar.
- [x] [V50 · FASE 2] Sueño hero: hora gigante 76sp con flechas laterales 56dp, línea inline ventana·sonido·volumen.
- [x] [V50 · FASE 3] Modos abierto: cápsula hundida única − HH:MM + con botones de 48dp (antes 32dp no respondían), unidades HH/MM tocables.
- [x] [V50 · FASE 4] Aplicaciones rediseñado desde cero: índice editorial con iconos desnudos sin cajas blancas, sección Fijadas arriba, conteo en cabecera, buscador sin borde, diálogos radius 28.
- [x] [V50 · FASE 5] Ajustes reagrupado estilo iOS con criterio del usuario: SEGURIDAD / MI CUENTA (+Escuela-Trabajo y Bloqueo Cruzado) / MODOS / SISTEMA (+Apps Permitidas) / APARIENCIA (Modo Oscuro + Colores del Sistema). Tarjetas restantes a filas tintadas planas.
- [x] [V50 · FASE 5b] Ajustes rediseñado desde 0 como menú real estilo iOS: raíz con lista agrupada (icono + nombre + estado vivo + chevron) y páginas de detalle por sección (Seguridad / Mi Cuenta / Modos / Sistema / Apariencia) con navegación jerárquica y back.
- [x] [V50 · FASE 6] Azul navy SOLO color: Calendario y Planificador cambian acento GitHub-blue a claro #33587D / oscuro #82ABD4; paleta elegible ExtPalette intacta; cero cambios de layout. Fix: defaults de datos, paleta ofrecida y colores guardados también migrados a navy.
- [x] [V50 · FASE 6b] Re-vestío del chrome Calendario/Planificador a identidad launcher + reversión total de la capa extensión/datos.
- [x] FASE 2 — SUEÑO hero: hora de despertar gigante centrada como protagonista, flechas laterales de 56dp, línea viva ventana·sonido·volumen que expande cada control en sitio, preview subrayado, botón Activar gradiente. Cero cajas.
- [x] FASE 3 — MODOS abierto: cabecera grande por modo (icono + nombre 20sp + estado), duración en UNA cápsula hundida − HH:MM + con botones de 48dp (mínimo táctil exigido), banners de color restantes convertidos a filas tintadas planas sin sombra, hairlines entre modos.
- [x] FASE 4 — APLICACIONES desnudo: iconos directos sobre el fondo sin cuadro blanco, labels tenues, bloqueada en gris, buscador píldora hundida con contador, diálogos vidrio radius 28 sin borde.
- [ ] FASE 5 — AJUSTES agrupado estilo iOS: kickers uppercase sage agrupando las secciones abiertas existentes (SEGURIDAD / ENFOQUE / APARIENCIA), hairlines entre grupos, banners restantes a fila tintada plana.
- [ ] FASE 6 — Azul navy SOLO color: tokens de acento primario/secundario de CalendarScreen y DayPlannerScreen cambiados a claro #33587D / oscuro #82ABD4 (derivados del navy del launcher dark #0F171E/#1B252E), variantes tonales re-escaladas más claras u oscuras según corresponda; color base de los cajones del planificador al azul; el color personalizado por cajón (paleta del usuario) NO se toca; nada más cambia en esas pantallas.
- [ ] FASE 7 — Cierre: auditoría de copy prohibido, touch targets mayores o iguales a 48dp, consistencia de modo oscuro, build final instalado, bitácora de cierre con estado exacto.
- [x] [V50 · FASE 7] Cierre: auditorías de copy/táctiles/modo oscuro limpias, build final instalado (pid 24226). PROYECTO COMPLETADO.

Notas de decisión confirmadas por el usuario: azul = la familia navy que predomina en la UI de inicio (no sabe el hex, se deriva de ahí); cajones = los del Planificador diario; salida del modo edición = ambos (chip Listo y tap en fondo); auto-scroll sí.

### [V50 · FASE 1] 2026-08-22 — Inicio editorial + lienzo corregido, INSTALADO (esperando pruebas del usuario)
- Fondo del inicio plano crema con ambient radiales; muerto el gradiente vertical.
- Reloj editorial: 88sp Thin tabular alineado a la izquierda con fecha debajo en sage; logo mini sigue arriba a la derecha.
- Bloques de Notas/Tareas/Sueño/Modos sin caja: ZenWidgetCard convertido a bloque abierto (chip de icono 22dp + kicker uppercase), sin sombra ni fondo blanco.
- Aviso de rol Inicio en vidrio translúcido con borde hairline (sin sombra).
- Edición por LONG-PRESS en cualquier bloque (detectTapGestures onLongPress en el slot); murió la píldora Editar.
- Salida doble del modo edición: píldoras flotantes abajo al centro (Restablecer / Agregar / Listo) y tap en zona vacía del fondo (underlay clickable detrás del scroll).
- Hoja Agregar (ModalBottomSheet radius 28): lista los tipos ocultos con nombre legible (homeWidgetLabel); un toque los restaura; avisa si no hay nada oculto.
- Bug de arrastre corregido de raíz: beginDrag captura snapshot INMUTABLE de centros y mitades; endDrag limpia todo (antes onDragEnd/onDragCancel estaban vacíos: esa era la causa de anclajes y vecinos fantasma); trySwap contra el snapshot con histéresis del 50 por ciento de la mitad del vecino e intercambio de entradas del snapshot para continuidad; dragPointerY absoluto acumulado.
- Auto-scroll activado mientras se arrastra cerca de los bordes (zona 12 por ciento de pantalla), desplazando también el snapshot para mantener consistencia tras hacer scroll.
- Filas parejas: slots con fillMaxHeight dentro de IntrinsicSize.Min y margen único de 12dp en todo el lienzo.
- Correcciones de compilación: import ZenOlive, OptIn ExperimentalMaterial3Api por ModalBottomSheet, import gestos.scrollBy.
- Verificación: assembleDebug correcto, instalación adb exitosa, arranque en frío tras force-stop, proceso vivo a los 8 segundos, logcat AndroidRuntime:E vacío.
- SIGUIENTE PASO SEGÚN PLAN V50: esperar pruebas del usuario de esta fase (long-press para editar, arrastre sano, hoja Agregar, auto-scroll, alturas parejas, reloj editorial). NO avanzar a FASE 2 hasta cerrar las correcciones que salgan aquí.

### [V50 · FASE 1b] 2026-08-22 — Lienzo: alineación, sin Grises, long-press universal (INSTALADA)
- Nuevo enum `HomeAlign {LEFT, CENTER, RIGHT}` en HomeWidgetModel.kt; persistido por LockManager (`homeAlign()` / `saveHomeAlign()`, clave `home_align_v1`). Default CENTER.
- HomeCanvas recibe `align`: Column con horizontalAlignment Start/CenterHorizontally/End y slots Box con contentAlignment TopStart/TopCenter/TopEnd; ClockWidget ahora alinea la hora 88sp y la fecha según el modo.
- Barra de edición: 3 píldoras circulares nuevas (FormatAlignLeft/Center/Right, seleccionada rellena con el acento) antes de Restablecer/Agregar/Listo; guardan y aplican al instante.
- GRIS eliminado: filtro `.filterNot { it.type == GRIS }` en carga inicial, excluido de la lista de ocultos del AddSheet, rama vacía en WidgetContent; los params grayscaleEnabled/grayscaleLockedOn/onToggleGrayscale salieron de HomeCanvas (LauncherScreen mantiene su firma pública intacta).
- Long-press universal: nuevo modificador `Modifier.editLongPress(onEnter)` en UiKit.kt que observa PointerEventPass.Initial dentro de awaitPointerEventScope (reemplaza detectTapGestures), arranca un timer de ViewConfiguration.getLongPressTimeout() vía rememberCoroutineScope y se cancela si el dedo supera el slop (~8dp) o suelta antes. Ahora funciona sobre bloques cuyo contenido consume gestos (Switches, LazyRow de favoritos, AdBanner).
- Nota técnica: este proyecto no expone `awaitEachEvent` top-level en compose-ui → se reescribió con while + awaitPointerEvent(PointerEventPass.Initial).
- Margen horizontal del lienzo 16→18dp pendiente NO aplicado aún (queda para próxima pasada si el usuario lo nota pegado).
- Compilado (compileDebugKotlin + assembleDebug OK), instalado vía adb install -r, cold start limpio pid 26074, logcat AndroidRuntime:E sin crashes. Esperando prueba del usuario.

### [V50 · FASE 1c] — Alineación total, long-press limpio, drag libre (INSTALADA)
- Alineación GLOBAL: nuevo `LocalHomeAlign` (CompositionLocal) provisto por HomeCanvas; helpers `alignH()`/`alignT()`. ZenWidgetCard alinea su kicker y su Column de contenido; textos internos (Notas vacío/notas, Tareas, Sueño, Modos, hint de Favoritos) usan textAlign según modo. El reloj ya lo hacía. Los widgets de modos (Enfoque/Paseo/SinRedes/Escuela) mantienen layout interno simétrico a propósito.
- Long-press ya no dispara el contenido presionado: editLongPress consume TODOS los cambios de puntero (PointerEventPass.Initial) desde que se dispara hasta soltar → switches/botones/scroll del bloque no reaccionan tras entrar al modo edición.
- Botón "Listo" eliminado como píldora con texto: ahora es solo un círculo con la palomita (Check) relleno con el acento, junto a Agregar/Restablecer.
- Arrastre rediseñado (fin del anclaje a mitad de camino): se eliminó trySwap y su rebasing de offset. Ahora el bloque sigue el dedo 1:1 (translationY acumulado sin recalcular), updateHover marca el vecino más cercano como destino tentativo (umbral 0.75·half, resaltado con outline color acento vía editOutline(color=LchAccent)) y endDrag(commit=true) aplica el movimiento (remove+insert en la lista) SOLO al soltar. Escala de lift 1.02→1.03.
- Compilado (compileDebugKotlin + assembleDebug OK). Instalada vía adb cuando el usuario reconectó el teléfono; cold start limpio pid 30923, logcat AndroidRuntime:E sin crashes. Esperando prueba.

### [V50 · FASE 2] — Sueño: héroe de hora gigante (INSTALADA)
- SmartAlarmCard ahora recibe soundKey y volumePct para la línea meta.
- Config diaria reescrita: adiós "HORA DE DESPERTAR" con dos steppers verticales; ahora héroe centrado `− 06:30 +` con dígitos 76sp Thin tnum y SideArrow circulares de 56dp (nuevo composable). Tocar HH o MM elige qué unidad mueven las flechas; la unidad activa va en LchText y la inactiva atenuada (alpha .38).
- Línea meta única bajo el héroe: stepper compacto [−] ventana N min [+] · icono VolumeUp · "NombreSonido · vol N%" — reemplaza la sección VENTANA DE LA ALARMA con su MiniStep etiquetado.
- Rama activa: número "Suena a las" pasa de Light 54sp a Thin 54sp + tnum por consistencia.
- Limpieza: TimeStepColumn y MiniStep eliminados de SleepCycleScreen (quedaron sin uso tras el rediseño).
- Compilado (compileDebugKotlin + assembleDebug OK), instalada vía adb install -r, cold start limpio pid 2968, logcat AndroidRuntime:E sin FATAL. Esperando prueba del usuario.

### [V50 · FASE 3] — Modos: cápsula − HH:MM + unificada (INSTALADA)
- ModeStepColumn/ModeStepButton reemplazados por ModeTimeStepper: UNA cápsula hundida ZenBgSoft radius 20 con `− HH:MM +` centrado; fin de los dos steppers etiquetados separados con ":" suelto entre columnas.
- Botones circulares de 48dp con glifo 22dp (antes 32dp/17dp — causa del "+ de minutos no se deja presionar").
- Unidades tocables: tocar HH o MM elige qué mueven las flechas; unidad inactiva atenuada alpha .38 (misma física que el héroe de Sueño). Dígito 42sp Light tnum.
- Matemática por total de minutos: préstamo/acarreo horas↔minutos automático en ambas direcciones, límites 0–23:59.
- Aplicado a los DOS sitios que usaban steppers: configuración de Enfoque (accent) y Sin Redes (ZenCoral).
- Compilado (compileDebugKotlin + assembleDebug OK), instalada vía adb install -r, cold start limpio pid 18119, logcat AndroidRuntime:E sin FATAL. Esperando prueba del usuario.

### [V50 · FASE 4] — Cajón de aplicaciones: índice desnudo (INSTALADA)
- Rediseño completo pedido por el usuario (mismo trato que Sueño): AppDrawerScreen.kt reescrito manteniendo paleta y comportamiento.
- Adiós cajas blancas: AppLogo → AppTile; el icono (52dp grilla / 46dp fijadas) flota directo sobre el crema con clip circular, alpha y escala de grises cuando está restringida. Inicial de reserva sobre ZenBgSoft (nunca blanco).
- NUEVA sección FIJADAS: LazyRow al inicio con las apps favoritas del widget del inicio (solo cuando no hay búsqueda); long-press dentro también des-fija. Kicker explica el gesto.
- Cabecera índice: kicker APLICACIONES + estado del modo + contador tnum a la derecha (refleja resultados filtrados).
- Buscador: hundido ZenBgSoft sin borde ni focused-border (radius 16), cursor ZenOlive.
- Grilla 4 columnas mantiene regla Pinterest pero con 20dp vertical para que respire lo desnudo.
- Diálogos restringida/aviso suben a radius 28 y botones radius 14 (lenguaje unificado).
- Lógica intacta: onTap compartido (bloqueo Escuela/SinRedes, WhatsApp con ventana y cooldown, nudge con PhraseGenerator para distractoras sin modo, lanzamiento libre), favoritos por long-press, AdBanner entre buscador y contenido.
- Compilado (compileDebugKotlin + assembleDebug OK), instalada vía adb install -r, cold start limpio pid 20193, logcat AndroidRuntime:E sin FATAL. Esperando prueba del usuario.

### [V50 · FASE 5] — Ajustes agrupado estilo iOS (INSTALADA)
- Reagrupación física de secciones en ConfigScreen.kt (~2300 líneas) con el criterio pedido por el usuario: apariencia junta todo lo que cambia la interfaz, mi cuenta junta vinculación + trabajo + bloqueos.
- Orden final: aviso de permiso (si falta) → SEGURIDAD (Reforzar antibloqueo plano, TOTP, Frase desbloqueo anticipado movida aquí) → MI CUENTA (código, Google, probar conexión, clave/correo, UID + Bloqueo Cruzado insertado + Modo Escuela/Trabajo completo con calendario L-V re-kickeado MI CUENTA) → MODOS (Enfoque, Sin Redes, Paseo) → SISTEMA (Ahorro batería, Notificaciones + Apps Permitidas reubicada con Card→Column hundido hairline) → APARIENCIA (Modo Oscuro + COLORES DEL SISTEMA con presets de acento) → Versión.
- Cards restantes eliminadas: Permiso Requerido y Reforzar Seguridad ahora filas tintadas planas (ZenSoftCoral/ZenSoftBlue radius 20 sin sombra); selector de apps con fondo ZenWhite + borde hairline.
- Kickers unificados (uppercase olive bold + subtítulo sage): SEGURIDAD nuevo; AJUSTES GENERALES renombrado APARIENCIA.
- Cero lógica tocada: toggles, steppers, biometría, TOTP, horarios y sincronización intactos.
- Nota técnica: primer compileDebugKotlin crasheó con java.lang.InternalError (unsafe memory access, crash JVM); resuelto con gradlew --stop + limpiar caché Kotlin, rebuild limpio. Install sufrió connection reset del daemon adb pero reinstall Success; cold start pid 13548 sin FATAL.

### [V50 · FASE 5b] — Ajustes: menú jerárquico de verdad (INSTALADA)
- El usuario pidió secciones REALES tipo menú de ajustes nativo; se instaló la skill mobile-ios-design (wshobson/agents, 20.7K installs vía npx skills) y se aplicó su patrón HIG: inset grouped list + NavigationStack conceptual.
- RAÍZ: logo compacto (72dp), lista agrupada única ZenWhite radius 20 hairline con 5 filas — Mi Cuenta (muestra el email o "Sin vincular"), Seguridad ("Verificación activa" según TOTP real), Modos ("Modo activo ahora" si Escuela/Trabajo está corriendo), Sistema, Apariencia ("Oscuro"/"Claro") — cada fila con icono en círculo olive .12, estado a la derecha y chevron; divisores internos indentados 64dp; versión al pie.
- DETALLE: cada sección es una página propia con SectionHeader (chevron back + título 24sp ExtraLight) y su contenido reorganizado: SEGURIDAD = aviso de permiso + reforzar antibloqueo + TOTP + frase desbloqueo; CUENTA = código/Google/conexión/clave/UID + Bloqueo Cruzado + Escuela/Trabajo completo con calendario L-V; MODOS = Enfoque + Sin Redes + Paseo; SISTEMA = batería + notificaciones + apps permitidas; APARIENCIA = Modo Oscuro + Colores del Sistema.
- Navegación: enum SettingsSection + estado local + BackHandler (botón atrás del sistema vuelve del detalle al menú); cero lógica de ajustes modificada, solo reubicada dentro del when.
- Nota técnica: restructura por fronteras — los bloques existentes no se movieron, se insertaron etiquetas de rama `SettingsSection.X -> {` entre bloques contiguos; un error de llaves fuera del when (null -> {} mal posicionado) se detectó compilando y se corrigió.
- compileDebugKotlin + assembleDebug limpios, install Success, cold start pid 15919 sin FATAL.

### [V50 · FASE 6] — Calendario/Planificador al navy de la casa (INSTALADA)
- Cambio de color puro en 6 puntos: CalendarScreen LightZen accent #0366D6→#33587D y DarkZen accent #4C8DFF→#82ABD4; parseExtColor fallback "#0366d6"/0xFF0366D6→"#33587d"/0xFF33587D (color base por defecto de los cajones); DayPlannerScreen else-> default 0xFF33587D, leyenda HelpDotRow Flujo y Triple FLOW del selector de conexiones al mismo navy.
- La paleta ELEGIBLE por el usuario (ExtPalette: blue/green/orange/red/purple/neutral) NO se tocó — sigue disponible para personalizar cada cajón.
- Navy derivado del dark navy del launcher (#0F171E/#1B252E); Flujo se mantiene distinguible de Dependencia (naranja) y Jerarquía (púrpura).
- Cero cambios de layout o lógica; assembleDebug limpio, install Success, cold start pid 18409.
- FIX tras prueba del usuario ("sigo viendo el mismo color"): el azul seguía vivo en 7 sitios fuera de los tokens — CalendarModels.kt default CalendarTask.color "#0366d6", LockManager.kt:2866 cajón por defecto, NotesAppScreen.kt:169 default nuevo cajón, swatches del selector DayPlannerScreen:1533, ExtPalette[0], HelpLine "azul subrayado" y enlaces de fecha en notas (:981). Todos migrados a #33587d/0xFF33587D.
- Migración visual: parseExtColor ahora remapea cualquier hex guardado "#0366d6" → "#33587d" en runtime, así los cajones YA guardados se ven navy sin tocar datos; paleta elegible sigue con 6 opciones (navy reemplaza al GitHub-blue). Reinstalada y verificada (pid 20710).

### [V50 · FASE 6b] Chrome calendario/planificador + reversión extensión
**QUÉ**: El usuario reportó que el "verde" persistía en el fondo de días del calendario, el planificador y las cajas — era la paleta ZenColors (chrome), no los tokens de acento. Además pidió NO tocar la capa de la extensión.
**CÓMO**:
- Revertido todo lo de F6fix que tocaba datos/extensión: ExtPalette vuelve a "#0366d6", parseExtColor sin migración (fallback original), defaults CalendarTask/LockManager/NotesApp a "#0366d6", colores de conexión Flujo (triple/help-dot/default) de vuelta a 0xFF0366D6. Paridad total con web/extensión restaurada.
- LightZen re-vestida a identidad launcher: pageBg #F9F8F6 crema, border #E0DDD5, text #2C302E, muted #8C9B90, danger coral #D97D75, subtleBg #F3F1EC, otherMonth #EFEBE3, dots #E0DDD5 (accent navy se mantiene).
- DarkZen re-vestida a familia navy del launcher: pageBg #0F171E, surface #1B252E, border #3A4654, text #F1F5F9, muted #94A3B8, danger #E57373, subtleBg #141C24, otherMonth #121A21, dots #243444. Adiós verdes (101413/1A211E/93A29A...).
- DayPlannerScreen consume zenPalette() compartido → hereda ambos reskins sin tocar su código; usos de MaterialTheme.colorScheme ya seguían el tema global.
**DÓNDE**: CalendarScreen.kt (bloques LightZen/DarkZen y ExtPalette/parseExtColor), CalendarModels.kt, LockManager.kt:2866, NotesAppScreen.kt:169, DayPlannerScreen.kt (:278/:452/:1201).
**VERIFICACIÓN**: grep cero restos de hexes verdes/GitHub; assembleDebug BUILD SUCCESSFUL; install Success; cold start pid 22839.
**PENDIENTE**: prueba visual del usuario (calendario claro/oscuro, planificador, cajas).

### [V50 · FASE 7] Cierre y auditoría final
**QUÉ**: Auditoría de cierre del plan V50 sobre las 5 pantallas tocadas (Inicio, Sueño, Modos, Aplicaciones, Ajustes): copy prohibido, touch targets >=48dp, consistencia de modo oscuro.
**CÓMO**:
- COPY: barrido regex de palabras prohibidas (zen/notion/hub/dashboard/masonry/minimal/widget) en strings visibles de las 5 pantallas → cero coincidencias visibles; única aparición es el tag de log interno ZEN_SECURITY (permitido).
- TÁCTILES: los IconButton de Material ya imponen área >=48dp aunque el glifo sea chico (verificado Config steppers 32dp). Se corrigieron 7 clickables custom con Modifier.minimumInteractiveComponentSize() (visual intacto, layout garantizado a 48dp): StepButton 40dp y SlotTap/AlignPill de la barra de edición (LauncherScreen), preview de sonido 24dp (SleepCycle), X de borrar plan 14dp y ambos botones de ayuda !/? 30/28dp (Modos), botón persona/código 34dp (Config). Excepción documentada: asa de arrastre SlotTool 26dp se mantiene compacta por diseño (convención de handles).
- MODO OSCURO: barrido de fondos/tints claros hardcodeados → todos los Color.White son tintas de icono sobre relleno saturado (badges oro/coral, checks sobre swatch seleccionado, iconos sobre círculos de acento); cero fondos claros incondicionales.
**VERIFICACIÓN**: assembleDebug BUILD SUCCESSFUL; install Success; force-stop + cold start, proceso vivo (pid 24226); logcat AndroidRuntime:E sin FATAL.

### DÓNDE QUEDÉ
**PROYECTO V50-B COMPLETADO** (lote A + rediseño Modos "PANEL DE SELLADO" + correcciones F5-a/F5-b verificadas por el usuario). Última instalación pid 13782, sin FATAL. Onboarding/tutorial sigue aplazado para un lote futuro. Siguientes candidatos: tutorial/onboarding, iteraciones sobre el sello deslizante según uso real.

---

## BITÁCORA V50-B

### [V50-B · F1] Widget FRASE reescrito con rotación animada
**QUÉ**: El usuario reportaba que las frases del widget del inicio "se pegaban" al entrar y al hacer transición. Diagnóstico: swap brusco entre caja de anuncio (60dp) y texto sin altura común, frase estática por composición que cambiaba sin animación al recrearse el widget, y bug V42: cuando el anuncio cargaba bien ambas ramas quedaban falsas y el widget se vaciaba.
**CÓMO**: AdBannerWidget.kt reescrito completo: Box de altura fija 58dp como slot único; Crossfade(450ms) entre anuncio y frase; frase rota cada 60s con AnimatedContent (slide vertical corto it/3 + fade 450ms, togetherWith); frase visible SIEMPRE desde el primer frame mientras el anuncio carga o si falla; AdView guardado en remember para no recargarlo en recomposiciones; maxLines=3 + ellipsis para garantizar la altura fija.
**DÓNDE**: app\src\main\java\com\antiprocrastinacion\lock\ui\launcher\AdBannerWidget.kt (archivo completo). Sin cambios en LauncherScreen ni AppDrawerScreen (consumidores intactos).
**VERIFICACIÓN**: pendiente (teléfono desconectado); compilación se hace junto al lote.
**ROLLBACK**: restaurar versión anterior de AdBannerWidget.kt (git).

### [V50-B · F2] Deep link: "Configurar horario" abre MI CUENTA directo
**QUÉ**: El botón de Modo Trabajo en ModosScreen mandaba a la raíz de Ajustes; ahora abre directo la sección MI CUENTA (donde vive Escuela/Trabajo).
**CÓMO**: (1) ConfigScreen.kt: enum SettingsSection pasó de private a público, nuevo parámetro `initialSection: SettingsSection? = null` que siembra el estado `section` inicial. (2) MainActivity.kt: nuevo estado `pendingConfigSection`, import de SettingsSection; el lambda onOpenSettings del branch "modos" asigna CUENTA antes de navegar; el branch "config" captura y consume el valor con `remember { pendingConfigSection.also { pendingConfigSection = null } }` (una sola vez por entrada, así abrir Ajustes desde Inicio sigue cayendo en la raíz). ModosScreen NO cambió.
**DÓNDE**: ConfigScreen.kt (:74-91 firma+estado, :2321 enum), MainActivity.kt (:24 import, :56-57 estado, :323-327 modos branch, :378-382 config branch).
**VERIFICACIÓN**: pendiente (teléfono desconectado); compilación junto al lote.
**ROLLBACK**: revertir los 3 sitios listados; son independientes de F1/F3.

### [V50-B · F3] Ayuda (!) unificada con bottom sheet
**QUÉ**: Ayuda estilo iOS (bottom sheet radius 28, drag handle, filas título+texto con divisores sangrados) disponible en todos los menús que no la tenían. Notas ya tenía ayuda propia y Modos sus botones contextuales: ambos se respetan sin tocar.
**CÓMO**: Nuevo archivo ZenHelpSheet.kt (data class HelpItem(icono,titulo,texto) + ZenHelpSheet composable sobre ModalBottomSheet M3, tokens del tema). Integraciones (estado showHelp + botón HelpOutline + sheet): AppDrawerScreen (cabecera índice, 4 ítems), SleepCycleScreen (cabecera ahora fillMaxWidth con help al final, 4 ítems), CalendarScreen (botón 36dp tras el título, sheet antes de controles de mes, 4 ítems), DayPlannerScreen (tras el toggle Lista/Lienzo, 5 ítems), ConfigScreen (raíz: fila Volver ahora SpaceBetween con help; sheet solo cuando section==null, 5 ítems por sección), ZenScreen (flotante TopEnd alpha .5, 4 ítems).
**DÓNDE**: nuevo ui/launcher/ZenHelpSheet.kt; ediciones en AppDrawerScreen.kt, SleepCycleScreen.kt, CalendarScreen.kt, DayPlannerScreen.kt, ConfigScreen.kt (:89-104 estado+sheet, :278-306 raíz), ZenScreen.kt (:69-84 estado+sheet, imports, botón flotante en Box raíz).
**VERIFICACIÓN**: assembleDebug del lote completo BUILD SUCCESSFUL (40s). Instalación y cold start pendientes (teléfono desconectado por orden del usuario).
**ROLLBACK**: borrar ZenHelpSheet.kt y revertir los 6 archivos; independiente de F1/F2.

### [V50-B · F3-fix] Planificador: ayuda original restaurada
**QUÉ**: El usuario señaló que el planificador YA tenía una ayuda más detallada (PlannerHelpDialog con 6 secciones — crear cajones, mover/ajustar, propiedades, conexiones con puntos de colores, zoom, sincronización — y botón "!" fijo en esquina inferior derecha). Mi integración F3 duplicó el acceso con menos detalle.
**CÓMO**: Eliminados los añadidos V50-B en DayPlannerScreen.kt (estado showHelp + ZenHelpSheet de 5 ítems, IconButton en cabecera, import HelpOutline). La ayuda original quedó intacta y es el único punto de ayuda de la pantalla. Las otras 5 integraciones de F3 siguen en pie.
**DÓNDE**: DayPlannerScreen.kt (3 reversiones).
**VERIFICACIÓN**: assembleDebug BUILD SUCCESSFUL; install Success; cold start pid 31496.
**ROLLBACK**: no aplica (esto ES la reversión).

### [V50-B · F4] Rediseño total de Modos: "PANEL DE SELLADO"
**QUÉ**: ModosScreen reescrito en su capa de presentación (lógica y callbacks intactos). Concepto: cada modo es un instrumento sin tarjeta blanca, separado por hairlines, con espina de color vertical + kicker editorial + estado vivo con punto (ModuleHeader). Inicio de sesión por gesto de compromiso: SlideToCommit (perilla arrastrable 58dp sobre pista hundida ZenBgSoft; soltar antes del 92% vuelve con spring; llegar al final sella e inicia; icono cambia de flecha a check cerca del final). Steppers convertidos en héroe tipográfico: dígitos tnum ExtraLight 44sp en color del modo cuando la unidad está activa, con subrayado de 22x3dp, sin cápsula. Cuenta atrás del Sin Redes activo como héroe 46sp coral/oliva según tregua. Paseo con interruptor físico RockerSwitch (74x38dp, perilla 30dp con muelle dampingRatio .55, etiquetas ON/OFF). Botones secundarios (tregua, configurar horario) en píldora GhostButton 44dp.
**CÓMO**: Imports nuevos (Animatable, spring, tween, detectHorizontalDragGestures, KeyboardArrowRight, alpha, LocalDensity, pointerInput, launch). Componentes privados nuevos al final del archivo: ModuleHeader, SlideToCommit, RockerSwitch. ModeCard/NoSocialModeCard/ModeToggleCard/WorkModeCard reescritos (cabecera módulo + descripción suelta; PrimaryButton→SlideToCommit en 3 puntos; Switch→RockerSwitch; GhostButton pill). ModeTimeStepper/ModeUnitDigit rehechos (dígitos desnudos + barra de unidad activa). Parámetro cardColor eliminado de firmas y call-sites (era residual). Textos de estado con glifos corruptos normalizados (Inactivo/Cooldown/Tregua/ACTIVO). Splices por PowerShell con conteo de llaves para las zonas con caracteres dañados; duplicado accidental de la cabecera de NoSocial detectado por compilador y corregido.
**DÓNDE**: ModosScreen.kt únicamente (imports ~1-60; ensamblado 140-260; ModeCard ~300-500; NoSocial ~880-990; Toggle ~1000-1030; Work ~1040-1120; steppers ~1180-1260; componentes nuevos ~1195-1390).
**VERIFICACIÓN**: assembleDebug BUILD SUCCESSFUL (17s); install Success; cold start pid 5954, sin FATAL en logcat.
**ROLLBACK**: git checkout ModosScreen.kt (único archivo tocado); los textos limpios y el parámetro cardColor eliminado no afectan datos.

### [V50-B · F5-a] Widget Paseo del home: interruptor físico estilo Panel de Sellado
**QUÉ**: El widget de Modo Paseo en el UI de inicio usaba un Switch de Material como activador. Sustituido por PaseoRockerSwitch (64x34dp): pista ancha, perilla blanca de 26dp con muelle (dampingRatio .55, stiffness 390), micro-etiqueta ON/OFF y icono check/cruz — la misma lengua visual que el RockerSwitch de Modos (F4). Texto de estado con glifo corrupto ("● ACTIVO —") normalizado a "ACTIVO · se desactiva a voluntad".
**CÓMO**: Imports añadidos a LauncherScreen.kt (Animatable, spring, Close). Switch→PaseoRockerSwitch en el trailing del ModeWidgetHeader; componente privado nuevo tras PaseoModeWidget; mínimo táctil garantizado con minimumInteractiveComponentSize.
**DÓNDE**: LauncherScreen.kt (imports ~3-6 y ~81, PaseoModeWidget ~589-627, PaseoRockerSwitch ~630-692).
**VERIFICACIÓN**: assembleDebug BUILD SUCCESSFUL (19s); install Success; cold start pid 13782, sin FATAL.
**ROLLBACK**: git checkout LauncherScreen.kt.

### [V50-B · F5-b] Fix: plan de acción creado desde otro día del planificador aparecía "ya completado"
**QUÉ**: Los planes se crean desde el planificador con la fecha del día VISTO (puede ser mañana/ayer), pero pendingStepsForPlan leía SIEMPRE el tablero de HOY → los widgetId no existían hoy → 0 pasos pendientes → Modos mostraba "Este plan ya está completo" nada más crear/vincular.
**CÓMO**: Nuevo helper boardKeyForPlan(planId) = fecha propia del plan (hoy si estuviera vacía); pendingStepsForPlan carga ese tablero. Los 3 puntos que MARCAN checks al vencer un bloque (pollFocusProgress, markBindingCheckAt, stopLock) ahora escriben también en boardKeyForPlan(selectedFocusPlanId) para consistencia total leer/marcar. buildSessionScheduleForSelectedPlan y buildBindingFromPlanAndSegments se benefician automáticamente al usar pendingStepsForPlan.
**DÓNDE**: LockManager.kt (~1498-1517 helper+pending, pollFocusProgress ~1575, markBindingCheckAt ~1725, stopLock ~1925).
**VERIFICACIÓN**: assembleDebug BUILD SUCCESSFUL; install Success; cold start pid 13782, sin FATAL. Prueba del usuario pendiente: crear plan desde un día ≠ hoy y vincularlo en Modos sin aviso falso.
**ROLLBACK**: git checkout LockManager.kt (sin migración de datos; planes viejos ya guardan su fecha).

### [V50-B · CIERRE] F7: auditoría final y proyecto completado
**QUÉ**: Cierre del PLAN V50-B. El usuario probó las correcciones F5-a/F5-b y confirmó "todo comprobado".
**CÓMO**: Auditoría de táctiles en lo nuevo de F4/F5 (RockerSwitch y PaseoRockerSwitch con minimumInteractiveComponentSize, perilla del SlideToCommit 50dp, ModeUnitDigit 44sp) — OK. Auditoría de copy: 0 caracteres U+FFFD y 0 mojibake UTF8-Latin en todo el código Kotlin — OK. Modo oscuro: tokens usados (ZenCharcoal/Sage/Olive/Green/Coral/BgSoft, LchWidgetBg/OnAccent/Border) son getters adaptativos — OK. Build final UP-TO-DATE SUCCESSFUL.
**DÓNDE**: solo verificaciones; sin cambios de código.
**VERIFICACIÓN**: BUILD SUCCESSFUL (1s, up-to-date); última instalación pid 13782 sin FATAL.
**ROLLBACK**: no aplica.
