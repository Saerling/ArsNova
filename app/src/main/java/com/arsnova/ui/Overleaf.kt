package com.arsnova.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arsnova.ink.Plantillas

// ---------------- editor de código como el de Overleaf ----------------
private val OlCmd = Color(0xFF0B57D0); private val OlArg = Color(0xFF1D1B18); private val OlCom = Color(0xFF6A737D); private val OlMath = Color(0xFFB3261E); private val OlEnv = Color(0xFF7B1FA2)

/** Colorea el LaTeX como Overleaf: comandos en azul, entornos en morado, matemática en rojo, comentarios en gris. */
private object ResaltadoLatex : VisualTransformation {
    private val re = Regex("""(%.*$)|(\\(?:begin|end)\{[^}]*\})|(\\[a-zA-Z@]+|\\.)|(\$[^$]*\$)""", RegexOption.MULTILINE)
    override fun filter(text: AnnotatedString): TransformedText = TransformedText(buildAnnotatedString {
        append(text.text)
        for (m in re.findAll(text.text)) {
            val st = when { m.groups[1] != null -> SpanStyle(color = OlCom, fontStyle = FontStyle.Italic); m.groups[2] != null -> SpanStyle(color = OlEnv)
                m.groups[3] != null -> SpanStyle(color = OlCmd); else -> SpanStyle(color = OlMath) }
            addStyle(st, m.range.first, m.range.last + 1)
        }
    }, OffsetMapping.Identity)
}

/** Editor de LaTeX claro, con números de línea y colores, como el de Overleaf. Las líneas largas se doblan y el
 *  número queda a la altura de donde empieza cada línea, como allá. */
@Composable
fun EditorOverleaf(tex: String, onTex: (String) -> Unit, modifier: Modifier) {
    val vs = rememberScrollState(); var layout by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 20.sp, color = OlArg)
    val starts = remember(tex) { listOf(0) + tex.indices.filter { tex[it] == '\n' }.map { it + 1 } }
    val d = androidx.compose.ui.platform.LocalDensity.current
    Row(modifier.clip(squircle(18)).background(Color.White).verticalScroll(vs)) {
        Box(Modifier.width(44.dp).background(Color(0xFFF1F3F4)).padding(top = 10.dp)) {
            val l = layout
            starts.forEachIndexed { i, off -> val y = l?.let { it.getLineTop(it.getLineForOffset(off.coerceAtMost(tex.length))) } ?: (i * with(d) { 20.sp.toPx() })
                Text("${i + 1}", style = style.copy(color = Color(0xFF9AA0A6), textAlign = TextAlign.End), modifier = Modifier.fillMaxWidth().padding(end = 8.dp).offset { androidx.compose.ui.unit.IntOffset(0, y.toInt()) }) }
        }
        BasicTextField(tex, onTex, Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 10.dp),
            textStyle = style, visualTransformation = ResaltadoLatex, cursorBrush = SolidColor(OlCmd), onTextLayout = { layout = it })
    }
}

// ---------------- vista PDF como la de Overleaf ----------------
private data class Info(val clase: String, val opciones: String, val titulo: String?, val autor: String?, val fecha: String?, val resumen: String?, val claves: String?, val portada: List<String>)

private fun sinComandos(t: String) = t.replace(Regex("""\\(IEEEauthorblockN|IEEEauthorblockA|textbf|textit|emph|large|Large|LARGE|huge|Huge|bfseries|centering|par|vfill|vspace\{[^}]*\})"""), "")
    .replace("\\\\", "\n").replace(Regex("""[{}]"""), "").trim()

private fun info(src: String): Info {
    fun arg(c: String) = Regex("""\\$c\{((?:[^{}]|\{[^{}]*\})*)\}""").find(src)?.groupValues?.get(1)?.let(::sinComandos)
    val dc = Regex("""\\documentclass(\[[^\]]*\])?\{([^}]*)\}""").find(src)
    val abs = Regex("""\\begin\{abstract\}(.*?)\\end\{abstract\}""", RegexOption.DOT_MATCHES_ALL).find(src)?.groupValues?.get(1)?.trim() ?: arg("abstract")
    val kw = Regex("""\\begin\{IEEEkeywords\}(.*?)\\end\{IEEEkeywords\}""", RegexOption.DOT_MATCHES_ALL).find(src)?.groupValues?.get(1)?.trim() ?: arg("keywords")
    val tp = Regex("""\\begin\{titlepage\}(.*?)\\end\{titlepage\}""", RegexOption.DOT_MATCHES_ALL).find(src)?.groupValues?.get(1)
        ?.let { sinComandos(it).lines().map { l -> l.trim() }.filter { l -> l.isNotEmpty() } } ?: emptyList()
    val autor = listOfNotNull(arg("author"), arg("affiliation"), arg("course"), arg("professor")).joinToString("\n").ifBlank { null }
    return Info(dc?.groupValues?.get(2) ?: "article", dc?.groupValues?.get(1) ?: "", arg("title"), autor,
        arg("date") ?: arg("duedate"), abs?.takeIf { it.isNotBlank() }, kw?.takeIf { it.isNotBlank() }, tp)
}

private fun romano(n: Int): String { val v = listOf(10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I"); var x = n; val sb = StringBuilder(); for ((k, s) in v) while (x >= k) { sb.append(s); x -= k }; return sb.toString() }

/**
 * La vista previa como el PDF de Overleaf: hoja blanca sobre fondo gris, letra con serifa en negro, títulos numerados
 * según el estilo (1 / 1.1 en artículo, I. en IEEE, centrados sin número en APA, capítulos en informe), portada o bloque
 * de título, resumen, y dos columnas en IEEE.
 */
@Composable
fun VistaPdf(tex: String, modifier: Modifier) {
    val inf = remember(tex) { info(tex) }
    val blocks = remember(tex) { runCatching { parse(Plantillas.cuerpo(tex).replace(Regex("""\\begin\{titlepage\}.*?\\end\{titlepage\}""", RegexOption.DOT_MATCHES_ALL), "")) }.getOrDefault(emptyList()) }
    val ieee = inf.clase.contains("IEEE"); val apa = inf.clase == "apa7"; val report = inf.clase == "report"
    val serif = FontFamily.Serif; val black = Color(0xFF111111)
    val body = TextStyle(fontFamily = serif, fontSize = if (ieee) 12.sp else 14.sp, lineHeight = if (apa) 28.sp else if (ieee) 16.sp else 20.sp, color = black, textAlign = TextAlign.Justify)
    BoxWithConstraints(modifier.clip(squircle(18)).background(Color(0xFF5F6368))) {
        val pageW = minOf(maxWidth - 24.dp, 820.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            CompositionLocalProvider(LocalTexColor provides black, LocalContentColor provides black) {
                if (report && inf.portada.isNotEmpty()) Hoja(pageW) { Column(Modifier.fillMaxWidth().padding(vertical = 60.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    inf.portada.forEachIndexed { i, l -> Text(l, style = body.copy(textAlign = TextAlign.Center, fontSize = if (i == 1) 26.sp else 15.sp, fontWeight = if (i == 1) FontWeight.Bold else FontWeight.Normal)) } } }
                Hoja(pageW) {
                    val nums = IntArray(4); var lastLvl = 0
                    @Composable fun Bloque(b: Blk) = when (b) {
                        is Blk.H -> { if (b.lvl > 0) { nums[b.lvl]++; for (k in b.lvl + 1 until 4) nums[k] = 0 }; lastLvl = b.lvl
                            val n = (1..b.lvl).joinToString(".") { "${nums[it]}" }
                            when {
                                ieee -> Text(if (b.lvl <= 1) "${romano(nums[1])}. ${b.t.uppercase()}" else "${('A' + nums[b.lvl] - 1)}. ${b.t}", style = body.copy(textAlign = if (b.lvl <= 1) TextAlign.Center else TextAlign.Start, fontStyle = if (b.lvl > 1) FontStyle.Italic else FontStyle.Normal), modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                                apa -> Text(b.t, style = body.copy(fontWeight = FontWeight.Bold, textAlign = if (b.lvl <= 1) TextAlign.Center else TextAlign.Start), modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                                report && b.lvl == 1 -> Column(Modifier.padding(top = 20.dp)) { Text("Capítulo ${nums[1]}", style = body.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Start)); Text(b.t, style = body.copy(fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Start, lineHeight = 32.sp)) }
                                else -> Text((if (b.lvl > 0) "$n   " else "") + b.t, style = body.copy(fontWeight = FontWeight.Bold, textAlign = TextAlign.Start, fontSize = when (b.lvl) { 0 -> 22.sp; 1 -> 18.sp; 2 -> 15.sp; else -> 14.sp }), modifier = Modifier.padding(top = 10.dp))
                            } }
                        is Blk.M -> Box(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { LatexLine(b.tex, if (ieee) 15f else 18f, center = true) }
                        is Blk.P -> if (inlineMath.containsMatchIn(b.t)) Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { mathLines(b.t).forEach { LatexLine(it, if (ieee) 13f else 15f) } }
                            else Text((if (apa) "      " else "") + b.t, style = body)
                        is Blk.Li -> Row { Text("•  ", style = body); if (inlineMath.containsMatchIn(b.t)) Column { mathLines(b.t).forEach { LatexLine(it, 15f) } } else Text(b.t, style = body) }
                        is Blk.Tab -> Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).background(Color.White)) { b.rows.forEach { r -> Row { r.forEach { c ->
                            Box(Modifier.weight(1f).heightIn(min = 30.dp).background(Color.White).padding(1.dp).background(Color(0xFFF5F5F5)).padding(6.dp), contentAlignment = Alignment.Center) {
                                if (inlineMath.containsMatchIn(c)) LatexLine(inlineMath.replace(c) { it.groupValues[1] + it.groupValues[2] }, 14f, center = true) else Text(c, style = body.copy(textAlign = TextAlign.Center)) } } } } }
                        is Blk.Fig -> TikzPreview(b.cmds, Modifier.fillMaxWidth().height(if (ieee) 140.dp else 200.dp).padding(vertical = 6.dp))
                    }
                    // bloque del título (\maketitle)
                    if (!report) Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        inf.titulo?.let { Text(it, style = body.copy(fontSize = if (ieee) 22.sp else 24.sp, textAlign = TextAlign.Center, lineHeight = 30.sp, fontWeight = if (apa) FontWeight.Bold else FontWeight.Normal)) }
                        inf.autor?.let { Text(it, style = body.copy(textAlign = TextAlign.Center, fontSize = 14.sp)) }
                        inf.fecha?.let { Text(it, style = body.copy(textAlign = TextAlign.Center, fontSize = 14.sp)) }
                    }
                    inf.resumen?.let { r -> Column(Modifier.fillMaxWidth().padding(horizontal = if (ieee) 0.dp else 40.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (ieee) Text(buildAnnotatedString { pushStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)); append("Resumen—"); pop(); append(r) }, style = body.copy(fontWeight = FontWeight.Bold))
                        else { Text("Resumen", style = body.copy(fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)); Text(r, style = body.copy(fontSize = 13.sp)) }
                        inf.claves?.let { Text(buildAnnotatedString { pushStyle(SpanStyle(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold)); append(if (ieee) "Palabras clave—" else "Palabras clave: "); pop(); append(it) }, style = body.copy(fontSize = 13.sp), modifier = Modifier.padding(top = 4.dp)) }
                    } }
                    if (ieee) Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        // dos columnas: la primera mitad del contenido a la izquierda
                        val half = (blocks.size + 1) / 2
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { blocks.take(half).forEach { Bloque(it) } }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { blocks.drop(half).forEach { Bloque(it) } }
                    } else Column(verticalArrangement = Arrangement.spacedBy(if (apa) 4.dp else 10.dp)) { blocks.forEach { Bloque(it) } }
                }
            }
        }
    }
}

@Composable
private fun Hoja(w: androidx.compose.ui.unit.Dp, content: @Composable () -> Unit) =
    Column(Modifier.padding(bottom = 16.dp).width(w).heightIn(min = w * 1.414f).shadow(6.dp, RoundedCornerShape(2.dp)).background(Color.White).padding(horizontal = w * 0.11f, vertical = w * 0.1f)) { content() }

// ---------------- datos del documento ----------------
/** Título, autor, curso… para la portada del formato elegido. */
@Composable
fun DatosDocumento(d: Plantillas.Datos, onDismiss: () -> Unit, onOk: (Plantillas.Datos) -> Unit) {
    var x by remember { mutableStateOf(d) }
    AlertDialog(onDismiss, confirmButton = { TextButton({ onOk(x) }) { Text("Aplicar") } }, dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
        title = { Text("Datos del documento") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                @Composable fun F(l: String, v: String, lines: Int = 1, set: (String) -> Unit) = OutlinedTextField(v, set, Modifier.fillMaxWidth(), label = { Text(l) }, singleLine = lines == 1, minLines = lines)
                F("Título", x.titulo) { x = x.copy(titulo = it) }; F("Autor(es)", x.autor) { x = x.copy(autor = it) }
                F("Institución", x.institucion) { x = x.copy(institucion = it) }; F("Curso", x.curso) { x = x.copy(curso = it) }
                F("Profesor(a)", x.profesor) { x = x.copy(profesor = it) }; F("Fecha (vacía = hoy)", x.fecha) { x = x.copy(fecha = it) }
                F("Resumen", x.resumen, 3) { x = x.copy(resumen = it) }; F("Palabras clave", x.claves) { x = x.copy(claves = it) }
            } })
}
