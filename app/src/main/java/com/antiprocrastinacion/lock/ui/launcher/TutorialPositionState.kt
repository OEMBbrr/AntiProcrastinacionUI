package com.antiprocrastinacion.lock.ui.launcher

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect

object TutorialPositionState {
    val positions = mutableStateMapOf<String, Rect>()
    var scrollY by mutableStateOf(0f)
    var scrollState: ScrollState? = null
    var maxScrollY by mutableStateOf(0f)

    fun put(key: String, rect: Rect) {
        positions[key] = rect
    }

    fun getScreenRect(key: String): Rect? {
        val local = positions[key] ?: return null
        return Rect(
            left = local.left,
            top = local.top - scrollY,
            right = local.right,
            bottom = local.bottom - scrollY
        )
    }

    fun clear() {
        positions.clear()
        scrollY = 0f
        scrollState = null
        maxScrollY = 0f
    }
}
