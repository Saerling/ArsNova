package com.arsnova.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.arsnova.data.Muestras

/** Entrenar › Texto › Revisar frases de StarNote: cada renglón importado con lo que StarNote creyó leer.
 *  Lo corriges (tildes, mayúsculas, errores) y queda como muestra de texto; o lo descartas si no sirve. */
@Composable
fun RevisarStarNote(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var lista by remember { mutableStateOf(Muestras.pendientes(ctx)) }; var hechas by remember { mutableIntStateOf(0) }
    val actual = lista.firstOrNull()
    var txt by remember(actual) { mutableStateOf(actual?.first ?: "") }
    fun siguiente(guardar: Boolean) { val a = actual ?: return
        if (guardar && txt.isNotBlank()) { Muestras.add(ctx, Muestras.TEXTO, txt.trim(), a.second); hechas++ }
        Muestras.quitarPendiente(ctx); lista = lista.drop(1) }
    Ambient(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().wrapContentWidth().widthIn(max = 900.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onBack) { Text("‹ Entrenar") }
            Text("Frases de StarNote", style = MaterialTheme.typography.headlineLarge)
            if (actual == null) { Text(if (hechas > 0) "Listo: guardaste $hechas muestras de texto." else "No quedan frases por revisar.", color = Ars.Muted); return@Column }
            Text("Quedan ${lista.size} · guardadas $hechas. Corrige el texto para que diga exactamente lo que escribiste (tildes y mayúsculas incluidas).",
                style = MaterialTheme.typography.bodyMedium, color = Ars.Muted)
            Box(Modifier.fillMaxWidth().height(200.dp).clip(squircle(18)).background(Color.White).padding(12.dp)) { TrazosMini(actual.second, Modifier.fillMaxSize()) }
            OutlinedTextField(txt, { txt = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Lo que dice") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button({ siguiente(true) }, enabled = txt.isNotBlank()) { Text("Guardar") }
                OutlinedButton({ siguiente(false) }) { Text("Descartar") }
                Spacer(Modifier.weight(1f))
                TextButton({ Muestras.borrarPendientes(ctx); lista = emptyList() }) { Text("Descartar todas") } }
            Text("Descarta las que mezclen dibujos, fórmulas o renglones cortados: una muestra mala enseña más mal que diez buenas bien.", style = MaterialTheme.typography.bodySmall, color = Ars.Muted)
        }
    }
}
