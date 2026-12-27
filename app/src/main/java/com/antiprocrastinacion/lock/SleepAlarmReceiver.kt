package com.antiprocrastinacion.lock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** V34: dispara el Despertador inteligente arrancando el servicio de sonido en primer plano. */
class SleepAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Log.d("ZEN_SLEEP", "¡Despertador inteligente disparado!")
        try {
            val service = Intent(context, SleepAlarmService::class.java)
            context.startForegroundService(service)
        } catch (e: Exception) {
            Log.e("ZEN_SLEEP", "No se pudo iniciar el servicio de alarma", e)
        }
    }
}
