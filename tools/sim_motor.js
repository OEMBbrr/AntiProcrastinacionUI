// ============================================================================
// SIMULADOR DEL MOTOR DE PLANES DE ACCIÓN (V42.1)
// Replica 1:1 la lógica de LockManager.kt:
//   - buildPlanSchedule(startTime, plan)
//   - buildBindingFromPlanAndSegments(plan, startTime)
//   - pollFocusProgress()  (marca el check al vencer la ventana de su actividad)
// Reloj virtual acelerado: cada tick = 1 minuto simulado, corre a milx.
// Uso: node sim_motor.js
// ============================================================================

// ---------- Modelos ----------
class FocusSegment {
    constructor(type, title, durationMinutes, internalBreakCount = 0, internalBreakMinutes = 5, lockLevel = null) {
        this.type = type;
        this.title = title;
        this.durationMinutes = durationMinutes;
        this.internalBreakCount = internalBreakCount;
        this.internalBreakMinutes = internalBreakMinutes;
        this.lockLevel = lockLevel;
    }
}

// ---------- validateFocusPlan (reglas que afectan este escenario) ----------
function validateFocusPlan(plan) {
    if (plan.length === 0) return null;
    if (!plan.some(s => s.type !== "rest")) return "El plan necesita al menos una actividad.";
    if (plan[0].type === "rest") return "El plan no puede empezar con un descanso.";
    if (plan[plan.length - 1].type === "rest") return "Un descanso exterior necesita una actividad después.";
    for (let i = 0; i < plan.length - 1; i++) {
        if (plan[i].type === "rest" && plan[i + 1].type === "rest") {
            return "No pueden ir dos descansos exteriores seguidos.";
        }
    }
    return null;
}

// ---------- buildPlanSchedule (copia fiel de Kotlin) ----------
function buildPlanSchedule(startTimeMs, plan) {
    const phases = [];
    let t = startTimeMs;
    const MIN = 60_000;
    for (const seg of plan) {
        if (seg.type === "rest") {
            const durMs = Math.min(Math.max(seg.durationMinutes, 1), 480) * MIN;
            phases.push({ type: "rest", start: t, end: t + durMs, title: "Descanso" });
            t += durMs;
        } else {
            const title = seg.title.trim() || "Actividad";
            const n = Math.min(Math.max(seg.internalBreakCount, 0), 6);
            const bm = Math.min(Math.max(seg.internalBreakMinutes, 1), 60);
            const slotMs = Math.min(Math.max(seg.durationMinutes, 1), 480) * MIN;
            const workMs = Math.max(slotMs - n * bm * MIN, 0);
            const perBlock = Math.floor(workMs / (n + 1));
            for (let i = 0; i < n; i++) {
                phases.push({ type: "work", start: t, end: t + perBlock, title });
                t += perBlock;
                phases.push({ type: "rest", start: t, end: t + bm * MIN, title: "Descanso" });
                t += bm * MIN;
            }
            phases.push({ type: "work", start: t, end: t + perBlock, title });
            t += perBlock;
        }
    }
    return phases;
}

// ---------- Binding por ACTIVIDAD (ventana = slot completo) ----------
function buildBinding(plan, startTimeMs, pendingSteps) {
    const bindings = [];
    let t = startTimeMs, si = 0;
    const MIN = 60_000;
    for (const seg of plan) {
        const slotMs = Math.min(Math.max(seg.durationMinutes, 1), 480) * MIN;
        if (seg.type === "rest") { t += slotMs; continue; }
        const actStart = t;
        t += slotMs;
        if (si >= pendingSteps.length) continue;
        bindings.push({ start: actStart, end: actStart + slotMs, widgetId: pendingSteps[si].widgetId, itemIndex: pendingSteps[si].itemIndex, label: pendingSteps[si].label });
        si++;
    }
    return bindings;
}

// ---------- pollFocusProgress ----------
function pollFocusProgress(nowMs, bindings, plannerState) {
    let changed = false;
    for (const b of bindings) {
        if (nowMs >= b.end && !plannerState.marked.has(b.label)) {
            plannerState.marked.add(b.label);
            changed = true;
            console.log(`   [${hhmm(nowMs)}] AUTO-MARCADO: "${b.label}"`);
        }
    }
    return changed;
}

// ---------- Utilidades ----------
function hhmm(ms) {
    const d = new Date(ms);
    return `${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`;
}
function labelFase(p) {
    return p.type === "work" ? `TRABAJO "${p.title}"` : `descanso`;
}

// ============================================================================
// ESCENARIO DE PRUEBA (el ejemplo del usuario):
// Cajones conectados con flechas: Importar → Editar → Renderizar
// Cajón NO conectado: Ir al odontólogo (NO debe tocarse jamás)
// ============================================================================
console.log("=".repeat(78));
console.log("SIMULACIÓN: plan de acción 'Editar video' con descansos internos");
console.log("=".repeat(78));

// Plan armado en el diálogo (pasos con duración y modo elegidos por el usuario)
const planAccionPasos = [
    { widgetId: "w_importar", label: "Importar footage", durationMinutes: 15, lockMode: "total" },
    { widgetId: "w_editar", label: "Cortar y montar", durationMinutes: 40, lockMode: "no_social" },
    { widgetId: "w_render", label: "Renderizar", durationMinutes: 25, lockMode: "none" },
];

// Estado del planificador HOY (checks pendientes; odontólogo existe pero NO está en el plan)
const plannerState = {
    items: [
        { cajon: "Editar video", label: "Importar footage", checked: false },
        { cajon: "Editar video", label: "Cortar y montar", checked: false },
        { cajon: "Editar video", label: "Renderizar", checked: false },
        { cajon: "Salud", label: "Ir al odontólogo", checked: false },
    ],
    marked: new Set(),
};

// Pasos pendientes (filtro igual que pendingStepsForPlan)
const pendientes = planAccionPasos.filter(st => {
    const item = plannerState.items.find(i => i.label === st.label);
    return item && !item.checked;
});
console.log(`\nPasos pendientes al iniciar: ${pendientes.map(p => p.label).join(" → ")}`);
console.log(`Fuera del plan (intocables): Ir al odontólogo\n`);

// Horario generado (buildSessionScheduleForSelectedPlan) + descanso externo agregado en Modos
const horarioSesion = [
    new FocusSegment("work", "Importar footage", 15, 0, 5, "total"),
    // El usuario agregó un descanso EXTERNO entre actividades desde el editor:
    new FocusSegment("rest", "", 10),
    new FocusSegment("work", "Cortar y montar", 40, 2, 5, "no_social"), // 2 pausas internas de 5m
    new FocusSegment("work", "Renderizar", 25, 0, 5, "none"),
];

const errorValidacion = validateFocusPlan(horarioSesion);
if (errorValidacion) { console.log("PLAN INVÁLIDO:", errorValidacion); process.exit(1); }

// Inicio hoy a las 14:00
const base = new Date(); base.setHours(14, 0, 0, 0);
const T0 = base.getTime();

const fases = buildPlanSchedule(T0, horarioSesion);
const bindings = buildBinding(horarioSesion, T0, pendientes);

console.log("\n--- FASES DEL HORARIO ---");
for (const p of fases) console.log(`${hhmm(p.start)}–${hhmm(p.end)}  ${p.type.padEnd(4)} ${labelFase(p)}`);

console.log("\n--- BINDINGS (actividad ↔ check) ---");
for (const b of bindings) console.log(`${hhmm(b.start)}–${hhmm(b.end)}  "${b.label}"`);

console.log("\n--- TICKS (1 tick = 1 minuto simulado) ---");
let ultimoFaseIdx = -1;
for (let t = T0; t <= T0 + 3 * 3600_000; t += 60_000) {
    const idx = fases.findIndex(p => t >= p.start && t < p.end);
    if (idx !== ultimoFaseIdx && idx >= 0) {
        const p = fases[idx];
        const b = bindings.find(x => t >= x.start && t < x.end);
        const modo = b ? ` [bloqueo: ${b.lockMode ?? "-"}` : "";
        console.log(`[${hhmm(t)}] ENTRA ${p.type === "work" ? "TRABAJO" : "descanso"}${p.title ? ` "${p.title}"` : ""}${modo}${b ? "]" : ""}`);
        ultimoFaseIdx = idx;
    }
    pollFocusProgress(t, bindings, plannerState);
}

console.log("\n--- RESULTADO FINAL ---");
for (const i of plannerState.items) {
    const marca = plannerState.marked.has(i.label) ? "✔ MARCADO" : (i.checked ? "(ya estaba)" : "✘ sin marcar");
    console.log(`  ${i.cajon.padEnd(12)} | ${i.label.padEnd(18)} : ${marca}`);
}
const totalMin = (fases[fases.length - 1].end - T0) / 60_000;
console.log(`\nDuración total de la sesión: ${totalMin} min`);
