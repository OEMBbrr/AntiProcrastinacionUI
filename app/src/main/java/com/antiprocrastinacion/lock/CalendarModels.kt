package com.antiprocrastinacion.lock

data class CalendarTask(
    val id: String = "",
    val date: String = "",
    val time: String = "",
    val desc: String = "",
    val priority: String = "none",
    val text: String = "",
    val color: String = "#0366d6",
    val timestamp: Long = 0L
)

data class PlannerItem(
    val content: String = "",
    val checked: Boolean = false
)

enum class ConnectionType {
    FLOW, DEPENDENCY, HIERARCHY, DECOR
}

data class WidgetConnection(
    val targetId: String = "",
    val type: ConnectionType = ConnectionType.FLOW,
    val from: String? = null,
    val to: String? = null
)

data class PlannerWidget(
    val id: String = "",
    val title: String = "",
    val type: String = "text",
    val x: Int = 50,
    val y: Int = 50,
    val width: Int = 280,
    val height: Int = 0,
    val items: List<PlannerItem> = emptyList(),
    val color: String? = null,
    val priority: String = "none",
    val time: String = "",
    val connections: List<WidgetConnection> = emptyList(),
    val recurrence: String = "once",
    val recurrenceStart: String? = null,
    val recurrenceEnd: String? = null
)

// V42: paso de un plan de acción personalizado — apunta a un check concreto
// del planificador (cajón + índice de ítem) con etiqueta legible.
// durationMinutes: duración por defecto de la actividad generada (editable al armar).
// lockMode: nivel de bloqueo mientras corre esta actividad
//   ("total" | "work_study" | "no_social" | "none")
data class FocusPlanStep(
    val widgetId: String = "",
    val itemIndex: Int = 0,
    val label: String = "",
    val durationMinutes: Int = 25,
    val lockMode: String = "total",
    // FASE 3: descanso configurable DESPUÉS de este paso (minutos, 0 = sin descanso)
    val restAfterMinutes: Int = 0
)

// V42: plan de acción personalizado armado DESDE el planificador siguiendo
// las flechas desde un cajón origen. Al ejecutarlo en Modo Enfoque, marca
// SOLO los checks de este plan (no toca el resto del planificador).
data class FocusPlan(
    val id: String = "",
    val name: String = "",
    val createdAt: Long = 0,
    val sourceWidgetId: String = "",
    val date: String = "",
    val steps: List<FocusPlanStep> = emptyList()
)
