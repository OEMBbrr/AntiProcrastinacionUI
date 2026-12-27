package com.antiprocrastinacion.lock.ui.launcher

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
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

/**
 * Soporte nativo de widgets externos (ej. Duolingo) usando AppWidgetHost oficial de Android.
 * Guarda los IDs vinculados en SharedPreferences para mantenerlos entre reinicios.
 */
object ExternalWidgetsStore {
    const val HOST_ID = 1042
    private const val PREFS = "anti_procrastinacion_prefs"
    private const val KEY_IDS = "external_widget_ids"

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
}

@Composable
fun ExternalWidgetsSection(isEditing: Boolean) {
    val context = LocalContext.current
    val appWidgetManager = remember { AppWidgetManager.getInstance(context) }
    val host = remember { ExternalWidgetsStore.getHost(context) }
    var widgetIds by remember { mutableStateOf(ExternalWidgetsStore.loadIds(context)) }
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

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        widgetIds.forEach { wid ->
            val info = remember(wid) { appWidgetManager.getAppWidgetInfo(wid) }
            if (info != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(ZenWhite)
                        .border(1.dp, ZenBorderLight, RoundedCornerShape(18.dp))
                        .padding(6.dp)
                ) {
                    val hDp = (info.minHeight / context.resources.displayMetrics.density).toInt().coerceIn(72, 260)
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(hDp.dp),
                        factory = { ctx ->
                            host.createView(ctx, wid, info).apply {
                                setAppWidget(wid, info)
                            }
                        }
                    )
                    if (isEditing) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(28.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(ZenCoral)
                                .clickable {
                                    try { host.deleteAppWidgetId(wid) } catch (_: Exception) {}
                                    val next = widgetIds.filterNot { it == wid }
                                    widgetIds = next
                                    ExternalWidgetsStore.saveIds(context, next)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Quitar widget", tint = ZenWhite, modifier = Modifier.size(16.dp))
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
