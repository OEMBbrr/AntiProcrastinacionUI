package com.antiprocrastinacion.lock.ui.launcher

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antiprocrastinacion.lock.PhraseGenerator
import com.antiprocrastinacion.lock.ui.theme.*

/**
 * V41: Diálogo de reto para pedir tregua en Sin Redes y Escuela/Trabajo.
 * Replica el mismo mecanismo que el Modo Enfoque: operación matemática O frase.
 * Usado por ModosScreen (tarjetas) y LauncherScreen (widget home).
 */
@Composable
fun TreguaChallengeDialog(
    onDismiss: () -> Unit,
    onSuccess: () -> Unit
) {
    var challengeType by remember { mutableStateOf("") }
    var mathProblem by remember { mutableStateOf("") }
    var mathAnswer by remember { mutableIntStateOf(0) }
    var mathInput by remember { mutableStateOf("") }
    var phraseText by remember { mutableStateOf("") }
    var phraseInput by remember { mutableStateOf("") }
    var showError by remember { mutableStateOf(false) }

    fun prepareMath() {
        // Igual que el Modo Enfoque: multiplicación O suma+resta
        val type = (1..2).random()
        if (type == 1) {
            val a = (12..49).random()
            val b = (11..35).random()
            mathProblem = "$a × $b"
            mathAnswer = a * b
        } else {
            val a = (200..899).random()
            val b = (100..499).random()
            val c = (50..299).random()
            mathProblem = "$a + $b − $c"
            mathAnswer = a + b - c
        }
        mathInput = ""
        challengeType = "math"
        showError = false
    }

    fun preparePhrase() {
        phraseText = PhraseGenerator.shortFinished()
        phraseInput = ""
        challengeType = "phrase"
        showError = false
    }

    LaunchedEffect(Unit) {
        if (challengeType.isEmpty()) prepareMath()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ZenWhite,
        shape = RoundedCornerShape(20.dp),
        title = {
            Text(
                text = "Tregua (5 min)",
                fontWeight = FontWeight.Bold,
                color = ZenCharcoal
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Elige un reto para desbloquear la tregua:",
                    fontSize = 13.sp,
                    color = ZenSage
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { prepareMath() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, if (challengeType == "math") ZenOlive else ZenSage.copy(alpha = 0.3f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (challengeType == "math") ZenSoftBlue else Color.Transparent
                        )
                    ) {
                        Icon(Icons.Default.Timer, contentDescription = null, tint = ZenOlive, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Matemáticas", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ZenCharcoal)
                    }
                    OutlinedButton(
                        onClick = { preparePhrase() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, if (challengeType == "phrase") ZenOlive else ZenSage.copy(alpha = 0.3f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (challengeType == "phrase") ZenSoftBlue else Color.Transparent
                        )
                    ) {
                        Icon(Icons.Default.VisibilityOff, contentDescription = null, tint = ZenOlive, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Frase", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ZenCharcoal)
                    }
                }

                if (challengeType == "math") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = ZenSoftBlue),
                        border = BorderStroke(1.dp, ZenOlive.copy(alpha = 0.3f))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(text = "Resuelve:", fontSize = 12.sp, color = ZenSage)
                            Text(text = mathProblem, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = ZenCharcoal)
                            OutlinedTextField(
                                value = mathInput,
                                onValueChange = { mathInput = it.filter { c -> c.isDigit() || c == '-' } },
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("Resultado", fontSize = 14.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = ZenOlive, unfocusedBorderColor = ZenSage.copy(alpha = 0.3f))
                            )
                            if (showError) {
                                Text(text = "Resultado incorrecto. Intenta de nuevo.", fontSize = 12.sp, color = ZenCoral, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                if (challengeType == "phrase") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = ZenSoftBlue),
                        border = BorderStroke(1.dp, ZenOlive.copy(alpha = 0.3f))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(text = "Escribe esta frase:", fontSize = 12.sp, color = ZenSage)
                            Text(text = phraseText, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = ZenCharcoal, lineHeight = 20.sp)
                            OutlinedTextField(
                                value = phraseInput,
                                onValueChange = { phraseInput = it },
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("Escribe la frase aquí...", fontSize = 14.sp) },
                                singleLine = false,
                                maxLines = 4,
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = ZenOlive, unfocusedBorderColor = ZenSage.copy(alpha = 0.3f))
                            )
                            if (showError) {
                                Text(text = "La frase no coincide. Revisa y vuelve a intentar.", fontSize = 12.sp, color = ZenCoral, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val correct = when (challengeType) {
                        "math" -> mathInput.trim() == mathAnswer.toString()
                        "phrase" -> phraseInput.trim().equals(phraseText.trim(), ignoreCase = true)
                        else -> false
                    }
                    if (correct) onSuccess() else showError = true
                },
                enabled = when (challengeType) {
                    "math" -> mathInput.isNotBlank()
                    "phrase" -> phraseInput.isNotBlank()
                    else -> false
                },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ZenOlive, contentColor = Color.White)
            ) {
                Text("Confirmar", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = ZenSage)
            }
        }
    )
}
