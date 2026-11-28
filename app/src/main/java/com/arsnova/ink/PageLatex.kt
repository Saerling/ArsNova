package com.arsnova.ink

import android.content.Context
import android.graphics.RectF
import com.arsnova.data.Page
import com.arsnova.data.Stroke

/**
 * Página entera a documento LaTeX, sin internet.
 *
 * 1. La tinta se junta en grupos por cercanía (palabras de una línea, numerador/raya/denominador de una fracción),
 *    a la escala de la letra; un dibujo queda en su propio grupo aunque esté a la altura de un renglón.
 * 2. Cada grupo pasa por el decisor ([Router]): el texto lo lee ML Kit ([Recognizer]) y las fórmulas [MathInk].
 *    Lo que no se parece claramente a nada, o la fórmula que el modelo lee sin ninguna seguridad, cuenta como dibujo.
 * 3. Los grupos se ordenan en renglones; una fórmula metida en un renglón de texto sale en línea (`$…$`), una fórmula
 *    sola en su renglón sale como ecuación aparte. Los textos y fórmulas ya tecleados entran en su sitio.
 */
object PageLatex {
    /** Un grupo tal como lo vio el decisor: para revisarlo y, si se equivocó, guardarlo como muestra para entrenarlo. */
    class Grupo(val strokes: List<Stroke>, val kind: Router.Kind, val text: String = "")
    class Out(val tex: String, val text: Int, val math: Int, val drawings: Int, val groups: List<Grupo> = emptyList())
    private class G(val strokes: MutableList<Stroke>, val box: RectF)
    private class Part(val box: RectF, val kind: Router.Kind, val s: String, val strokes: List<Stroke> = emptyList(), val block: Boolean = false)

    fun escape(s: String) = buildString { for (c in s) append(when (c) {
        '\\' -> "\\textbackslash{}"; '&', '%', '$', '#', '_', '{', '}' -> "\\$c"; '~' -> "\\textasciitilde{}"; '^' -> "\\textasciicircum{}"; else -> c.toString() }) }

    private fun median(v: List<Float>) = v.sorted().let { if (it.isEmpty()) 0f else if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }

    /** Altura típica de la letra en la página (la misma idea que el decisor). */
    fun letter(ink: List<Stroke>): Float {
        val ext = ink.map { maxOf(it.bounds.width(), it.bounds.height()) }; val md = median(ext)
        return median(ink.filter { maxOf(it.bounds.width(), it.bounds.height()) >= 0.25f * md }.map { it.bounds.height() }).coerceAtLeast(8f)
    }

    /** Grupos de trazos cercanos. Lado a lado se unen si se solapan en altura y el hueco es menor que ~1,6 letras;
     *  uno encima de otro, solo si se solapan en ancho y casi se tocan (fracciones, raíces, puntos de la i). */
    fun groups(strokes: List<Stroke>): List<List<Stroke>> {
        val ink = strokes.filter { !it.hl && it.style != 11 && it.pts.size >= 6 }; if (ink.isEmpty()) return emptyList()
        val u = letter(ink); val par = IntArray(ink.size) { it }
        fun find(i: Int): Int { var x = i; while (par[x] != x) { par[x] = par[par[x]]; x = par[x] }; return x }
        val b = ink.map { it.bounds }
        for (i in ink.indices) for (j in i + 1 until ink.size) {
            val p = b[i]; val q = b[j]
            val vOver = minOf(p.bottom, q.bottom) - maxOf(p.top, q.top); val hOver = minOf(p.right, q.right) - maxOf(p.left, q.left)
            val hGap = -hOver; val vGap = -vOver
            val side = vOver > 0.25f * minOf(p.height(), q.height(), u) && hGap < 1.6f * u
            val stack = hOver > 0.3f * minOf(p.width(), q.width()).coerceAtLeast(1f) && vGap < 0.45f * u
            if (side || stack) par[find(i)] = find(j)
        }
        return ink.indices.groupBy { find(it) }.values.map { ix -> ix.map { ink[it] } }
    }

    suspend fun convert(ctx: Context, p: Page, title: String): Out {
        val router = Router.get(ctx); val math = MathInk.get(ctx)
        // lector de texto: ML Kit (Google) o el propio, entrenable (Ajustes › Escritura)
        val own = ctx.getSharedPreferences("ars", 0).getBoolean("ownText", false); val textInk = if (own) TextInk.get(ctx) else null
        suspend fun read(g: List<Stroke>): String? = if (textInk != null) textInk.recognizeStrokes(g)?.text else Recognizer.text(g)
        val parts = ArrayList<Part>(); var nt = 0; var nm = 0; var nd = 0; val seen = ArrayList<Grupo>()
        val ink = p.strokes.filter { !it.hl && it.style != 11 && it.pts.size >= 6 }
        val u = if (ink.isEmpty()) 20f else letter(ink)
        // tablas primero: sus líneas salen de la tinta y lo escrito dentro va a su celda
        val tablas = Formatos.tablas(ink, u); val rules = tablas.flatMap { it.rules }.toHashSet()
        for (g in groups(p.strokes.filter { it !in rules })) {
            val box = RectF(g[0].bounds); g.forEach { box.union(it.bounds) }
            val pr = router?.classify(g)
            var kind = when { pr == null -> Router.Kind.TEXT; pr.of(Router.Kind.FORMULA) >= 0.5f -> Router.Kind.FORMULA
                pr.of(pr.top) < 0.45f -> Router.Kind.DRAWING; else -> pr.top }
            var s = ""
            if (kind == Router.Kind.FORMULA) {
                val r = math?.recognizeStrokes(g)
                // casi sin seguridad y el decisor tampoco estaba convencido: es más probable un garabato que una fórmula
                if (r == null || r.latex.isBlank() || (r.confidence < 0.15f && (pr?.of(Router.Kind.FORMULA) ?: 0f) < 0.85f)) kind = Router.Kind.DRAWING else s = Formatos.chem(r.latex) ?: r.latex
            }
            var raw = ""
            if (kind == Router.Kind.TEXT) s = read(g)?.also { raw = it }?.let(::escape) ?: run { kind = Router.Kind.DRAWING; "" }
            if (kind == Router.Kind.CIRCUIT) kind = Router.Kind.DRAWING
            seen += Grupo(g, kind, raw)
            when (kind) { Router.Kind.TEXT -> nt++; Router.Kind.FORMULA -> nm++; else -> nd++ }
            val t = tablas.firstOrNull { it.box.contains(box.centerX(), box.centerY()) }
            if (t != null && kind != Router.Kind.DRAWING) { t.cells.getOrPut(t.cell(box.centerX(), box.centerY())) { mutableListOf() } += box.left to (if (kind == Router.Kind.FORMULA) "\$$s\$" else s); continue }
            parts += Part(box, kind, s, g)
        }
        for (t in tablas) parts += Part(t.box, Router.Kind.DRAWING, Formatos.tabular(t), block = true)
        for (it in p.items) if (it.text.isNotBlank() && it.kind != 1) parts += Part(it.bounds(), if (it.kind == 2) Router.Kind.FORMULA else Router.Kind.TEXT, if (it.kind == 2) it.text else escape(it.text))
        // renglones: grupos que se solapan en altura con el centro del renglón, de izquierda a derecha; dibujos y tablas van aparte
        val lines = ArrayList<MutableList<Part>>()
        fun alone(pt: Part) = pt.block || pt.kind == Router.Kind.DRAWING
        for (pt in parts.sortedBy { it.box.top }) {
            val l = if (alone(pt)) null else lines.lastOrNull { l -> val top = l.minOf { it.box.top }; val bot = l.maxOf { it.box.bottom }; pt.box.centerY() in top..bot && l.none(::alone) }
            if (l != null) l += pt else lines += mutableListOf(pt)
        }
        val outL = ArrayList<String>(); val bullet = ArrayList<Boolean>()
        for (l in lines.sortedBy { l -> l.minOf { it.box.top } }) {
            var xs = l.sortedBy { it.box.left }
            val one = xs.singleOrNull()
            if (one != null && one.block) { outL += one.s; bullet += false; continue }
            if (one != null && one.kind == Router.Kind.DRAWING) { val big = maxOf(one.box.width(), one.box.height()) > 1.2f * u
                if (big) { outL += Formatos.tikz(one.strokes); bullet += false }; continue }
            // un punto o guion pequeño delante del texto es una viñeta
            var isBullet = false
            if (xs.size > 1 && maxOf(xs[0].box.width(), xs[0].box.height()) < 0.5f * u && xs.drop(1).any { it.kind == Router.Kind.TEXT }) { xs = xs.drop(1); isBullet = true }
            // títulos: un renglón corto solo de texto, escrito más grande que la letra normal
            // tamaño de letra del renglón: mediana de la altura de sus trazos (los rasgos altos o bajos de una palabra no cuentan)
            val hMax = median(xs.flatMap { it.strokes }.filter { maxOf(it.bounds.width(), it.bounds.height()) >= 0.25f * u }.map { it.bounds.height() }); val plain = xs.all { it.kind == Router.Kind.TEXT }; val words = xs.joinToString(" ") { it.s }
            if (plain && !isBullet && words.length <= 70 && hMax >= 1.4f * u && !words.trimEnd().endsWith(".")) { outL += (if (hMax >= 1.8f * u) "\\section{" else "\\subsection{") + words.trim() + "}"; bullet += false; continue }
            outL += if (xs.all { it.kind != Router.Kind.TEXT }) xs.filter { it.kind == Router.Kind.FORMULA }.joinToString(" \\quad ") { it.s }.let { "\\[ $it \\]" }
                else xs.filter { it.kind != Router.Kind.DRAWING }.joinToString(" ") { if (it.kind == Router.Kind.FORMULA) "\$${it.s}\$" else it.s }
            bullet += isBullet
        }
        val body = Formatos.listas(outL, bullet).joinToString("\n\n")
        // solo el cuerpo: el preámbulo y la portada los pone el formato elegido (Plantillas)
        return Out("$body\n", nt, nm, nd, seen)
    }
}
