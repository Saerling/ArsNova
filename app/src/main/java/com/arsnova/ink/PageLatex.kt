package com.arsnova.ink

import android.content.Context
import com.arsnova.data.Page

/**
 * Página entera a documento LaTeX, sin internet: cada renglón pasa por el decisor ([Router]); el texto lo lee ML Kit
 * ([Recognizer]) y queda como párrafo, las fórmulas las lee [MathInk] y quedan como ecuación. Los dibujos y
 * circuitos se dejan como comentario. Los textos y fórmulas ya tecleados de la página entran en su sitio.
 */
object PageLatex {
    class Out(val tex: String, val text: Int, val math: Int, val drawings: Int)

    fun escape(s: String) = buildString { for (c in s) append(when (c) {
        '\\' -> "\\textbackslash{}"; '&', '%', '$', '#', '_', '{', '}' -> "\\$c"; '~' -> "\\textasciitilde{}"; '^' -> "\\textasciicircum{}"; else -> c.toString() }) }

    suspend fun convert(ctx: Context, p: Page, title: String): Out {
        val router = Router.get(ctx); val math = MathInk.get(ctx)
        val blocks = ArrayList<Pair<Float, String>>(); var nt = 0; var nm = 0; var nd = 0
        for ((box, row) in Recognizer.rows(p.strokes.toList())) {
            val pr = router?.classify(row)
            val kind = when { pr == null -> Router.Kind.TEXT; pr.of(Router.Kind.FORMULA) >= 0.5f -> Router.Kind.FORMULA; else -> pr.top }
            val b = when (kind) {
                Router.Kind.FORMULA -> math?.recognizeStrokes(row)?.latex?.takeIf { it.isNotBlank() }?.let { nm++; "\\[ $it \\]" }
                Router.Kind.TEXT -> Recognizer.text(row)?.let { nt++; escape(it) }
                else -> { nd++; "% (dibujo)" }
            } ?: "% (no se pudo leer este renglón)"
            blocks += box.top to b
        }
        for (it in p.items) when (it.kind) { 0 -> if (it.text.isNotBlank()) blocks += it.y to escape(it.text); 2 -> if (it.text.isNotBlank()) blocks += it.y to "\\[ ${it.text} \\]" }
        val body = blocks.sortedBy { it.first }.joinToString("\n\n") { it.second }
        return Out("\\section{${escape(title)}}\n\n$body\n", nt, nm, nd)
    }
}
