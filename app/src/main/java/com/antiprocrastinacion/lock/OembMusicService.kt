package com.antiprocrastinacion.lock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import kotlin.random.Random

data class ServerTrack(val path: String, val title: String, val folder: String, val hasLyrics: Boolean)
data class LyricLine(val ms: Long, val text: String)

/** Estado observable compartido entre OembMusicService y MusicWidgetCard (persiste al navegar o salir). */
object OembMusicState {
    var allTracks by mutableStateOf<List<ServerTrack>>(emptyList())
    var currentTrack by mutableStateOf<ServerTrack?>(null)
    var isPlaying by mutableStateOf(false)
    var shuffleOn by mutableStateOf(true)
    var onlyLyrics by mutableStateOf(false)
    var positionMs by mutableIntStateOf(0)
    var durationMs by mutableIntStateOf(0)
    var statusText by mutableStateOf("")
    var curLyric by mutableStateOf("")
    var nextLyric by mutableStateOf("")

    val activeTracks: List<ServerTrack>
        get() = if (onlyLyrics) allTracks.filter { it.hasLyrics } else allTracks
}

/**
 * Servicio en primer plano (mediaPlayback) para reproducir música de OEMB Cloud en segundo plano
 * (sigue sonando al ir a Notas, cambiar de app o bloquear la pantalla) con memoria persistente
 * de la última canción y segundo exacto.
 */
class OembMusicService : Service() {

    companion object {
        const val ACTION_INIT = "com.antiprocrastinacion.lock.MUSIC_INIT"
        const val ACTION_PLAY_PAUSE = "com.antiprocrastinacion.lock.MUSIC_PLAY_PAUSE"
        const val ACTION_NEXT = "com.antiprocrastinacion.lock.MUSIC_NEXT"
        const val ACTION_PREV = "com.antiprocrastinacion.lock.MUSIC_PREV"
        const val ACTION_TOGGLE_SHUFFLE = "com.antiprocrastinacion.lock.MUSIC_SHUFFLE"
        const val ACTION_TOGGLE_LRC = "com.antiprocrastinacion.lock.MUSIC_LRC"
        const val ACTION_SEEK = "com.antiprocrastinacion.lock.MUSIC_SEEK"
        const val ACTION_STOP = "com.antiprocrastinacion.lock.MUSIC_STOP"
        const val EXTRA_SEEK_MS = "seek_ms"

        private const val CHANNEL_ID = "ap_oemb_music"
        private const val NOTIF_ID = 264201
        private const val PREFS = "anti_procrastinacion_prefs"
        private const val KEY_LAST_PATH = "music_last_path"
        private const val KEY_LAST_POS = "music_last_pos"
        private const val KEY_SHUFFLE = "music_oemb_shuffle"
        private const val KEY_ONLY_LRC = "music_only_lrc"
        private const val KEY_HISTORY = "music_history_json"

        fun send(ctx: Context, action: String) {
            val i = Intent(ctx, OembMusicService::class.java).setAction(action)
            try {
                if (Build.VERSION.SDK_INT >= 26 && action == ACTION_PLAY_PAUSE && !OembMusicState.isPlaying) {
                    ctx.startForegroundService(i)
                } else {
                    ctx.startService(i)
                }
            } catch (_: Exception) {
                try { ctx.startService(i) } catch (_: Exception) {}
            }
        }

        fun seek(ctx: Context, ms: Int) {
            val i = Intent(ctx, OembMusicService::class.java).setAction(ACTION_SEEK).putExtra(EXTRA_SEEK_MS, ms)
            try { ctx.startService(i) } catch (_: Exception) {}
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var prefs: SharedPreferences
    private var mp: MediaPlayer? = null
    private var mediaSession: MediaSession? = null
    private var audioManager: AudioManager? = null
    private var focusReq: AudioFocusRequest? = null
    private val history = mutableListOf<String>()
    @Volatile private var lyrics: List<LyricLine> = emptyList()
    @Volatile private var lyricsPath: String = ""
    private var pendingSeekMs = 0
    private var lastSavedMs = 0L

    private val tick = object : Runnable {
        override fun run() {
            val p = mp
            if (p != null && OembMusicState.isPlaying) {
                try {
                    OembMusicState.positionMs = p.currentPosition
                    OembMusicState.durationMs = p.duration.coerceAtLeast(0)
                } catch (_: Exception) {}
                updateLyricLines()
                val now = System.currentTimeMillis()
                if (now - lastSavedMs > 2500L) {
                    savePrefs()
                    lastSavedMs = now
                }
                main.postDelayed(this, 300L)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        OembMusicState.shuffleOn = prefs.getBoolean(KEY_SHUFFLE, true)
        OembMusicState.onlyLyrics = prefs.getBoolean(KEY_ONLY_LRC, false)
        pendingSeekMs = prefs.getInt(KEY_LAST_POS, 0)
        loadHistory()
        ensureChannel()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        mediaSession = MediaSession(this, "OembMusicService").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = togglePlayPause(true)
                override fun onPause() = togglePlayPause(false)
                override fun onSkipToNext() = playNext()
                override fun onSkipToPrevious() = playPrev()
                override fun onStop() = stopPlayback()
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_INIT) {
            ACTION_INIT -> ensureCatalog(autoplay = false)
            ACTION_PLAY_PAUSE -> if (OembMusicState.allTracks.isEmpty()) ensureCatalog(autoplay = true) else togglePlayPause(null)
            ACTION_NEXT -> if (OembMusicState.allTracks.isEmpty()) ensureCatalog(autoplay = true) else playNext()
            ACTION_PREV -> if (OembMusicState.allTracks.isEmpty()) ensureCatalog(autoplay = true) else playPrev()
            ACTION_TOGGLE_SHUFFLE -> {
                OembMusicState.shuffleOn = !OembMusicState.shuffleOn
                savePrefs()
            }
            ACTION_TOGGLE_LRC -> {
                OembMusicState.onlyLyrics = !OembMusicState.onlyLyrics
                savePrefs()
                val pool = OembMusicState.activeTracks
                val cur = OembMusicState.currentTrack
                if (pool.isNotEmpty() && (cur == null || pool.none { it.path == cur.path })) {
                    val pick = if (OembMusicState.shuffleOn) pool.random(Random) else pool.first()
                    if (OembMusicState.isPlaying) {
                        playTrack(pick, recordHistory = true, startMs = 0)
                    } else {
                        releasePlayer()
                        OembMusicState.currentTrack = pick
                        OembMusicState.positionMs = 0
                        OembMusicState.durationMs = 0
                        OembMusicState.statusText = "${pool.size} canciones" + if (OembMusicState.onlyLyrics) " con letra" else " listas"
                        savePrefs()
                        fetchLyricsAsync(pick)
                    }
                }
            }
            ACTION_SEEK -> {
                val ms = intent?.getIntExtra(EXTRA_SEEK_MS, 0) ?: 0
                val p = mp
                if (p != null) {
                    try { p.seekTo(ms); OembMusicState.positionMs = ms; updateLyricLines(); savePrefs() } catch (_: Exception) {}
                } else {
                    pendingSeekMs = ms; OembMusicState.positionMs = ms; savePrefs()
                }
            }
            ACTION_STOP -> stopPlayback()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        savePrefs()
        releasePlayer()
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    private fun pickNext(excludePath: String): ServerTrack? {
        val pool = OembMusicState.activeTracks
        if (pool.isEmpty()) return null
        if (OembMusicState.shuffleOn && pool.size > 1) {
            val others = pool.filterNot { it.path == excludePath }
            return (if (others.isNotEmpty()) others else pool).random(Random)
        }
        val i = pool.indexOfFirst { it.path == excludePath }
        return pool[(i + 1) % pool.size]
    }

    private fun ensureCatalog(autoplay: Boolean) {
        if (OembMusicState.allTracks.isNotEmpty()) {
            if (autoplay && !OembMusicState.isPlaying) togglePlayPause(true)
            return
        }
        if (!SyncGuard.isNetworkAllowed(this)) {
            OembMusicState.statusText = "Solo Wi-Fi activo (sin conexión Wi-Fi)"
            return
        }
        val cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "") ?: ""
        val base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
        if (cookie.isEmpty()) {
            OembMusicState.statusText = "Inicia sesión en OEMB Cloud para cargar tu música"
            return
        }
        OembMusicState.statusText = "Cargando catálogo…"
        io.execute {
            val loaded = fetchTracks(base, cookie)
            main.post {
                OembMusicState.allTracks = loaded
                if (loaded.isEmpty()) {
                    OembMusicState.statusText = "No se encontraron canciones o sesión expirada"
                    return@post
                }
                val savedPath = prefs.getString(KEY_LAST_PATH, "") ?: ""
                val saved = loaded.firstOrNull { it.path == savedPath }
                val initial = saved ?: (if (OembMusicState.shuffleOn) loaded.random(Random) else loaded.first())
                val startMs = if (saved != null) prefs.getInt(KEY_LAST_POS, 0) else 0
                OembMusicState.currentTrack = initial
                OembMusicState.positionMs = startMs
                pendingSeekMs = startMs
                val lrcCount = loaded.count { it.hasLyrics }
                OembMusicState.statusText = "${loaded.size} canciones · $lrcCount con letra"
                savePrefs()
                fetchLyricsAsync(initial)
                if (autoplay) playTrack(initial, recordHistory = false, startMs = startMs)
            }
        }
    }

    private fun togglePlayPause(forcePlay: Boolean?) {
        val cur = OembMusicState.currentTrack ?: run {
            pickNext("")?.let { playTrack(it, recordHistory = false, startMs = pendingSeekMs) }
            return
        }
        val wantPlay = forcePlay ?: !OembMusicState.isPlaying
        if (wantPlay) {
            val p = mp
            if (p == null) {
                playTrack(cur, recordHistory = false, startMs = pendingSeekMs)
            } else if (requestFocus()) {
                p.start()
                OembMusicState.isPlaying = true
                updateForeground(true)
                main.removeCallbacks(tick)
                main.post(tick)
            }
        } else {
            mp?.let {
                try { OembMusicState.positionMs = it.currentPosition; it.pause() } catch (_: Exception) {}
            }
            OembMusicState.isPlaying = false
            savePrefs()
            updateForeground(false)
        }
    }

    private fun playNext() {
        pickNext(OembMusicState.currentTrack?.path.orEmpty())?.let {
            playTrack(it, recordHistory = true, startMs = 0)
        }
    }

    private fun playPrev() {
        val p = mp
        if (OembMusicState.positionMs > 4000 && p != null) {
            try { p.seekTo(0); OembMusicState.positionMs = 0; updateLyricLines(); return } catch (_: Exception) {}
        }
        if (history.isNotEmpty()) {
            val prevPath = history.removeAt(history.lastIndex)
            OembMusicState.allTracks.firstOrNull { it.path == prevPath }?.let {
                playTrack(it, recordHistory = false, startMs = 0)
                return
            }
        }
        val pool = OembMusicState.activeTracks
        if (pool.isEmpty()) return
        val idx = pool.indexOfFirst { it.path == OembMusicState.currentTrack?.path }.coerceAtLeast(0)
        playTrack(pool[((idx - 1) + pool.size) % pool.size], recordHistory = false, startMs = 0)
    }

    private fun playTrack(target: ServerTrack, recordHistory: Boolean, startMs: Int) {
        if (!SyncGuard.isNetworkAllowed(this)) {
            OembMusicState.statusText = "Solo Wi-Fi activo"
            return
        }
        val cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "") ?: ""
        val base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
        val changing = OembMusicState.currentTrack?.path != target.path
        if (recordHistory && OembMusicState.currentTrack != null && changing) {
            history.add(OembMusicState.currentTrack!!.path)
            while (history.size > 30) history.removeAt(0)
        }
        OembMusicState.currentTrack = target
        pendingSeekMs = startMs
        OembMusicState.positionMs = startMs
        if (changing) {
            OembMusicState.curLyric = ""
            OembMusicState.nextLyric = ""
            lyrics = emptyList()
            lyricsPath = ""
            fetchLyricsAsync(target)
        } else if (lyrics.isEmpty() && target.hasLyrics) {
            fetchLyricsAsync(target)
        }
        savePrefs()
        releasePlayer()
        if (!requestFocus()) return

        OembMusicState.statusText = "Cargando ${target.title}…"
        updateForeground(true)
        try {
            val url = "$base/api/raw?path=${URLEncoder.encode(target.path, "UTF-8")}"
            val hdr = if (cookie.isNotEmpty()) mapOf("Cookie" to cookie) else emptyMap()
            val p = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(this@OembMusicService, Uri.parse(url), hdr)
                setOnPreparedListener { ready ->
                    if (ready != mp) return@setOnPreparedListener
                    val dur = ready.duration.coerceAtLeast(0)
                    OembMusicState.durationMs = dur
                    if (pendingSeekMs in 1 until (dur - 2000).coerceAtLeast(1)) {
                        try { ready.seekTo(pendingSeekMs) } catch (_: Exception) {}
                    }
                    pendingSeekMs = 0
                    ready.start()
                    OembMusicState.isPlaying = true
                    OembMusicState.statusText = target.folder + if (target.hasLyrics) " · .lrc" else ""
                    updateForeground(true)
                    main.removeCallbacks(tick)
                    main.post(tick)
                }
                setOnErrorListener { _, _, _ ->
                    OembMusicState.isPlaying = false
                    OembMusicState.statusText = "No se pudo reproducir"
                    updateForeground(false)
                    true
                }
                setOnCompletionListener { playNext() }
            }
            mp = p
            p.prepareAsync()
        } catch (_: Exception) {
            OembMusicState.isPlaying = false
            OembMusicState.statusText = "No se pudo reproducir"
            updateForeground(false)
        }
    }

    private fun stopPlayback() {
        savePrefs()
        OembMusicState.isPlaying = false
        releasePlayer()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releasePlayer() {
        main.removeCallbacks(tick)
        mp?.let {
            try { it.stop() } catch (_: Exception) {}
            try { it.release() } catch (_: Exception) {}
        }
        mp = null
    }

    private fun requestFocus(): Boolean {
        val am = audioManager ?: return true
        val req = focusReq ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    if (OembMusicState.isPlaying) togglePlayPause(false)
                }
            }.build().also { focusReq = it }
        return am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun updateForeground(playing: Boolean) {
        val t = OembMusicState.currentTrack
        val title = t?.title ?: "OEMB Cloud"
        val sub = if (t != null) t.folder + if (t.hasLyrics) " · .lrc" else "" else "Música"
        mediaSession?.let { ms ->
            ms.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, sub)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, OembMusicState.durationMs.toLong())
                    .build()
            )
            ms.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(
                        PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP
                    )
                    .setState(
                        if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                        OembMusicState.positionMs.toLong(),
                        1f
                    )
                    .build()
            )
        }
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.app_logo)
            .setContentTitle(title)
            .setContentText(OembMusicState.curLyric.ifBlank { sub })
            .setContentIntent(openApp)
            .setOngoing(playing)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(mediaSession?.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .addAction(Notification.Action.Builder(null, "Ant", svcPi(ACTION_PREV, 1)).build())
            .addAction(Notification.Action.Builder(null, if (playing) "Pausa" else "Play", svcPi(ACTION_PLAY_PAUSE, 2)).build())
            .addAction(Notification.Action.Builder(null, "Sig", svcPi(ACTION_NEXT, 3)).build())
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (_: Exception) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.notify(NOTIF_ID, notif)
        }
    }

    private fun svcPi(act: String, req: Int): PendingIntent = PendingIntent.getService(
        this, req,
        Intent(this, OembMusicService::class.java).setAction(act),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val ch = NotificationChannel(CHANNEL_ID, "Música OEMB Cloud", NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun fetchLyricsAsync(t: ServerTrack) {
        if (!t.hasLyrics) { lyrics = emptyList(); lyricsPath = ""; return }
        val cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "") ?: ""
        val base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
        io.execute {
            val parsed = fetchLyrics(base, cookie, t.path)
            main.post {
                if (OembMusicState.currentTrack?.path == t.path) {
                    lyrics = parsed
                    lyricsPath = t.path
                    updateLyricLines()
                }
            }
        }
    }

    private fun updateLyricLines() {
        val list = lyrics
        if (list.isEmpty() || OembMusicState.currentTrack?.path != lyricsPath) {
            OembMusicState.curLyric = ""; OembMusicState.nextLyric = ""; return
        }
        val pos = OembMusicState.positionMs
        val timed = list.filter { it.ms >= 0 }
        if (timed.isNotEmpty()) {
            val i = timed.indexOfLast { it.ms <= pos }.coerceAtLeast(0)
            OembMusicState.curLyric = timed[i].text
            OembMusicState.nextLyric = timed.getOrNull(i + 1)?.text ?: ""
        } else {
            OembMusicState.curLyric = list.firstOrNull()?.text ?: ""
            OembMusicState.nextLyric = list.getOrNull(1)?.text ?: ""
        }
    }

    private fun savePrefs() {
        val ha = JSONArray().apply { history.takeLast(30).forEach { put(it) } }
        prefs.edit()
            .putString(KEY_LAST_PATH, OembMusicState.currentTrack?.path ?: "")
            .putInt(KEY_LAST_POS, OembMusicState.positionMs)
            .putBoolean(KEY_SHUFFLE, OembMusicState.shuffleOn)
            .putBoolean(KEY_ONLY_LRC, OembMusicState.onlyLyrics)
            .putString(KEY_HISTORY, ha.toString())
            .apply()
    }

    private fun loadHistory() {
        history.clear()
        try {
            val arr = JSONArray(prefs.getString(KEY_HISTORY, "[]") ?: "[]")
            for (i in 0 until arr.length()) history.add(arr.optString(i))
        } catch (_: Exception) {}
    }

    private fun fetchTracks(base: String, cookie: String): List<ServerTrack> = try {
        val conn = (URL("$base/api/music").openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000; readTimeout = 8000
            setRequestProperty("Cookie", cookie)
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        val arr = JSONObject(body).optJSONArray("tracks") ?: return emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            ServerTrack(o.optString("path"), o.optString("title"), o.optString("folder"), o.optBoolean("hasLyrics"))
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun fetchLyrics(base: String, cookie: String, trackPath: String): List<LyricLine> = try {
        val enc = URLEncoder.encode(trackPath, "UTF-8")
        val conn = (URL("$base/api/music/lyrics?path=$enc").openConnection() as HttpURLConnection).apply {
            connectTimeout = 4000; readTimeout = 6000
            setRequestProperty("Cookie", cookie)
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        val arr = JSONObject(body).optJSONArray("lines") ?: return emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            LyricLine(o.optLong("ms", -1L), o.optString("text"))
        }.filter { it.text.isNotBlank() }
    } catch (_: Exception) {
        emptyList()
    }
}
