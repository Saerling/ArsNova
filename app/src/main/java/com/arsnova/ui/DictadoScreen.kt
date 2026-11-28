package com.arsnova.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.arsnova.data.Dictado
import com.arsnova.ink.MathInk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Una fórmula LaTeX dibujada como imagen. */
@Composable
fun LatexImage(tex: String, sizePx: Float, color: Color) {
    val d = remember(tex, sizePx, color) { com.arsnova.ink.Latex.get(tex, sizePx, color.toArgb()) }
    if (d == null) { Text(tex, color = color); return }
    val w = d.intrinsicWidth.coerceAtLeast(1); val h = d.intrinsicHeight.coerceAtLeast(1)
    with(LocalDensity.current) { Canvas(Modifier.size(w.toDp(), h.toDp())) { drawIntoCanvas { d.setBounds(0, 0, w, h); d.draw(it.nativeCanvas) } } }
}

/**
 * Dictado para entrenar el reconocedor de fórmulas con tu letra: la app muestra una fórmula y tú la copias. Como la
 * respuesta ya se conoce, cada copia es una muestra etiquetada. «Exportar» da el .zip para el cuaderno de Colab
 * (docs/entrenar-formulas.md).
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun DictadoScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var n by remember { mutableIntStateOf(Dictado.count(ctx)) }
    var idx by remember { mutableIntStateOf(n % Dictado.PROMPTS.size) }
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var cur by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var last by remember { mutableStateOf<Pair<String, String>?>(null) }   // (pedida, leída) de la muestra anterior
    var penSeen by remember { mutableStateOf(false) }
    val prompt = Dictado.PROMPTS[idx]
    val export = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            val ok = runCatching { withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri)!!.use { Dictado.exportZip(ctx, it) } } }.isSuccess
            android.widget.Toast.makeText(ctx, if (ok) "Muestras exportadas" else "No se pudo exportar", android.widget.Toast.LENGTH_SHORT).show() } }
    fun next() { strokes.clear(); idx = (idx + 1) % Dictado.PROMPTS.size }
    fun save() {
        val xy = strokes.map { s -> FloatArray(s.size * 2) { i -> if (i % 2 == 0) s[i / 2].x else s[i / 2].y } }
        val p = prompt; next()
        scope.launch {
            val guess = withContext(Dispatchers.Default) { runCatching { MathInk.get(ctx)?.recognize(xy)?.latex }.getOrNull() ?: "" }
            withContext(Dispatchers.IO) { Dictado.add(ctx, xy, p, "dictado", guess) }
            n = Dictado.count(ctx); last = p to guess
        }
    }

    Ambient { Scaffold(containerColor = Color.Transparent, topBar = { TopAppBar({ Text("Dictado de fórmulas") }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        navigationIcon = { IconButton(onBack) { Icon(ArsIcons.Back, "Atrás") } },
        actions = { TextButton({ export.launch("ArsNova-muestras.zip") }, enabled = n > 0) { Text("Exportar") } }) }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).fillMaxSize()) {
            Text("Copia la fórmula con tu letra, como la escribirías en clase. Llevas $n muestras (con unas 300 ya se nota).", style = MaterialTheme.typography.bodyMedium, color = Ars.Muted)
            Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(120.dp).clip(squircle(18)).background(Ars.Card), contentAlignment = Alignment.Center) {
                LatexImage(prompt, with(LocalDensity.current) { 30.dp.toPx() }, Ars.Text) }
            Box(Modifier.padding(top = 12.dp).fillMaxWidth().weight(1f).clip(squircle(18)).background(Color.White)
                .pointerInput(Unit) { awaitEachGesture {
                    val d = awaitFirstDown()
                    if (d.type == PointerType.Stylus) penSeen = true
                    if (penSeen && d.type == PointerType.Touch) return@awaitEachGesture   // con lápiz, la mano no escribe
                    val pts = mutableListOf(d.position); d.consume(); cur = pts.toList()
                    while (true) { val ev = awaitPointerEvent(); val c = ev.changes.firstOrNull { it.id == d.id } ?: break
                        c.historical.forEach { pts += it.position }; pts += c.position; c.consume(); cur = pts.toList(); if (!c.pressed) break }
                    if (pts.size >= 2) strokes += pts.toList(); cur = emptyList()
                } }
                .drawBehind {
                    val st = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    (strokes + listOf(cur)).forEach { s -> if (s.size < 2) return@forEach
                        val p = Path().apply { moveTo(s[0].x, s[0].y); for (i in 1 until s.size) lineTo(s[i].x, s[i].y) }; drawPath(p, Color(0xFF1D1B18), style = st) }
                })
            last?.let { (p, g) -> Text(if (g.replace(" ", "") == p.replace(" ", "")) "La anterior la leyó bien ✓" else "La anterior el modelo la leyó como: $g",
                Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = Ars.Muted) }
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ strokes.clear() }, enabled = strokes.isNotEmpty()) { Text("Borrar") }
                TextButton({ if (strokes.isNotEmpty()) strokes.removeAt(strokes.size - 1) }, enabled = strokes.isNotEmpty()) { Text("Deshacer") }
                Spacer(Modifier.weight(1f))
                TextButton(::next) { Text("Saltar") }
                Button(::save, enabled = strokes.isNotEmpty()) { Text("Guardar y seguir") }
            }
        }
    } }
}
