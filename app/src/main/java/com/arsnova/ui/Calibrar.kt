package com.arsnova.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

/** Calibración de presión: mides tu "suave" y tu "fuerte" y el lápiz los estira a todo el grosor.
 *  Así el suave queda en ~25 % y el fuerte en ~90 %, sin importar si el lápiz o tu mano dan poco rango. */
object Presion {
    fun mediana(v: List<Float>) = v.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
    /** Devuelve (lo, hi) o null si no hubo diferencia clara entre suave y fuerte. */
    fun ajustar(suave: List<Float>, fuerte: List<Float>): Pair<Float, Float>? {
        val s = mediana(suave); val h = mediana(fuerte); if (suave.size < 20 || fuerte.size < 20 || h - s < 0.06f) return null
        val k = (h - s) / 0.65f; val lo = s - 0.25f * k; return lo to lo + k
    }
}

@Composable
fun CalibrarPresion(onDismiss: () -> Unit, onListo: (Float, Float) -> Unit) {
    var paso by remember { mutableIntStateOf(0) }
    val muestras = remember { listOf(mutableStateListOf<Float>(), mutableStateListOf<Float>()) }
    val trazos = remember { mutableStateListOf<Triple<Offset, Offset, Float>>() }
    var error by remember { mutableStateOf(false) }
    val actual = muestras[paso.coerceAtMost(1)]
    AlertDialog(onDismiss,
        title = { Text(if (paso == 0) "1 de 2 · Escribe suave" else "2 de 2 · Escribe fuerte") },
        text = { Column {
            Text(if (paso == 0) "Escribe unas palabras con la presión más suave que usas normalmente." else "Ahora las mismas palabras apretando como cuando remarcas.",
                style = MaterialTheme.typography.bodyMedium)
            if (error) Text("No noté diferencia entre suave y fuerte. Repite apretando más en el segundo paso.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(12.dp))
            Canvas(Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).pointerInput(paso) {
                awaitPointerEventScope { while (true) { val ev = awaitPointerEvent()
                    for (c in ev.changes) { if (!c.pressed || !c.previousPressed) continue
                        if (c.type == PointerType.Stylus || c.type == PointerType.Eraser) actual.add(c.pressure)
                        trazos.add(Triple(c.previousPosition, c.position, c.pressure)); c.consume() } } }
            }) { for ((a, b, pr) in trazos) drawLine(Color(0xFF1F1F1F), a, b, 1.5f + pr * 9f, cap = StrokeCap.Round) }
            Text("${actual.size} puntos" + if (actual.size < 20) " · sigue escribiendo" else " · listo", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        } },
        confirmButton = { Button({
            if (paso == 0) { paso = 1; trazos.clear(); error = false }
            else Presion.ajustar(muestras[0], muestras[1])?.let { (lo, hi) -> onListo(lo, hi) } ?: run { error = true; muestras[1].clear(); trazos.clear() }
        }, enabled = actual.size >= 20) { Text(if (paso == 0) "Siguiente" else "Guardar") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } })
}
