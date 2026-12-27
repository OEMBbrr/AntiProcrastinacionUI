package com.antiprocrastinacion.lock

data class ZenNote(
    val id: String = "",
    val title: String = "",
    val content: String = "",
    val image: String = "",
    val category: String = "general",
    val timestamp: Long = 0L,
    val deviceSource: String = "android",
    // Fechas ISO (YYYY-MM-DD) ya enviadas al planificador desde esta nota.
    // Nullable porque Gson deja null cuando el campo no existe en Firebase.
    val plannedDates: List<String>? = null
)
