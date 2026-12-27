package com.antiprocrastinacion.lock.ui.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.SyncGuard
import com.antiprocrastinacion.lock.ZenNotificationListenerService
import com.antiprocrastinacion.lock.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.random.Random

private data class ServerTrack(val path: String, val title: String, val folder: String, val hasLyrics: Boolean)
private data class LyricLine(val ms: Long, val text: String)

/**
 * Widget dual de música ("Lienzo Zen"):
 * - Local: controla Lark Player u otro reproductor activo vía MediaSessionManager.
 * - Servidor (OEMB Cloud): reproducción aleatoria por defecto, filtro de letras .lrc y Solo Wi-Fi.
 */
@Composable
fun MusicWidgetCard() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("anti_procrastinacion_prefs", Context.MODE_PRIVATE) }
    var mode by remember { mutableStateOf("local") } // local | oemb

    // Estado Local (Lark Player / MediaSession)
    var activeCtrl by remember { mutableStateOf<MediaController?>(null) }
    var localTitle by remember { mutableStateOf("Sin reproducción activa") }
    var localArtist by remember { mutableStateOf("Abre Lark Player u otra app de música") }
    var localPlaying by remember { mutableStateOf(false) }
    var localHint by remember { mutableStateOf("") }
    var listenerMissing by remember { mutableStateOf(false) }

    // Estado Servidor (OEMB Cloud + aleatorio + .lrc)
    var allTracks by remember { mutableStateOf<List<ServerTrack>>(emptyList()) }
    var onlyLyrics by remember { mutableStateOf(false) }
    var shuffleOn by remember { mutableStateOf(prefs.getBoolean("music_oemb_shuffle", true)) }
    val activeTracks = remember(allTracks, onlyLyrics) {
        if (onlyLyrics) allTracks.filter { it.hasLyrics } else allTracks
    }
    var trackPath by remember { mutableStateOf("") }
    var historyPaths by remember { mutableStateOf<List<String>>(emptyList()) }
    var srvStatus by remember { mutableStateOf("") }
    var srvPlaying by remember { mutableStateOf(false) }
    var lyrics by remember { mutableStateOf<List<LyricLine>>(emptyList()) }
    var curLyric by remember { mutableStateOf("") }
    var nextLyric by remember { mutableStateOf("") }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    val curTrack = remember(activeTracks, trackPath, allTracks) {
        activeTracks.firstOrNull { it.path == trackPath }
            ?: allTracks.firstOrNull { it.path == trackPath }
            ?: activeTracks.firstOrNull()
    }

    DisposableEffect(Unit) {
        onDispose {
            try { mediaPlayer?.stop(); mediaPlayer?.release() } catch (_: Exception) {}
            mediaPlayer = null
        }
    }

    // Monitor MediaSession local (Lark Player) cada 1.2 s mientras está en modo local
    LaunchedEffect(mode) {
        if (mode != "local") return@LaunchedEffect
        val cn = ComponentName(context, ZenNotificationListenerService::class.java)
        val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        while (true) {
            try {
                val sessions = msm?.getActiveSessions(cn).orEmpty()
                listenerMissing = false
                val picked = sessions.firstOrNull {
                    it.packageName.contains("lark", true) || it.playbackState?.state == PlaybackState.STATE_PLAYING
                } ?: sessions.firstOrNull()
                activeCtrl = picked
                if (picked != null) {
                    val md = picked.metadata
                    localTitle = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: picked.packageName.substringAfterLast('.')
                    localArtist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "Reproductor local"
                    localPlaying = picked.playbackState?.state == PlaybackState.STATE_PLAYING
                } else {
                    localTitle = "Sin reproducción activa"
                    localArtist = "Abre Lark Player u otra app de música"
                    localPlaying = false
                }
            } catch (_: SecurityException) {
                listenerMissing = true
                activeCtrl = null
            } catch (_: Exception) {}
            delay(1200)
        }
    }

    // Cargar catálogo OEMB Cloud al cambiar a la pestaña OEMB (selecciona una aleatoria al iniciar)
    LaunchedEffect(mode) {
        if (mode != "oemb" || allTracks.isNotEmpty()) return@LaunchedEffect
        if (!SyncGuard.isNetworkAllowed(context)) {
            srvStatus = "Solo Wi-Fi activo (sin conexión Wi-Fi)"
            return@LaunchedEffect
        }
        val cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "") ?: ""
        val base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
        if (cookie.isEmpty()) {
            srvStatus = "Inicia sesión en OEMB Cloud para cargar tu música"
            return@LaunchedEffect
        }
        srvStatus = "Cargando catálogo…"
        val loaded = withContext(Dispatchers.IO) { fetchServerTracks(base, cookie) }
        allTracks = loaded
        if (loaded.isEmpty()) {
            srvStatus = "No se encontraron canciones o sesión expirada"
        } else {
            val pick = if (shuffleOn) loaded.random(Random) else loaded.first()
            trackPath = pick.path
            val lrcCount = loaded.count { it.hasLyrics }
            srvStatus = "${loaded.size} canciones · $lrcCount con letra"
        }
    }

    // Cargar letras .lrc en Dispatchers.IO cuando cambia la canción activa
    LaunchedEffect(curTrack?.path, curTrack?.hasLyrics) {
        val t = curTrack
        lyrics = emptyList()
        curLyric = ""
        nextLyric = ""
        if (t == null || !t.hasLyrics) return@LaunchedEffect
        if (!SyncGuard.isNetworkAllowed(context)) return@LaunchedEffect
        val cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "") ?: ""
        val base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
        val parsed = withContext(Dispatchers.IO) { fetchServerLyrics(base, cookie, t.path) }
        lyrics = parsed
    }

    // Actualizar línea de letra sincronizada .lrc cada 300 ms
    LaunchedEffect(srvPlaying, lyrics, mediaPlayer) {
        while (srvPlaying && mediaPlayer != null && lyrics.isNotEmpty()) {
            val pos = try { mediaPlayer?.currentPosition ?: 0 } catch (_: Exception) { 0 }
            val timed = lyrics.filter { it.ms >= 0 }
            if (timed.isNotEmpty()) {
                val i = timed.indexOfLast { it.ms <= pos }.coerceAtLeast(0)
                curLyric = timed[i].text
                nextLyric = timed.getOrNull(i + 1)?.text ?: ""
            } else {
                curLyric = lyrics.firstOrNull()?.text ?: ""
                nextLyric = lyrics.getOrNull(1)?.text ?: ""
            }
            delay(300)
        }
    }

    fun pickNextTrack(curPath: String): ServerTrack? {
        if (activeTracks.isEmpty()) return null
        if (shuffleOn && activeTracks.size > 1) {
            val pool = activeTracks.filterNot { it.path == curPath }
            return if (pool.isNotEmpty()) pool.random(Random) else activeTracks.random(Random)
        }
        val i = activeTracks.indexOfFirst { it.path == curPath }
        return activeTracks[(i + 1) % activeTracks.size]
    }

    fun playServerTrack(target: ServerTrack, recordHistory: Boolean = true) {
        val cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "") ?: ""
        val base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
        if (!SyncGuard.isNetworkAllowed(context)) { srvStatus = "Solo Wi-Fi activo"; return }
        val changingTrack = trackPath != target.path
        if (recordHistory && trackPath.isNotEmpty() && changingTrack) {
            historyPaths = (historyPaths + trackPath).takeLast(30)
        }
        trackPath = target.path
        if (changingTrack) {
            curLyric = ""; nextLyric = ""; lyrics = emptyList()
        }
        try { mediaPlayer?.stop(); mediaPlayer?.release() } catch (_: Exception) {}
        val mp = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
        }
        mediaPlayer = mp
        srvStatus = "Cargando ${target.title}…"
        try {
            val url = "$base/api/raw?path=${URLEncoder.encode(target.path, "UTF-8")}"
            val hdr = if (cookie.isNotEmpty()) mapOf("Cookie" to cookie) else emptyMap()
            mp.setDataSource(context, android.net.Uri.parse(url), hdr)
            mp.setOnPreparedListener {
                it.start()
                srvPlaying = true
                srvStatus = target.folder + if (target.hasLyrics) " · .lrc" else ""
            }
            mp.setOnErrorListener { _, _, _ ->
                srvPlaying = false
                srvStatus = "No se pudo reproducir"
                true
            }
            mp.setOnCompletionListener {
                pickNextTrack(target.path)?.let { playServerTrack(it) }
            }
            mp.prepareAsync()
        } catch (_: Exception) {
            srvStatus = "No se pudo reproducir"
            srvPlaying = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(ZenWhite)
            .border(1.dp, ZenBorderLight, RoundedCornerShape(20.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Default.MusicNote, contentDescription = null, tint = ZenOlive, modifier = Modifier.size(18.dp))
            Text("Música", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal, modifier = Modifier.weight(1f))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(ZenBgSoft)
                    .padding(2.dp)
            ) {
                listOf("local" to "Local", "oemb" to "OEMB").forEach { (k, lbl) ->
                    val act = mode == k
                    Text(
                        text = lbl,
                        fontSize = 11.sp,
                        fontWeight = if (act) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (act) ZenCharcoal else ZenSage,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (act) ZenWhite else Color.Transparent)
                            .clickable { mode = k; localHint = "" }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        if (mode == "local") {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(localTitle, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        listenerMissing -> "Activa Acceso a notificaciones para controlar Lark Player"
                        localHint.isNotBlank() -> localHint
                        else -> localArtist
                    },
                    fontSize = 12.sp,
                    color = ZenSage,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (listenerMissing) Modifier.clickable {
                        try { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: Exception) {}
                    } else Modifier
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                MusicCtrlBtn(Icons.Default.Shuffle, "Aleatorio local") {
                    localHint = "Activa el modo aleatorio dentro de Lark Player"
                }
                Spacer(Modifier.width(10.dp))
                MusicCtrlBtn(Icons.Default.SkipPrevious, "Anterior") { activeCtrl?.transportControls?.skipToPrevious() }
                Spacer(Modifier.width(12.dp))
                MusicCtrlBtn(if (localPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Reproducir o pausar", primary = true) {
                    val tc = activeCtrl?.transportControls ?: return@MusicCtrlBtn
                    if (localPlaying) tc.pause() else tc.play()
                }
                Spacer(Modifier.width(12.dp))
                MusicCtrlBtn(Icons.Default.SkipNext, "Siguiente") { activeCtrl?.transportControls?.skipToNext() }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MusicPill("Aleatorio", shuffleOn, onClick = {
                        shuffleOn = !shuffleOn
                        prefs.edit().putBoolean("music_oemb_shuffle", shuffleOn).apply()
                    })
                    MusicPill("Letras (.lrc)", onlyLyrics, onClick = {
                        onlyLyrics = !onlyLyrics
                        val nextPool = if (onlyLyrics) allTracks.filter { it.hasLyrics } else allTracks
                        if (nextPool.isNotEmpty() && nextPool.none { it.path == trackPath }) {
                            val pick = if (shuffleOn) nextPool.random(Random) else nextPool.first()
                            if (srvPlaying) {
                                playServerTrack(pick)
                            } else {
                                try { mediaPlayer?.stop(); mediaPlayer?.release() } catch (_: Exception) {}
                                mediaPlayer = null
                                trackPath = pick.path
                                srvStatus = "${nextPool.size} canciones" + if (onlyLyrics) " con letra" else " listas"
                            }
                        }
                    })
                }
                Text(curTrack?.title ?: "OEMB Cloud", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(srvStatus.ifBlank { "Tu biblioteca en casa / Tailscale" }, fontSize = 11.5.sp, color = ZenSage, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (curLyric.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(curLyric, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = ZenOlive, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (nextLyric.isNotBlank()) {
                        Text(nextLyric, fontSize = 11.5.sp, color = ZenSage, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                MusicCtrlBtn(Icons.Default.Shuffle, "Aleatorio", active = shuffleOn) {
                    shuffleOn = !shuffleOn
                    prefs.edit().putBoolean("music_oemb_shuffle", shuffleOn).apply()
                }
                Spacer(Modifier.width(10.dp))
                MusicCtrlBtn(Icons.Default.SkipPrevious, "Anterior") {
                    val prevPath = historyPaths.lastOrNull()
                    if (prevPath != null) {
                        val prevTrack = allTracks.firstOrNull { it.path == prevPath }
                        historyPaths = historyPaths.dropLast(1)
                        if (prevTrack != null) { playServerTrack(prevTrack, recordHistory = false); return@MusicCtrlBtn }
                    }
                    val idx = activeTracks.indexOfFirst { it.path == trackPath }
                    if (activeTracks.isNotEmpty()) {
                        playServerTrack(activeTracks[((idx - 1) + activeTracks.size) % activeTracks.size], recordHistory = false)
                    }
                }
                Spacer(Modifier.width(12.dp))
                MusicCtrlBtn(if (srvPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Reproducir o pausar", primary = true) {
                    val mp = mediaPlayer
                    if (mp == null) {
                        val start = curTrack ?: pickNextTrack("")
                        if (start != null) playServerTrack(start, recordHistory = false)
                    } else if (srvPlaying) { mp.pause(); srvPlaying = false }
                    else { mp.start(); srvPlaying = true }
                }
                Spacer(Modifier.width(12.dp))
                MusicCtrlBtn(Icons.Default.SkipNext, "Siguiente") {
                    pickNextTrack(curTrack?.path.orEmpty())?.let { playServerTrack(it) }
                }
            }
        }
    }
}

@Composable
private fun MusicPill(label: String, active: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        fontSize = 10.5.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        color = if (active) ZenWhite else ZenSage,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) ZenOlive else ZenBgSoft)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 3.dp)
    )
}

@Composable
private fun MusicCtrlBtn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    primary: Boolean = false,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(if (primary) 42.dp else 36.dp)
            .clip(CircleShape)
            .background(
                when {
                    primary -> ZenOlive
                    active -> ZenOlive.copy(alpha = 0.22f)
                    else -> ZenBgSoft
                }
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = desc,
            tint = when {
                primary -> ZenWhite
                active -> ZenOlive
                else -> ZenCharcoal
            },
            modifier = Modifier.size(if (primary) 22.dp else 18.dp)
        )
    }
}

private fun fetchServerTracks(base: String, cookie: String): List<ServerTrack> {
    return try {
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
}

private fun fetchServerLyrics(base: String, cookie: String, trackPath: String): List<LyricLine> {
    return try {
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
