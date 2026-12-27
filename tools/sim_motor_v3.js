// ============================================================================
// SIMULADOR V3 — FASE 3 COMPLETA
// Nuevas lógicas a validar ANTES de portar a Kotlin:
//   1. Descansos configurables por paso (restAfterMinutes) en el horario generado
//   2. finishCurrentActivityEarly: cierra actividad actual, marca check YA,
//      regala el sobrante a la siguiente, corre fases, re-arma bindings
//      (soporta actividades partidas por descansos internos)
//   3. Log de recompensa acumulado (actividades hechas + minutos totales)
// Reloj virtual: 1 tick = 1 minuto simulado.
// Uso: node tools/sim_motor_v3.js
// ============================================================================
const MIN = 60_000;
let failures = 0;
function assert(cond, msg) {
    if (cond) { console.log(`   ✅ ${msg}`); }
    else { console.log(`   ❌ FALLO: ${msg}`); failures++; }
}

// ---------- Modelos ----------
class FocusSegment {
    constructor(type, title, durationMinutes, internalBreakCount = 0, internalBreakMinutes = 5, lockLevel = null) {
        this.type = type; this.title = title; this.durationMinutes = durationMinutes;
        this.internalBreakCount = internalBreakCount; this.internalBreakMinutes = internalBreakMinutes;
        this.lockLevel = lockLevel;
    }
}

function validateFocusPlan(plan) {
    if (plan.length === 0) return null;
    if (!plan.some(s => s.type !== "rest")) return "El plan necesita al menos una actividad.";
    if (plan[0].type === "rest") return "El plan no puede empezar con un descanso.";
    if (plan[plan.length - 1].type === "rest") return "Un descanso exterior necesita una actividad después.";
    for (let i = 0; i < plan.length - 1; i++) {
        if (plan[i].type === "rest" && plan[i + 1].type === "rest") return "No pueden ir dos descansos exteriores seguidos.";
    }
    return null;
}

// ---------- NUEVO F3-1: horario desde pasos con descanso configurable ----------
function buildSessionScheduleFromSteps(steps) {
    const out = [];
    steps.forEach((st, i) => {
        out.push(new FocusSegment("work", st.label, st.durationMinutes, st.internalBreakCount || 0,
            st.internalBreakMinutes || 5, st.lockMode));
        const r = Math.min(Math.max(st.restAfterMinutes || 0, 0), 60);
        if (r > 0 && i < steps.length - 1) out.push(new FocusSegment("rest", "", r));
    });
    return out;
}

// ---------- buildPlanSchedule / buildBinding (fiel a Kotlin) ----------
function buildPlanSchedule(startTimeMs, plan) {
    const phases = []; let t = startTimeMs;
    for (const seg of plan) {
        if (seg.type === "rest") {
            const durMs = Math.min(Math.max(seg.durationMinutes, 1), 480) * MIN;
            phases.push({ type: "rest", start: t, end: t + durMs, title: "Descanso" }); t += durMs;
        } else {
            const title = seg.title.trim() || "Actividad";
            const n = Math.min(Math.max(seg.internalBreakCount, 0), 6);
            const bm = Math.min(Math.max(seg.internalBreakMinutes, 1), 60);
            const slotMs = Math.min(Math.max(seg.durationMinutes, 1), 480) * MIN;
            const workMs = Math.max(slotMs - n * bm * MIN, 0);
            const perBlock = Math.floor(workMs / (n + 1));
            for (let i = 0; i < n; i++) {
                phases.push({ type: "work", start: t, end: t + perBlock, title }); t += perBlock;
                phases.push({ type: "rest", start: t, end: t + bm * MIN, title: "Descanso" }); t += bm * MIN;
            }
            phases.push({ type: "work", start: t, end: t + perBlock, title }); t += perBlock;
        }
    }
    return phases;
}

function buildBinding(plan, startTimeMs, pendingSteps) {
    const bindings = []; let t = startTimeMs, si = 0;
    for (const seg of plan) {
        const slotMs = Math.min(Math.max(seg.durationMinutes, 1), 480) * MIN;
        if (seg.type === "rest") { t += slotMs; continue; }
        const actStart = t; t += slotMs;
        if (si >= pendingSteps.length) continue;
        bindings.push({ start: actStart, end: actStart + slotMs, label: pendingSteps[si].label });
        si++;
    }
    return bindings;
}

function pollFocusProgress(nowMs, bindings, plannerState) {
    for (const b of bindings) {
        if (nowMs >= b.end && !plannerState.marked.has(b.label)) {
            plannerState.marked.add(b.label);
            console.log(`   [${hhmm(nowMs)}] AUTO-MARCADO: "${b.label}"`);
        }
    }
}

// ---------- NUEVO F3-2/3: fin anticipado + log de recompensa ----------
// state = { phases, bindings, pendingSteps, plannerState, earlyLog: [] }
function markCheckNow(state, nowMs) {
    const b = state.bindings.find(x => nowMs >= x.start && nowMs < x.end);
    if (!b) return false;
    if (!state.plannerState.marked.has(b.label)) {
        state.plannerState.marked.add(b.label);
        console.log(`   [${hhmm(nowMs)}] MARCADO YA (fin anticipado): "${b.label}"`);
    }
    return true;
}

function rebuildBindingFromPhases(phases, pendingSteps, nowMs) {
    // Agrupar works consecutivos por título (a través de descansos internos)
    const acts = [];
    for (const p of phases) {
        if (p.type !== "work" || p.end <= nowMs) continue;
        const last = acts[acts.length - 1];
        if (last && last.title === p.title) last.end = p.end;
        else acts.push({ start: p.start, end: p.end, title: p.title });
    }
    return acts.map((a, i) => pendingSteps[i]
        ? { start: a.start, end: a.end, label: pendingSteps[i].label } : null).filter(Boolean);
}

function finishCurrentActivityEarly(state, nowMs) {
    const { phases } = state;
    const curIdx = phases.findIndex(p => nowMs >= p.start && nowMs < p.end);
    if (curIdx < 0 || phases[curIdx].type !== "work") return { finishedAll: true, minutesGranted: 0, nextTitle: "", completedTitles: [...state.earlyLog.map(e => e.title)] };
    const curTitle = phases[curIdx].title;
    // La actividad abarca también sus descansos internos posteriores si vuelve su título
    let lastIdxOfCur = curIdx, k = curIdx + 1;
    while (k < phases.length) {
        if (phases[k].type === "work") {
            if (phases[k].title === curTitle) { lastIdxOfCur = k; k++; } else break;
        } else {
            const nxt = phases.slice(k + 1).find(p => p.type === "work");
            if (nxt && nxt.title === curTitle) k++; else break;
        }
    }
    const hasNextWork = phases.slice(lastIdxOfCur + 1).some(p => p.type === "work");
    if (!hasNextWork) {
        markCheckNow(state, nowMs);
        state.earlyLog.push({ title: curTitle, minutes: Math.round((phases[lastIdxOfCur].end - nowMs) / MIN) });
        return { finishedAll: true, minutesGranted: 0, nextTitle: "",
                 completedTitles: state.earlyLog.map(e => e.title),
                 totalGranted: state.earlyLog.reduce((s, e) => s + e.minutes, 0) };
    }
    const leftoverMin = Math.round((phases[lastIdxOfCur].end - nowMs) / MIN);
    const newPhases = phases.slice(0, curIdx);
    newPhases.push({ ...phases[curIdx], end: nowMs });
    const tail = phases.slice(lastIdxOfCur + 1);
    const nextWorkRel = tail.findIndex(p => p.type === "work");
    const nextTitle = nextWorkRel >= 0 ? tail[nextWorkRel].title : "";
    // Modelo sin solapamientos: el 1er segmento del tail se ANCLA en `now`
    // conservando su duración; los siguientes se encadenan; la siguiente
    // actividad recibe el sobrante como duración extra (fin += leftover).
    let anchor = nowMs;
    tail.forEach((p, j) => {
        const dur = p.end - p.start;
        let e = anchor + dur;
        if (j === nextWorkRel) e += leftoverMin * MIN;
        newPhases.push({ ...p, start: anchor, end: e });
        anchor = e;
    });
    state.phases = newPhases;
    markCheckNow(state, nowMs);
    state.earlyLog.push({ title: curTitle, minutes: leftoverMin });
    state.bindings = rebuildBindingFromPhases(newPhases, state.pendingSteps.filter(
        ps => !state.plannerState.marked.has(ps.label)), nowMs);
    return { finishedAll: false, minutesGranted: leftoverMin, nextTitle,
             completedTitles: state.earlyLog.map(e => e.title),
             totalGranted: state.earlyLog.reduce((s, e) => s + e.minutes, 0) };
}

// ---------- Utilidades ----------
function hhmm(ms) { const d = new Date(ms); return `${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`; }

const base = new Date(); base.setHours(14, 0, 0, 0);
const T0 = base.getTime();
const plannerBase = () => ({
    items: [
        { cajon: "Editar video", label: "Importar footage", checked: false },
        { cajon: "Editar video", label: "Cortar y montar", checked: false },
        { cajon: "Editar video", label: "Renderizar", checked: false },
        { cajon: "Salud", label: "Ir al odontólogo", checked: false },
    ],
    marked: new Set(),
});
const pasosBase = () => [
    { widgetId: "w1", label: "Importar footage", durationMinutes: 15, lockMode: "total", restAfterMinutes: 10 },
    { widgetId: "w2", label: "Cortar y montar", durationMinutes: 40, lockMode: "no_social", restAfterMinutes: 5 },
    { widgetId: "w3", label: "Renderizar", durationMinutes: 25, lockMode: "none", restAfterMinutes: 0 },
];

// ============================================================================
console.log("=".repeat(78));
console.log("S1: Descansos configurables — ticks normales hasta el final");
console.log("=".repeat(78));
{
    const planner = plannerBase();
    const pendientes = pasosBase().filter(st => planner.items.find(i => i.label === st.label && !i.checked));
    const horario = buildSessionScheduleFromSteps(pasosBase());
    assert(validateFocusPlan(horario) === null, "horario con descansos intermedios es válido");
    assert(horario.length === 5, `horario tiene 5 segmentos (3 work + 2 rest) → tiene ${horario.length}`);
    assert(horario[1].type === "rest" && horario[1].durationMinutes === 10, "descanso de 10 min tras paso 1");
    assert(horario[3].type === "rest" && horario[3].durationMinutes === 5, "descanso de 5 min tras paso 2");
    const fases = buildPlanSchedule(T0, horario);
    const bindings = buildBinding(horario, T0, pendientes);
    assert(bindings.every(b => b.label !== "Ir al odontólogo"), "odontólogo fuera del binding");
    for (let t = T0; t <= T0 + 4 * 3600_000; t += MIN) pollFocusProgress(t, bindings, planner);
    assert(planner.marked.has("Importar footage"), "check 1 marcado al vencer su ventana");
    assert(planner.marked.has("Cortar y montar"), "check 2 marcado");
    assert(planner.marked.has("Renderizar"), "check 3 marcado");
    assert(planner.marked.size === 3, "odontólogo sigue SIN marcar");
    const totalMin = (fases[fases.length - 1].end - T0) / MIN;
    assert(totalMin === 15 + 10 + 40 + 5 + 25, `total sesión = 95 min (con descansos) → ${totalMin}`);
}

// ============================================================================
console.log("\n" + "=".repeat(78));
console.log("S2: Fin anticipado en act.1 (min 8 de 15) → sobrante 7 min regalado a act.2");
console.log("=".repeat(78));
{
    const planner = plannerBase();
    const pasos = pasosBase();
    const pendientes = pasos.filter(st => planner.items.find(i => i.label === st.label));
    const horario = buildSessionScheduleFromSteps(pasos);
    let state = { phases: buildPlanSchedule(T0, horario), bindings: buildBinding(horario, T0, pendientes),
                  pendingSteps: pendientes, plannerState: planner, earlyLog: [] };
    const finOriginalAct2 = state.phases.find(p => p.type === "work" && p.title === "Cortar y montar").end;
    const res = finishCurrentActivityEarly(state, T0 + 8 * MIN);
    assert(res.finishedAll === false, "sesión continúa");
    assert(res.minutesGranted === 7, `sobrante = 7 min → ${res.minutesGranted}`);
    assert(res.nextTitle === "Cortar y montar", `siguiente = Cortar y montar → ${res.nextTitle}`);
    assert(planner.marked.has("Importar footage"), "check 1 marcado INMEDIATAMENTE");
    const nuevaAct2 = state.phases.find(p => p.type === "work" && p.title === "Cortar y montar");
    const finOriginalAct3 = 0; // (se recalcula abajo desde horario limpio)
    const fasesLimpias = buildPlanSchedule(T0, buildSessionScheduleFromSteps(pasos));
    const origAct2 = fasesLimpias.find(p => p.type === "work" && p.title === "Cortar y montar");
    const origAct3 = fasesLimpias.filter(p => p.type === "work").pop();
    assert(nuevaAct2.start === T0 + 18 * MIN, `act.2 arranca tras el descanso anclado (${hhmm(nuevaAct2.start)})`);
    assert(nuevaAct2.end - nuevaAct2.start === 47 * MIN, `act.2 dura 40+7=47 min → ${(nuevaAct2.end - nuevaAct2.start) / MIN}`);
    assert(nuevaAct2.end === origAct2.end, "act.2 conserva su hora de fin original (sin solapamientos)");
    const nuevaAct3 = state.phases.filter(p => p.type === "work").pop();
    assert(nuevaAct3.start === origAct3.start && nuevaAct3.end === origAct3.end, "act.3 y descansos siguientes INTACTOS");
    assert(state.bindings.length === 2, `binding re-armado con 2 actividades restantes → ${state.bindings.length}`);
    assert(state.bindings[0].label === "Cortar y montar" && state.bindings[1].label === "Renderizar",
           "bindings emparejan pasos pendientes en orden");
    assert(!planner.marked.has("Ir al odontólogo"), "odontólogo intacto");
    // Ticks restantes: los checks vencen en las nuevas ventanas
    for (let t = T0 + 8 * MIN; t <= T0 + 6 * 3600_000; t += MIN) pollFocusProgress(t, state.bindings, planner);
    assert(planner.marked.has("Cortar y montar") && planner.marked.has("Renderizar"), "checks 2 y 3 marcados en nuevas ventanas");
    assert(planner.marked.size === 3, "nadie más fue tocado");
    const totalReal = (state.phases[state.phases.length - 1].end - T0) / MIN;
    assert(totalReal === 95, `la sesión termina a la hora original (95 min): act.2 absorbió los 7 → ${totalReal}`);
}

// ============================================================================
console.log("\n" + "=".repeat(78));
console.log("S3+S4: Doble fin anticipado + log acumulado de recompensa");
console.log("=".repeat(78));
{
    const planner = plannerBase();
    const pasos = pasosBase();
    const pendientes = pasos.filter(st => planner.items.find(i => i.label === st.label));
    const horario = buildSessionScheduleFromSteps(pasos);
    let state = { phases: buildPlanSchedule(T0, horario), bindings: buildBinding(horario, T0, pendientes),
                  pendingSteps: pendientes, plannerState: planner, earlyLog: [] };
    const r1 = finishCurrentActivityEarly(state, T0 + 8 * MIN);          // regala 7 a act.2
    const r2 = finishCurrentActivityEarly(state, T0 + 20 * MIN);         // dentro de act.2 (extendida)
    assert(r1.completedTitles.length === 1 && r1.totalGranted === 7, "tras 1er fin: [Importar] +7 min");
    assert(r2.finishedAll === false && r2.nextTitle === "Renderizar", "2do fin anticipado pasa a Renderizar");
    assert(r2.minutesGranted > 0, `2do sobrante positivo (${r2.minutesGranted} min)`);
    assert(r2.completedTitles.join() === "Importar footage,Cortar y montar",
           `log acumulado: [${r2.completedTitles.join(", ")}]`);
    assert(r2.totalGranted === 7 + r2.minutesGranted, `total regalado = ${r2.totalGranted}`);
    assert(state.bindings.length === 1 && state.bindings[0].label === "Renderizar", "queda solo Renderizar en binding");
    for (let t = T0 + 21 * MIN; t <= T0 + 12 * 3600_000; t += MIN) pollFocusProgress(t, state.bindings, planner);
    assert(planner.marked.size === 3, "los 3 checks marcados al final");
}

// ============================================================================
console.log("\n" + "=".repeat(78));
console.log("S5: Fin anticipado en la ÚLTIMA actividad → termina la sesión completa");
console.log("=".repeat(78));
{
    const planner = plannerBase();
    const pasos = [{ ...pasosBase()[0], restAfterMinutes: 0 }];
    const pendientes = pasos;
    const horario = buildSessionScheduleFromSteps(pasos);
    let state = { phases: buildPlanSchedule(T0, horario), bindings: buildBinding(horario, T0, pendientes),
                  pendingSteps: pendientes, plannerState: planner, earlyLog: [] };
    const res = finishCurrentActivityEarly(state, T0 + 3 * MIN);
    assert(res.finishedAll === true, "finishedAll=true en última actividad");
    assert(planner.marked.has("Importar footage"), "su check quedó marcado");
}

console.log("\n" + (failures === 0
    ? "🏆 TODO PASS — lógica Fase 3 lista para portar a Kotlin"
    : `⚠️ ${failures} fallo(s) — revisar antes de portar`));
process.exit(failures === 0 ? 0 : 1);
