# PLAN V50-B — Lote A post-cierre (nombre por orden del usuario)

**Fecha de inicio**: 23 agosto 2026
**Origen**: pedido directo del usuario tras cerrar el rediseño V50 (ver REPORTE_V49.md).
**Regla de oro**: una fase a la vez, bitácora POR CADA cambio (qué se cambió/movió, para poder volver atrás), compilar siempre, instalar cuando el usuario pruebe.

## Decisiones confirmadas con el usuario

| Pregunta | Decisión |
|---|---|
| Skill para el rediseño | Sí: `wshobson/agents@mobile-android-design` (21.1K installs) |
| Animación de frases | Es la del **widget FRASE del UI de inicio** (`AdBannerWidget`), NO la de pantalla bloqueada |
| Botón ayuda (!) | En TODOS los menús menos Inicio; los que ya tienen ayuda se quedan como están |
| Formato ayuda | Bottom sheet estilo iOS radius 28 |
| Ritmo | F1+F2+F3 seguidas SIN instalar entre ellas (una sola instalación al final); bitácora después de cada cambio |
| F4 (Modos) | Rediseño completo pidiendo opinión al usuario ANTES y DURANTE; mantiene colores e identidad visual |
| Onboarding/tutorial | Aplazado a un lote posterior supervisado por el usuario |

## Diagnóstico técnico (investigación previa)

1. **Widget FRASE** (`AdBannerWidget.kt`): estructura `if (!failed && !loaded) caja-anuncio else frase` produce saltos de layout (caja 60dp ↔ texto), swap brusco sin animación, bug adicional: cuando el anuncio SÍ carga ambas condiciones son falsas y el widget queda vacío. La frase es estática por composición (`remember {}`), cambia sin transición si el widget se recrea.
2. **Deep link**: `ModosScreen` botón "Configurar horario en Ajustes" llama `onOpenSettings()` que hace `currentScreen = "config"` (raíz). `ConfigScreen` ya tiene enum interno `SettingsSection` (SEGURIDAD/CUENTA/MODOS/SISTEMA/APARIENCIA); Escuela-Trabajo vive en CUENTA.
3. **Ayuda**: Modos ya tiene 2 botones contextuales (!/?). Sin ayuda: Aplicaciones, Sueño, Notas, Calendario, Planificador (solo leyenda HelpDotRow), Ajustes raíz, pantalla bloqueada.
4. **Modos**: composables ModeCard / FocusPlanEditor / MiniStepper / NoSocialModeCard / WorkModeCard / PlanActividadesCard / TimelineStepRow / PlanEditRow. Colores e identidad intactos; botones e interfaz son lo a rediseñar.

## Checklist en tiempo real

- [x] F0 — Preparar: crear este plan + instalar skill mobile-android-design
- [x] F1 — Widget Frase: altura fija única, frase rotando cada 60s con crossfade suave, entrada del anuncio también con crossfade, fix del estado vacío. Bitácora sí.
- [x] F2 — Deep link: ConfigScreen acepta sección inicial; MainActivity pasa "CUENTA"; botón de Trabajo en Modos abre directo ahí. Bitácora sí.
- [x] F3 — Ayuda (!): componente ZenHelpSheet reutilizable + integración en pantallas sin ayuda. Bitácora sí.
- [x] F4 — Compilar e instalar lote A completo + cold start — instalado pid 30518, sin FATAL en logcat — COMPILADO ✅, falta instalar
- [x] F5 — Pausa de pruebas del usuario (feedback recibido: planner ya tenía ayuda detallada → F3-fix; resto sin quejas)
- [x] F6-a — Propuesta de dirección visual de Modos → usuario eligió "crea algo de 0, innova" + ejecución todo junto
- [x] F6-b — Rediseño completo "PANEL DE SELLADO" en una pasada: ModuleHeader (espina+kicker+estado), SlideToCommit (sello deslizante), RockerSwitch (Paseo), héroe tnum gigante en steppers y cuenta atrás Sin Redes, botones secundarios en píldora, sin cardColor residual — BUILD OK, instalado pid 5954, sin FATAL. Bitácora sí.
- [x] F7 — Cierre: auditoría táctiles (rockers con minimumInteractiveComponentSize, perilla del sello 50dp), copy sin U+FFFD/mojibake, tokens adaptativos en modo oscuro, build final UP-TO-DATE OK — PROYECTO V50-B COMPLETADO, usuario confirmó F5-a/F5-b ("todo comprobado")

## Notas de rollback

Cada fase deja entrada en la bitácora de REPORTE_V49.md con archivos y líneas tocadas; los cambios F1/F2/F3 son independientes entre sí (archivos distintos salvo MainActivity en F2/F3) y pueden revertirse uno a uno con git o manualmente.
