package com.antiprocrastinacion.lock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** V47: dispara la frontera tarea/descanso del plan aunque el loop del
 *  vigilante esté dormido por Doze/HiOS. Aplica el modo del segmento,
 *  marca checks vencidos y suena el tono de transición. */
class PhaseAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Log.d("ZEN_PLAN", "V47: alarma de frontera disparada")
        try {
            LockManager.getInstance(context.applicationContext).onPhaseBoundary()
        } catch (e: Exception) {
            Log.e("ZEN_PLAN", "Error procesando frontera de fase", e)
        }
    }
}
