package com.antiprocrastinacion.lock

object MotivationalPhrases {
    val PHRASES: List<String> by lazy {
        PhraseGenerator.motivationalList(150)
    }

    // FASE 2: mensajes de recompensa al terminar una actividad antes de tiempo
    val REWARDS = listOf(
        "¡Tu constancia te está llevando lejos!",
        "¡Cada minuto ganado es un minuto conquistado!",
        "¡Así se trabaja con propósito!",
        "¡Tu futuro yo te lo agradece!",
        "¡Imparable. Sigue así!",
        "¡La disciplina de hoy es la libertad de mañana!"
    )

    fun getRandomPhrase(): String {
        return PhraseGenerator.motivational()
    }
}
