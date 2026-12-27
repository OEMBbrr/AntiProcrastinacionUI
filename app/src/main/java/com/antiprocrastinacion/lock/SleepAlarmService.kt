package com.antiprocrastinacion.lock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * V34: Despertador inteligente.
 * Reproduce un sonido relajante (olas/brown noise, 60 s en bucle) que empieza muy bajo
 * (volumen 0.04) y CRECE MUY LENTAMENTE (~25 min hasta 0.9): va despertando de a poco
 * sin sobresaltos. Se apaga con el botón "Despertar" (DismissActivity) o a los 60 min.
 */
class SleepAlarmService : Service() {

    companion object {
        private const val CHANNEL_ID = "sleep_alarm_channel"
        private const val NOTIFICATION_ID = 702
        const val ACTION_STOP = "com.antiprocrastinacion.lock.SLEEP_ALARM_STOP"

        private const val START_VOLUME = 0.04f
        private const val RAMP_STEP_MS = 5_000L       // sube cada 5 s
        private const val RAMP_STEPS = 300L            // 25 min de rampa
        private const val AUTO_STOP_MS = 60 * 60_000L  // 60 min máximo
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var enhancer: LoudnessEnhancer? = null
    private var currentStep = 0L
    private var rampMaxVolume = 0.90f

    private val volumeRamp = object : Runnable {
        override fun run() {
            if (currentStep >= RAMP_STEPS) return
            currentStep++
            val vol = (START_VOLUME + (rampMaxVolume - START_VOLUME) * currentStep / RAMP_STEPS)
            player?.setVolume(vol, vol)
            mainHandler.postDelayed(this, RAMP_STEP_MS)
        }
    }

    private val autoStop = object : Runnable {
        override fun run() {
            Log.d("ZEN_SLEEP", "Alarma: fin automático tras 60 min")
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // V35: siempre pasar a foreground primero. El servicio puede arrancarse con
        // startForegroundService() (receiver/alarma) y Android obliga a llamar a
        // startForeground() en cada onStartCommand, incluso para la acción de apagado.
        startForeground(NOTIFICATION_ID, buildNotification())
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (player == null) {
            try {
                val lm = LockManager.getInstance(applicationContext)
                val sound = SleepSounds.find(lm.sleepAlarmSound)
                rampMaxVolume = lm.sleepAlarmMaxVolumePercent.coerceIn(30, 100) / 100f
                val p = MediaPlayer.create(this, sound.resId) ?: return START_STICKY
                p.isLooping = true
                p.setVolume(START_VOLUME, START_VOLUME)
                p.start()
                player = p
                currentStep = 0
                applyBoost(lm.sleepAlarmBoostPercent, p)
                mainHandler.post(volumeRamp)
                mainHandler.postDelayed(autoStop, AUTO_STOP_MS)
                Log.d("ZEN_SLEEP", "Sonido del despertador iniciado: ${sound.name} (vol máx ${lm.sleepAlarmMaxVolumePercent}%, boost ${lm.sleepAlarmBoostPercent}%)")
                showDismissWindow()
            } catch (e: Exception) {
                Log.e("ZEN_SLEEP", "No se pudo reproducir el despertador", e)
            }
        }
        return START_STICKY
    }

    /** V35: muestra la ventana de Despertar a pantalla completa y ENCIENDE la pantalla de inmediato. */
    private fun showDismissWindow() {
        runCatching {
            val dismissIntent = Intent(this, SleepAlarmDismissActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            startActivity(dismissIntent)
        }
    }

    /** V35: amplificador de audio: añade ganancia por encima del volumen máximo del dispositivo. */
    private fun applyBoost(boostPercent: Int, p: MediaPlayer) {
        try {
            val pct = boostPercent.coerceIn(0, 50)
            if (pct <= 0) return
            val gainMb = (20.0 * Math.log10(1.0 + pct / 100.0) * 100.0).toInt().coerceAtMost(1000)
            enhancer = LoudnessEnhancer(p.audioSessionId).apply {
                setTargetGain(gainMb)
                enabled = true
            }
            Log.d("ZEN_SLEEP", "Amplificador aplicado: +$pct% -> $gainMb mB")
        } catch (e: Exception) {
            Log.w("ZEN_SLEEP", "No se pudo aplicar el amplificador", e)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacks(volumeRamp)
        mainHandler.removeCallbacks(autoStop)
        try {
            player?.stop()
        } catch (_: Exception) {}
        try {
            player?.release()
        } catch (_: Exception) {}
        player = null
        try {
            enhancer?.release()
        } catch (_: Exception) {}
        enhancer = null
        // Marcar la alarma como terminada para que no vuelva a sonar
        runCatching { LockManager.getInstance(this).cancelSleepAlarm() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(CHANNEL_ID, "Despertador inteligente", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Alarma de sueño con sonido suave y progresivo"
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 300, 400, 300)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        // Pantalla de apagado a pantalla completa (despierta la pantalla)
        val dismissIntent = Intent(this, SleepAlarmDismissActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val fullScreenPi = PendingIntent.getActivity(
            this, 0, dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // V36: la vía PRINCIPAL para apagarla es la ventana de Despertar (se abre sola al
        // sonar). Se conserva el botón "Apagar" de la notificación como vía secundaria.
        val stopIntent = Intent(this, SleepAlarmService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Despertador inteligente")
            .setContentText("Despertándote suavemente…")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(fullScreenPi, true)
            .setContentIntent(fullScreenPi)
            .addAction(android.R.drawable.ic_media_pause, "Apagar", stopPi)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder.build()
    }
}
