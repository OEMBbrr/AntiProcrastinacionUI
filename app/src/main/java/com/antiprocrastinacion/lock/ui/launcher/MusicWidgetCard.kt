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

private data class ServerTrack(val path: String, val title: String, val folder: String, val hasLyrics: Boolean)
private data class LyricLine(val ms: Long, val text: String)

/**
 * Widget dual de música ("Lienzo Zen"):
 * - Local: controla Lark Player u otro reproductor activo vía MediaSessionManager.
 * - Servidor (OEMB Cloud): reproduce canciones del PC (Solo Wi-Fi por defecto) con letras .lrc sincronizadas.
 */
@Composable
fun MusicWidgetCard() {
    val context = LocalContext.current
    var mode by remember { mutableStateOf("local") } // local | oemb

    // Estado Local (Lark Player / MediaSession)
    var activeCtrl by remember { mutableStateOf<MediaController?>(null) }
    var localTitle by remember { mutableStateOf("Sin reproducción activa") }
    var localArtist by remember { mutableStateOf("Abre Lark Player u otra app de música") }
    var localPlaying by remember { mutableStateOf(false) }
    var listenerMissing by remember { mutableStateOf(false) }

    // Estado Servidor (OEMB Cloud + .lrc)
    var tracks by remember { mutableStateOf<List<ServerTrack>>(emptyList()) }
    var trackIdx by remember { mutableIntStateOf(0) }
    var srvStatus by remember { mutableStateOf("") }
    var srvPlaying by remember { mutableStateOf(false) }
    var lyrics by remember { mutableStateOf<List<LyricLine>>(emptyList()) }
    var curLyric by remember { mutableStateOf("") }
    var nextLyric by remember { mutableStateOf("") }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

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

    // Cargar catálogo OEMB Cloud al cambiar a la pestaña OEMB
    LaunchedEffect(mode) {
        if (mode != "oemb" || tracks.isNotEmpty()) return@LaunchedEffect
        if (!SyncGuard.isNetworkAllowed(context)) {
            srvStatus = "Solo Wi-Fi activo (sin conexión Wi-Fi)"
            return@LaunchedEffect
        }
        val prefs = context.getSharedPreferences("anti_procrastinacion_prefs", Context.MODE_PRIVATE)
        val cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "") ?: ""
        val base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
        if (cookie.isEmpty()) {
            srvStatus = "Inicia sesión en OEMB Cloud para cargar tu música"
            return@LaunchedEffect
        }
        srvStatus = "Cargando catálogo…"
        val loaded = withContext(Dispatchers.IO) { fetchServerTracks(base, cookie) }
        tracks = loaded
        srvStatus = if (loaded.isEmpty()) "No se encontraron canciones o sesión expirada" else "${loaded.size} canciones listas"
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

    fun playServerTrack(idx: Int) {
        if (tracks.isEmpty()) return
        val prefs = context.getSharedPreferences("anti_procrastinacion_prefs", Context.MODE_PRIVATE)
        val cookie = prefs.getString(SyncGuard.KEY_OEMB_COOKIE, "") ?: ""
        val base = prefs.getString(SyncGuard.KEY_OEMB_URL, "http://192.168.1.14:8080") ?: "http://192.168.1.14:8080"
        if (!SyncGuard.isNetworkAllowed(context)) { srvStatus = "Solo Wi-Fi activo"; return }
        val safeIdx = ((idx % tracks.size) + tracks.size) % tracks.size
        trackIdx = safeIdx
        val t = tracks[safeIdx]
        curLyric = ""; nextLyric = ""; lyrics = emptyList()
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
        srvStatus = "Cargando ${t.title}…"
        try {
            val url = "$base/api/raw?path=${URLEncoder.encode(t.path, "UTF-8")}"
            val hdr = if (cookie.isNotEmpty()) mapOf("Cookie" to cookie) else emptyMap()
            mp.setDataSource(context, android.net.Uri.parse(url), hdr)
            mp.setOnPreparedListener { it.start(); srvPlaying = true; srvStatus = t.folder }
            mp.setOnCompletionListener { playServerTrack(trackIdx + 1) }
            mp.prepareAsync()
        } catch (_: Exception) {
            srvStatus = "No se pudo reproducir"
            srvPlaying = false
        }
        if (t.hasLyrics) {
            Thread {
                val parsed = fetchServerLyrics(base, cookie, t.path)
                lyrics = parsed
            }.start()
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
                            .clickable { mode = k }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        if (mode == "local") {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(localTitle, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (listenerMissing) "Activa Acceso a notificaciones para controlar Lark Player" else localArtist,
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
                MusicCtrlBtn(Icons.Default.SkipPrevious, "Anterior") { activeCtrl?.transportControls?.skipToPrevious() }
                Spacer(Modifier.width(14.dp))
                MusicCtrlBtn(if (localPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Reproducir o pausar", primary = true) {
                    val tc = activeCtrl?.transportControls ?: return@MusicCtrlBtn
                    if (localPlaying) tc.pause() else tc.play()
                }
                Spacer(Modifier.width(14.dp))
                MusicCtrlBtn(Icons.Default.SkipNext, "Siguiente") { activeCtrl?.transportControls?.skipToNext() }
            }
        } else {
            val curTrack = tracks.getOrNull(trackIdx)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(curTrack?.title ?: "OEMB Cloud", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(srvStatus.ifBlank { "Tu biblioteca en casa / Tailscale" }, fontSize = 11.5.sp, color = ZenSage, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (curLyric.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(curLyric, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = ZenOlive, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (nextLyric.isNotBlank()) {
                        Text(nextLyric, fontSize = 11.5.sp, color = ZenSage, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                MusicCtrlBtn(Icons.Default.SkipPrevious, "Anterior") { playServerTrack(trackIdx - 1) }
                Spacer(Modifier.width(14.dp))
                MusicCtrlBtn(if (srvPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Reproducir o pausar", primary = true) {
                    val mp = mediaPlayer
                    if (mp == null) playServerTrack(trackIdx)
                    else if (srvPlaying) { mp.pause(); srvPlaying = false }
                    else { mp.start(); srvPlaying = true }
                }
                Spacer(Modifier.width(14.dp))
                MusicCtrlBtn(Icons.Default.SkipNext, "Siguiente") { playServerTrack(trackIdx + 1) }
            }
        }
    }
}

@Composable
private fun MusicCtrlBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, primary: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(if (primary) 42.dp else 36.dp)
            .clip(CircleShape)
            .background(if (primary) ZenOlive else ZenBgSoft)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = desc, tint = if (primary) ZenWhite else ZenCharcoal, modifier = Modifier.size(if (primary) 22.dp else 18.dp))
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
