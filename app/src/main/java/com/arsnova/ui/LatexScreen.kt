package com.arsnova.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arsnova.ink.Latex

/** Color de la tinta de las fórmulas: el del tema, o negro en la vista PDF. */
val LocalTexColor = compositionLocalOf<Color?> { null }

/** Una línea de LaTeX dibujada a su tamaño natural (se encoge solo si no cabe). Si no se puede dibujar, se ve el código. */
@Composable
fun LatexLine(tex: String, size: Float, center: Boolean = false) {
    val color = (LocalTexColor.current ?: Ars.Text).toArgb(); val d = LocalDensity.current
    val dr = remember(tex, color, size) { Latex.get(tex, with(d) { size.sp.toPx() }, color) }
    if (dr == null) { Text(tex, fontFamily = FontFamily.Monospace, color = Ars.Muted, style = MaterialTheme.typography.bodySmall); return }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val k = minOf(1f, constraints.maxWidth / dr.intrinsicWidth.toFloat().coerceAtLeast(1f))
        Canvas(Modifier.align(if (center) Alignment.TopCenter else Alignment.TopStart).size(with(d) { (dr.intrinsicWidth * k).toDp() }, with(d) { (dr.intrinsicHeight * k).toDp() })) {
            drawContext.canvas.nativeCanvas.let { c -> c.save(); c.scale(k, k); dr.setBounds(0, 0, dr.intrinsicWidth, dr.intrinsicHeight); dr.draw(c); c.restore() }
        }
    }
}

internal sealed class Blk { class H(val t: String, val lvl: Int) : Blk(); class M(val tex: String) : Blk(); class P(val t: String) : Blk(); class Li(val t: String) : Blk()
    /** Tabla (filas de celdas) y dibujo TikZ (sus órdenes draw). */
    class Tab(val rows: List<List<String>>) : Blk(); class Fig(val cmds: List<String>) : Blk() }
private val envBlock = Regex("""\\begin\{(tabular|tikzpicture)\}(.*?)\\end\{\1\}""", RegexOption.DOT_MATCHES_ALL)
private val displayMath = Regex("""\\\[(.+?)\\\]|\$\$(.+?)\$\$|\\begin\{(equation\*?|align\*?|gather\*?|multline\*?)\}(.+?)\\end\{\3\}""", RegexOption.DOT_MATCHES_ALL)
private val heading = Regex("""\\(title|chapter\*?|section\*?|subsection\*?|subsubsection\*?)\{([^}]*)\}""")
internal val inlineMath = Regex("""\$(.+?)\$|\\\((.+?)\\\)""")

private fun clean(t: String) = t.replace(Regex("""\\(documentclass|usepackage|author|date|label|geometry)(\[[^\]]*\])?\{[^}]*\}"""), "")
    .replace(Regex("""\\(maketitle|noindent|centering|newpage|tableofcontents|bigskip|medskip|smallskip|par)\b"""), "")
    .replace(Regex("""\\(begin|end)\{[a-z*]+\}"""), "").replace(Regex("""\\(textbf|textit|emph|underline|text|textrm)\{([^}]*)\}"""), "$2").replace("\\\\", " ").trim()

/** Lectura sencilla de un documento LaTeX: títulos, párrafos (con matemática en línea), listas y ecuaciones. */
internal fun parse(src: String): List<Blk> {
    val rep = if (src.contains("\\chapter{")) 1 else 0   // en un informe, las secciones van dentro de capítulos
    val s = src.substringAfter("\\begin{document}", src).substringBefore("\\end{document}").replace(Regex("""(?m)(?<!\\)%.*$"""), "")
    val out = ArrayList<Blk>()
    fun text(t: String) {
        for (para in t.split(Regex("""\n\s*\n"""))) {
            val acc = StringBuilder()
            fun flush() { val c = clean(acc.toString()); if (c.isNotBlank()) out += Blk.P(c.replace(Regex("""\s+"""), " ")); acc.setLength(0) }
            for (line in para.lines()) {
                val h = heading.find(line)
                when {
                    h != null -> { flush(); out += Blk.H(h.groupValues[2], when { h.groupValues[1] == "title" -> 0; h.groupValues[1].startsWith("chapter") -> 1; h.groupValues[1].startsWith("subsub") -> 3 + rep; h.groupValues[1].startsWith("sub") -> 2 + rep; else -> 1 + rep }) }
                    line.trim().startsWith("\\item") -> { flush(); out += Blk.Li(clean(line.trim().removePrefix("\\item"))) }
                    else -> acc.append(line).append(' ')
                }
            }
            flush()
        }
    }
    fun prose(s: String) {
        var pos = 0
        for (m in displayMath.findAll(s)) {
            text(s.substring(pos, m.range.first)); val env = m.groupValues[3]; val body = (m.groupValues[1] + m.groupValues[2] + m.groupValues[4]).trim()
            out += Blk.M(if (env.startsWith("align") || env.startsWith("gather") || env.startsWith("multline")) "\\begin{aligned}$body\\end{aligned}" else body); pos = m.range.last + 1
        }
        text(s.substring(pos))
    }
    var pos = 0
    for (m in envBlock.findAll(s)) {
        prose(s.substring(pos, m.range.first)); val body = m.groupValues[2]
        out += if (m.groupValues[1] == "tabular") Blk.Tab(body.substringAfter("}").replace("\\hline", "").split("\\\\").map { r -> r.split("&").map { it.trim() } }.filter { r -> r.any { it.isNotBlank() } })
            else Blk.Fig(body.split(";").map { it.trim() }.filter { it.startsWith("\\draw") })
        pos = m.range.last + 1
    }
    prose(s.substring(pos)); return out
}

/** Párrafo con matemática en línea: se parte en renglones y cada uno se dibuja como texto + fórmulas. */
internal fun mathLines(p: String): List<String> {
    val segs = ArrayList<Pair<Boolean, String>>(); var pos = 0
    for (m in inlineMath.findAll(p)) { if (m.range.first > pos) p.substring(pos, m.range.first).split(' ').filter { it.isNotEmpty() }.forEach { segs += false to it }
        segs += true to (m.groupValues[1] + m.groupValues[2]); pos = m.range.last + 1 }
    if (pos < p.length) p.substring(pos).split(' ').filter { it.isNotEmpty() }.forEach { segs += false to it }
    fun esc(t: String) = t.replace("{", "").replace("}", "").replace("\\", "").replace("_", "\\_").replace("%", "\\%").replace("&", "\\&").replace("#", "\\#").replace("^", "").replace("~", " ")
    val lines = ArrayList<String>(); val cur = StringBuilder(); var n = 0
    for ((isMath, t) in segs) {
        if (n + t.length > 62 && n > 0) { lines += cur.toString(); cur.setLength(0); n = 0 }
        cur.append(if (isMath) " $t\\ " else "\\text{${esc(t)} }"); n += t.length + 1
    }
    if (cur.isNotEmpty()) lines += cur.toString()
    return lines
}

/** Vista previa del documento. */
@Composable
fun LatexDoc(tex: String, modifier: Modifier = Modifier) {
    val blocks = remember(tex) { runCatching { parse(tex) }.getOrDefault(emptyList()) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (blocks.isEmpty()) Text("Aquí verás el documento. Convierte la página o escribe LaTeX en «Código».", color = Ars.Muted)
        for (b in blocks) when (b) {
            is Blk.H -> Text(b.t, style = when (b.lvl) { 0 -> MaterialTheme.typography.headlineMedium; 1 -> MaterialTheme.typography.titleLarge; else -> MaterialTheme.typography.titleMedium }, modifier = Modifier.padding(top = if (b.lvl <= 1) 8.dp else 2.dp))
            is Blk.M -> Box(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { LatexLine(b.tex, 19f, center = true) }
            is Blk.Tab -> Column(Modifier.border(1.dp, Ars.Muted.copy(alpha = 0.5f))) { b.rows.forEach { r -> Row { r.forEach { c ->
                Box(Modifier.weight(1f).heightIn(min = 40.dp).border(0.5.dp, Ars.Muted.copy(alpha = 0.5f)).padding(8.dp), contentAlignment = Alignment.Center) {
                    if (inlineMath.containsMatchIn(c)) LatexLine(inlineMath.replace(c) { it.groupValues[1] + it.groupValues[2] }, 15f, center = true) else Text(c, style = MaterialTheme.typography.bodyMedium) } } } } }
            is Blk.Fig -> TikzPreview(b.cmds, Modifier.fillMaxWidth().height(200.dp))
            is Blk.Li -> Row { Text("•  ", color = Ars.Muted); Column { if (inlineMath.containsMatchIn(b.t)) mathLines(b.t).forEach { LatexLine(it, 16f) } else Text(b.t) } }
            is Blk.P -> if (inlineMath.containsMatchIn(b.t)) Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { mathLines(b.t).forEach { LatexLine(it, 16f) } } else Text(b.t, style = MaterialTheme.typography.bodyLarge)
        }
    }
}


/**
 * Vista LaTeX de una página, como Overleaf: el código a la izquierda (con colores y números de línea) y el PDF a la
 * derecha (hoja blanca con letra de imprenta). Pestañas: Manuscrito (tu letra), Código, PDF y Dividida (código | PDF).
 * «Formato» organiza el mismo contenido con las reglas de IEEE, APA, informe, artículo o apuntes, y «Datos» llena la portada.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LatexPane(title: String, sheet: ImageBitmap, tex: String, busy: Boolean, hasKey: Boolean, estilo: com.arsnova.ink.Plantillas.Estilo, datos: com.arsnova.ink.Plantillas.Datos,
              onFormato: (com.arsnova.ink.Plantillas.Estilo, com.arsnova.ink.Plantillas.Datos) -> Unit, onTranscribe: () -> Unit, onWhole: () -> Unit, onTex: (String) -> Unit,
              onConvert: () -> Unit, onExport: () -> Unit, onReview: (() -> Unit)? = null, onClose: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(3) }
    val clip = LocalClipboardManager.current
    var menuFormato by remember { mutableStateOf(false) }; var editDatos by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(onBack = onClose)
    @Composable fun Sheet(m: Modifier) = Box(m.clip(squircle(18)).background(Color.White).verticalScroll(rememberScrollState())) { Image(sheet, "Manuscrito", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
    @Composable fun Code(m: Modifier) = EditorOverleaf(tex, onTex, m)
    @Composable fun Pdf(m: Modifier) = VistaPdf(tex, m)
    val vacio = remember(tex) { com.arsnova.ink.Plantillas.cuerpo(tex).replace(Regex("""\\section\{Introducción\}"""), "").isBlank() }
    Column(Modifier.fillMaxSize().background(Ars.Bg).pointerInput(Unit) { detectTapGestures { } }.statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(ArsIcons.Back, "Volver") }
            Text("LaTeX · $title", style = MaterialTheme.typography.titleLarge, maxLines = 1, modifier = Modifier.weight(1f).padding(start = 4.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                Box { TextButton({ menuFormato = true }) { Text("Formato: ${estilo.nombre}") }
                    DropdownMenu(menuFormato, { menuFormato = false }) { com.arsnova.ink.Plantillas.Estilo.entries.forEach { e ->
                        DropdownMenuItem({ Text(e.nombre) }, { menuFormato = false; onFormato(e, datos) }, trailingIcon = { if (e == estilo) Icon(ArsIcons.Check, null) }) } } }
                TextButton({ editDatos = true }) { Text("Datos") }
                onReview?.let { TextButton(it, enabled = !busy) { Text("Revisar") } }
                if (hasKey) TextButton(onConvert, enabled = !busy) { Text("Con IA") }
                IconButton({ clip.setText(AnnotatedString(tex)) }, enabled = tex.isNotBlank()) { Icon(ArsIcons.Copy, "Copiar código") }
                IconButton(onExport, enabled = tex.isNotBlank()) { Icon(ArsIcons.Export, "Exportar .tex") }
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onTranscribe, enabled = !busy) { Icon(ArsIcons.Sparkle, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (busy) "Convirtiendo…" else "Convertir esta página") }
            OutlinedButton(onWhole, enabled = !busy) { Text("Todo el cuaderno") }
            if (vacio) Text("Sin internet: texto, fórmulas, tablas, listas y dibujos van a su sitio del documento.", style = MaterialTheme.typography.bodySmall, color = Ars.Muted, modifier = Modifier.weight(1f))
            else Spacer(Modifier.weight(1f))
            SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 460.dp)) {
                listOf("Manuscrito", "Código", "PDF", "Dividida").forEachIndexed { i, l -> SegmentedButton(tab == i, { tab = i }, SegmentedButtonDefaults.itemShape(i, 4)) { Text(l, maxLines = 1) } }
            }
        }
        AnimatedContent(tab, Modifier.weight(1f).padding(bottom = 12.dp), transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(100)) }, label = "vista") { t ->
            when (t) {
                0 -> Sheet(Modifier.fillMaxSize())
                1 -> Code(Modifier.fillMaxSize())
                2 -> Pdf(Modifier.fillMaxSize())
                else -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Code(Modifier.weight(1f).fillMaxHeight()); Pdf(Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
    if (editDatos) DatosDocumento(datos, { editDatos = false }) { editDatos = false; onFormato(estilo, it) }
}


/** Dibuja el subconjunto de TikZ que genera «Convertir página» (líneas, flechas, polígonos, elipses y curvas). */
@Composable
internal fun TikzPreview(cmds: List<String>, modifier: Modifier) {
    val num = Regex("""\(([-\d.]+),([-\d.]+)\)"""); val ell = Regex("""ellipse \(([-\d.]+) and ([-\d.]+)\)""")
    val shapes = remember(cmds) { cmds.map { c -> Triple(c, num.findAll(c).map { it.groupValues[1].toFloat() to it.groupValues[2].toFloat() }.toList(), ell.find(c)?.let { it.groupValues[1].toFloat() to it.groupValues[2].toFloat() }) } }
    val color = LocalTexColor.current ?: Ars.Text
    androidx.compose.foundation.Canvas(modifier) {
        val all = shapes.flatMap { (_, p, e) -> if (e != null && p.isNotEmpty()) listOf(p[0].first - e.first to p[0].second - e.second, p[0].first + e.first to p[0].second + e.second) else p }
        if (all.isEmpty()) return@Canvas
        val x0 = all.minOf { it.first }; val x1 = all.maxOf { it.first }; val y0 = all.minOf { it.second }; val y1 = all.maxOf { it.second }
        val k = minOf(size.width / (x1 - x0).coerceAtLeast(0.01f), size.height / (y1 - y0).coerceAtLeast(0.01f)) * 0.92f
        val ox = (size.width - (x1 - x0) * k) / 2; val oy = (size.height - (y1 - y0) * k) / 2
        fun o(p: Pair<Float, Float>) = androidx.compose.ui.geometry.Offset(ox + (p.first - x0) * k, oy + (y1 - p.second) * k)
        val st = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        for ((c, p, e) in shapes) {
            if (p.isEmpty()) continue
            if (e != null) { val cc = o(p[0]); drawOval(color, androidx.compose.ui.geometry.Offset(cc.x - e.first * k, cc.y - e.second * k), androidx.compose.ui.geometry.Size(2 * e.first * k, 2 * e.second * k), style = st); continue }
            val path = androidx.compose.ui.graphics.Path().apply { moveTo(o(p[0]).x, o(p[0]).y); p.drop(1).forEach { lineTo(o(it).x, o(it).y) }; if (c.contains("cycle")) close() }
            drawPath(path, color, style = st)
            if (c.contains("[->]") && p.size >= 2) { val a = o(p[p.size - 2]); val b = o(p.last()); val ang = kotlin.math.atan2(b.y - a.y, b.x - a.x); val h = 10.dp.toPx()
                for (sg in listOf(-0.45f, 0.45f)) drawLine(color, b, androidx.compose.ui.geometry.Offset(b.x - h * kotlin.math.cos(ang + sg), b.y - h * kotlin.math.sin(ang + sg)), 1.6.dp.toPx()) }
        }
    }
}
