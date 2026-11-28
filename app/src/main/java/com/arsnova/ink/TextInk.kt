package com.arsnova.ink

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.*

/**
 * Lector de texto escrito a mano propio, sin Google y entrenable con tu letra.
 *
 * Modelo de serie: el de AbelNotes (`handwriting_text.abnn`): PP-OCR de PaddleOCR (Apache-2.0), reentrenado por
 * AbelNotes. Lee una línea como imagen de 48 px de alto y da, columna a columna, la letra más probable (CTC).
 * Port de `lib/features/search/ink_text.dart` y del rasterizado de `abnn.c`. Se ejecuta con [Abnn].
 * Si entrenas el tuyo (tools/entrenar/entrenar_texto.py) puede traer más letras (ñ, tildes, ¿¡…).
 */
class TextInk private constructor(private val m: Abnn, val chars: List<String>, private val height: Int, private val pad: Float, private val lineWidth: Float) {
    class Result(val text: String, val confidence: Float)

    companion object {
        const val ASSET = "models/handwriting_text.abnn"; const val META = "models/handwriting_text.json"
        @Volatile private var inst: TextInk? = null
        fun custom(ctx: Context) = java.io.File(ctx.filesDir, "models/texto.abnn")
        fun customMeta(ctx: Context) = java.io.File(ctx.filesDir, "models/texto.json")
        fun reset() { inst = null }
        fun parse(model: ByteArray, meta: String): TextInk {
            val j = Json.parseToJsonElement(meta).jsonObject
            return TextInk(Abnn.parse(model), j["chars"]!!.jsonArray.map { it.jsonPrimitive.content }, j["height"]!!.jsonPrimitive.int,
                j["pad"]!!.jsonPrimitive.float, j["line_width"]!!.jsonPrimitive.float)
        }
        fun get(ctx: Context): TextInk? = inst ?: synchronized(this) { inst ?: runCatching {
            val c = custom(ctx); val cm = customMeta(ctx)
            if (c.isFile && cm.isFile) runCatching { parse(c.readBytes(), cm.readText()) }.getOrNull() else null
        }.getOrNull() ?: runCatching { parse(ctx.assets.open(ASSET).use { it.readBytes() }, ctx.assets.open(META).use { it.readBytes().decodeToString() }) }.getOrNull()?.also { inst = it } }

        /** Cobertura de tinta 0..1 de los trazos ya en píxeles, cada segmento con grosor [lw] (abnn_raster_cov). */
        fun cov(p: FloatArray, starts: IntArray, lw: Float, W: Int, H: Int): FloatArray {
            val cov = FloatArray(W * H); val r = lw * 0.5f; val n = starts.size; val np = p.size / 2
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

    /** La imagen de entrada (3×alto×ancho, tinta −1 sobre fondo 1) y su ancho. */
    fun input(strokes: List<FloatArray>): Pair<FloatArray, Int>? {
        val ink = strokes.filter { it.size >= 2 }; if (ink.isEmpty()) return null
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (s in ink) { var i = 0; while (i + 1 < s.size) { x0 = min(x0, s[i]); x1 = max(x1, s[i]); y0 = min(y0, s[i + 1]); y1 = max(y1, s[i + 1]); i += 2 } }
        val h = height; val sc = h / (y1 - y0 + 2 * pad)
        var w = floor((x1 - x0 + 2 * pad) * sc).toInt() + 8; w = max(32, min((w + 31) / 32 * 32, 2048))
        val starts = IntArray(ink.size); var k = 0; ink.forEachIndexed { i, s -> starts[i] = k; k += s.size / 2 }
        val p = FloatArray(k * 2); k = 0
        for (s in ink) { var i = 0; while (i + 1 < s.size) { p[k++] = (s[i] - x0 + pad) * sc; p[k++] = (s[i + 1] - y0 + pad) * sc; i += 2 } }
        val lw = max(1f, (lineWidth * sc / 2).roundToInt().toFloat())
        val c = cov(p, starts, lw, w, h); val img = FloatArray(3 * h * w)
        for (ch in 0 until 3) for (i in 0 until w * h) img[ch * w * h + i] = 1f - 2f * c[i]
        return img to w
    }

    /** Probabilidades por columna (frames × clases; la clase 0 es "nada"). */
    fun probs(strokes: List<FloatArray>): Abnn.T? {
        val (img, w) = input(strokes) ?: return null
        return m.run(Abnn.T(longArrayOf(1, 3, height.toLong(), w.toLong()), f = img))
    }

    /** Lectura voraz: en cada columna la letra más probable, sin repetir ni contar las columnas vacías. */
    fun recognize(strokes: List<FloatArray>): Result? {
        val o = probs(strokes) ?: return null; val frames = o.d[1].toInt(); val classes = o.d[2].toInt(); val pr = o.f!!
        val sb = StringBuilder(); var prev = 0; var conf = 1f
        for (t in 0 until frames) { var best = 0; var bp = -1f
            for (c in 0 until classes) { val v = pr[t * classes + c]; if (v > bp) { bp = v; best = c } }
            if (best != 0 && best != prev && best - 1 < chars.size) { sb.append(chars[best - 1]); conf = min(conf, bp) }
            prev = best }
        val text = sb.toString().trim(); return if (text.isEmpty()) null else Result(text, conf)
    }

    fun recognizeStrokes(s: List<com.arsnova.data.Stroke>) = recognize(com.arsnova.data.Muestras.xy(s))
}
