package com.antiprocrastinacion.lock

/**
 * V40: Lógica pura (sin Android) del límite de WhatsApp en el Modo Escuela/Trabajo.
 *
 * Es el espejo exacto de la implementación de LockManager; se extrajo a una clase
 * pura para poder simularla y probarla en JVM (ver WorkWhatsAppGateSimulationTest).
 *
 * Reglas:
 *  - Sin sesión iniciada → el usuario tiene `limitMinutes` completos.
 *  - La sesión se crea UNA sola vez al abrir WhatsApp (nunca se reinicia mientras
 *    esté vigente, ni aunque el vigilante deje de comprobar y se pase del límite).
 *  - Al agotar el límite se activa un cooldown de `cooldownMinutes` y la sesión
 *    vuelve a 0; al terminar el cooldown, reabrir WhatsApp da otra ventana completa.
 */
class WorkWhatsAppGate(
    val limitMinutes: Int,
    val cooldownMinutes: Int
) {
    val limitMs: Long get() = limitMinutes * 60_000L
    val cooldownMs: Long get() = cooldownMinutes * 60_000L

    /** True si el cooldown está vigente (no ha llegado su `cooldownUntilMs`). */
    fun inCooldown(cooldownUntilMs: Long, nowMs: Long): Boolean = cooldownUntilMs > nowMs

    /**
     * Milisegundos de WhatsApp restantes en esta ventana.
     * Espejo de LockManager.workWhatsAppRemainingMs (sin la comprobación de modo activo).
     */
    fun remainingMs(sessionStartMs: Long, cooldownUntilMs: Long, nowMs: Long): Long {
        if (inCooldown(cooldownUntilMs, nowMs)) return 0L
        if (sessionStartMs == 0L) return limitMs
        return (limitMs - (nowMs - sessionStartMs)).coerceAtLeast(0L)
    }

    /** True si el usuario aún puede usar WhatsApp. Espejo de LockManager.isWorkWhatsAppAvailable. */
    fun available(sessionStartMs: Long, cooldownUntilMs: Long, nowMs: Long): Boolean =
        remainingMs(sessionStartMs, cooldownUntilMs, nowMs) > 0L

    /** Milisegundos restantes del cooldown (0 si no aplica). */
    fun cooldownRemainingMs(cooldownUntilMs: Long, nowMs: Long): Long =
        if (inCooldown(cooldownUntilMs, nowMs)) (cooldownUntilMs - nowMs).coerceAtLeast(0L) else 0L

    /**
     * Espejo de LockManager.startWorkWhatsAppSessionIfNeeded:
     * inicia la sesión solo si no existe y no hay cooldown; la conserva en caso contrario.
     */
    fun onWhatsAppOpened(sessionStartMs: Long, cooldownUntilMs: Long, nowMs: Long): Long {
        if (inCooldown(cooldownUntilMs, nowMs)) return sessionStartMs
        return if (sessionStartMs == 0L) nowMs else sessionStartMs
    }

    /**
     * Espejo de LockManager.startWorkWhatsAppCooldown:
     * expira la sesión (0) y activa el cooldown desde `nowMs`.
     * V41: si el cooldown ya está vigente NO se renueva; el vigilante llama esto en
     * cada pasada (500 ms) y sin este guard cada reintento reiniciaba los 15 min.
     */
    fun onLimitExpired(nowMs: Long, cooldownUntilMs: Long): Pair<Long, Long> {
        if (inCooldown(cooldownUntilMs, nowMs)) return 0L to cooldownUntilMs
        return 0L to (nowMs + cooldownMs)
    }
}
