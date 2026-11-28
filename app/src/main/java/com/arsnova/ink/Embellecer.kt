package com.arsnova.ink

import android.content.SharedPreferences
import kotlin.math.*

/**
 * Embellecer la letra sin cambiar quién la escribió: endereza cada renglón, pone las palabras sobre la misma
 * línea base, iguala tamaños, reparte los espacios, unifica la inclinación (la tuya, aprendida en Entrenar) y
 * quita el temblor. Solo mueve puntos: el trazo sigue siendo tuyo, con su presión y su forma.
 * Trabaja sobre trazos en formato x,y,presión (el mismo de [com.arsnova.data.Stroke.pts]).
 */
object Embellecer {
    /** [incl]: inclinación objetivo como dx/dy (NaN = la media de cada renglón); [fuerza] 0..1; [suavizar] 0..1. */
    data class Estilo(val incl: Float = Float.NaN, val fuerza: Float = 0.7f, val suavizar: Float = 0.5f)

    fun cargar(p: SharedPreferences) = Estilo(p.getFloat("emb_incl", Float.NaN), p.getFloat("emb_fuerza", 0.7f), p.getFloat("emb_suav", 0.5f))
    fun guardar(p: SharedPreferences, e: Estilo) = p.edit().putFloat("emb_incl", e.incl).putFloat("emb_fuerza", e.fuerza).putFloat("emb_suav", e.suavizar).apply()

    private fun pct(v: FloatArray, q: Float): Float { if (v.isEmpty()) return 0f; val s = v.sortedArray(); return s[((s.size - 1) * q).roundToInt()] }
    private fun med(v: List<Float>) = if (v.isEmpty()) 0f else v.sorted()[v.size / 2]
    private class Caja(var x0: Float, var x1: Float, var y0: Float, var y1: Float) { val cy get() = (y0 + y1) / 2; val h get() = y1 - y0 }
    private fun caja(s: FloatArray): Caja { val c = Caja(Float.MAX_VALUE, -Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE)
        var i = 0; while (i + 1 < s.size) { c.x0 = min(c.x0, s[i]); c.x1 = max(c.x1, s[i]); c.y0 = min(c.y0, s[i + 1]); c.y1 = max(c.y1, s[i + 1]); i += 3 }; return c }
    private fun ys(w: List<FloatArray>) = w.flatMap { s -> (1 until s.size step 3).map { s[it] } }.toFloatArray()
    private fun xform(w: List<FloatArray>, f: (Float, Float) -> Pair<Float, Float>) = w.forEach { s -> var i = 0; while (i + 1 < s.size) { val (a, b) = f(s[i], s[i + 1]); s[i] = a; s[i + 1] = b; i += 3 } }

    /** Altura típica de letra (mediana de los trazos que no son puntos ni tildes). */
    fun letra(st: List<FloatArray>): Float { val hs = st.map { caja(it).h }.filter { it > 1f }; val m = hs.maxOrNull() ?: return 30f
        return med(hs.filter { it > 0.15f * m }).coerceAtLeast(6f) }

    /** Inclinación de la escritura (dx por cada dy) a partir de los tramos casi verticales, como los palos de l, d, t. */
    fun inclinacion(st: List<FloatArray>, u: Float = letra(st)): Float {
        val v = ArrayList<Pair<Float, Float>>()
        for (s in st) { var i = 0; while (i + 4 < s.size) { val dx = s[i + 3] - s[i]; val dy = s[i + 4] - s[i + 1]; val l = hypot(dx, dy)
            if (abs(dy) > 2f * abs(dx) && l > 0.03f * u) v += (dx / dy) to l; i += 3 } }
        if (v.isEmpty()) return 0f
        v.sortBy { it.first }; var acc = 0f; val tot = v.sumOf { it.second.toDouble() }.toFloat()
        for ((k, l) in v) { acc += l; if (acc >= tot / 2) return k.coerceIn(-0.8f, 0.8f) }; return 0f
    }

    /** Renglones (por solape vertical) y, dentro de cada uno, palabras (por cercanía horizontal). Índices sobre [st]. */
    fun renglones(st: List<FloatArray>, u: Float = letra(st)): List<List<List<Int>>> {
        val cs = st.map { caja(it) }; val lines = ArrayList<Pair<Caja, MutableList<Int>>>()
        for (i in st.indices.sortedBy { cs[it].cy }) { val c = cs[i]
            val l = lines.firstOrNull { (b, _) -> min(b.y1, c.y1) - max(b.y0, c.y0) > 0.4f * min(max(c.h, 1f), max(b.h, 1f)) || abs(c.cy - b.cy) < 0.45f * u }
            if (l == null) lines += Caja(c.x0, c.x1, c.y0, c.y1) to mutableListOf(i)
            else { l.second += i; if (c.h < 2.2f * u) { l.first.y0 = min(l.first.y0, c.y0); l.first.y1 = max(l.first.y1, c.y1) } } }
        return lines.sortedBy { it.first.cy }.map { (_, ids) ->
            val words = ArrayList<MutableList<Int>>(); var right = -Float.MAX_VALUE
            for (i in ids.sortedBy { cs[it].x0 }) { if (words.isEmpty() || cs[i].x0 > right + 0.45f * u) { words += mutableListOf(i); right = cs[i].x1 } else { words.last() += i; right = max(right, cs[i].x1) } }
            words }
    }

    fun aplicar(src: List<FloatArray>, e: Estilo): List<FloatArray> {
        val st = src.map { it.copyOf() }; if (st.isEmpty()) return st
        val u = letra(st); val f = e.fuerza.coerceIn(0f, 1f)
        for (line in renglones(st, u)) {
            val words = line.map { w -> w.map { st[it] } }
            // 1. enderezar el renglón: recta por la línea base de cada palabra
            fun base(w: List<FloatArray>) = pct(ys(w), 0.8f)
            if (words.size >= 2) {
                val xs = words.map { w -> w.map { caja(it) }.let { cs -> (cs.minOf { it.x0 } + cs.maxOf { it.x1 }) / 2 } }; val bs = words.map { base(it) }
                val mx = xs.average().toFloat(); val my = bs.average().toFloat()
                val sxx = xs.sumOf { ((it - mx) * (it - mx)).toDouble() }; val sxy = xs.indices.sumOf { ((xs[it] - mx) * (bs[it] - my)).toDouble() }
                val a = if (sxx > 1e-3) atan(sxy / sxx).toFloat().coerceIn(-0.26f, 0.26f) * f else 0f
                if (abs(a) > 0.002f) { val c = cos(-a); val s = sin(-a); xform(words.flatten()) { x, y -> mx + (x - mx) * c - (y - my) * s to my + (x - mx) * s + (y - my) * c } }
            }
            // 2. inclinación pareja: cada palabra a la tuya (o a la media del renglón)
            val kLine = if (e.incl.isNaN()) inclinacion(words.flatten(), u) else e.incl
            for (w in words) { val k = inclinacion(w, u); val b = base(w); val d = (k - kLine) * f; if (abs(d) > 0.01f) xform(w) { x, y -> x - (y - b) * d to y } }
            // 3. mismo tamaño y misma línea base
            val bs = words.map { base(it) }; val hs = words.map { w -> ys(w).let { pct(it, 0.8f) - pct(it, 0.2f) } }
            val B = med(bs); val H = med(hs.filter { it > 1f })
            words.forEachIndexed { i, w -> val l = w.minOf { caja(it).x0 }
                val k = if (hs[i] > 1f && H > 1f) (H / hs[i]).pow(f).coerceIn(0.85f, 1.2f) else 1f
                val dy = (B - bs[i]) * f; xform(w) { x, y -> l + (x - l) * k to bs[i] + (y - bs[i]) * k + dy } }
            // 4. espacios parejos entre palabras
            if (words.size >= 3) {
                val cs = words.map { w -> w.minOf { caja(it).x0 } to w.maxOf { caja(it).x1 } }
                val gaps = (0 until cs.size - 1).map { cs[it + 1].first - cs[it].second }; val G = med(gaps)
                var shift = 0f
                for (i in 1 until words.size) { val g = gaps[i - 1]; shift += (max(g + (G - g) * f * 0.7f, 0.3f * u) - g)
                    if (abs(shift) > 0.01f) xform(words[i]) { x, y -> x + shift to y } }
            }
        }
        // 5. quitar el temblor sin redondear las esquinas de más (dos o tres pasadas de un filtro 1-2-1)
        val passes = (e.suavizar.coerceIn(0f, 1f) * 3).roundToInt()
        for (s in st) { val n = s.size / 3; if (n < 5) continue
            repeat(passes) { val x = FloatArray(n) { s[it * 3] }; val y = FloatArray(n) { s[it * 3 + 1] }
                for (i in 1 until n - 1) { s[i * 3] = 0.25f * x[i - 1] + 0.5f * x[i] + 0.25f * x[i + 1]; s[i * 3 + 1] = 0.25f * y[i - 1] + 0.5f * y[i] + 0.25f * y[i + 1] } } }
        return st
    }
}
