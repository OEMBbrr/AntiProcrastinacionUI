package com.antiprocrastinacion.lock.ui.launcher

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.antiprocrastinacion.lock.ui.theme.*
import org.json.JSONObject

/**
 * Soporte nativo de widgets externos (ej. Duolingo) usando AppWidgetHost oficial de Android.
 * Guarda los IDs y sus tamaños (4x1, 4x2, 2x2, 2x1) para mantenerlos entre reinicios.
 */
object ExternalWidgetsStore {
    const val HOST_ID = 1042
    private const val PREFS = "anti_procrastinacion_prefs"
    private const val KEY_IDS = "external_widget_ids"
    private const val KEY_SIZES = "external_widget_sizes"

    val SIZE_CYCLE = listOf("4x1", "4x2", "4x3", "2x2", "2x1")

    @Volatile
    private var host: AppWidgetHost? = null

    fun getHost(ctx: Context): AppWidgetHost {
        val existing = host
        if (existing != null) return existing
        val created = AppWidgetHost(ctx.applicationContext, HOST_ID)
        host = created
        return created
    }

    fun loadIds(ctx: Context): List<Int> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_IDS, "") ?: ""
        return raw.split(",").mapNotNull { it.trim().toIntOrNull() }
    }

    fun saveIds(ctx: Context, ids: List<Int>) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_IDS, ids.joinToString(",")).apply()
    }

    fun loadSizes(ctx: Context): Map<Int, String> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SIZES, "{}") ?: "{}"
        return try {
            val o = JSONObject(raw)
            val out = mutableMapOf<Int, String>()
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                val id = k.toIntOrNull() ?: continue
                val v = o.optString(k, "4x1")
                out[id] = if (v in SIZE_CYCLE) v else "4x1"
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun saveSizes(ctx: Context, sizes: Map<Int, String>) {
        val o = JSONObject()
        sizes.forEach { (id, sz) -> o.put(id.toString(), sz) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_SIZES, o.toString()).apply()
    }
}

private fun isHalfWidth(sizeKey: String): Boolean = sizeKey.startsWith("2x")

private fun heightForSize(sizeKey: String, minHeightDp: Int): Int = when (sizeKey) {
    "2x2" -> 168
    "4x3" -> 286
    "4x2" -> 210
    "2x1" -> 96
    else -> minHeightDp.coerceIn(72, 160)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ExternalWidgetsSection(isEditing: Boolean, onEnterEdit: () -> Unit = {}) {
    val context = LocalContext.current
    val appWidgetManager = remember { AppWidgetManager.getInstance(context) }
    val host = remember { ExternalWidgetsStore.getHost(context) }
    var widgetIds by remember { mutableStateOf(ExternalWidgetsStore.loadIds(context)) }
    var widgetSizes by remember { mutableStateOf(ExternalWidgetsStore.loadSizes(context)) }
    var pendingId by remember { mutableStateOf(-1) }

    DisposableEffect(host) {
        try { host.startListening() } catch (_: Exception) {}
        onDispose { try { host.stopListening() } catch (_: Exception) {} }
    }

    val configureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val id = pendingId
        pendingId = -1
        if (id >= 0) {
            if (res.resultCode == Activity.RESULT_OK) {
                val next = (widgetIds + id).distinct()
                widgetIds = next
                ExternalWidgetsStore.saveIds(context, next)
            } else {
                try { host.deleteAppWidgetId(id) } catch (_: Exception) {}
            }
        }
    }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val id = pendingId
        if (id < 0) return@rememberLauncherForActivityResult
        if (res.resultCode == Activity.RESULT_OK) {
            val info = appWidgetManager.getAppWidgetInfo(id)
            if (info?.configure != null) {
                val cfg = Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).apply {
                    component = info.configure
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                }
                configureLauncher.launch(cfg)
            } else {
                pendingId = -1
                val next = (widgetIds + id).distinct()
                widgetIds = next
                ExternalWidgetsStore.saveIds(context, next)
            }
        } else {
            pendingId = -1
            try { host.deleteAppWidgetId(id) } catch (_: Exception) {}
        }
    }

    val openPicker: () -> Unit = {
        val newId = host.allocateAppWidgetId()
        pendingId = newId
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_PICK).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, newId)
            putParcelableArrayListExtra(AppWidgetManager.EXTRA_CUSTOM_INFO, arrayListOf())
            putParcelableArrayListExtra(AppWidgetManager.EXTRA_CUSTOM_EXTRAS, arrayListOf())
        }
        pickLauncher.launch(intent)
    }

    fun cycleSize(wid: Int) {
        val cur = widgetSizes[wid] ?: "4x1"
        val nextSz = ExternalWidgetsStore.SIZE_CYCLE[(ExternalWidgetsStore.SIZE_CYCLE.indexOf(cur) + 1) % ExternalWidgetsStore.SIZE_CYCLE.size]
        val nextMap = widgetSizes.toMutableMap().apply { put(wid, nextSz) }
        widgetSizes = nextMap
        ExternalWidgetsStore.saveSizes(context, nextMap)
    }

    fun removeWidget(wid: Int) {
        try { host.deleteAppWidgetId(wid) } catch (_: Exception) {}
        val next = widgetIds.filterNot { it == wid }
        widgetIds = next
        ExternalWidgetsStore.saveIds(context, next)
        val nextMap = widgetSizes.toMutableMap().apply { remove(wid) }
        widgetSizes = nextMap
        ExternalWidgetsStore.saveSizes(context, nextMap)
    }

    // Agrupa widgets de media anchura (2x2 / 2x1) en pares lado a lado
    val rows = remember(widgetIds, widgetSizes) {
        val packed = mutableListOf<List<Int>>()
        var i = 0
        while (i < widgetIds.size) {
            val wid = widgetIds[i]
            val sz = widgetSizes[wid] ?: "4x1"
            if (isHalfWidth(sz) && i + 1 < widgetIds.size && isHalfWidth(widgetSizes[widgetIds[i + 1]] ?: "4x1")) {
                packed.add(listOf(wid, widgetIds[i + 1]))
                i += 2
            } else {
                packed.add(listOf(wid))
                i += 1
            }
        }
        packed
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val fullWidthDp = maxWidth.value.toInt().coerceAtLeast(240)
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            rows.forEach { rowIds ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowIds.forEach { wid ->
                        val info = remember(wid) { appWidgetManager.getAppWidgetInfo(wid) }
                        if (info != null) {
                            val sz = widgetSizes[wid] ?: "4x1"
                            val half = isHalfWidth(sz)
                            val minHDp = (info.minHeight / context.resources.displayMetrics.density).toInt()
                            val hDp = heightForSize(sz, minHDp)
                            val wDp = if (half) (fullWidthDp - 10) / 2 else fullWidthDp
                            Box(
                                modifier = Modifier
                                    .then(if (half && rowIds.size == 2) Modifier.weight(1f) else if (half) Modifier.width(wDp.dp) else Modifier.fillMaxWidth())
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(ZenWhite)
                                    .border(1.dp, ZenBorderLight, RoundedCornerShape(18.dp))
                                    .padding(6.dp)
                            ) {
                                AndroidView(
                                    modifier = Modifier.fillMaxWidth().height(hDp.dp),
                                    factory = { ctx ->
                                        host.createView(ctx, wid, info).apply {
                                            setAppWidget(wid, info)
                                        }
                                    },
                                    update = { view ->
                                        if (view is AppWidgetHostView) {
                                            val innerW = (wDp - 12).coerceAtLeast(80)
                                            try {
                                                view.updateAppWidgetSize(null, innerW, hDp, innerW, hDp)
                                            } catch (_: Exception) {}
                                        }
                                    }
                                )
                                // Chip discreto: toque cambia tamaño, pulsación larga activa edición/borrado
                                Text(
                                    text = sz.replace('x', '×'),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ZenSage,
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(ZenBgSoft.copy(alpha = 0.88f))
                                        .border(0.5.dp, ZenBorderLight, RoundedCornerShape(999.dp))
                                        .combinedClickable(
                                            onClick = { cycleSize(wid) },
                                            onLongClick = onEnterEdit
                                        )
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                                if (isEditing) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(ZenCoral)
                                            .clickable { removeWidget(wid) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Quitar widget", tint = ZenWhite, modifier = Modifier.size(16.dp))
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(22.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(ZenBgSoft.copy(alpha = 0.72f))
                                            .combinedClickable(onClick = onEnterEdit, onLongClick = onEnterEdit),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.MoreHoriz, contentDescription = "Editar o quitar widget", tint = ZenSage, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Botón compacto para añadir widgets externos (Duolingo, etc.)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(ZenBgSoft)
                    .border(1.dp, ZenBorderLight, RoundedCornerShape(14.dp))
                    .clickable(onClick = openPicker)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Widgets, contentDescription = null, tint = ZenOlive, modifier = Modifier.size(18.dp))
                Text(
                    text = "Importar widget externo (ej. Duolingo)",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = ZenCharcoal,
                    modifier = Modifier.weight(1f)
                )
                Icon(Icons.Default.Add, contentDescription = null, tint = ZenOlive, modifier = Modifier.size(18.dp))
            }
        }
    }
}
