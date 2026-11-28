package com.arsnova.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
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
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.arsnova.data.Muestras
import com.arsnova.ink.PageLatex
import com.arsnova.ink.Router
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Miniatura de unos trazos (puntos x, y intercalados), ajustada a la caja. */
@Composable
fun TrazosMini(strokes: List<FloatArray>, modifier: Modifier) = Canvas(modifier) {
    var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
    for (s in strokes) { var i = 0; while (i + 1 < s.size) { l = minOf(l, s[i]); r = maxOf(r, s[i]); t = minOf(t, s[i + 1]); b = maxOf(b, s[i + 1]); i += 2 } }
    if (l > r) return@Canvas
    val pad = 8.dp.toPx(); val k = minOf((size.width - 2 * pad) / (r - l).coerceAtLeast(1f), (size.height - 2 * pad) / (b - t).coerceAtLeast(1f))
    val ox = (size.width - (r - l) * k) / 2 - l * k; val oy = (size.height - (b - t) * k) / 2 - t * k
    val st = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    for (s in strokes) { if (s.size < 4) continue
        val p = Path().apply { moveTo(s[0] * k + ox, s[1] * k + oy); var i = 2; while (i + 1 < s.size) { lineTo(s[i] * k + ox, s[i + 1] * k + oy); i += 2 } }
        drawPath(p, Color(0xFF1D1B18), style = st) }
}

/**
 * Revisión del decisor después de «Convertir página»: cada grupo de tinta con lo que el decisor creyó que era.
 * Corriges los que estén mal y «Guardar» los deja como muestras para entrenarlo (tools/entrenar/entrenar_grupos.py).
 */
@Composable
fun RevisarDecisor(groups: List<PageLatex.Grupo>, onClose: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val xy = remember(groups) { groups.map { Muestras.xy(it.strokes) } }
    val pick = remember(groups) { mutableStateListOf(*groups.map { it.kind }.toTypedArray()) }
    val names = listOf(Router.Kind.TEXT to "Texto", Router.Kind.FORMULA to "Fórmula", Router.Kind.DRAWING to "Dibujo")
    androidx.activity.compose.BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().background(Ars.Bg).statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(ArsIcons.Back, "Volver") }
            Column(Modifier.weight(1f)) {
                Text("Revisar el decisor", style = MaterialTheme.typography.titleLarge)
                Text("Corrige lo que esté mal. Lo que guardes sirve para entrenarlo con tu letra.", style = MaterialTheme.typography.bodySmall, color = Ars.Muted) }
            Button({ scope.launch {
                withContext(Dispatchers.IO) { groups.indices.forEach { i -> Muestras.add(ctx, Muestras.DECISOR, pick[i].name.lowercase(), xy[i]) } }
                val n = Muestras.count(ctx, Muestras.DECISOR)
                android.widget.Toast.makeText(ctx, "${groups.size} muestras guardadas · $n en total", android.widget.Toast.LENGTH_SHORT).show(); onClose() } }) { Text("Guardar") }
        }
        LazyVerticalGrid(GridCells.Adaptive(220.dp), Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            itemsIndexed(groups) { i, g ->
                val wrong = pick[i] != g.kind
                Column(Modifier.clip(squircle(18)).background(Ars.Card).padding(10.dp)) {
                    TrazosMini(xy[i], Modifier.fillMaxWidth().height(90.dp).clip(squircle(12)).background(Color.White))
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        names.forEach { (k, n) -> FilterChip(pick[i] == k, { pick[i] = k }, { Text(n, style = MaterialTheme.typography.labelMedium) }) } }
                    if (wrong) Text("Corregido (decía ${names.first { it.first == g.kind }.second.lowercase()})", style = MaterialTheme.typography.labelSmall, color = Brand)
                }
            }
        }
    }
}

private val NombresFiguras = mapOf("linea" to "una línea", "flecha" to "una flecha", "circulo" to "un círculo", "elipse" to "una elipse", "rectangulo" to "un rectángulo",
    "triangulo" to "un triángulo", "rombo" to "un rombo", "pentagono" to "un pentágono", "hexagono" to "un hexágono", "estrella" to "una estrella",
    "otro" to "algo que NO sea figura: una palabra, un número o un garabato")

/**
 * Dictado de figuras: la app pide una figura y tú la dibujas a mano, de un trazo o de varios, como te salga. Con
 * esas muestras se entrena el modelo de figuras, que ayuda a enderezar solo lo que de verdad es una figura.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun FigurasScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var counts by remember { mutableStateOf(Muestras.counts(ctx, Muestras.FIGURAS)) }
    // pide primero la figura con menos muestras: las clases quedan parejas
    var label by remember { mutableStateOf(Router.FIGURAS.minBy { counts[it] ?: 0 }) }
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var cur by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var penSeen by remember { mutableStateOf(false) }
    fun save() {
        val xy = strokes.map { s -> FloatArray(s.size * 2) { i -> if (i % 2 == 0) s[i / 2].x else s[i / 2].y } }; val l = label
        strokes.clear()
        scope.launch { withContext(Dispatchers.IO) { Muestras.add(ctx, Muestras.FIGURAS, l, xy) }
            counts = Muestras.counts(ctx, Muestras.FIGURAS); label = Router.FIGURAS.filter { it != l }.minBy { counts[it] ?: 0 } }
    }
    Ambient { Scaffold(containerColor = Color.Transparent, topBar = { TopAppBar({ Text("Dibujar figuras") }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        navigationIcon = { IconButton(onBack) { Icon(ArsIcons.Back, "Atrás") } }) }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).fillMaxSize()) {
            Text("Dibuja ${NombresFiguras[label]}", style = MaterialTheme.typography.headlineMedium)
            Text("Llevas ${counts.values.sum()} figuras · unas 40 de cada tipo ya sirven para entrenar", style = MaterialTheme.typography.bodyMedium, color = Ars.Muted)
            Box(Modifier.padding(top = 12.dp).fillMaxWidth().weight(1f).clip(squircle(18)).background(Color.White)
                .pointerInput(Unit) { awaitEachGesture {
                    val d = awaitFirstDown(); if (d.type == PointerType.Stylus) penSeen = true
                    if (penSeen && d.type == PointerType.Touch) return@awaitEachGesture
                    val pts = mutableListOf(d.position); d.consume(); cur = pts.toList()
                    while (true) { val ev = awaitPointerEvent(); val c = ev.changes.firstOrNull { it.id == d.id } ?: break
                        c.historical.forEach { pts += it.position }; pts += c.position; c.consume(); cur = pts.toList(); if (!c.pressed) break }
                    if (pts.size >= 2) strokes += pts.toList(); cur = emptyList() } }
                .drawBehind { val st = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    (strokes + listOf(cur)).forEach { s -> if (s.size < 2) return@forEach
                        drawPath(Path().apply { moveTo(s[0].x, s[0].y); for (i in 1 until s.size) lineTo(s[i].x, s[i].y) }, Color(0xFF1D1B18), style = st) } })
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ strokes.clear() }, enabled = strokes.isNotEmpty()) { Text("Borrar") }
                Spacer(Modifier.weight(1f))
                TextButton({ label = Router.FIGURAS.filter { it != label }.random() }) { Text("Otra") }
                Button(::save, enabled = strokes.isNotEmpty()) { Text("Guardar y seguir") }
            }
        }
    } }
}
