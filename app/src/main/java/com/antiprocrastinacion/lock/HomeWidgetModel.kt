package com.antiprocrastinacion.lock

/**
 * V49 — Modelo del lienzo de widgets del inicio.
 * Lista ORDENADA de widgets; cada uno con tamaño discreto (rejilla simétrica)
 * y visibilidad. Se persiste como JSON en prefs (clave home_layout_v2).
 * Sin coordenadas libres: el orden + el tamaño bastan y garantizan simetría.
 */
enum class HomeWidgetType {
    GRIS, ENFOQUE, PASEO, SINREDES, ESCUELA,
    FRASE,
    NOTAS, TAREAS, SUENO, MODOS,
    FAVORITOS
}

enum class HomeWidgetSize { HALF, FULL }

/** V50-F1b: alineación global del lienzo (estilo procesador de texto). */
enum class HomeAlign { LEFT, CENTER, RIGHT }

data class HomeWidgetItem(
    val type: HomeWidgetType,
    val size: HomeWidgetSize = HomeWidgetSize.FULL,
    val visible: Boolean = true
)

object HomeLayoutDefaults {

    /** Orden por defecto = jerarquía del diseño web: control primero,
     *  modos después, utilidades como pares de mitades al final. */
    fun list(): List<HomeWidgetItem> = listOf(
        HomeWidgetItem(HomeWidgetType.GRIS),
        HomeWidgetItem(HomeWidgetType.ENFOQUE),
        // Widgets ricos nacen FULL (regresión cero); el usuario puede
        // convertirlos a mitades en modo edición.
        HomeWidgetItem(HomeWidgetType.PASEO),
        HomeWidgetItem(HomeWidgetType.SINREDES),
        HomeWidgetItem(HomeWidgetType.ESCUELA),
        HomeWidgetItem(HomeWidgetType.FRASE),
        HomeWidgetItem(HomeWidgetType.NOTAS, HomeWidgetSize.HALF),
        HomeWidgetItem(HomeWidgetType.TAREAS, HomeWidgetSize.HALF),
        HomeWidgetItem(HomeWidgetType.SUENO, HomeWidgetSize.HALF),
        HomeWidgetItem(HomeWidgetType.MODOS, HomeWidgetSize.HALF),
        HomeWidgetItem(HomeWidgetType.FAVORITOS)
    )
}
