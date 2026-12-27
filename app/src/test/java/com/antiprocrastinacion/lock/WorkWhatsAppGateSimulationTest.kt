package com.antiprocrastinacion.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Simulación interna del límite de WhatsApp en el Modo Escuela/Trabajo (V40).
 *
 * Se prueba el código real `WorkWhatsAppGate` (que usa LockManager en producción)
 * en JVM pura, con un reloj simulado que avanza en pasos de 1 s (el vigilante
 * `LockMonitoringService` sondea cada 500 ms). Reproduce EXACTAMENTE el cuerpo de
 * `monitorWorkModeLoop`:
 *
 *   si fg == WhatsApp:
 *       sessionStart = gate.onWhatsAppOpened(...)   // startWorkWhatsAppSessionIfNeeded
 *       si !gate.available(...):                     // isWorkWhatsAppAvailable
 *           bloqueo: relanzar launcher + gate.onLimitExpired(...)  // startWorkWhatsAppCooldown
 *
 * Al bloquear, la expulsión lleva al usuario a nuestro launcher, así que el vigilante
 * deja de contar; el cooldown descansa hasta que el usuario reabra WhatsApp.
 *
 * El reloj parte de un epoch REALISTA (T0) porque "sessionStart == 0" significa
 * "sin sesión": con un reloj en 0, el segundo 0 era indistinguible de "sin sesión".
 *
 * Escribe un log legible en app/build/simulacion_whatsapp_work.txt
 */
class WorkWhatsAppGateSimulationTest {

    /** Epoch realista (no cero) para que "sesión == 0" signifique "sin sesión". */
    private val T0 = 1_800_000_000_000L

    private var nowMs = T0

    private fun advanceMinutes(m: Long) {
        nowMs += m * 60_000L
    }

    private fun advanceSecs(s: Long) {
        nowMs += s * 1000L
    }

    private fun relMin(): Long = (nowMs - T0) / 60_000L

    private fun fmt(ms: Long): String = "%.2f min".format((ms - T0) / 60_000.0)

    private data class Estado(
        var sessionStartMs: Long = 0L,
        var cooldownUntilMs: Long = 0L,
        var bloqueos: Int = 0
    ) {
        fun enCooldown(nowMs: Long): Boolean = cooldownUntilMs > nowMs
    }

    /** Una pasada del vigilante con fg = WhatsApp (espejo de monitorWorkModeLoop). */
    private fun vigilar(gate: WorkWhatsAppGate, e: Estado, log: (String) -> Unit = {}) {
        e.sessionStartMs = gate.onWhatsAppOpened(e.sessionStartMs, e.cooldownUntilMs, nowMs)
        if (!gate.available(e.sessionStartMs, e.cooldownUntilMs, nowMs)) {
            e.bloqueos++
            val (nuevoStart, nuevoCooldown) = gate.onLimitExpired(nowMs, e.cooldownUntilMs)
            e.sessionStartMs = nuevoStart
            e.cooldownUntilMs = nuevoCooldown
            val restante = (nuevoCooldown - nowMs) / 60_000.0
            log("  >>> BLOQUEO #${e.bloqueos} a t=${fmt(nowMs)} · cooldown hasta t=${fmt(nuevoCooldown)} (restante ${"%.0f".format(restante)} min)")
        }
    }

    // ---------- 1. CASO REAL: WhatsApp 20 min seguidos, vigilante cada segundo ----------

    @Test
    fun `caso real 20 min - bloquea justo al minuto 20`() {
        nowMs = T0
        val gate = WorkWhatsAppGate(limitMinutes = 20, cooldownMinutes = 15)
        val e = Estado()
        val trace = StringBuilder()

        for (tick in 0 until 2420) {
            vigilar(gate, e)
            if (tick % 120 == 0) {
                val restante = gate.remainingMs(e.sessionStartMs, e.cooldownUntilMs, nowMs)
                trace.appendLine("t=${fmt(nowMs)}  restante=${fmt(restante + T0)}  cooldown=${if (e.enCooldown(nowMs)) fmt(e.cooldownUntilMs - T0) else "no"}")
            }
            if (e.bloqueos > 0) {
                assertEquals("bloqueo justo al agotar los 20 min", T0 + 20 * 60_000L, nowMs)
                break
            }
            advanceSecs(1)
        }

        assertEquals("debe haber 1 bloqueo", 1, e.bloqueos)
        assertTrue("debe quedar en cooldown", e.enCooldown(nowMs))
        assertFalse("tras el bloqueo WhatsApp no está disponible", gate.available(e.sessionStartMs, e.cooldownUntilMs, nowMs))
        println("$trace\n>>> WhatsApp 20 min seguidos → bloqueado a t=${fmt(nowMs)} (exactamente al agotar la ventana) ✓")
    }

    // ---------- 2. V39: vigilante que se pasa de tiempo (el bug de antes) ----------

    @Test
    fun `vigilante con fallos de 5 min - sin fix no bloquearia, con fix bloquea al primer chequeo`() {
        nowMs = T0
        val gate = WorkWhatsAppGate(limitMinutes = 20, cooldownMinutes = 15)

        // (a) Comportamiento VIEJO (reiniciaba la sesión en cada chequeo):
        fun viejoSessionStart(start: Long, cooldownUntil: Long, now: Long): Long =
            if (cooldownUntil > now) start else now

        var s = 0L
        var c = 0L
        var bloqueoViejo = false
        for (t in listOf(15L, 25L, 35L)) {
            advanceMinutes(t - relMin())
            s = viejoSessionStart(s, c, nowMs)
            if (20 * 60_000L - (nowMs - s) <= 0) {
                bloqueoViejo = true
                val (_, cd) = gate.onLimitExpired(nowMs, c)
                s = 0
                c = cd
            }
        }
        assertFalse("BUG V39: con sesión reiniciada nunca se bloquea", bloqueoViejo)

        // (b) Comportamiento NUEVO (gate real):
        nowMs = T0
        val e = Estado()
        val gateNuevo = WorkWhatsAppGate(limitMinutes = 20, cooldownMinutes = 15)
        val log = StringBuilder()
        vigilar(gateNuevo, e) // t=0: abre WhatsApp, la sesión queda desde el minuto 0
        for (t in listOf(15L, 25L, 35L)) {
            advanceMinutes(t - relMin())
            val antes = e.bloqueos
            vigilar(gateNuevo, e, log::appendLine)
            if (antes == 0 && e.bloqueos == 1) {
                assertEquals("el bloqueo debe dispararse en el PRIMER chequeo tras los 20 min", T0 + 25L * 60_000L, nowMs)
            }
        }
        assertTrue("NUEVO: debe haber bloqueado en el chequeo de t=25", e.bloqueos >= 1)
        println("$log\n>>> V39 corregido: aunque el vigilante falle 5 min, bloquea en el primer chequeo posterior al límite ✓")
    }

    // ---------- 3. Durante el cooldown NO se reabre la sesión ni se renueva el cooldown ----------

    @Test
    fun `durante cooldown - reabrir whatsapp no renueva sesion ni cooldown`() {
        nowMs = T0
        val gate = WorkWhatsAppGate(limitMinutes = 20, cooldownMinutes = 15)
        val e = Estado()
        vigilar(gate, e)
        advanceMinutes(20)
        vigilar(gate, e) // agota el límite
        assertEquals(1, e.bloqueos)
        assertEquals("sesión expirada", 0L, e.sessionStartMs)
        assertEquals("cooldown hasta t=35", T0 + 35L * 60_000L, e.cooldownUntilMs)
        val cooldownOriginal = e.cooldownUntilMs

        // El usuario intenta reabrir WhatsApp durante el cooldown:
        advanceMinutes(3)
        vigilar(gate, e)
        assertEquals("no se crea sesión nueva durante el cooldown", 0L, e.sessionStartMs)
        assertEquals("vuelve a bloquear", 2, e.bloqueos)
        assertEquals("V41: el cooldown NO se renueva en cada intento", cooldownOriginal, e.cooldownUntilMs)
        assertTrue("sigue en cooldown", e.enCooldown(nowMs))
    }

    // ---------- 4. Tras el cooldown completo, nueva ventana limpia ----------

    @Test
    fun `tras 15 min de cooldown - reabrir da 20 min nuevos`() {
        nowMs = T0
        val gate = WorkWhatsAppGate(limitMinutes = 20, cooldownMinutes = 15)
        val e = Estado()
        vigilar(gate, e)
        advanceMinutes(20)
        vigilar(gate, e) // bloquea a t=20, cooldown hasta t=35

        // El usuario NO reabre; el cooldown descansa y vence.
        advanceMinutes(15)
        assertFalse("cooldown vencido", e.enCooldown(nowMs))

        vigilar(gate, e) // reabre justo al vencer
        assertEquals("nueva sesión inicia al vencer el cooldown", T0 + 35L * 60_000L, e.sessionStartMs)
        assertTrue("WhatsApp disponible otra vez", gate.available(e.sessionStartMs, e.cooldownUntilMs, nowMs))
        assertEquals("ventana completa de 20 min", 20 * 60_000L, gate.remainingMs(e.sessionStartMs, e.cooldownUntilMs, nowMs))

        advanceMinutes(20)
        vigilar(gate, e)
        assertEquals("bloquea al agotar la segunda ventana", 2, e.bloqueos)
    }

    // ---------- 5. Caso de prueba corta (1 min) como la prueba en vivo ----------

    @Test
    fun `limite de 1 min - bloquea al minuto 1`() {
        nowMs = T0
        val gate = WorkWhatsAppGate(limitMinutes = 1, cooldownMinutes = 15)
        val e = Estado()
        vigilar(gate, e) // t=0: crea la sesión
        var bloqueadoEn = -1L
        for (i in 0 until 140) {
            advanceSecs(1)
            vigilar(gate, e)
            if (e.bloqueos == 1) {
                bloqueadoEn = nowMs
                break
            }
        }
        assertEquals("bloqueado a los 60 s", T0 + 60_000L, bloqueadoEn)
    }

    // ---------- 6. Log legible de la simulación ----------

    @Test
    fun `simulacion completa - log en build`() {
        nowMs = T0
        val sb = StringBuilder()
        sb.appendLine("==============================================================")
        sb.appendLine("SIMULACIÓN INTERNA — Límite de WhatsApp en Escuela/Trabajo (V40)")
        sb.appendLine("Vigilante: sondea cada 500 ms (LockMonitoringService)")
        sb.appendLine("Límite: 20 min seguidos  |  Cooldown: 15 min")
        sb.appendLine("==============================================================")
        sb.appendLine()

        val gate = WorkWhatsAppGate(limitMinutes = 20, cooldownMinutes = 15)
        val e = Estado()

        sb.appendLine("Fase 1 — WhatsApp abierto 20 min seguidos:")
        for (tick in 1..40) {
            vigilar(gate, e) {
                sb.appendLine(it)
                sb.appendLine("    [BLOQUEO] relanzando launcher a t=${fmt(nowMs)}")
            }
            if (e.bloqueos > 0) break
            if (tick % 5 == 0) {
                val rest = gate.remainingMs(e.sessionStartMs, e.cooldownUntilMs, nowMs)
                sb.appendLine("    t=${fmt(nowMs).padStart(7)}  WhatsApp restante: ${fmt(rest + T0).padStart(7)}")
            }
            advanceMinutes(1)
        }
        sb.appendLine()
        sb.appendLine("Fase 2 — Usuario expulsado (en el launcher) ${if (e.bloqueos == 1) "→ cooldown 15 min descansando" else "!! no hubo bloqueo"}")
        sb.appendLine()
        sb.appendLine("Fase 3 — Reabre WhatsApp a los 5 min del bloqueo (durante cooldown):")
        advanceMinutes(5)
        vigilar(gate, e) {
            sb.appendLine(it)
        }
        sb.appendLine("    Disponible tras el intento: ${gate.available(e.sessionStartMs, e.cooldownUntilMs, nowMs)} (debe ser false)")
        sb.appendLine()
        sb.appendLine("Fase 4 — Espera a que venza el cooldown completo y reabre:")
        val falta = e.cooldownUntilMs - nowMs
        if (falta > 0) advanceMinutes(falta / 60_000L + 1)
        vigilar(gate, e) {
            sb.appendLine(it)
        }
        val rest2 = gate.remainingMs(e.sessionStartMs, e.cooldownUntilMs, nowMs)
        sb.appendLine("    Disponible de nuevo: ${gate.available(e.sessionStartMs, e.cooldownUntilMs, nowMs)} (debe ser true) · ventana nueva: ${fmt(rest2 + T0)}")
        sb.appendLine()
        sb.appendLine("RESULTADO: " +
            if (e.bloqueos >= 2 && gate.available(e.sessionStartMs, e.cooldownUntilMs, nowMs) && rest2 == 20 * 60_000L)
                "OK ✔ el sistema bloquea al cumplir el tiempo y da una ventana nueva tras el cooldown"
            else
                "!! FALLO")
        sb.appendLine()

        val f = File("build/simulacion_whatsapp_work.txt")
        f.writeText(sb.toString())
        println("\n" + sb.toString())
    }
}
