package com.arsnova.ink

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/**
 * El "decisor": dice si un grupo de trazos es texto, fórmula, circuito o dibujo, para mandarlo a quien sabe leerlo.
 *
 * Port a Kotlin del enrutador de AbelNotes (github.com/abelnotes/abelnotes, AGPL-3.0:
 * packages/circuit_engine/src/region_router.c y abnn.c) con su modelo `region_router.abnn`. Mira tres cosas del
 * grupo: 24 medidas de los trazos (rectas, curvas, puntos, renglones…), una vista de 64×64 del grupo entero y una
 * franja de 32×192 a tamaño de letra; una red pequeña (≈104 000 parámetros) las combina.
 */
class Router private constructor(private val inits: Map<Int, Pair<IntArray, FloatArray>>, private val nodes: List<Node>, private val inputs: IntArray, private val output: Int) {
    enum class Kind { TEXT, FORMULA, CIRCUIT, DRAWING }
    /** Probabilidades por clase. En el decisor las clases son [Kind]; en el de figuras, [FIGURAS]. */
    class Probs(val p: FloatArray) {
        val best get() = p.indices.maxBy { p[it] }
        val top get() = Kind.entries[best]
        fun of(k: Kind) = p[k.ordinal]
        override fun toString() = p.joinToString { "%.2f".format(it) }
    }
    val classes get() = inits[nodes.last().ins[1]]?.first?.get(0) ?: 0
    private class Node(val op: Int, val ins: IntArray, val out: Int, val attrs: Map<Int, LongArray>)
    private class T(val shape: IntArray, val d: FloatArray)

    companion object {
        const val ASSET = "models/region_router.abnn"
        const val ASSET_FIGURAS = "models/figuras.abnn"
        /** Clases del modelo de figuras (tools/entrenar/entrenar_grupos.py usa el mismo orden). */
        val FIGURAS = listOf("linea", "flecha", "circulo", "elipse", "rectangulo", "triangulo", "rombo", "pentagono", "hexagono", "estrella", "otro")
        @Volatile private var inst: Router? = null
        @Volatile private var fig: Router? = null
        /** Modelos entrenados con tu letra (Ajustes › Modelos); si no cargaste ninguno se usa el de serie. */
        fun custom(ctx: Context) = java.io.File(ctx.filesDir, ASSET)
        fun figFile(ctx: Context) = java.io.File(ctx.filesDir, "models/figuras.abnn")
        fun reset() { inst = null; fig = null }
        fun get(ctx: Context): Router? = inst ?: synchronized(this) { inst ?: runCatching {
            custom(ctx).takeIf { it.isFile }?.let { f -> runCatching { parse(f.readBytes()).takeIf { it.classes == 4 } }.getOrNull() } ?: parse(ctx.assets.open(ASSET).use { it.readBytes() }) }.getOrNull()?.also { inst = it } }
        /** Modelo de figuras: el tuyo si cargaste uno, si no el de serie. */
        fun figures(ctx: Context): Router? = fig ?: synchronized(this) { fig ?: runCatching {
            figFile(ctx).takeIf { it.isFile }?.let { f -> runCatching { parse(f.readBytes()).takeIf { it.classes == FIGURAS.size } }.getOrNull() }
                ?: parse(ctx.assets.open(ASSET_FIGURAS).use { it.readBytes() }).takeIf { it.classes == FIGURAS.size } }.getOrNull()?.also { fig = it } }

        // operaciones que usa este modelo (abnn.c)
        private const val CONV = 0; private const val RELU = 6; private const val REDUCEMEAN = 11; private const val GEMM = 12; private const val CONCAT = 19; private const val MAXPOOL = 22
        private const val A_PADS = 5; private const val A_STRIDES = 4; private const val A_KERNEL = 3; private const val A_TRANS_B = 11

        fun parse(b: ByteArray): Router {
            val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            require(String(b, 0, 4, Charsets.US_ASCII) == "ABNN") { "No es un modelo ABNN" }
            bb.position(4); val ver = bb.int; bb.int; val ni = bb.int; val nn = bb.int
            val ins: IntArray; val out: Int
            if (ver >= 2) { val k = bb.int; ins = IntArray(k) { bb.int }; out = bb.int } else { ins = intArrayOf(bb.int); out = bb.int }
            val inits = HashMap<Int, Pair<IntArray, FloatArray>>()
            repeat(ni) {
                val id = bb.int; val dt = bb.get().toInt(); val nd = bb.get().toInt() and 0xFF
                val dims = IntArray(nd) { bb.long.toInt() }; val n = dims.fold(1) { a, x -> a * x }
                if (dt == 0) inits[id] = dims to FloatArray(n) { bb.float } else repeat(n) { bb.long }
            }
            val nodes = ArrayList<Node>(nn)
            repeat(nn) {
                val op = bb.get().toInt() and 0xFF; val nIn = bb.get().toInt() and 0xFF; val ii = IntArray(nIn) { bb.int }
                val nOut = bb.get().toInt() and 0xFF; val oo = IntArray(nOut) { bb.int }; val na = bb.get().toInt() and 0xFF
                val at = HashMap<Int, LongArray>()
                repeat(na) { val k = bb.get().toInt() and 0xFF
                    when (bb.get().toInt()) { 0 -> at[k] = longArrayOf(bb.long); 1 -> { val c = bb.get().toInt() and 0xFF; at[k] = LongArray(c) { bb.long } }; else -> at[k] = longArrayOf(java.lang.Float.floatToIntBits(bb.float).toLong()) } }
                require(op in setOf(CONV, RELU, REDUCEMEAN, GEMM, CONCAT, MAXPOOL)) { "Operación $op no soportada" }
                nodes += Node(op, ii, oo[0], at)
            }
            return Router(inits, nodes, ins, out)
        }

        // ---------- entradas (region_router.c) ----------
        const val NF = 24; const val GH = 64; const val GW = 64; const val LH = 32; const val LW = 192; private const val U_PX = 10.0

        private fun median(v: DoubleArray): Double { val s = v.sorted(); val n = s.size; return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0 }
        private fun medianF(v: FloatArray): Float { val s = v.sorted(); val n = s.size; return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2f }

        /** Las tres entradas de un grupo: [xy] puntos intercalados, [starts] dónde empieza cada trazo. null si no hay tinta. */
        fun inputs(xy: FloatArray, starts: IntArray): Triple<FloatArray, FloatArray, FloatArray>? {
            val n = starts.size; val np = xy.size / 2; if (n == 0 || np == 0) return null
            fun end(s: Int) = if (s + 1 < n) starts[s + 1] else np
            val bx = Array(n) { s -> val a = starts[s]; val b = end(s); if (b <= a) return null
                var x0 = xy[2 * a]; var y0 = xy[2 * a + 1]; var x1 = x0; var y1 = y0
                for (i in a + 1 until b) { val x = xy[2 * i]; val y = xy[2 * i + 1]; if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y }
                floatArrayOf(x0, y0, x1, y1) }
            val ax0 = bx.minOf { it[0] }; val ay0 = bx.minOf { it[1] }; val ax1 = bx.maxOf { it[2] }; val ay1 = bx.maxOf { it[3] }
            // escala de la letra: mediana de altura de los trazos que no son diminutos
            val ext = FloatArray(n) { val h = bx[it][3] - bx[it][1]; val w = bx[it][2] - bx[it][0]; if (h > w) h else w }
            val md = medianF(ext); val thr = 0.25f * (if (md > 1e-3f) md else 1e-3f)
            val big = (0 until n).filter { ext[it] >= thr }.map { bx[it][3] - bx[it][1] }.toFloatArray()
            var u = (if (big.isNotEmpty()) medianF(big) else medianF(ext)).toDouble(); if (u <= 1e-2) u = 1e-2
            var w = (ax1 - ax0).toDouble(); var h = (ay1 - ay0).toDouble(); if (w < 1e-3) w = 1e-3; if (h < 1e-3) h = 1e-3
            var sl = 0.0; var hb = 0.0; var vb = 0.0; var dg = 0.0; var turn = 0.0; var ncl = 0.0; var ndot = 0.0; var nsm = 0.0; var nhb = 0
            val L = DoubleArray(n); val lhs = DoubleArray(n); val cy = DoubleArray(n)
            for (s in 0 until n) { val a = starts[s]; val b = end(s)
                var len = 0.0; var tr = 0.0; var pang = 0.0; var pseg = 0.0
                for (i in a until b - 1) { val dx = xy[2 * i + 2] - xy[2 * i]; val dy = xy[2 * i + 3] - xy[2 * i + 1]
                    val sg = hypot(dx, dy); val ang = atan2(dy, dx).toDouble()
                    if (i > a && sg > 1e-4f && pseg > 1e-4) { val da = ang - pang; tr += abs(atan2(sin(da), cos(da))) }
                    len += sg; pang = ang; pseg = sg.toDouble() }
                val ex = xy[2 * (b - 1)] - xy[2 * a]; val ey = xy[2 * (b - 1) + 1] - xy[2 * a + 1]; val e2e = hypot(ex, ey).toDouble()
                val sw = bx[s][2] - bx[s][0]; val sh = bx[s][3] - bx[s][1]
                L[s] = len; val straight = len > 2 * u && e2e > 0.95 * len
                if (straight) sl += len
                if (straight && sh < 0.25f * sw) hb += len
                if (straight && sw < 0.25f * sh) vb += len
                if (straight && sh >= 0.25f * sw && sw >= 0.25f * sh) dg += len
                if (straight && sh < 0.25f * sw && sw > 1.5 * u) nhb++
                if (len > 1.5 * u && e2e < 0.15 * len) ncl++
                val mx = if (sw > sh) sw else sh
                if (mx < 0.3 * u) ndot++; if (mx < 0.6 * u) nsm++
                turn += tr; lhs[s] = ln(if (sh > 1e-3f) sh.toDouble() else 1e-3); cy[s] = ((bx[s][3] + bx[s][1]) / 2f).toDouble() }
            var tot = L.sum(); val lmax = L.max(); val long4 = L.filter { it > 4 * u }.sum(); if (tot < 1e-3) tot = 1e-3
            val lmed = median(L); val band = median(cy)
            val off = cy.count { abs(it - band) > 0.6 * u }.toDouble() / n
            val nb = max(ceil(h / u).toInt(), 1); val hit = BooleanArray(nb); var nrows = 0
            val e0 = ay0; val e1 = ay1 + 1e-3f
            for (s in 0 until n) { val v = cy[s].toFloat(); if (!(v >= e0 && v <= e1)) continue
                var k = ((v - e0) / (e1 - e0) * nb).toInt(); if (k >= nb) k = nb - 1
                val lo = e0 + (e1 - e0) * (k.toFloat() / nb); val hi = e0 + (e1 - e0) * ((k + 1).toFloat() / nb)
                if (v < lo && k > 0) k-- else if (v >= hi && k < nb - 1) k++
                if (!hit[k]) nrows++; hit[k] = true }
            val cym = cy.average(); val cys = sqrt(cy.sumOf { (it - cym) * (it - cym) } / n)
            val lm = lhs.average(); val lsd = sqrt(lhs.sumOf { (it - lm) * (it - lm) } / n)
            val wu = w / u; val area = w * h / u / u
            val f = doubleArrayOf(ln(w / h), ln(h / u), ln(w / u), ln(n.toDouble()), n / wu,
                ln((if (lmed > 1e-3) lmed else 1e-3) / u), ln((if (lmax > 1e-3) lmax else 1e-3) / u),
                sl / tot, hb / tot, vb / tot, long4 / tot, ln(tot / u / (if (area > 1e-3) area else 1e-3)),
                ln1p(nrows.toDouble()), ncl / n, ndot / n, lsd, turn / (tot / u), off, nhb / wu, dg / tot, ln(area),
                lmax / (if (w > h) w else h), cys / h, nsm / n)
            val feats = FloatArray(NF) { val v = f[it]; if (v.isFinite()) v.toFloat() else 0f }
            // vista del grupo entero (64×64) y franja a tamaño de letra (32×192)
            val bw = max((ax1.toDouble() - ax0), 1e-3); val bh = max((ay1.toDouble() - ay0), 1e-3); val pad = 2.0
            val sc = min((GW - 2 * pad) / bw, (GH - 2 * pad) / bh)
            val glob = view(xy, starts, sc, (GW - bw * sc) / 2 - ax0 * sc, (GH - bh * sc) / 2 - ay0 * sc, max(1.6 * sc / 2, 1.0), GH, GW)
            val sl2 = U_PX / u
            val local = view(xy, starts, sl2, 4 - ax0 * sl2, LH / 2.0 - (ay0.toDouble() + ay1) / 2 * sl2, max(1.6 * U_PX / 12, 1.0), LH, LW)
            return Triple(feats, glob, local)
        }

        /** Tinta como cobertura 0..1, cada segmento con su grosor (abnn_raster_cov). */
        private fun view(xy: FloatArray, starts: IntArray, sc: Double, ox: Double, oy: Double, lw: Double, H: Int, W: Int): FloatArray {
            val s = sc.toFloat(); val x = ox.toFloat(); val y = oy.toFloat()
            val p = FloatArray(xy.size) { if (it % 2 == 0) xy[it] * s + x else xy[it] * s + y }
            val cov = FloatArray(W * H); val r = lw.toFloat() * 0.5f; val n = starts.size; val np = xy.size / 2
            for (st in 0 until n) { val a = starts[st]; val b = if (st + 1 < n) starts[st + 1] else np; if (b <= a) continue
                for (i in a until b) { val ax = p[2 * i]; val ay = p[2 * i + 1]
                    val bx = if (i + 1 < b) p[2 * i + 2] else ax; val by = if (i + 1 < b) p[2 * i + 3] else ay
                    val x0 = max(floor(min(ax, bx) - r - 1).toInt(), 0); val x1 = min(ceil(max(ax, bx) + r + 1).toInt(), W - 1)
                    val y0 = max(floor(min(ay, by) - r - 1).toInt(), 0); val y1 = min(ceil(max(ay, by) + r + 1).toInt(), H - 1)
                    val dx = bx - ax; val dy = by - ay; val l2 = dx * dx + dy * dy
                    for (yy in y0..y1) for (xx in x0..x1) { val px = xx + 0.5f - ax; val py = yy + 0.5f - ay
                        val t = (if (l2 > 0) (px * dx + py * dy) / l2 else 0f).coerceIn(0f, 1f)
                        val ex = px - t * dx; val ey = py - t * dy; val c = (r + 0.5f - sqrt(ex * ex + ey * ey)).coerceIn(0f, 1f)
                        val q = yy * W + xx; if (c > cov[q]) cov[q] = c } } }
            return cov
        }
    }

    /** Logits del modelo (texto, fórmula, circuito, dibujo). */
    fun logits(feats: FloatArray, glob: FloatArray, local: FloatArray): FloatArray {
        val v = HashMap<Int, T>()
        v[inputs[0]] = T(intArrayOf(1, NF), feats); v[inputs[1]] = T(intArrayOf(1, 1, GH, GW), glob); v[inputs[2]] = T(intArrayOf(1, 1, LH, LW), local)
        fun get(id: Int) = v[id] ?: inits[id]?.let { T(it.first, it.second) } ?: error("Falta el valor $id")
        for (nd in nodes) {
            val x = get(nd.ins[0])
            v[nd.out] = when (nd.op) {
                RELU -> T(x.shape, FloatArray(x.d.size) { max(x.d[it], 0f) })
                CONV -> { val w = get(nd.ins[1]); val bias = if (nd.ins.size > 2 && nd.ins[2] >= 0) get(nd.ins[2]).d else null
                    val ci = x.shape[1]; val h = x.shape[2]; val wd = x.shape[3]; val co = w.shape[0]; val kh = w.shape[2]; val kw = w.shape[3]
                    val pd = nd.attrs[A_PADS]?.get(0)?.toInt() ?: 0; require((nd.attrs[A_STRIDES]?.get(0) ?: 1L) == 1L)
                    val oh = h + 2 * pd - kh + 1; val ow = wd + 2 * pd - kw + 1; val o = FloatArray(co * oh * ow)
                    for (c in 0 until co) { val bv = bias?.get(c) ?: 0f
                        for (yy in 0 until oh) for (xx in 0 until ow) { var acc = bv
                            for (k in 0 until ci) for (i in 0 until kh) { val sy = yy + i - pd; if (sy < 0 || sy >= h) continue
                                for (j in 0 until kw) { val sx = xx + j - pd; if (sx < 0 || sx >= wd) continue
                                    acc += x.d[(k * h + sy) * wd + sx] * w.d[((c * ci + k) * kh + i) * kw + j] } }
                            o[(c * oh + yy) * ow + xx] = acc } }
                    T(intArrayOf(1, co, oh, ow), o) }
                MAXPOOL -> { val k = nd.attrs[A_KERNEL]!![0].toInt(); val st = nd.attrs[A_STRIDES]!![0].toInt()
                    val c = x.shape[1]; val h = x.shape[2]; val wd = x.shape[3]; val oh = (h - k) / st + 1; val ow = (wd - k) / st + 1; val o = FloatArray(c * oh * ow)
                    for (ch in 0 until c) for (yy in 0 until oh) for (xx in 0 until ow) { var m = Float.NEGATIVE_INFINITY
                        for (i in 0 until k) for (j in 0 until k) m = max(m, x.d[(ch * h + yy * st + i) * wd + xx * st + j]); o[(ch * oh + yy) * ow + xx] = m }
                    T(intArrayOf(1, c, oh, ow), o) }
                REDUCEMEAN -> { val c = x.shape[1]; val hw = x.shape[2] * x.shape[3]
                    T(intArrayOf(1, c), FloatArray(c) { ch -> var s = 0.0; for (i in 0 until hw) s += x.d[ch * hw + i]; (s / hw).toFloat() }) }
                CONCAT -> { val parts = nd.ins.map { get(it) }; T(intArrayOf(1, parts.sumOf { it.d.size }), parts.fold(FloatArray(0)) { a, t -> a + t.d }) }
                GEMM -> { val w = get(nd.ins[1]); val bias = if (nd.ins.size > 2) get(nd.ins[2]).d else null; require(nd.attrs[A_TRANS_B]?.get(0) == 1L)
                    val k = w.shape[1]; val n = w.shape[0]
                    T(intArrayOf(1, n), FloatArray(n) { j -> var s = bias?.get(j) ?: 0f; for (p in 0 until k) s += x.d[p] * w.d[j * k + p]; s }) }
                else -> error("op ${nd.op}")
            }
        }
        return get(output).d
    }

    fun classify(xy: FloatArray, starts: IntArray): Probs? {
        val (f, g, l) = inputs(xy, starts) ?: return null
        val lg = logits(f, g, l); val m = lg.max(); val e = lg.map { exp((it - m).toDouble()) }; val s = e.sum()
        return Probs(FloatArray(lg.size) { (e[it] / s).toFloat() })
    }

    /** Desde trazos de ArsNova (x, y, presión). */
    fun classify(strokes: List<com.arsnova.data.Stroke>): Probs? {
        val ink = strokes.filter { it.pts.size >= 3 }
        val starts = IntArray(ink.size); var np = 0
        ink.forEachIndexed { i, s -> starts[i] = np; np += s.pts.size / 3 }
        val xy = FloatArray(np * 2); var k = 0
        for (s in ink) { var j = 0; while (j + 2 < s.pts.size) { xy[k++] = s.pts[j]; xy[k++] = s.pts[j + 1]; j += 3 } }
        return classify(xy, starts)
    }
}
