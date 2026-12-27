package com.antiprocrastinacion.lock.ui.launcher

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.antiprocrastinacion.lock.MotivationalPhrases
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import kotlinx.coroutines.delay

/**
 * V50-B F1: Widget FRASE del inicio reescrito.
 *
 * - Slot de ALTURA FIJA: sin saltos de layout entre estados (causa del tirón en la entrada).
 * - La frase rota cada 60s con crossfade suave + micro-deslizamiento vertical.
 * - El anuncio entra/sale con crossfade; mientras carga o si falla, SIEMPRE hay frase visible.
 * - Fix de bug V42: cuando el anuncio cargaba, ambas ramas quedaban falsas y el widget se vaciaba.
 *
 * Configuración: ID de unidad AdMob en el factory del AdView.
 */
private const val FRASE_SLOT_HEIGHT_DP = 58
private const val FRASE_ROTATION_MS = 60_000L

@Composable
fun AdBannerWidget(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var adFailed by remember { mutableStateOf(false) }
    var adLoaded by remember { mutableStateOf(false) }

    // Rotación estable de frases: vive independiente del ciclo del anuncio
    var phraseIndex by remember { mutableIntStateOf((MotivationalPhrases.PHRASES.indices).random()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(FRASE_ROTATION_MS)
            phraseIndex = (phraseIndex + 1) % MotivationalPhrases.PHRASES.size
        }
    }

    // AdMob se inicializa una sola vez; el AdView se recuerda para no recargarlo en recomposiciones
    val adView = remember {
        AdView(context).apply {
            setAdSize(AdSize.FLUID)
            adUnitId = "ca-app-pub-7951316870163896/1821000045" // Widget anuncio en el inicio
            adListener = object : com.google.android.gms.ads.AdListener() {
                override fun onAdLoaded() { adLoaded = true }
                override fun onAdFailedToLoad(error: LoadAdError) {
                    android.util.Log.w("AdBanner", "AdMob error: ${error.message} (code=${error.code})")
                    adFailed = true
                }
            }
            loadAd(AdRequest.Builder().build())
        }
    }
    LaunchedEffect(Unit) {
        MobileAds.initialize(context) {}
        MobileAds.setRequestConfiguration(
            com.google.android.gms.ads.RequestConfiguration.Builder()
                .setTestDeviceIds(listOf("DACA5AABA3D6451D84DAE7C298E3F0FB"))
                .build()
        )
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = LchSurface),
        border = BorderStroke(1.dp, LchBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(FRASE_SLOT_HEIGHT_DP.dp),
            contentAlignment = Alignment.Center
        ) {
            Crossfade(
                targetState = adLoaded && !adFailed,
                animationSpec = tween(450),
                label = "FraseAdSwap"
            ) { showAd ->
                if (showAd) {
                    AndroidView(
                        factory = { adView },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    AnimatedContent(
                        targetState = phraseIndex,
                        transitionSpec = {
                            (slideInVertically(tween(450)) { it / 3 } + fadeIn(tween(450)))
                                .togetherWith(
                                    slideOutVertically(tween(450)) { -it / 3 } + fadeOut(tween(450))
                                )
                        },
                        label = "FraseRotativa"
                    ) { idx ->
                        Text(
                            text = MotivationalPhrases.PHRASES[idx % MotivationalPhrases.PHRASES.size],
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = LchMuted,
                            textAlign = TextAlign.Center,
                            lineHeight = 18.sp,
                            maxLines = 3,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}
