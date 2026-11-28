package com.arsnova.data

import kotlinx.serialization.json.*
import kotlin.math.*

/**
 * Figuras de StarNote (trazo tipo 40): no guardan puntos sino geometría GeoJSON en un marco local más una matriz
 * 3×3 (x' = a·x + b·y + c, y' = d·x + e·y + f) que la lleva a la página. Aquí se convierten en puntos para ArsNova.
 * Tipos vistos: LineString (y WaveLine, discontinua), DirectionLine/BidirectionalLine (flechas), MultiPoint Oval/
 * Circle (caja), Arc (media elipse en el marco 100×240, ángulos en el 3.er punto), Curve (Bézier cuadrática),
 * Bracket (llave: punta + dos extremos), Polygon/Polyline/trapecios/paralelogramo (lista de segmentos).
 */
object StarNoteFiguras {
    class Figura(val pts: FloatArray, val cerrada: Boolean, val discontinua: Boolean, val relleno: Int, val color: Int, val ancho: Float)

    private fun JsonElement.p(): Pair<Float, Float> = jsonArray.let { it[0].jsonPrimitive.float to it[1].jsonPrimitive.float }

    fun leer(featureJson: String, m: FloatArray?): Figura? = runCatching {
        val fc = Json.parseToJsonElement(Json.parseToJsonElement(featureJson).jsonObject["featureCollection"]!!.jsonPrimitive.content).jsonObject
        val ft = fc["features"]!!.jsonArray[0].jsonObject; val geo = ft["geometry"]!!.jsonObject; val pr = ft["properties"]?.jsonObject
        val tipo = geo["type"]!!.jsonPrimitive.content; val sub = pr?.get("subType")?.jsonPrimitive?.contentOrNull ?: ""
        val c = geo["coordinates"]!!.jsonArray
        val st = pr?.get("strokeAttr")?.jsonObject; val color = st?.get("color")?.jsonPrimitive?.intOrNull ?: -1; val ancho = st?.get("width")?.jsonPrimitive?.floatOrNull ?: 5f
        val dash = pr?.get("lineStyle")?.jsonObject?.get("type")?.jsonPrimitive?.intOrNull == 1
        val fill = pr?.get("fillAttr")?.jsonObject?.takeIf { it["enableColor"]?.jsonPrimitive?.booleanOrNull == true }?.get("color")?.jsonPrimitive?.intOrNull ?: 0
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>(); var cerrada = false
        fun add(x: Float, y: Float) { xs += x; ys += y }
        fun elipse(l: Float, t: Float, r: Float, b: Float, a0: Float = 0f, sw: Float = 360f, n: Int = 72) { val cx = (l + r) / 2; val cy = (t + b) / 2; val rx = (r - l) / 2; val ry = (b - t) / 2
            for (i in 0..n) { val a = Math.toRadians((a0 + sw * i / n).toDouble()); add(cx + rx * cos(a).toFloat(), cy + ry * sin(a).toFloat()) } }
        fun quad(x0: Float, y0: Float, cx: Float, cy: Float, x1: Float, y1: Float, n: Int = 24) { for (i in 0..n) { val t = i / n.toFloat(); val u = 1 - t
            add(u * u * x0 + 2 * u * t * cx + t * t * x1, u * u * y0 + 2 * u * t * cy + t * t * y1) } }
        fun punta(x0: Float, y0: Float, x1: Float, y1: Float) { val a = atan2(y1 - y0, x1 - x0); val l = max(ancho * 3.2f, 14f)
            add(x1 + l * cos(a + 2.6f), y1 + l * sin(a + 2.6f)); add(x1, y1); add(x1 + l * cos(a - 2.6f), y1 + l * sin(a - 2.6f)) }
        when {
            sub == "Oval" || sub == "Circle" -> { val (l, t) = c[0].p(); val (r, b) = c[1].p(); elipse(l, t, r, b); cerrada = true }
            sub == "Arc" -> { val (a0, sw) = c.getOrNull(2)?.p() ?: (180f to 180f); elipse(0f, 0f, 100f, 240f, a0, sw, 48) }
            sub == "Curve" -> { val (x0, y0) = c[0].p(); val (cx, cy) = c[1].p(); val (x1, y1) = c[2].p(); quad(x0, y0, cx, cy, x1, y1) }
            sub == "Bracket" -> { val (tx, ty) = c[0].p(); val (ax, ay) = c[1].p(); val (bx, by) = c[2].p(); val col = (tx + ax) / 2
                quad(ax, ay, col, ay, col, (ay + ty) / 2, 10); quad(col, (ay + ty) / 2, col, ty, tx, ty, 10)
                quad(tx, ty, col, ty, col, (ty + by) / 2, 10); quad(col, (ty + by) / 2, col, by, bx, by, 10) }
            tipo == "LineString" || tipo == "DirectionLine" || tipo == "BidirectionalLine" -> { val (x0, y0) = c[0].p(); val (x1, y1) = c[c.size - 1].p()
                if (sub == "WaveLine") { val w = pr?.get("waveAttr")?.jsonObject; val wl = max(w?.get("wavyLength")?.jsonPrimitive?.floatOrNull ?: 12f, 4f) * 2f
                    val amp = (w?.get("wavyPeak")?.jsonPrimitive?.floatOrNull ?: 1.3f) * ancho * 0.8f; val len = hypot(x1 - x0, y1 - y0); val ux = (x1 - x0) / len; val uy = (y1 - y0) / len
                    val n = max(8, (len / wl * 12).toInt()); for (i in 0..n) { val s = len * i / n; val o = amp * sin(2 * PI * s / wl).toFloat(); add(x0 + ux * s - uy * o, y0 + uy * s + ux * o) } }
                else { if (tipo == "BidirectionalLine") { punta(x1, y1, x0, y0); add(x0, y0) } else add(x0, y0); add(x1, y1); if (tipo != "LineString") punta(x0, y0, x1, y1) } }
            else -> { // polígonos: lista de segmentos [[a,b],…]
                for (s in c) { val seg = s.jsonArray; if (seg[0] is JsonArray) { if (xs.isEmpty()) seg[0].p().let { add(it.first, it.second) }; seg[1].p().let { add(it.first, it.second) } } else seg.let { val (x, y) = s.p(); add(x, y) } }
                cerrada = tipo != "Polyline" }
        }
        if (xs.size < 2) return null
        val out = FloatArray(xs.size * 3); for (i in xs.indices) { val x = xs[i]; val y = ys[i]
            out[i * 3] = if (m != null) m[0] * x + m[1] * y + m[2] else x; out[i * 3 + 1] = if (m != null) m[3] * x + m[4] * y + m[5] else y; out[i * 3 + 2] = 1f }
        Figura(out, cerrada, dash, if (cerrada && fill ushr 24 != 0) fill else 0, color, ancho)
    }.getOrNull()
}
