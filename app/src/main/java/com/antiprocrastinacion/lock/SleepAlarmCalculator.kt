package com.antiprocrastinacion.lock

import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * V34: Calculadora de sueño del Despertador inteligente.
 *
 * Base científica (documentada):
 * - El ciclo de sueño humano dura una media de ~90 minutos (rango 70-110 min).
 *   Valor popularizado por N. Kleitman (1963); referencias: McCarley, "Neurobiology
 *   of REM and NREM sleep", Sleep Medicine 2007; Feinberg & Floyd, Psychophysiology 1979.
 * - La fase de sueño PROFUNDO (N3/N4) es la más difícil de despertar
 *   (National Sleep Foundation; Wikipedia: "Sleep cycle"), y despertar en ella
 *   produce inercia del sueño (Åkerstedt et al., "Awakening from sleep",
 *   Sleep Medicine Reviews 2002).
 * - El despertar espontáneo ocurre sobre todo tras REM / sueño ligero (N1-N2).
 * - Latencia media de conciliación del sueño: ~14 min (promedio de 10-20 min).
 *
 * Por eso la alarma suena en el BORDE de un ciclo completo dentro de la ventana
 * [despertar − ventana, despertar]: es el momento de sueño más ligero de ese tramo.
 * No usa micrófono ni sensores: es una calculadora determinista.
 */
object SleepAlarmCalculator {

    const val CYCLE_MINUTES = 90
    const val SLEEP_LATENCY_MINUTES = 14
    const val DEFAULT_WINDOW_MINUTES = 30
    const val MAX_WINDOW_MINUTES = 60

    data class Config(
        val wakeHour: Int,
        val wakeMinute: Int,
        val windowMinutes: Int = DEFAULT_WINDOW_MINUTES
    )

    /** Hora de alarma calculada (epoch ms) a partir de la hora de acostarse (activación). */
    fun computeAlarmMs(bedtimeMs: Long, config: Config): Long {
        val zone = ZoneId.systemDefault()
        val bedtime = Instant.ofEpochMilli(bedtimeMs).atZone(zone)
        val wakeTime = LocalTime.of(config.wakeHour.coerceIn(0, 23), config.wakeMinute.coerceIn(0, 59))

        // Siguiente ocurrencia de la hora de despertar (hoy o mañana) estrictamente tras acostarse
        var wakeZdt = LocalDateTime.of(bedtime.toLocalDate(), wakeTime).atZone(zone)
        if (wakeZdt.toInstant().toEpochMilli() <= bedtimeMs) {
            wakeZdt = LocalDateTime.of(bedtime.toLocalDate().plusDays(1), wakeTime).atZone(zone)
        }
        val wakeMs = wakeZdt.toInstant().toEpochMilli()
        val windowStart = wakeMs - config.windowMinutes.coerceIn(5, MAX_WINDOW_MINUTES) * 60_000L

        // Instante en que la persona se duerme realmente (latencia media) e inicio de ciclos
        val onsetMs = bedtimeMs + SLEEP_LATENCY_MINUTES * 60_000L
        val stepMs = CYCLE_MINUTES * 60_000L

        // Último borde de ciclo dentro de la ventana; si no hay ninguno, la alarma suena al final.
        var boundary = onsetMs
        var best = -1L
        while (boundary <= wakeMs) {
            if (boundary >= windowStart) best = boundary
            boundary += stepMs
        }
        return if (best >= 0) best else wakeMs
    }

    /** Ciclos completos de sueño entre acostarse y una hora de despertar dada (epoch ms). */
    fun cyclesTo(bedtimeMs: Long, wakeMs: Long): Int {
        val onsetMs = bedtimeMs + SLEEP_LATENCY_MINUTES * 60_000L
        return ((wakeMs - onsetMs) / (CYCLE_MINUTES * 60_000L)).coerceAtLeast(0).toInt()
    }
}
