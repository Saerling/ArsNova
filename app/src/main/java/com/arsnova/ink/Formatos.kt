package com.arsnova.ink

import android.graphics.RectF
import com.arsnova.data.Stroke
import kotlin.math.*

/**
 * Otros formatos de «Convertir página», además de texto y fórmulas:
 *  - **tablas**: líneas rectas horizontales y verticales que forman una cuadrícula → `tabular`, con lo escrito en cada celda;
 *  - **listas**: renglones que empiezan con guion, viñeta o número → `itemize` / `enumerate`;
 *  - **química**: una fórmula hecha solo de símbolos de elementos, subíndices y flechas → letras rectas (H₂SO₄, no H₂SO₄ en cursiva);
 *  - **dibujos** → TikZ: cada trazo se endereza si es una figura (línea, flecha, rectángulo, elipse, polígono) y si no, se
 *    simplifica a una curva suave. La vista previa de la app dibuja este mismo subconjunto de TikZ.
 */
object Formatos {
    // ---------------- química ----------------
    private val ELEMENTOS = ("H He Li Be B C N O F Ne Na Mg Al Si P S Cl Ar K Ca Sc Ti V Cr Mn Fe Co Ni Cu Zn Ga Ge As Se Br Kr Rb Sr Y Zr Nb Mo Tc Ru Rh Pd Ag Cd " +
        "In Sn Sb Te I Xe Cs Ba La Ce Pr Nd Pm Sm Eu Gd Tb Dy Ho Er Tm Yb Lu Hf Ta W Re Os Ir Pt Au Hg Tl Pb Bi Po At Rn Fr Ra Ac Th Pa U Np Pu Am Cm Bk Cf " +
        "Es Fm Md No Lr Rf Db Sg Bh Hs Mt Ds Rg Cn Nh Fl Mc Lv Ts Og").split(" ").toHashSet()
    private val FLECHAS = setOf("\\rightarrow", "\\leftarrow", "\\leftrightarrow", "\\rightleftharpoons", "\\longrightarrow", "\\Rightarrow")
    private val PERMITIDOS = setOf("_", "^", "{", "}", "(", ")", "[", "]", "+", "-", "=", "\\cdot", ",") + FLECHAS

    /** Si la fórmula es química, la misma con los elementos en letra recta; si no, null. */
    fun chem(tex: String): String? {
        val t = MathInk.tokenize(tex); var elems = 0; var sub = false; var arrow = false; var i = 0
        while (i < t.size) {
            val x = t[i]
            when {
                x.length == 1 && x[0].isUpperCase() -> { val two = t.getOrNull(i + 1)?.let { n -> if (n.length == 1 && n[0].isLowerCase()) x + n else null }
                    if (two != null && two in ELEMENTOS) { elems++; i += 2; continue }; if (x !in ELEMENTOS) return null; elems++ }
                x.length == 1 && x[0].isDigit() -> { if (t.getOrNull(i - 1) == "_" || (t.getOrNull(i - 1) == "{" && t.getOrNull(i - 2) == "_")) sub = true }
                x in FLECHAS -> arrow = true
                x in PERMITIDOS -> {}
                else -> return null
            }
            i++
        }
        if (elems == 0 || !(sub || arrow || elems >= 3)) return null
        return "\\mathrm{$tex}"
    }

    // ---------------- listas ----------------
    private val VINETA = Regex("""^\s*([-–•·*]|\\textasciitilde\{\})\s*(.*)$""")
    private val NUMERO = Regex("""^\s*(\d{1,2}|[a-z])\s*[.)]\s+(.*)$""")
    /** (0 = viñetas, 1 = numerada, texto sin la marca) si el renglón es un punto de lista. */
    fun item(line: String): Pair<Int, String>? =
        VINETA.find(line)?.let { 0 to it.groupValues[2] } ?: NUMERO.find(line)?.let { 1 to it.groupValues[2] }

    /** Junta los puntos de lista seguidos en su entorno. */
    fun listas(lines: List<String>, bullet: List<Boolean>): List<String> {
        val out = ArrayList<String>(); var env = -1; val acc = ArrayList<String>()
        fun flush() { if (env >= 0) { val e = if (env == 0) "itemize" else "enumerate"; out += "\\begin{$e}\n" + acc.joinToString("\n") { "  \\item $it" } + "\n\\end{$e}" }; env = -1; acc.clear() }
        lines.forEachIndexed { k, l ->
            val it = if (bullet[k]) 0 to l else if (l.startsWith("\\") || l.startsWith("%")) null else item(l)
            if (it == null) { flush(); out += l } else { if (env != it.first) flush(); env = it.first; acc += it.second }
        }
        flush(); return out
    }

    // ---------------- tablas ----------------
    class Tabla(val box: RectF, val rows: List<Float>, val cols: List<Float>, val rules: List<Stroke>) {
        val cells = HashMap<Pair<Int, Int>, MutableList<Pair<Float, String>>>()
        fun cell(x: Float, y: Float) = (rows.indexOfLast { it <= y }.coerceIn(0, rows.size - 2)) to (cols.indexOfLast { it <= x }.coerceIn(0, cols.size - 2))
    }
    private fun recta(s: Stroke): Boolean {
        val p = s.pts; val n = p.size / 3; if (n < 2) return false
        var len = 0f; for (i in 1 until n) len += hypot(p[3 * i] - p[3 * i - 3], p[3 * i + 1] - p[3 * i - 2])
        return len > 0 && hypot(p[3 * n - 3] - p[0], p[3 * n - 2] - p[1]) > 0.92f * len
    }
    private fun merge(v: List<Float>, tol: Float): List<Float> { val out = ArrayList<Float>(); for (x in v.sorted()) if (out.isEmpty() || x - out.last() > tol) out += x else out[out.size - 1] = (out.last() + x) / 2; return out }

    /** Cuadrículas de líneas rectas (al menos 2 horizontales y 2 verticales que se cruzan). [u] = altura de la letra. */
    fun tablas(ink: List<Stroke>, u: Float): List<Tabla> {
        val rules = ink.filter { s -> val b = s.bounds; maxOf(b.width(), b.height()) > 3 * u && recta(s) && (b.height() < 0.15f * b.width() || b.width() < 0.15f * b.height()) }
        if (rules.size < 4) return emptyList()
        val par = IntArray(rules.size) { it }; fun find(i: Int): Int { var x = i; while (par[x] != x) x = par[x]; return x }
        for (i in rules.indices) for (j in i + 1 until rules.size) { val a = RectF(rules[i].bounds).apply { inset(-0.4f * u, -0.4f * u) }; if (RectF.intersects(a, rules[j].bounds)) par[find(i)] = find(j) }
        return rules.indices.groupBy { find(it) }.values.mapNotNull { ix ->
            val rs = ix.map { rules[it] }; val h = rs.filter { it.bounds.height() < it.bounds.width() }; val v = rs - h.toSet()
            if (h.size < 2 || v.size < 2) return@mapNotNull null
            val box = RectF(rs[0].bounds); rs.forEach { box.union(it.bounds) }
            val rows = merge(h.map { it.bounds.centerY() } + listOf(box.top, box.bottom), 0.6f * u); val cols = merge(v.map { it.bounds.centerX() } + listOf(box.left, box.right), 0.6f * u)
            if (rows.size < 2 || cols.size < 2) null else Tabla(box, rows, cols, rs)
        }
    }

    fun tabular(t: Tabla): String {
        val nr = t.rows.size - 1; val nc = t.cols.size - 1
        val filas = (0 until nr).map { r -> (0 until nc).joinToString(" & ") { c -> t.cells[r to c]?.sortedBy { it.first }?.joinToString(" ") { it.second } ?: "" } }
            .filterIndexed { r, f -> f.replace("&", "").isNotBlank() || r in 1 until nr - 1 }
        return "\\begin{tabular}{|" + "c|".repeat(nc) + "}\n\\hline\n" + filas.joinToString("\n") { "$it \\\\ \\hline" } + "\n\\end{tabular}"
    }

    // ---------------- dibujos → TikZ ----------------
    private fun f(v: Float) = "%.2f".format(java.util.Locale.US, v).trimEnd('0').trimEnd('.').ifEmpty { "0" }
    /** Ramer-Douglas-Peucker sobre puntos x, y. */
    private fun rdp(p: FloatArray, tol: Float): FloatArray {
        val n = p.size / 2; if (n < 3) return p; val keep = BooleanArray(n); keep[0] = true; keep[n - 1] = true
        fun go(a: Int, b: Int) { if (b <= a + 1) return; var best = -1; var dmax = tol
            val ax = p[2 * a]; val ay = p[2 * a + 1]; val dx = p[2 * b] - ax; val dy = p[2 * b + 1] - ay; val l = hypot(dx, dy).coerceAtLeast(1e-3f)
            for (i in a + 1 until b) { val d = abs((p[2 * i] - ax) * dy - (p[2 * i + 1] - ay) * dx) / l; if (d > dmax) { dmax = d; best = i } }
            if (best >= 0) { keep[best] = true; go(a, best); go(best, b) } }
        go(0, n - 1); return p.indices.filter { keep[it / 2] }.map { p[it] }.toFloatArray()
    }

    /** Un dibujo (sus trazos) como `tikzpicture`, en centímetros (la hoja mide 21 cm de ancho). */
    fun tikz(strokes: List<Stroke>): String {
        val box = RectF(strokes[0].bounds); strokes.forEach { box.union(it.bounds) }
        val k = 21f / Ink.PAGE_W
        fun pt(x: Float, y: Float) = "(${f((x - box.left) * k)},${f((box.bottom - y) * k)})"
        val cmds = strokes.filter { it.style != 11 && it.pts.size >= 6 }.map { s ->
            val fit = runCatching { Shapes.fit(s.pts, s.pts.size) }.getOrNull()
            val q = fit?.pts?.takeIf { fit.kind != Shapes.NONE && it.size >= 4 }
            when {
                q != null && fit.kind == Shapes.ELLIPSE -> { var l = Float.MAX_VALUE; var r = -l; var t = l; var b = -l; var i = 0
                    while (i + 1 < q.size) { l = min(l, q[i]); r = max(r, q[i]); t = min(t, q[i + 1]); b = max(b, q[i + 1]); i += 2 }
                    "\\draw ${pt((l + r) / 2, (t + b) / 2)} ellipse (${f((r - l) / 2 * k)} and ${f((b - t) / 2 * k)});" }
                q != null -> { val pts = (0 until q.size / 2).joinToString(" -- ") { pt(q[2 * it], q[2 * it + 1]) }
                    "\\draw" + (if (fit.kind == Shapes.ARROW) "[->]" else "") + " $pts" + (if (fit.closed) " -- cycle;" else ";") }
                else -> { val raw = FloatArray(s.pts.size / 3 * 2) { s.pts[(it / 2) * 3 + (it % 2)] }; val sp = rdp(raw, 1.5f)
                    if (sp.size == 4) "\\draw ${pt(sp[0], sp[1])} -- ${pt(sp[2], sp[3])};"
                    else "\\draw plot[smooth] coordinates {" + (0 until sp.size / 2).joinToString(" ") { pt(sp[2 * it], sp[2 * it + 1]) } + "};" }
            }
        }
        return "\\begin{tikzpicture}\n" + cmds.joinToString("\n") { "  $it" } + "\n\\end{tikzpicture}"
    }
}
