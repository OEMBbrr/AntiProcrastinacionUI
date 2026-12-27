package com.antiprocrastinacion.lock.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect

@Composable
fun AntiProcrastinacionTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    // Propagar el modo oscuro al estado global para que todas las pantallas
    // lean los colores correctos (CreamBackground, ZenWhite, etc.)
    SideEffect {
        ZenTheme.isDark = darkTheme
    }

    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = DarkPrimario,
            secondary = DarkSecundario,
            tertiary = DarkTerciario,
            background = DarkCreamBackground,
            surface = DarkZenWhite,
            onPrimary = DarkZenWhite,
            onSecondary = DarkZenWhite,
            onBackground = DarkZenCharcoal,
            onSurface = DarkZenCharcoal
        )
    } else {
        lightColorScheme(
            primary = LightPrimario,
            secondary = LightSecundario,
            tertiary = LightTerciario,
            background = LightCreamBackground,
            surface = LightZenWhite,
            onPrimary = LightZenWhite,
            onSecondary = LightZenWhite,
            onBackground = LightZenCharcoal,
            onSurface = LightZenCharcoal
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
