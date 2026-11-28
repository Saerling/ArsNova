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
    private class Part(val box: RectF, val kind: Router.Kind, val s: String)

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
        for (g in groups(p.strokes.toList())) {
            val box = RectF(g[0].bounds); g.forEach { box.union(it.bounds) }
            val pr = router?.classify(g)
            var kind = when { pr == null -> Router.Kind.TEXT; pr.of(Router.Kind.FORMULA) >= 0.5f -> Router.Kind.FORMULA
                pr.of(pr.top) < 0.45f -> Router.Kind.DRAWING; else -> pr.top }
            var s = ""
            if (kind == Router.Kind.FORMULA) {
                val r = math?.recognizeStrokes(g)
                // casi sin seguridad y el decisor tampoco estaba convencido: es más probable un garabato que una fórmula
                if (r == null || r.latex.isBlank() || (r.confidence < 0.15f && (pr?.of(Router.Kind.FORMULA) ?: 0f) < 0.85f)) kind = Router.Kind.DRAWING else s = r.latex
            }
            var raw = ""
            if (kind == Router.Kind.TEXT) s = read(g)?.also { raw = it }?.let(::escape) ?: run { kind = Router.Kind.DRAWING; "" }
            seen += Grupo(g, if (kind == Router.Kind.CIRCUIT) Router.Kind.DRAWING else kind, raw)
            when (kind) { Router.Kind.TEXT -> nt++; Router.Kind.FORMULA -> nm++; else -> nd++ }
            parts += Part(box, if (kind == Router.Kind.CIRCUIT) Router.Kind.DRAWING else kind, s)
        }
        for (it in p.items) if (it.text.isNotBlank() && it.kind != 1) parts += Part(it.bounds(), if (it.kind == 2) Router.Kind.FORMULA else Router.Kind.TEXT, if (it.kind == 2) it.text else escape(it.text))
        // renglones: grupos que se solapan en altura con el centro del renglón, de izquierda a derecha
        val lines = ArrayList<MutableList<Part>>()
        for (pt in parts.sortedBy { it.box.top }) {
            val l = lines.lastOrNull { l -> val top = l.minOf { it.box.top }; val bot = l.maxOf { it.box.bottom }; pt.box.centerY() in top..bot && pt.kind != Router.Kind.DRAWING && l.none { it.kind == Router.Kind.DRAWING } }
            if (l != null) l += pt else lines += mutableListOf(pt)
        }
        val body = lines.sortedBy { l -> l.minOf { it.box.top } }.mapNotNull { l ->
            val xs = l.sortedBy { it.box.left }
            when {
                xs.all { it.kind == Router.Kind.DRAWING } -> "% (dibujo)"
                xs.all { it.kind != Router.Kind.TEXT } -> xs.filter { it.kind == Router.Kind.FORMULA }.joinToString(" \\quad ") { it.s }.let { "\\[ $it \\]" }
                else -> xs.filter { it.kind != Router.Kind.DRAWING }.joinToString(" ") { if (it.kind == Router.Kind.FORMULA) "\$${it.s}\$" else it.s }
            }
        }.fold(ArrayList<String>()) { a, s -> if (!(s == "% (dibujo)" && a.lastOrNull() == s)) a += s; a }.joinToString("\n\n")
        return Out("\\section{${escape(title)}}\n\n$body\n", nt, nm, nd, seen)
    }
}
