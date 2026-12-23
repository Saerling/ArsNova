package com.arsnova.ink

import android.content.Context
import android.graphics.RectF
import com.arsnova.data.Page
import com.arsnova.data.Stroke

/**
 * Página entera a documento LaTeX, sin internet.
 *
 * 1. La tinta se junta en grupos por renglón (palabras de una línea, numerador/raya/denominador de una fracción),
 *    a la escala de la letra; los trazos muy grandes de un dibujo quedan aparte.
 * 2. Cada grupo pasa por el decisor ([Router]): el texto lo lee ML Kit ([Recognizer]) y las fórmulas [MathInk].
 *    Lo que no se parece a texto ni a fórmula, o la fórmula que el modelo lee sin ninguna seguridad, cuenta como dibujo.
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

    /** Grupos de trazos que se leen juntos: lo que va en el mismo renglón (hueco menor que ~1,5 letras) y, con una raya
     *  de fracción, lo de encima y lo de debajo. Dos renglones seguidos no se juntan aunque se rocen, y los trazos muy
     *  grandes (la curva de una gráfica, llaves, recuadros) quedan solos para que no junten media página. */
    fun groups(strokes: List<Stroke>): List<List<Stroke>> {
        val ink = strokes.filter { !it.hl && it.style != 11 && it.pts.size >= 6 }; if (ink.isEmpty()) return emptyList()
        val u = letter(ink); val par = IntArray(ink.size) { it }
        fun find(i: Int): Int { var x = i; while (par[x] != x) { par[x] = par[par[x]]; x = par[x] }; return x }
        val b = ink.map { it.bounds }
        val big = BooleanArray(ink.size) { b[it].height() > 6f * u || (b[it].width() > 10f * u && b[it].height() > 0.6f * u) }
        // franja de renglón de cada trazo: al menos ~1 letra de alta, para que puntos, comas y signos se queden en su línea
        val top = FloatArray(ink.size) { minOf(b[it].top, b[it].centerY() - 0.55f * u) }
        val bottom = FloatArray(ink.size) { maxOf(b[it].bottom, b[it].centerY() + 0.55f * u) }
        for (i in ink.indices) {
            if (big[i]) continue
            val p = b[i]; val bar = p.width() > 1.5f * u && p.height() < 0.45f * u
            for (j in ink.indices) {
                if (j == i || big[j]) continue
                val q = b[j]
                val gap = maxOf(q.left - p.right, p.left - q.right)
                val over = minOf(bottom[i], bottom[j]) - maxOf(top[i], top[j])
                val side = gap < 1.5f * u && over > 0.35f * minOf(bottom[i] - top[i], bottom[j] - top[j])
                val fraction = bar && minOf(p.right, q.right) - maxOf(p.left, q.left) > 0.5f * minOf(p.width(), q.width()) &&
                    kotlin.math.abs(p.centerY() - q.centerY()) < 1.7f * u
                if (side || fraction) par[find(i)] = find(j)
            }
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
            // dibujo solo si el decisor casi no ve texto ni fórmula: si duda entre las dos, se lee (antes se perdían renglones enteros)
            var kind = when { pr == null -> Router.Kind.TEXT
                pr.of(Router.Kind.TEXT) + pr.of(Router.Kind.FORMULA) < 0.2f -> Router.Kind.DRAWING
                pr.of(Router.Kind.FORMULA) >= pr.of(Router.Kind.TEXT) -> Router.Kind.FORMULA
                else -> Router.Kind.TEXT }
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
