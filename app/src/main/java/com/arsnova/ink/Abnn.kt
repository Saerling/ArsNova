package com.arsnova.ink

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/**
 * Motor genérico para modelos ABNN (el subconjunto de ONNX que usan los reconocedores). Port a Kotlin de
 * `packages/circuit_engine/src/abnn.c` de AbelNotes (AGPL-3.0), operación por operación, para correr en la tablet
 * cualquier modelo exportado así: el de texto (PP-OCR) y los que entrenemos.
 */
class Abnn private constructor(private val nVal: Int, private val inits: Array<T?>, private val nodes: List<Node>, val inputs: IntArray, val output: Int) {
    /** Tensor: forma y datos float o enteros. */
    class T(val d: LongArray, val f: FloatArray? = null, val i: LongArray? = null) {
        val isInt get() = i != null
        val n get() = d.fold(1L) { a, x -> a * x }.toInt()
        fun iv(k: Int): Long = i?.get(k) ?: f!![k].toLong()
    }
    private class Node(val op: Int, val ins: IntArray, val outs: IntArray, val a: Map<Int, Any>)

    companion object {
        const val CONV = 0; const val ADD = 1; const val SUB = 2; const val MUL = 3; const val DIV = 4; const val ERF = 5; const val RELU = 6; const val SIGMOID = 7
        const val CLIP = 8; const val SOFTMAX = 9; const val LAYERNORM = 10; const val REDUCEMEAN = 11; const val GEMM = 12; const val MATMUL = 13; const val TRANSPOSE = 14
        const val RESHAPE = 15; const val SLICE = 16; const val SQUEEZE = 17; const val UNSQUEEZE = 18; const val CONCAT = 19; const val GATHER = 20; const val SHAPE = 21
        const val MAXPOOL = 22; const val AVGPOOL = 23; const val IDENTITY = 24; const val POW = 25; const val SQRT = 26; const val HARDSIGMOID = 27
        private const val A_AXIS = 0; private const val A_AXES = 1; private const val A_PERM = 2; private const val A_KERNEL = 3; private const val A_STRIDES = 4; private const val A_PADS = 5
        private const val A_GROUP = 6; private const val A_EPS = 7; private const val A_ALPHA = 8; private const val A_BETA = 9; private const val A_TRANS_A = 10; private const val A_TRANS_B = 11
        private const val A_KEEPDIMS = 12; private const val A_MIN = 13; private const val A_MAX = 14; private const val A_DILATIONS = 15; private const val A_CEIL = 16; private const val A_COUNT_PAD = 17

        fun parse(b: ByteArray): Abnn {
            val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            require(String(b, 0, 4, Charsets.US_ASCII) == "ABNN") { "No es un modelo ABNN" }
            bb.position(4); val ver = bb.int; val nv = bb.int; val ni = bb.int; val nn = bb.int
            val ins: IntArray; val out: Int
            if (ver >= 2) { val k = bb.int; ins = IntArray(k) { bb.int }; out = bb.int } else { ins = intArrayOf(bb.int); out = bb.int }
            val inits = arrayOfNulls<T>(nv)
            repeat(ni) {
                val id = bb.int; val dt = bb.get().toInt(); val nd = bb.get().toInt() and 0xFF
                val d = LongArray(nd) { bb.long }; val n = d.fold(1L) { a, x -> a * x }.toInt()
                inits[id] = if (dt == 0) T(d, f = FloatArray(n) { bb.float }) else T(d, i = LongArray(n) { bb.long })
            }
            val nodes = ArrayList<Node>(nn)
            repeat(nn) {
                val op = bb.get().toInt() and 0xFF; val nIn = bb.get().toInt() and 0xFF; val ii = IntArray(nIn) { bb.int }
                val nOut = bb.get().toInt() and 0xFF; val oo = IntArray(nOut) { bb.int }; val na = bb.get().toInt() and 0xFF
                val at = HashMap<Int, Any>()
                repeat(na) { val k = bb.get().toInt() and 0xFF
                    at[k] = when (bb.get().toInt()) { 0 -> bb.long; 1 -> { val c = bb.get().toInt() and 0xFF; LongArray(c) { bb.long } }; else -> bb.float } }
                nodes += Node(op, ii, oo, at)
            }
            return Abnn(nv, inits, nodes, ins, out)
        }
        private fun Map<Int, Any>.l(k: Int, def: Long) = (this[k] as? Long) ?: def
        private fun Map<Int, Any>.fl(k: Int, def: Float) = (this[k] as? Float) ?: def
        private fun Map<Int, Any>.v(k: Int) = this[k] as? LongArray
        private fun normAxis(a: Long, nd: Int) = (if (a < 0) a + nd else a).toInt()
        private fun numel(d: LongArray) = d.fold(1L) { a, x -> a * x }.toInt()
        private fun erf(x: Float): Float { // erff con la precisión de float (Abramowitz-Stegun mejorada no basta: se usa la serie de libm vía double)
            return erfD(x.toDouble()).toFloat() }
        private fun erfD(x: Double): Double { // W. J. Cody, precisión de doble
            val ax = abs(x)
            if (ax < 0.5) { val t = x * x
                val p = doubleArrayOf(3.20937758913846947e03, 3.77485237685302021e02, 1.13864154151050156e02, 3.16112374387056560e00, 1.85777706184603153e-1)
                val q = doubleArrayOf(2.84423683343917062e03, 1.28261652607737228e03, 2.44024637934444173e02, 2.36012909523441209e01, 1.0)
                var num = p[4]; var den = q[4]; for (k in 3 downTo 0) { num = num * t + p[k]; den = den * t + q[k] }; return x * num / den }
            val r = if (ax < 4.0) {
                val p = doubleArrayOf(1.23033935479799725e03, 2.05107837782607147e03, 1.71204761263407058e03, 8.81952221241769090e02, 2.98635138197400131e02, 6.61191906371416295e01, 8.88314979438837594e00, 5.64188496988670089e-1, 2.15311535474403846e-8)
                val q = doubleArrayOf(1.23033935480374942e03, 3.43936767414372164e03, 4.36261909014324716e03, 3.29079923573345963e03, 1.62138957456669019e03, 5.37181101862009858e02, 1.17693950891312499e02, 1.57449261107098347e01, 1.0)
                var num = p[8]; var den = q[8]; for (k in 7 downTo 0) { num = num * ax + p[k]; den = den * ax + q[k] }; exp(-ax * ax) * num / den
            } else {
                val z = 1.0 / (ax * ax)
                val p = doubleArrayOf(-6.58749161529837803e-4, -1.60837851487422766e-2, -1.25781726111229246e-1, -3.60344899949804439e-1, -3.05326634961232344e-1, -1.63153871373020978e-2)
                val q = doubleArrayOf(2.33520497626869185e-3, 6.05183413124413191e-2, 5.27905102951428412e-1, 1.87295284992346725e00, 2.56852019228982242e00, 1.0)
                var num = p[5]; var den = q[5]; for (k in 4 downTo 0) { num = num * z + p[k]; den = den * z + q[k] }
                exp(-ax * ax) / ax * (0.5641895835477563 + z * num / den)
            }
            return if (x < 0) r - 1.0 else 1.0 - r
        }
    }

    /** Ejecuta el modelo. [ins]: un tensor por entrada, en el orden del archivo. */
    fun run(vararg ins: T): T {
        val v = arrayOfNulls<T>(nVal)
        inputs.forEachIndexed { k, id -> v[id] = ins[k] }
        fun get(id: Int): T? = if (id < 0) null else inits[id] ?: v[id]
        for (n in nodes) {
            val x = get(n.ins[0])
            v[n.outs[0]] = when (n.op) {
                CONV -> conv(x!!, get(n.ins[1])!!, if (n.ins.size > 2) get(n.ins[2]) else null, n.a)
                ADD, SUB, MUL, DIV, POW -> binop(n.op, x!!, get(n.ins[1])!!)
                ERF, RELU, SIGMOID, CLIP, SQRT, HARDSIGMOID -> unop(n.op, x!!, n, ::get)
                SOFTMAX -> softmax(x!!, n.a)
                LAYERNORM -> layernorm(x!!, if (n.ins.size > 1) get(n.ins[1]) else null, if (n.ins.size > 2) get(n.ins[2]) else null, n.a)
                REDUCEMEAN -> reducemean(x!!, axes(n, 1, ::get), n.a.l(A_KEEPDIMS, 1L) != 0L)
                GEMM -> gemm(x!!, get(n.ins[1])!!, if (n.ins.size > 2) get(n.ins[2]) else null, n.a)
                MATMUL -> matmul(x!!, get(n.ins[1])!!)
                TRANSPOSE -> transpose(x!!, n.a.v(A_PERM))
                RESHAPE -> reshape(x!!, get(n.ins[1])!!)
                SLICE -> slice(x!!, n, ::get)
                SQUEEZE, UNSQUEEZE -> squeeze(n.op, x!!, axes(n, 1, ::get))
                CONCAT -> concat(n.ins.map { get(it)!! }, n.a.l(A_AXIS, 0L))
                GATHER -> gather(x!!, get(n.ins[1])!!, n.a.l(A_AXIS, 0L))
                SHAPE -> T(longArrayOf(x!!.d.size.toLong()), i = x.d.copyOf())
                MAXPOOL, AVGPOOL -> pool(n.op, x!!, n.a)
                IDENTITY -> x!!
                else -> error("operación ${n.op} no soportada")
            }
        }
        return get(output)!!
    }

    private fun axes(n: Node, idx: Int, get: (Int) -> T?): LongArray? =
        n.a.v(A_AXES) ?: (if (n.ins.size > idx) get(n.ins[idx]) else null)?.let { t -> LongArray(t.n) { t.iv(it) } }

    private fun binop(op: Int, a: T, b: T): T {
        val nd = max(a.d.size, b.d.size)
        val da = LongArray(nd) { i -> val ia = i - (nd - a.d.size); if (ia >= 0) a.d[ia] else 1 }
        val db = LongArray(nd) { i -> val ib = i - (nd - b.d.size); if (ib >= 0) b.d[ib] else 1 }
        val dy = LongArray(nd) { max(da[it], db[it]) }
        val isInt = a.isInt && b.isInt; val n = numel(dy)
        val sa = LongArray(nd); val sb = LongArray(nd); var acA = 1L; var acB = 1L
        for (i in nd - 1 downTo 0) { sa[i] = if (da[i] == 1L) 0 else acA; sb[i] = if (db[i] == 1L) 0 else acB; acA *= da[i]; acB *= db[i] }
        val yf = if (isInt) null else FloatArray(n); val yi = if (isInt) LongArray(n) else null
        val af = a.f; val bf = b.f
        // caminos rápidos de abnn.c: mismo tamaño o escalar
        if (!isInt && af != null && bf != null && (b.n == n || b.n == 1) && (a.n == n || a.n == 1) && (a.n == n || b.n == n) && (a.n == b.n || a.n == 1 || b.n == 1)) {
            for (k in 0 until n) { val x = if (a.n == 1) af[0] else af[k]; val z = if (b.n == 1) bf[0] else bf[k]; yf!![k] = fop(op, x, z) }
            return T(dy, f = yf)
        }
        val idx = LongArray(nd)
        for (k in 0 until n) {
            var oa = 0L; var ob = 0L; for (i in 0 until nd) { oa += idx[i] * sa[i]; ob += idx[i] * sb[i] }
            if (isInt) { val x = a.iv(oa.toInt()); val z = b.iv(ob.toInt())
                yi!![k] = when (op) { ADD -> x + z; SUB -> x - z; MUL -> x * z; DIV -> if (z != 0L) x / z else 0; else -> 0 } }
            else { val x = if (a.isInt) a.iv(oa.toInt()).toFloat() else af!![oa.toInt()]; val z = if (b.isInt) b.iv(ob.toInt()).toFloat() else bf!![ob.toInt()]; yf!![k] = fop(op, x, z) }
            for (i in nd - 1 downTo 0) { if (++idx[i] < dy[i]) break; idx[i] = 0 }
        }
        return T(dy, yf, yi)
    }
    private fun fop(op: Int, x: Float, z: Float) = when (op) { ADD -> x + z; SUB -> x - z; MUL -> x * z; DIV -> x / z; else -> x.toDouble().pow(z.toDouble()).toFloat() }

    private fun unop(op: Int, x: T, n: Node, get: (Int) -> T?): T {
        val a = x.f!!; var lo = Float.NEGATIVE_INFINITY; var hi = Float.POSITIVE_INFINITY
        if (op == CLIP) { if (n.ins.size > 1) get(n.ins[1])?.let { lo = it.f!![0] }; if (n.ins.size > 2) get(n.ins[2])?.let { hi = it.f!![0] }
            (n.a[A_MIN] as? Float)?.let { lo = it }; (n.a[A_MAX] as? Float)?.let { hi = it } }
        val al = n.a.fl(A_ALPHA, 0.2f); val be = n.a.fl(A_BETA, 0.5f)
        return T(x.d, f = FloatArray(a.size) { k -> val v = a[k]
            when (op) { ERF -> erf(v); RELU -> if (v > 0) v else 0f; SIGMOID -> (1.0 / (1.0 + exp(-v.toDouble()))).toFloat(); CLIP -> v.coerceIn(lo, hi)
                SQRT -> sqrt(v); else -> (al * v + be).coerceIn(0f, 1f) } })
    }

    private fun conv(x: T, w: T, b: T?, a: Map<Int, Any>): T {
        val N = x.d[0].toInt(); val C = x.d[1].toInt(); val H = x.d[2].toInt(); val W = x.d[3].toInt()
        val M = w.d[0].toInt(); val CG = w.d[1].toInt(); val KH = w.d[2].toInt(); val KW = w.d[3].toInt()
        val G = a.l(A_GROUP, 1L).toInt(); val st = a.v(A_STRIDES); val dl = a.v(A_DILATIONS); val pd = a.v(A_PADS)
        val sh = st?.get(0)?.toInt() ?: 1; val sw = st?.get(1)?.toInt() ?: 1; val dh = dl?.get(0)?.toInt() ?: 1; val dw = dl?.get(1)?.toInt() ?: 1
        val pt = pd?.get(0)?.toInt() ?: 0; val pl = pd?.get(1)?.toInt() ?: 0; val pb = pd?.get(2)?.toInt() ?: 0; val pr = pd?.get(3)?.toInt() ?: 0
        val OH = (H + pt + pb - dh * (KH - 1) - 1) / sh + 1; val OW = (W + pl + pr - dw * (KW - 1) - 1) / sw + 1
        val X = x.f!!; val Wt = w.f!!; val B = b?.f; val Y = FloatArray(N * M * OH * OW); val MG = M / G
        for (nn in 0 until N) for (m in 0 until M) {
            val g = m / MG; val yo = ((nn * M + m) * OH) * OW; val bias = B?.get(m) ?: 0f
            for (i in 0 until OH * OW) Y[yo + i] = bias
            for (c in 0 until CG) { val xi = ((nn * C + g * CG + c) * H) * W; val wk = ((m * CG + c) * KH) * KW
                for (kh in 0 until KH) for (kw in 0 until KW) { val wv = Wt[wk + kh * KW + kw]; if (wv == 0f) continue
                    for (oh in 0 until OH) { val ih = oh * sh - pt + kh * dh; if (ih < 0 || ih >= H) continue
                        val row = xi + ih * W; val yr = yo + oh * OW; val iw0 = -pl + kw * dw
                        if (sw == 1) { val s0 = if (iw0 < 0) -iw0 else 0; val e0 = min(OW, W - iw0); for (ow in s0 until e0) Y[yr + ow] += wv * X[row + iw0 + ow] }
                        else for (ow in 0 until OW) { val iw = ow * sw + iw0; if (iw in 0 until W) Y[yr + ow] += wv * X[row + iw] } } } }
        }
        return T(longArrayOf(N.toLong(), M.toLong(), OH.toLong(), OW.toLong()), f = Y)
    }

    private fun pool(op: Int, x: T, a: Map<Int, Any>): T {
        val N = x.d[0].toInt(); val C = x.d[1].toInt(); val H = x.d[2].toInt(); val W = x.d[3].toInt()
        val k = a.v(A_KERNEL)!!; val kh = k[0].toInt(); val kw = k[1].toInt(); val st = a.v(A_STRIDES); val pd = a.v(A_PADS)
        val sh = st?.get(0)?.toInt() ?: kh; val sw = st?.get(1)?.toInt() ?: kw
        val pt = pd?.get(0)?.toInt() ?: 0; val pl = pd?.get(1)?.toInt() ?: 0; val pb = pd?.get(2)?.toInt() ?: 0; val pr = pd?.get(3)?.toInt() ?: 0
        val ceil = a.l(A_CEIL, 0L) != 0L; val cpad = a.l(A_COUNT_PAD, 0L) != 0L
        val OH = if (ceil) (H + pt + pb - kh + sh - 1) / sh + 1 else (H + pt + pb - kh) / sh + 1
        val OW = if (ceil) (W + pl + pr - kw + sw - 1) / sw + 1 else (W + pl + pr - kw) / sw + 1
        val X = x.f!!; val Y = FloatArray(N * C * OH * OW)
        for (c in 0 until N * C) for (oh in 0 until OH) for (ow in 0 until OW) {
            var acc = if (op == MAXPOOL) Float.NEGATIVE_INFINITY else 0f; var cnt = 0
            for (i in 0 until kh) for (j in 0 until kw) { val ih = oh * sh - pt + i; val iw = ow * sw - pl + j
                if (ih < 0 || ih >= H || iw < 0 || iw >= W) { if (cpad && ih < H + pb && iw < W + pr) cnt++; continue }
                val v = X[(c * H + ih) * W + iw]; if (op == MAXPOOL) { if (v > acc) acc = v } else acc += v; cnt++ }
            Y[(c * OH + oh) * OW + ow] = if (op == MAXPOOL) acc else if (cnt > 0) acc / cnt else 0f
        }
        return T(longArrayOf(N.toLong(), C.toLong(), OH.toLong(), OW.toLong()), f = Y)
    }

    private fun gemm(a: T, b: T, c: T?, at: Map<Int, Any>): T {
        val ta = at.l(A_TRANS_A, 0L) != 0L; val tb = at.l(A_TRANS_B, 0L) != 0L; val al = at.fl(A_ALPHA, 1f); val be = at.fl(A_BETA, 1f)
        val M = (if (ta) a.d[1] else a.d[0]).toInt(); val K = (if (ta) a.d[0] else a.d[1]).toInt(); val N = (if (tb) b.d[0] else b.d[1]).toInt()
        val A = a.f!!; val B = b.f!!; val Y = FloatArray(M * N); val cf = c?.f
        for (i in 0 until M) for (j in 0 until N) { var s = 0f
            for (k in 0 until K) s += (if (ta) A[k * M + i] else A[i * K + k]) * (if (tb) B[j * K + k] else B[k * N + j])
            val cv = when { cf == null -> 0f; c.d.size == 1 -> cf[if (c.d[0] == 1L) 0 else j]
                c.d.size == 2 -> cf[(if (c.d[0] == 1L) 0 else i) * c.d[1].toInt() + (if (c.d[1] == 1L) 0 else j)]; else -> cf[0] }
            Y[i * N + j] = al * s + be * cv }
        return T(longArrayOf(M.toLong(), N.toLong()), f = Y)
    }

    private fun matmul(a: T, b: T): T {
        val M = a.d[a.d.size - 2].toInt(); val K = a.d[a.d.size - 1].toInt(); val N = b.d[b.d.size - 1].toInt()
        val nb = max(a.d.size, b.d.size) - 2
        val ba = LongArray(nb) { i -> val ia = i - (nb - (a.d.size - 2)); if (ia >= 0) a.d[ia] else 1 }
        val bbd = LongArray(nb) { i -> val ib = i - (nb - (b.d.size - 2)); if (ib >= 0) b.d[ib] else 1 }
        val dy = LongArray(nb + 2) { if (it < nb) max(ba[it], bbd[it]) else if (it == nb) M.toLong() else N.toLong() }
        val batches = (0 until nb).fold(1) { acc, i -> acc * dy[i].toInt() }
        val A = a.f!!; val B = b.f!!; val Y = FloatArray(batches * M * N); val idx = LongArray(nb)
        for (t in 0 until batches) {
            var oa = 0L; var ob = 0L; var sa = 1L; var sb = 1L
            for (i in nb - 1 downTo 0) { oa += (if (ba[i] == 1L) 0 else idx[i]) * sa; ob += (if (bbd[i] == 1L) 0 else idx[i]) * sb; sa *= ba[i]; sb *= bbd[i] }
            val ao = (oa * M * K).toInt(); val bo = (ob * K * N).toInt(); val yo = t * M * N
            for (i in 0 until M) for (k in 0 until K) { val av = A[ao + i * K + k]; val br = bo + k * N; val yr = yo + i * N; for (j in 0 until N) Y[yr + j] += av * B[br + j] }
            for (i in nb - 1 downTo 0) { if (++idx[i] < dy[i]) break; idx[i] = 0 }
        }
        return T(dy, f = Y)
    }

    private fun softmax(x: T, at: Map<Int, Any>): T {
        val ax = normAxis(at.l(A_AXIS, -1L), x.d.size); val L = x.d[ax].toInt()
        var inner = 1; for (i in ax + 1 until x.d.size) inner *= x.d[i].toInt(); var outer = 1; for (i in 0 until ax) outer *= x.d[i].toInt()
        val X = x.f!!; val Y = FloatArray(X.size)
        for (o in 0 until outer) for (inn in 0 until inner) { val base = o * L * inner + inn
            var mx = Float.NEGATIVE_INFINITY; for (k in 0 until L) mx = max(mx, X[base + k * inner])
            var s = 0f; for (k in 0 until L) { val e = exp((X[base + k * inner] - mx).toDouble()).toFloat(); Y[base + k * inner] = e; s += e }
            for (k in 0 until L) Y[base + k * inner] /= s }
        return T(x.d, f = Y)
    }

    private fun layernorm(x: T, sc: T?, bi: T?, at: Map<Int, Any>): T {
        val ax = normAxis(at.l(A_AXIS, -1L), x.d.size); val eps = at.fl(A_EPS, 1e-5f)
        var L = 1; for (i in ax until x.d.size) L *= x.d[i].toInt(); val outer = x.n / L
        val X = x.f!!; val Y = FloatArray(X.size)
        for (o in 0 until outer) { val b = o * L; var mu = 0.0; for (k in 0 until L) mu += X[b + k]; mu /= L
            var vr = 0.0; for (k in 0 until L) { val d = X[b + k] - mu; vr += d * d }; vr /= L; val inv = (1.0 / sqrt(vr + eps)).toFloat()
            for (k in 0 until L) { var v = (X[b + k] - mu).toFloat() * inv; sc?.f?.let { v *= it[k] }; bi?.f?.let { v += it[k] }; Y[b + k] = v } }
        return T(x.d, f = Y)
    }

    private fun reducemean(x: T, axes: LongArray?, keep: Boolean): T {
        val nd = x.d.size; val red = BooleanArray(nd) { axes == null || axes.isEmpty() }; axes?.forEach { red[normAxis(it, nd)] = true }
        val dk = LongArray(nd) { if (red[it]) 1 else x.d[it] }; val nout = numel(dk); val cnt = x.n / max(nout, 1)
        val acc = FloatArray(nout); val idx = LongArray(nd); val X = x.f!!
        for (k in 0 until x.n) { var o = 0L; for (i in 0 until nd) o = o * dk[i] + (if (red[i]) 0 else idx[i]); acc[o.toInt()] += X[k]
            for (i in nd - 1 downTo 0) { if (++idx[i] < x.d[i]) break; idx[i] = 0 } }
        for (i in 0 until nout) acc[i] /= cnt.toFloat()
        return T(if (keep) dk else x.d.filterIndexed { i, _ -> !red[i] }.toLongArray(), f = acc)
    }

    private fun strides(d: LongArray): LongArray { val s = LongArray(d.size); var acc = 1L; for (i in d.size - 1 downTo 0) { s[i] = acc; acc *= d[i] }; return s }
    private fun gatherIdx(x: T, dy: LongArray, offset: (LongArray) -> Long): T {
        val n = numel(dy); val idx = LongArray(dy.size)
        val yf = x.f?.let { FloatArray(n) }; val yi = x.i?.let { LongArray(n) }
        for (k in 0 until n) { val o = offset(idx).toInt(); if (yf != null) yf[k] = x.f!![o] else yi!![k] = x.i!![o]
            for (i in dy.size - 1 downTo 0) { if (++idx[i] < dy[i]) break; idx[i] = 0 } }
        return T(dy, yf, yi)
    }
    private fun transpose(x: T, permA: LongArray?): T {
        val nd = x.d.size; val perm = IntArray(nd) { permA?.get(it)?.toInt() ?: (nd - 1 - it) }; val sx = strides(x.d)
        return gatherIdx(x, LongArray(nd) { x.d[perm[it]] }) { idx -> var o = 0L; for (i in 0 until nd) o += idx[i] * sx[perm[i]]; o }
    }
    private fun reshape(x: T, s: T): T {
        val d = LongArray(s.n) { s.iv(it) }; var known = 1L; var neg = -1
        for (i in d.indices) { if (d[i] == 0L) d[i] = x.d[i]; if (d[i] == -1L) neg = i else known *= d[i] }
        if (neg >= 0) d[neg] = if (known != 0L) x.n / known else 0
        return T(d, x.f, x.i)
    }
    private fun squeeze(op: Int, x: T, axes: LongArray?): T {
        val na = axes?.size ?: 0
        val d = if (op == SQUEEZE) { val drop = BooleanArray(x.d.size); axes?.forEach { drop[normAxis(it, x.d.size)] = true }
            x.d.filterIndexed { i, v -> !(if (na > 0) drop[i] else v == 1L) }.toLongArray() }
        else { val out = x.d.size + na; val ins = BooleanArray(out); axes?.forEach { ins[normAxis(it, out)] = true }; var j = 0; LongArray(out) { if (ins[it]) 1L else x.d[j++] } }
        return T(d, x.f, x.i)
    }
    private fun slice(x: T, n: Node, get: (Int) -> T?): T {
        val ts = get(n.ins[1])!!; val te = get(n.ins[2])!!; val ta = if (n.ins.size > 3) get(n.ins[3]) else null; val tp = if (n.ins.size > 4) get(n.ins[4]) else null
        val nd = x.d.size; val st = LongArray(nd); val en = x.d.copyOf(); val sp = LongArray(nd) { 1 }
        for (i in 0 until ts.n) { val ax = normAxis(ta?.iv(i) ?: i.toLong(), nd); val D = x.d[ax]
            var s = ts.iv(i); var e = te.iv(i); val p = tp?.iv(i) ?: 1L
            if (s < 0) s += D; if (e < 0) e += D
            if (p > 0) { s = s.coerceIn(0, D); e = e.coerceIn(0, D) } else { s = s.coerceIn(-1, D - 1); e = e.coerceIn(-1, D - 1) }
            st[ax] = s; en[ax] = e; sp[ax] = p }
        val dy = LongArray(nd) { i -> val len = if (sp[i] > 0) (en[i] - st[i] + sp[i] - 1) / sp[i] else (st[i] - en[i] - sp[i] - 1) / -sp[i]; max(len, 0) }
        val sx = strides(x.d)
        return gatherIdx(x, dy) { idx -> var o = 0L; for (i in 0 until nd) o += (st[i] + idx[i] * sp[i]) * sx[i]; o }
    }
    private fun concat(ts: List<T>, axis: Long): T {
        val f0 = ts[0]; val nd = f0.d.size; val ax = normAxis(axis, nd)
        val d = f0.d.copyOf(); d[ax] = ts.sumOf { it.d[ax] }
        var outer = 1; for (i in 0 until ax) outer *= d[i].toInt(); var inner = 1; for (i in ax + 1 until nd) inner *= d[i].toInt()
        val n = numel(d); val yf = if (f0.isInt) null else FloatArray(n); val yi = if (f0.isInt) LongArray(n) else null; var p = 0
        for (o in 0 until outer) for (t in ts) { val chunk = t.d[ax].toInt() * inner
            if (yf != null) System.arraycopy(t.f!!, o * chunk, yf, p, chunk) else System.arraycopy(t.i!!, o * chunk, yi!!, p, chunk); p += chunk }
        return T(d, yf, yi)
    }
    private fun gather(x: T, ix: T, axis: Long): T {
        val ax = normAxis(axis, x.d.size); val D = x.d[ax].toInt()
        val d = (x.d.take(ax) + ix.d.toList() + x.d.drop(ax + 1)).toLongArray()
        var outer = 1; for (i in 0 until ax) outer *= x.d[i].toInt(); var inner = 1; for (i in ax + 1 until x.d.size) inner *= x.d[i].toInt()
        val n = numel(d); val yf = x.f?.let { FloatArray(n) }; val yi = x.i?.let { LongArray(n) }; var p = 0
        for (o in 0 until outer) for (k in 0 until ix.n) { var j = ix.iv(k).toInt(); if (j < 0) j += D
            val src = (o * D + j) * inner
            if (yf != null) System.arraycopy(x.f!!, src, yf, p, inner) else System.arraycopy(x.i!!, src, yi!!, p, inner); p += inner }
        return T(d, yf, yi)
    }
}
