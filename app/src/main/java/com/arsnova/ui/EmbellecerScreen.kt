package com.arsnova.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.arsnova.ink.Embellecer
import kotlin.math.atan

/** Entrenar › Embellecer: escribes con tu mejor letra, ArsNova aprende tu inclinación y ves al momento cómo queda
 *  tu letra normal embellecida. Se guarda al instante, sin Colab. */
@Composable
fun EmbellecerScreen(onBack: () -> Unit) {
    val p = LocalContext.current.getSharedPreferences("ars", 0)
    var est by remember { mutableStateOf(Embellecer.cargar(p)) }
    val mejor = remember { mutableStateListOf<FloatArray>() }; val prueba = remember { mutableStateListOf<FloatArray>() }
    val res = remember(prueba.size, est) { Embellecer.aplicar(prueba.toList(), est) }
    Ambient(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).wrapContentWidth().widthIn(max = 900.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { TextButton(onBack) { Text("‹ Entrenar") } }
            Text("Embellecer letra", style = MaterialTheme.typography.headlineLarge)
            Text("1 · Escribe dos o tres frases con tu mejor letra, sin apuro.", style = MaterialTheme.typography.titleMedium)
            Pad(mejor, Modifier.height(220.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ val k = Embellecer.inclinacion(mejor); est = est.copy(incl = k); Embellecer.guardar(p, est) }, enabled = mejor.size >= 8) { Text("Aprender mi letra") }
                TextButton({ mejor.clear() }) { Text("Borrar") }
                Text(if (est.incl.isNaN()) "Aún no aprendida: usa la inclinación de cada renglón"
                    else "Tu inclinación: ${"%.0f".format(-Math.toDegrees(atan(est.incl.toDouble())))}°", style = MaterialTheme.typography.bodySmall, color = Ars.Muted) }
            Text("2 · Prueba: escribe rápido y desordenado. Abajo ves cómo quedaría.", style = MaterialTheme.typography.titleMedium)
            Pad(prueba, Modifier.height(200.dp))
            Box(Modifier.fillMaxWidth().height(200.dp).clip(squircle(18)).background(Color.White)) { Canvas(Modifier.fillMaxSize()) { trazos(res, Color(0xFF1F4FD1)) } }
            TextButton({ prueba.clear() }) { Text("Borrar prueba") }
            Text("Cuánto corregir: ${(est.fuerza * 100).toInt()} %", style = MaterialTheme.typography.bodyMedium)
            Slider(est.fuerza, { est = est.copy(fuerza = it) }, onValueChangeFinished = { Embellecer.guardar(p, est) })
            Text("Quitar temblor: ${(est.suavizar * 100).toInt()} %", style = MaterialTheme.typography.bodyMedium)
            Slider(est.suavizar, { est = est.copy(suavizar = it) }, onValueChangeFinished = { Embellecer.guardar(p, est) })
            Text("En un cuaderno: selecciona con el lazo y toca «Embellecer». Si no te gusta, deshaz.", style = MaterialTheme.typography.bodySmall, color = Ars.Muted)
        }
    }
}

@Composable
private fun Pad(st: MutableList<FloatArray>, modifier: Modifier) {
    var cur by remember { mutableStateOf<List<Float>>(emptyList()) }
    Box(modifier.fillMaxWidth().clip(squircle(18)).background(Color.White).pointerInput(Unit) {
        awaitPointerEventScope { while (true) { val ev = awaitPointerEvent(); val c = ev.changes.first()
            if (c.pressed) { cur = cur + listOf(c.position.x, c.position.y, c.pressure); c.consume() }
            else if (cur.isNotEmpty()) { st.add(cur.toFloatArray()); cur = emptyList() } } }
    }) { Canvas(Modifier.fillMaxSize()) { trazos(st, Color(0xFF1F1F1F)); trazos(listOf(cur.toFloatArray()), Color(0xFF1F1F1F)) } }
}

private fun DrawScope.trazos(st: List<FloatArray>, col: Color) {
    for (s in st) { if (s.size < 3) continue
        if (s.size < 6) { drawCircle(col, 2.5f, Offset(s[0], s[1])); continue }
        val path = Path().apply { moveTo(s[0], s[1]); var i = 3; while (i + 1 < s.size) { lineTo(s[i], s[i + 1]); i += 3 } }
        drawPath(path, col, style = Stroke(3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
}
