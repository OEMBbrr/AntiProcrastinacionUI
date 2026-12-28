package com.antiprocrastinacion.lock.ui.launcher

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import com.antiprocrastinacion.lock.OembMusicService
import com.antiprocrastinacion.lock.OembMusicState
import com.antiprocrastinacion.lock.ServerTrack
import com.antiprocrastinacion.lock.ZenNotificationListenerService
import com.antiprocrastinacion.lock.ui.theme.*
import kotlinx.coroutines.delay

private fun findOembCloudPkg(ctx: Context): String? {
    val pm = ctx.packageManager
    for (pkg in listOf("com.oemb.cloud.debug", "com.oemb.cloud")) {
        try { pm.getPackageInfo(pkg, 0); return pkg } catch (_: Exception) {}
    }
    return null
}

private fun sendOembCmd(ctx: Context, cmd: String, seekMs: Int = -1) {
    val pkg = findOembCloudPkg(ctx)
    if (pkg != null) {
        val i = Intent("com.oemb.cloud.ACTION_MUSIC_CMD")
            .setPackage(pkg)
            .putExtra("cmd", cmd)
        if (seekMs >= 0) i.putExtra("seek_ms", seekMs)
        ctx.sendBroadcast(i)
    } else {
        when (cmd) {
            "INIT" -> OembMusicService.send(ctx, OembMusicService.ACTION_INIT)
            "PLAY_PAUSE" -> OembMusicService.send(ctx, OembMusicService.ACTION_PLAY_PAUSE)
            "NEXT" -> OembMusicService.send(ctx, OembMusicService.ACTION_NEXT)
            "PREV" -> OembMusicService.send(ctx, OembMusicService.ACTION_PREV)
            "SHUFFLE" -> OembMusicService.send(ctx, OembMusicService.ACTION_TOGGLE_SHUFFLE)
            "LRC" -> OembMusicService.send(ctx, OembMusicService.ACTION_TOGGLE_LRC)
            "SEEK" -> OembMusicService.seek(ctx, seekMs.coerceAtLeast(0))
        }
    }
}

/**
 * Widget dual de música ("Lienzo Zen"):
 * - Local: controla Lark Player u otro reproductor activo vía MediaSessionManager.
 * - Servidor (OEMB Cloud): conectado a OembMusicService (reproducción en segundo plano,
 *   memoria persistente de canción/segundo, aleatorio y letras .lrc sincronizadas).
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
    var localHint by remember { mutableStateOf("") }
    var listenerMissing by remember { mutableStateOf(false) }

    // Escuchar MediaSession activa en modo Local
    LaunchedEffect(mode) {
        if (mode != "local") return@LaunchedEffect
        val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return@LaunchedEffect
        val cn = ComponentName(context, ZenNotificationListenerService::class.java)
        while (true) {
            try {
                val ctrls = msm.getActiveSessions(cn)
                listenerMissing = false
                val picked = ctrls.firstOrNull { it.packageName.contains("lark", true) }
                    ?: ctrls.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                    ?: ctrls.firstOrNull()
                activeCtrl = picked
                val md = picked?.metadata
                localTitle = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
                    ?: if (picked != null) "Lark Player" else "Sin reproducción activa"
                localArtist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM)
                    ?: if (picked != null) "Tocar para reproducir" else "Abre Lark Player u otra app"
                localPlaying = picked?.playbackState?.state == PlaybackState.STATE_PLAYING
            } catch (_: SecurityException) {
                listenerMissing = true
                activeCtrl = null
            } catch (_: Exception) {}
            delay(2000)
        }
    }

    // Escuchar estado en vivo del reproductor único de OEMB Cloud (misma canción en ambas apps)
    DisposableEffect(context) {
        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val it = intent ?: return
                val path = it.getStringExtra("path").orEmpty()
                if (path.isNotEmpty()) {
                    OembMusicState.currentTrack = ServerTrack(
                        path = path,
                        title = it.getStringExtra("title").orEmpty(),
                        folder = it.getStringExtra("folder").orEmpty(),
                        hasLyrics = it.getBooleanExtra("hasLyrics", false)
                    )
                }
                OembMusicState.isPlaying = it.getBooleanExtra("isPlaying", false)
                OembMusicState.shuffleOn = it.getBooleanExtra("shuffleOn", true)
                OembMusicState.onlyLyrics = it.getBooleanExtra("onlyLyrics", false)
                OembMusicState.positionMs = it.getIntExtra("positionMs", 0)
                OembMusicState.durationMs = it.getIntExtra("durationMs", 0)
                OembMusicState.statusText = it.getStringExtra("statusText").orEmpty()
                OembMusicState.curLyric = it.getStringExtra("curLyric").orEmpty()
                OembMusicState.nextLyric = it.getStringExtra("nextLyric").orEmpty()
            }
        }
        val filter = IntentFilter("com.oemb.cloud.MUSIC_STATE")
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(rx, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(rx, filter)
        }
        sendOembCmd(context, "INIT")
        onDispose { try { context.unregisterReceiver(rx) } catch (_: Exception) {} }
    }

    // Sincronizar con el reproductor único de OEMB Cloud al abrir la pestaña OEMB
    LaunchedEffect(mode) {
        if (mode == "oemb") {
            sendOembCmd(context, "INIT")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(ZenWhite)
            .border(1.dp, ZenBorderLight, RoundedCornerShape(22.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.MusicNote, contentDescription = null, tint = ZenOlive, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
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
                    overflow = TextOverflow.Ellipsis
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
            val curTrack = OembMusicState.currentTrack
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MusicPill("Aleatorio", OembMusicState.shuffleOn) {
                        sendOembCmd(context, "SHUFFLE")
                    }
                    MusicPill("Letras (.lrc)", OembMusicState.onlyLyrics) {
                        sendOembCmd(context, "LRC")
                    }
                }
                Text(curTrack?.title ?: "OEMB Cloud", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ZenCharcoal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(OembMusicState.statusText.ifBlank { "En segundo plano · con memoria" }, fontSize = 11.5.sp, color = ZenSage, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (OembMusicState.curLyric.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(OembMusicState.curLyric, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = ZenOlive, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (OembMusicState.nextLyric.isNotBlank()) {
                        Text(OembMusicState.nextLyric, fontSize = 11.5.sp, color = ZenSage, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (OembMusicState.durationMs > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(fmtMs(OembMusicState.positionMs), fontSize = 10.sp, color = ZenSage)
                        Slider(
                            value = (OembMusicState.positionMs.toFloat() / OembMusicState.durationMs.toFloat()).coerceIn(0f, 1f),
                            onValueChange = { frac ->
                                sendOembCmd(context, "SEEK", (frac * OembMusicState.durationMs).toInt())
                            },
                            colors = SliderDefaults.colors(thumbColor = ZenOlive, activeTrackColor = ZenOlive, inactiveTrackColor = ZenBgSoft),
                            modifier = Modifier.weight(1f).height(20.dp).padding(horizontal = 6.dp)
                        )
                        Text(fmtMs(OembMusicState.durationMs), fontSize = 10.sp, color = ZenSage)
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                MusicCtrlBtn(Icons.Default.Shuffle, "Aleatorio", active = OembMusicState.shuffleOn) {
                    sendOembCmd(context, "SHUFFLE")
                }
                Spacer(Modifier.width(10.dp))
                MusicCtrlBtn(Icons.Default.SkipPrevious, "Anterior") {
                    sendOembCmd(context, "PREV")
                }
                Spacer(Modifier.width(12.dp))
                MusicCtrlBtn(if (OembMusicState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Reproducir o pausar", primary = true) {
                    sendOembCmd(context, "PLAY_PAUSE")
                }
                Spacer(Modifier.width(12.dp))
                MusicCtrlBtn(Icons.Default.SkipNext, "Siguiente") {
                    sendOembCmd(context, "NEXT")
                }
            }
        }
    }
}

private fun fmtMs(ms: Int): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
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
