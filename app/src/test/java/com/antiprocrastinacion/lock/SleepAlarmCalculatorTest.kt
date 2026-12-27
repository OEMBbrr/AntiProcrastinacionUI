package com.antiprocrastinacion.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Random

/**
 * Simulación interna del Despertador inteligente (V34).
 *
 * Se prueba el código real `SleepAlarmCalculator.computeAlarmMs` en JVM pura
 * (no usa Android), con:
 *  - el escenario exacto del usuario (6:00, ventana 30 min → 5:55),
 *  - propiedades invariantes sobre 2000 casos aleatorios,
 *  - y un log legible de la simulación de la noche en
 *    app/build/simulacion_alarma.txt
 */
class SleepAlarmCalculatorTest {

    private val zone: ZoneId = ZoneId.systemDefault()

    private fun localMs(isoLocal: String): Long =
        ZonedDateTime.of(LocalDateTime.parse(isoLocal), zone).toInstant().toEpochMilli()

    private fun fmt(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(zone).toLocalTime()
            .format(DateTimeFormatter.ofPattern("HH:mm"))

    // ---------- 1. El caso real del usuario: 6:00 con ventana de 30 min ----------

    @Test
    fun `caso usuario - acostarse 22_11 - despertar 6_00 - ventana 30 - debe dar 5_55`() {
        val bedtime = localMs("2026-08-11T22:11:00")
        val alarmMs = SleepAlarmCalculator.computeAlarmMs(
            bedtime, SleepAlarmCalculator.Config(wakeHour = 6, wakeMinute = 0, windowMinutes = 30)
        )
        val t = Instant.ofEpochMilli(alarmMs).atZone(zone)
        assertEquals("hora calculada", LocalTime.of(5, 55), t.toLocalTime())
        assertEquals("debe ser al día siguiente", 12, t.dayOfMonth)
        assertTrue("dentro de la ventana [5:30, 6:00]", alarmMs in (localMs("2026-08-12T05:30:00")..localMs("2026-08-12T06:00:00")))
    }

    @Test
    fun `caso usuario - acostarse 23_41 - despertar 6_00 - ventana 30 - tambien da 5_55`() {
        val bedtime = localMs("2026-08-11T23:41:00")
        val alarmMs = SleepAlarmCalculator.computeAlarmMs(
            bedtime, SleepAlarmCalculator.Config(wakeHour = 6, wakeMinute = 0, windowMinutes = 30)
        )
        assertEquals("hora calculada", LocalTime.of(5, 55), Instant.ofEpochMilli(alarmMs).atZone(zone).toLocalTime())
    }

    // ---------- 2. Propiedades invariantes en 2000 casos aleatorios ----------

    @Test
    fun `propiedades - 2000 casos aleatorios dentro de ventana y en borde de ciclo`() {
        val rnd = Random(42L)
        val base = localMs("2026-01-01T00:00:00")
        repeat(2000) {
            val bedtime = base + (rnd.nextLong() and 0x7FFFFFFFFFFFFFFFL) % (365L * 24 * 3600 * 1000)
            val h = rnd.nextInt(24)
            val m = rnd.nextInt(60)
            val w = 5 + rnd.nextInt(56) // 5..60 (ya validado en la app)

            val A = SleepAlarmCalculator.computeAlarmMs(
                bedtime, SleepAlarmCalculator.Config(h, m, w)
            )

            // Recalculo independiente de la ventana esperada
            val bedZdt = Instant.ofEpochMilli(bedtime).atZone(zone)
            var wakeZdt = ZonedDateTime.of(bedZdt.toLocalDate(), LocalTime.of(h, m), zone)
            if (wakeZdt.toInstant().toEpochMilli() <= bedtime) wakeZdt = wakeZdt.plusDays(1)
            val wakeMs = wakeZdt.toInstant().toEpochMilli()
            val windowStart = wakeMs - w * 60_000L
            val onset = bedtime + 14 * 60_000L
            val step = 90 * 60_000L
            var boundary = onset
            var best = -1L
            while (boundary <= wakeMs) {
                if (boundary >= windowStart) best = boundary
                boundary += step
            }
            val expected = if (best >= 0) best else wakeMs

            assertEquals("caso $it (h=$h m=$m w=$w)", expected, A)
            assertTrue("caso $it: A fuera de ventana", A in windowStart..wakeMs)
            assertTrue("caso $it: A en el pasado", A > bedtime)
            assertTrue("caso $it: A no es borde de ciclo ni wake", (A - onset) % step == 0L || A == wakeMs)
        }
    }

    // ---------- 3. Casos límite ----------

    @Test
    fun `sin borde de ciclo en la ventana - suena al limite del wake (6_00)`() {
        // 23:00 → onset 23:14; bordes 05:14 y 06:44, ninguno en [5:30,6:00]
        val bedtime = localMs("2026-08-11T23:00:00")
        val alarmMs = SleepAlarmCalculator.computeAlarmMs(
            bedtime, SleepAlarmCalculator.Config(wakeHour = 6, wakeMinute = 0, windowMinutes = 30)
        )
        assertEquals(LocalTime.of(6, 0), Instant.ofEpochMilli(alarmMs).atZone(zone).toLocalTime())
    }

    @Test
    fun `ventana mayor de 60 se limita a 60`() {
        val bedtime = localMs("2026-08-11T22:11:00")
        val alarmMs = SleepAlarmCalculator.computeAlarmMs(
            bedtime, SleepAlarmCalculator.Config(wakeHour = 6, wakeMinute = 0, windowMinutes = 90)
        )
        val wake = localMs("2026-08-12T06:00:00")
        assertTrue("ventana efectiva 60 min", alarmMs >= wake - 60 * 60_000L)
    }

    @Test
    fun `hora de despertar a medianoche - va al dia siguiente`() {
        val bedtime = localMs("2026-08-11T23:00:00")
        val alarmMs = SleepAlarmCalculator.computeAlarmMs(
            bedtime, SleepAlarmCalculator.Config(wakeHour = 0, wakeMinute = 0, windowMinutes = 30)
        )
        val t = Instant.ofEpochMilli(alarmMs).atZone(zone)
        assertTrue("alarm > bedtime", alarmMs > bedtime)
        assertEquals("misma noche -> madrugada del 12", 12, t.dayOfMonth)
        assertTrue("dentro de [23:30, 00:00]", alarmMs >= localMs("2026-08-11T23:30:00"))
    }

    @Test
    fun `acostarse justo a la hora de despertar - se agenda para el dia siguiente`() {
        val bedtime = localMs("2026-08-11T06:00:00")
        val alarmMs = SleepAlarmCalculator.computeAlarmMs(
            bedtime, SleepAlarmCalculator.Config(wakeHour = 6, wakeMinute = 0, windowMinutes = 30)
        )
        assertTrue("alarm > bedtime", alarmMs > bedtime)
        assertEquals("día siguiente", 12, Instant.ofEpochMilli(alarmMs).atZone(zone).dayOfMonth)
    }

    // ---------- 4. Log de simulación de la noche (legible) ----------

    @Test
    fun `simulacion de la noche - log en build`() {
        val sb = StringBuilder()
        sb.appendLine("==============================================================")
        sb.appendLine("SIMULACIÓN INTERNA — Despertador inteligente V34")
        sb.appendLine("Ciclo: 90 min | Latencia: 14 min | Zona horaria: $zone")
        sb.appendLine("==============================================================")
        sb.appendLine()

        data class S(val nombre: String, val bedtime: String, val wakeH: Int, val wakeM: Int, val win: Int)
        val escenarios = listOf(
            S("TU CASO", "2026-08-11T22:11:00", 6, 0, 30),
            S("Acostarse 22:11 → 6:00 w45", "2026-08-11T22:11:00", 6, 0, 45),
            S("Acostarse 22:30 → 6:30 w30", "2026-08-11T22:30:00", 6, 30, 30),
            S("Acostarse 23:00 → 6:00 w30 (sin borde)", "2026-08-11T23:00:00", 6, 0, 30),
            S("Acostarse 23:41 → 6:00 w30", "2026-08-11T23:41:00", 6, 0, 30),
            S("Acostarse 00:15 → 7:00 w60", "2026-08-12T00:15:00", 7, 0, 60),
            S("Acostarse 21:45 → 5:30 w45", "2026-08-11T21:45:00", 5, 30, 45),
            S("Medianoche (00:00) w30", "2026-08-11T23:00:00", 0, 0, 30),
        )

        for (e in escenarios) {
            val bedtime = localMs(e.bedtime)
            val config = SleepAlarmCalculator.Config(e.wakeH, e.wakeM, e.win)
            val alarmMs = SleepAlarmCalculator.computeAlarmMs(bedtime, config)
            val t = Instant.ofEpochMilli(alarmMs).atZone(zone)
            val wakeMs = localMs("2026-08-12T%02d:%02d:00".format(e.wakeH, e.wakeM))
            val winStart = wakeMs - e.win.coerceIn(5, 60) * 60_000L
            val ok = alarmMs in winStart..wakeMs && alarmMs > bedtime
            val cycles = SleepAlarmCalculator.cyclesTo(bedtime, alarmMs)
            val dur = ((alarmMs - bedtime) / 60_000.0).toInt()
            sb.appendLine("• ${e.nombre}")
            sb.appendLine("    Acostarse ${e.bedtime.substring(11)}  |  Despertar ${e.wakeH.toString().padStart(2, '0')}:${e.wakeM.toString().padStart(2, '0')}  |  Ventana ${e.win} min -> [${fmt(winStart)}, ${fmt(wakeMs)}]")
            sb.appendLine("    >>> SUENA: ${t.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))} (día ${t.dayOfMonth})  ·  ciclos=$cycles  ·  ${dur} min dormidos  ·  ${if (ok) "OK ✔ dentro de ventana" else "!! FUERA DE VENTANA"}")
            sb.appendLine()
        }

        val f = File("build/simulacion_alarma.txt")
        f.writeText(sb.toString())
        println("\n" + sb.toString())
    }
}
