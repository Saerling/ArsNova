package com.arsnova.ink

import android.content.Context
import com.arsnova.data.Stroke
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Escritura a mano → LaTeX en el dispositivo, sin internet.
 *
 * Port a Kotlin del reconocedor de fórmulas de AbelNotes (github.com/abelnotes/abelnotes, AGPL-3.0:
 * lib/features/canvas/data/ink_recognizer/), con su modelo `math_ink.ablm` (CC BY-SA 4.0, ver assets/models/README.md).
 * Es un transformer codificador-decodificador (4 + 4 capas, d = 256, 7,77 M parámetros) que lee los trazos
 * (no una imagen) y escribe el LaTeX símbolo a símbolo. Una fórmula por selección.
 */
class MathInk private constructor(private val t: Map<String, FloatArray>, private val cfg: Cfg, private val vocab: List<String>, private val bos: Int, private val eos: Int) {
    class Cfg(val nVocab: Int, val nFeat: Int, val d: Int, val heads: Int, val dFf: Int, val enc: Int, val dec: Int, val maxLen: Int, val strides: List<Int>) { val dh = d / heads }
    class Result(val latex: String, val confidence: Float, val ms: Long)

    companion object {
        const val ASSET = "models/math_ink.ablm"
        private const val STEP = 0.05f
        @Volatile private var inst: MathInk? = null
        @Volatile var error: String? = null; private set

        /** Modelo entrenado con tu letra (Ajustes › Escritura); si no hay, el que viene con la app. */
        fun custom(ctx: Context) = java.io.File(ctx.filesDir, ASSET)
        /** Olvida el modelo cargado (al cambiarlo en Ajustes). */
        fun reset() { inst = null }
        /** Carga perezosa (≈30 MB en memoria). Llamar fuera del hilo de la interfaz. */
        fun get(ctx: Context): MathInk? = inst ?: synchronized(this) {
            inst ?: runCatching { custom(ctx).takeIf { it.isFile }?.let { f -> runCatching { parse(f.readBytes()) }.getOrNull() } ?: parse(ctx.assets.open(ASSET).use { it.readBytes() }) }
                .onFailure { error = it.message ?: it.javaClass.simpleName }.getOrNull()?.also { inst = it; error = null }
        }

        /** Lee el contenedor ABLM: "ABLM", versión, largo del JSON, JSON y los tensores (float16 se amplía a float32). */
        fun parse(b: ByteArray): MathInk {
            require(b.size > 12 && String(b, 0, 4, Charsets.US_ASCII) == "ABLM") { "No es un modelo ABLM" }
            val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            require(bb.getInt(4) == 1) { "Versión de modelo no soportada" }
            val jl = bb.getInt(8); val start = 12 + jl
            val h = Json.parseToJsonElement(String(b, 12, jl, Charsets.UTF_8)).jsonObject; val c = h["config"]!!.jsonObject
            fun Map<String, kotlinx.serialization.json.JsonElement>.i(k: String) = this[k]!!.jsonPrimitive.int
            val cfg = Cfg(c.i("n_vocab"), c.i("n_features"), c.i("d_model"), c.i("n_heads"), c.i("d_ff"),
                c.i("n_encoder_layers"), c.i("n_decoder_layers"), c.i("max_target_len"), c["stem_strides"]!!.jsonArray.map { it.jsonPrimitive.int })
            val tensors = HashMap<String, FloatArray>()
            for (el in h["tensors"]!!.jsonArray) {
                val e = el.jsonObject; val name = e["name"]!!.jsonPrimitive.content
                val off = start + e["offset"]!!.jsonPrimitive.long.toInt(); val n = e["bytes"]!!.jsonPrimitive.long.toInt()
                require(off + n <= b.size) { "Modelo truncado" }
                when (e["dtype"]!!.jsonPrimitive.content) {
                    "f16" -> tensors[name] = FloatArray(n / 2) { k -> half(bb.getShort(off + 2 * k).toInt() and 0xFFFF) }
                    "f32" -> tensors[name] = FloatArray(n / 4) { k -> bb.getFloat(off + 4 * k) }
                }
            }
            val v = h["vocab"]!!.jsonArray.map { it.jsonPrimitive.content }
            return MathInk(tensors, cfg, v, h["bos_id"]?.jsonPrimitive?.int ?: 1, h["eos_id"]?.jsonPrimitive?.int ?: 2)
        }

        private fun half(h: Int): Float {
            val sign = (h and 0x8000) shl 16; val e = (h shr 10) and 0x1F; val m = h and 0x3FF
            val bits = when {
                e == 0 && m == 0 -> sign
                e == 0 -> { var mm = m; var ee = -1; do { mm = mm shl 1; ee++ } while (mm and 0x400 == 0); sign or ((112 - ee) shl 23) or ((mm and 0x3FF) shl 13) }
                e == 0x1F -> sign or 0x7F800000 or (m shl 13)
                else -> sign or ((e + 112) shl 23) or (m shl 13)
            }
            return java.lang.Float.intBitsToFloat(bits)
        }

        // ---------- rasgos de entrada: 6 canales por punto (x, y, dx, dy, empieza trazo, termina trazo) ----------
        /** Normaliza por la altura (o 5 % del ancho), centra y remuestrea cada trazo cada 0,05 unidades de arco. */
        fun features(strokes: List<FloatArray>): Pair<FloatArray, Int> {
            var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE; var any = false
            for (s in strokes) { var i = 0; while (i + 1 < s.size) { any = true; x0 = min(x0, s[i]); x1 = max(x1, s[i]); y0 = min(y0, s[i + 1]); y1 = max(y1, s[i + 1]); i += 2 } }
            if (!any) return FloatArray(0) to 0
            val k = 1.0 / max(max((y1 - y0).toDouble(), (x1 - x0) * 0.05), 1e-6); val cx = (x0 + x1) / 2.0; val cy = (y0 + y1) / 2.0
            val res = strokes.filter { it.size >= 2 }.map { s -> resample(DoubleArray(s.size) { i -> if (i % 2 == 0) (s[i] - cx) * k else (s[i] - cy) * k }) }
            val total = res.sumOf { it.size / 2 }
            val out = FloatArray(total * 6); var row = 0
            for (p in res) { val n = p.size / 2
                for (i in 0 until n) { val b = row * 6; out[b] = p[2 * i].toFloat(); out[b + 1] = p[2 * i + 1].toFloat()
                    if (i > 0) { out[b + 2] = (p[2 * i] - p[2 * i - 2]).toFloat(); out[b + 3] = (p[2 * i + 1] - p[2 * i - 1]).toFloat() }
                    if (i == 0) out[b + 4] = 1f; if (i == n - 1) out[b + 5] = 1f; row++ } }
            return out to total
        }

        private fun resample(f: DoubleArray): DoubleArray {
            val xs = ArrayList<Double>(); val ys = ArrayList<Double>(); xs += f[0]; ys += f[1]
            var i = 2; while (i + 1 < f.size) { if (f[i] != xs.last() || f[i + 1] != ys.last()) { xs += f[i]; ys += f[i + 1] }; i += 2 }
            if (xs.size < 2) return doubleArrayOf(xs[0], ys[0])
            val arc = DoubleArray(xs.size); for (j in 1 until xs.size) { val dx = xs[j] - xs[j - 1]; val dy = ys[j] - ys[j - 1]; arc[j] = arc[j - 1] + sqrt(dx * dx + dy * dy) }
            val total = arc.last(); val n = max(Math.floor(total / STEP).toInt() + 1, 2); val out = DoubleArray(n * 2); var seg = 0
            for (j in 0 until n) { val target = total * j / (n - 1)
                while (seg < xs.size - 2 && arc[seg + 1] < target) seg++
                val span = arc[seg + 1] - arc[seg]; val tt = if (span <= 0) 0.0 else (target - arc[seg]) / span
                out[2 * j] = xs[seg] + (xs[seg + 1] - xs[seg]) * tt; out[2 * j + 1] = ys[seg] + (ys[seg + 1] - ys[seg]) * tt }
            return out
        }

        // ---------- operaciones ----------
        /** out[i, j] = Σ x[i, p] · w[j, p] + b[j]  (w con la forma de PyTorch: [n, k]). */
        private fun linear(x: FloatArray, xo: Int, w: FloatArray, b: FloatArray?, out: FloatArray, oo: Int, m: Int, k: Int, n: Int) {
            for (i in 0 until m) { val xb = xo + i * k
                for (j in 0 until n) { val wb = j * k; var s0 = 0f; var s1 = 0f; var s2 = 0f; var s3 = 0f; var p = 0
                    while (p + 3 < k) { s0 += x[xb + p] * w[wb + p]; s1 += x[xb + p + 1] * w[wb + p + 1]; s2 += x[xb + p + 2] * w[wb + p + 2]; s3 += x[xb + p + 3] * w[wb + p + 3]; p += 4 }
                    while (p < k) { s0 += x[xb + p] * w[wb + p]; p++ }
                    out[oo + i * n + j] = (s0 + s1) + (s2 + s3) + (b?.get(j) ?: 0f) } }
        }
        private fun layerNorm(x: FloatArray, g: FloatArray, be: FloatArray, m: Int, n: Int) {
            for (i in 0 until m) { val b = i * n; var s = 0.0; for (j in 0 until n) s += x[b + j]; val mean = s / n
                var q = 0.0; for (j in 0 until n) { val d = x[b + j] - mean; q += d * d }; val inv = 1.0 / sqrt(q / n + 1e-5)
                for (j in 0 until n) x[b + j] = ((x[b + j] - mean) * inv * g[j] + be[j]).toFloat() }
        }
        private fun erf(x: Double): Double { val s = if (x < 0) -1.0 else 1.0; val a = Math.abs(x); val t = 1.0 / (1.0 + 0.3275911 * a)
            return s * (1.0 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * exp(-a * a)) }
        private fun gelu(x: FloatArray, n: Int) { for (i in 0 until n) { val v = x[i].toDouble(); x[i] = (v * 0.5 * (1.0 + erf(v * 0.7071067811865476))).toFloat() } }
        private fun softmax(x: FloatArray, n: Int) { var mx = Float.NEGATIVE_INFINITY; for (i in 0 until n) if (x[i] > mx) mx = x[i]
            var s = 0.0; for (i in 0 until n) { val e = exp((x[i] - mx).toDouble()); x[i] = e.toFloat(); s += e }; val inv = (1.0 / s).toFloat(); for (i in 0 until n) x[i] *= inv }
        private fun positions(x: FloatArray, m: Int, n: Int, start: Int = 0) { val half = n / 2; val lb = -ln(10000.0) / half
            for (i in 0 until m) { val pos = (start + i).toDouble(); for (d in 0 until half) { val a = pos * exp(lb * d); x[i * n + d] += Math.sin(a).toFloat(); x[i * n + half + d] += Math.cos(a).toFloat() } } }

        /** El mismo troceado que el vocabulario del modelo (ml/src/vocab.py): un comando es un símbolo. */
        fun tokenize(s: String) = Regex("""\\[a-zA-Z]+|\\.|\S""").findAll(s).map { it.value }.toList()

        // ---------- arreglos del LaTeX de salida (latex_delimiters.dart) ----------
        private fun letter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'
        private fun tokens(s: String): List<String> { val out = ArrayList<String>(); var i = 0
            while (i < s.length) { if (s[i] == '\\' && i + 1 < s.length) { var j = i + 1; if (letter(s[j])) { while (j < s.length && letter(s[j])) j++ } else j++; out += s.substring(i, j); i = j } else { out += s[i].toString(); i++ } }
            return out }
        fun balanceBraces(latex: String): String {
            val o = StringBuilder(); var depth = 0; var i = 0
            while (i < latex.length) { val c = latex[i]
                if (c == '\\' && i + 1 < latex.length) { o.append(c).append(latex[i + 1]); i += 2; continue }
                if (c == '{') depth++
                if (c == '}') { if (depth == 0) { i++; continue }; depth-- }
                o.append(c); i++ }
            repeat(depth) { o.append('}') }
            return Regex("""\\frac(\{(?:[^{}]|\{[^{}]*\})*\})(?!\{)""").replace(o.toString()) { "\\frac${it.groupValues[1]}{}" }
        }
        fun stretchDelimiters(latex: String): String {
            val tall = setOf("\\begin", "\\frac", "\\sum", "\\int", "\\prod", "\\sqrt"); val t = tokens(latex)
            val open = ArrayList<Int>(); val pairs = HashMap<Int, Int>()
            fun matches(o: String, c: String) = (o == "(" && c == ")") || (o == "[" && c == "]") || (o == "\\{" && c == "\\}")
            for (i in t.indices) { val x = t[i]
                if (x == "(" || x == "[" || x == "\\{") { if (i > 0 && (t[i - 1] == "\\left" || t[i - 1] == "\\right")) continue; open += i }
                else if (x == ")" || x == "]" || x == "\\}") { if (i > 0 && t[i - 1] == "\\right") continue; if (open.isNotEmpty() && matches(t[open.last()], x)) pairs[open.removeAt(open.size - 1)] = i } }
            val left = HashMap<Int, String>(); val right = HashMap<Int, String>()
            pairs.forEach { (o, c) -> if ((o + 1 until c).any { t[it] in tall }) { left[o] = "\\left"; right[c] = "\\right" } }
            for (o in open) if (t[o] == "\\{" && o + 1 < t.size && t[o + 1] == "\\begin") { left[o] = "\\left"
                var depth = 0; var end: Int? = null
                for (i in o + 1 until t.size) { if (t[i] == "\\begin") depth++; if (t[i] == "\\end") { depth--; if (depth == 0) { var j = i + 1; if (j < t.size && t[j] == "{") while (j < t.size && t[j] != "}") j++; end = if (j < t.size) j else t.size - 1; break } } }
                end?.let { right[it] = "\\right." } }
            val o = StringBuilder()
            for (i in t.indices) { left[i]?.let { o.append(it) }; if (right[i] == "\\right") o.append("\\right"); o.append(t[i]); if (right[i] == "\\right.") o.append("\\right.") }
            return o.toString()
        }
    }

    private fun w(n: String) = t[n] ?: error("Falta el tensor $n")
    private val known = vocab.toHashSet()
    /** Símbolos de la fórmula que el modelo no conoce (no sirve para entrenarlo). */
    fun unknown(tex: String) = tokenize(tex).filter { it !in known }

    /** Reconoce la fórmula de los trazos (puntos x, y en cualquier unidad). */
    fun recognize(strokes: List<FloatArray>): Result? {
        val t0 = System.currentTimeMillis()
        val (f, n) = features(strokes); if (n == 0) return null
        val mem = encode(f, n); val d = cfg.d; val nMem = mem.size / d
        // claves y valores de la atención cruzada: una sola vez por fórmula
        val ck = Array(cfg.dec) { FloatArray(nMem * d) }; val cv = Array(cfg.dec) { FloatArray(nMem * d) }
        for (l in 0 until cfg.dec) { val p = "decoder.layers.$l.cross_attn"; linear(mem, 0, w("$p.k_proj.weight"), null, ck[l], 0, nMem, d, d); linear(mem, 0, w("$p.v_proj.weight"), w("$p.v_proj.bias"), cv[l], 0, nMem, d, d) }
        val sk = Array(cfg.dec) { FloatArray(cfg.maxLen * d) }; val sv = Array(cfg.dec) { FloatArray(cfg.maxLen * d) }
        val ids = ArrayList<Int>(); var tok = bos; var conf = 1f
        for (step in 0 until cfg.maxLen) {
            val logits = step(tok, step, ck, cv, nMem, sk, sv)
            var best = 0; for (i in 1 until cfg.nVocab) if (logits[i] > logits[best]) best = i
            var s = 0.0; for (i in 0 until cfg.nVocab) s += exp((logits[i] - logits[best]).toDouble()); conf = min(conf, (1 / s).toFloat())
            if (best == eos) break
            ids += best; tok = best
        }
        return Result(stretchDelimiters(balanceBraces(detok(ids))), conf, System.currentTimeMillis() - t0)
    }

    /** Desde los trazos de ArsNova (x, y, presión). */
    fun recognizeStrokes(s: List<Stroke>) = recognize(s.filter { it.style != 11 }.map { st -> FloatArray(st.pts.size / 3 * 2) { i -> st.pts[(i / 2) * 3 + (i % 2)] } })

    private fun detok(ids: List<Int>): String { val o = StringBuilder()
        for (i in ids.indices) { val tk = vocab.getOrNull(ids[i]) ?: continue; o.append(tk)
            val nx = ids.getOrNull(i + 1)?.let { vocab.getOrNull(it) }
            if (nx != null && tk.length >= 2 && tk[0] == '\\' && tk.drop(1).all(::letter) && nx.isNotEmpty() && letter(nx[0])) o.append(' ') }
        return o.toString() }

    private fun encode(f: FloatArray, n0: Int): FloatArray {
        var data = f; var len = n0; var cin = cfg.nFeat; val d = cfg.d
        for ((s, stride) in cfg.strides.withIndex()) {
            val wt = w("encoder.stem.${s * 2}.weight"); val bs = w("encoder.stem.${s * 2}.bias")
            val outLen = (len - 1) / stride + 1; val win = FloatArray(cin * 5); val out = FloatArray(outLen * d)
            for (tt in 0 until outLen) { val c0 = tt * stride - 2
                for (c in 0 until cin) for (k in 0 until 5) { val src = c0 + k; win[c * 5 + k] = if (src < 0 || src >= len) 0f else data[src * cin + c] }
                linear(win, 0, wt, bs, out, tt * d, 1, cin * 5, d) }
            gelu(out, out.size); data = out; len = outLen; cin = d
        }
        val x = data; val tN = len; positions(x, tN, d)
        val sc = FloatArray(tN * d); val up = FloatArray(tN * cfg.dFf)
        val q = FloatArray(tN * d); val kk = FloatArray(tN * d); val v = FloatArray(tN * d); val ctx = FloatArray(tN * d); val pr = FloatArray(tN * d); val scores = FloatArray(tN)
        val scale = (1.0 / sqrt(cfg.dh.toDouble())).toFloat()
        for (l in 0 until cfg.enc) { val p = "encoder.layers.$l"
            System.arraycopy(x, 0, sc, 0, tN * d); layerNorm(sc, w("$p.norm1.weight"), w("$p.norm1.bias"), tN, d)
            linear(sc, 0, w("$p.attn.q_proj.weight"), w("$p.attn.q_proj.bias"), q, 0, tN, d, d)
            linear(sc, 0, w("$p.attn.k_proj.weight"), null, kk, 0, tN, d, d)
            linear(sc, 0, w("$p.attn.v_proj.weight"), w("$p.attn.v_proj.bias"), v, 0, tN, d, d)
            ctx.fill(0f)
            for (h in 0 until cfg.heads) { val off = h * cfg.dh
                for (i in 0 until tN) {
                    for (j in 0 until tN) { var dot = 0f; for (c in 0 until cfg.dh) dot += q[i * d + off + c] * kk[j * d + off + c]; scores[j] = dot * scale }
                    softmax(scores, tN)
                    for (j in 0 until tN) { val pp = scores[j]; if (pp == 0f) continue; for (c in 0 until cfg.dh) ctx[i * d + off + c] += pp * v[j * d + off + c] } } }
            linear(ctx, 0, w("$p.attn.out_proj.weight"), w("$p.attn.out_proj.bias"), pr, 0, tN, d, d); for (i in 0 until tN * d) x[i] += pr[i]
            System.arraycopy(x, 0, sc, 0, tN * d); layerNorm(sc, w("$p.norm2.weight"), w("$p.norm2.bias"), tN, d)
            linear(sc, 0, w("$p.ff.0.weight"), w("$p.ff.0.bias"), up, 0, tN, d, cfg.dFf); gelu(up, tN * cfg.dFf)
            linear(up, 0, w("$p.ff.3.weight"), w("$p.ff.3.bias"), pr, 0, tN, cfg.dFf, d); for (i in 0 until tN * d) x[i] += pr[i]
        }
        layerNorm(x, w("encoder.norm.weight"), w("encoder.norm.bias"), tN, d)
        return x
    }

    private fun attend(q: FloatArray, keys: FloatArray, vals: FloatArray, count: Int, scores: FloatArray, ctx: FloatArray, scale: Float) {
        val d = cfg.d; ctx.fill(0f)
        for (h in 0 until cfg.heads) { val off = h * cfg.dh
            for (j in 0 until count) { var dot = 0f; val kb = j * d + off; for (c in 0 until cfg.dh) dot += q[off + c] * keys[kb + c]; scores[j] = dot * scale }
            softmax(scores, count)
            for (j in 0 until count) { val p = scores[j]; if (p == 0f) continue; val vb = j * d + off; for (c in 0 until cfg.dh) ctx[off + c] += p * vals[vb + c] } }
    }

    private fun step(token: Int, pos: Int, ck: Array<FloatArray>, cv: Array<FloatArray>, nMem: Int, sk: Array<FloatArray>, sv: Array<FloatArray>): FloatArray {
        val d = cfg.d; val emb = w("decoder.embed.weight"); val es = sqrt(d.toDouble()).toFloat()
        val x = FloatArray(d) { emb[token * d + it] * es }; positions(x, 1, d, pos)
        val nm = FloatArray(d); val q = FloatArray(d); val ss = FloatArray(cfg.maxLen); val sc = FloatArray(nMem); val ctx = FloatArray(d); val pr = FloatArray(d); val up = FloatArray(cfg.dFf)
        val scale = (1.0 / sqrt(cfg.dh.toDouble())).toFloat()
        for (l in 0 until cfg.dec) { val p = "decoder.layers.$l"
            System.arraycopy(x, 0, nm, 0, d); layerNorm(nm, w("$p.norm1.weight"), w("$p.norm1.bias"), 1, d)
            linear(nm, 0, w("$p.self_attn.q_proj.weight"), w("$p.self_attn.q_proj.bias"), q, 0, 1, d, d)
            linear(nm, 0, w("$p.self_attn.k_proj.weight"), null, sk[l], pos * d, 1, d, d)
            linear(nm, 0, w("$p.self_attn.v_proj.weight"), w("$p.self_attn.v_proj.bias"), sv[l], pos * d, 1, d, d)
            attend(q, sk[l], sv[l], pos + 1, ss, ctx, scale)
            linear(ctx, 0, w("$p.self_attn.out_proj.weight"), w("$p.self_attn.out_proj.bias"), pr, 0, 1, d, d); for (i in 0 until d) x[i] += pr[i]
            System.arraycopy(x, 0, nm, 0, d); layerNorm(nm, w("$p.norm2.weight"), w("$p.norm2.bias"), 1, d)
            linear(nm, 0, w("$p.cross_attn.q_proj.weight"), w("$p.cross_attn.q_proj.bias"), q, 0, 1, d, d)
            attend(q, ck[l], cv[l], nMem, sc, ctx, scale)
            linear(ctx, 0, w("$p.cross_attn.out_proj.weight"), w("$p.cross_attn.out_proj.bias"), pr, 0, 1, d, d); for (i in 0 until d) x[i] += pr[i]
            System.arraycopy(x, 0, nm, 0, d); layerNorm(nm, w("$p.norm3.weight"), w("$p.norm3.bias"), 1, d)
            linear(nm, 0, w("$p.ff.0.weight"), w("$p.ff.0.bias"), up, 0, 1, d, cfg.dFf); gelu(up, cfg.dFf)
            linear(up, 0, w("$p.ff.3.weight"), w("$p.ff.3.bias"), pr, 0, 1, cfg.dFf, d); for (i in 0 until d) x[i] += pr[i]
        }
        layerNorm(x, w("decoder.norm.weight"), w("decoder.norm.bias"), 1, d)
        val logits = FloatArray(cfg.nVocab); linear(x, 0, emb, w("decoder.head.bias"), logits, 0, 1, d, cfg.nVocab)
        return logits
    }
}
