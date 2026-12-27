package com.antiprocrastinacion.lock

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** V34: pantalla de apagado del Despertador inteligente (a pantalla completa, despierta el teléfono). */
class SleepAlarmDismissActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // V35: al sonar la alarma, encender la pantalla, mostrarse sobre la de bloqueo
        // y mantenerla encendida hasta que se pulse "Despertar".
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            var now by remember { mutableStateOf(LocalTime.now()) }
            LaunchedEffect(Unit) {
                while (true) {
                    now = LocalTime.now()
                    delay(1_000)
                }
            }

            Surface(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0xFF141B2E), Color(0xFF2B1F4D))
                            )
                        )
                        .padding(horizontal = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.WbSunny,
                        contentDescription = null,
                        tint = Color(0xFFFFD28A),
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                    Text(
                        text = "Buenos días",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFFB7C2D6)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = now.format(DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())),
                        fontSize = 72.sp,
                        lineHeight = 78.sp,
                        fontWeight = FontWeight.Light,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Te desperté en un momento de sueño ligero,\ncuando el cuerpo despierta con más facilidad.",
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = Color(0xFFB7C2D6),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(36.dp))
                    Button(
                        onClick = { dismissAlarm() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFFFD28A),
                            contentColor = Color(0xFF2B1F4D)
                        )
                    ) {
                        Text(text = "Despertar", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "El sonido seguirá subiendo de volumen hasta que pulses Despertar.",
                        fontSize = 12.sp,
                        color = Color(0xFF8A94A8),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }
    }

    private fun dismissAlarm() {
        try {
            stopService(Intent(this, SleepAlarmService::class.java))
        } catch (_: Exception) {}
        finish()
    }
}
