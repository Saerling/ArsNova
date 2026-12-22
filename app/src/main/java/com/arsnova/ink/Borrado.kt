package com.arsnova.ink

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Geometría del borrado sobre trazos x,y,presión. Kotlin puro (sin Android) para poder probarlo aparte.
 * El borrador es una "cápsula": el círculo barrido entre la muestra anterior y la actual, así no deja saltos al ir rápido.
 */
object Borrado {
    /** Distancia² del punto (x, y) al segmento (ax, ay)-(bx, by). */
    private fun d2(x: Float, y: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val vx = bx - ax; val vy = by - ay; val l = vx * vx + vy * vy
        val t = if (l <= 0f) 0f else (((x - ax) * vx + (y - ay) * vy) / l).coerceIn(0f, 1f)
        val dx = ax + t * vx - x; val dy = ay + t * vy - y; return dx * dx + dy * dy
    }

    /**
     * Intervalo [t0, t1] del tramo P-Q que queda dentro de la cápsula (null si no la toca).
     * La distancia a un segmento es convexa a lo largo de una recta: se busca el mínimo y luego los dos cruces.
     */
    private fun dentro(px: Float, py: Float, qx: Float, qy: Float, ax: Float, ay: Float, bx: Float, by: Float, r: Float): FloatArray? {
        if (min(px, qx) > max(ax, bx) + r || max(px, qx) < min(ax, bx) - r || min(py, qy) > max(ay, by) + r || max(py, qy) < min(ay, by) - r) return null
        fun f(t: Float) = d2(px + (qx - px) * t, py + (qy - py) * t, ax, ay, bx, by)
        var lo = 0f; var hi = 1f
        repeat(32) { val m1 = lo + (hi - lo) / 3; val m2 = hi - (hi - lo) / 3; if (f(m1) <= f(m2)) hi = m2 else lo = m1 }
        val tm = (lo + hi) / 2; val r2 = r * r
        if (f(tm) >= r2) return null
        fun cruce(fuera: Float): Float { if (f(fuera) < r2) return fuera
            var o = fuera; var i = tm
            repeat(20) { val m = (o + i) / 2; if (f(m) < r2) i = m else o = m }
            return o }
        return floatArrayOf(cruce(0f), cruce(1f))
    }

    /** ¿La cápsula A-B de radio [r] toca la línea del trazo? */
    fun toca(a: FloatArray, ax: Float, ay: Float, bx: Float, by: Float, r: Float): Boolean {
        if (a.size < 6) return a.size >= 2 && d2(a[0], a[1], ax, ay, bx, by) <= r * r
        var j = 0
        while (j + 5 < a.size) { if (dentro(a[j], a[j + 1], a[j + 3], a[j + 4], ax, ay, bx, by, r) != null) return true; j += 3 }
        return false
    }

    /**
     * Borrador de píxel: quita solo lo que queda bajo la cápsula, cortando justo en el borde (aunque no haya
     * ninguna muestra ahí). null = no lo toca; lista vacía = se borra entero.
     */
    fun cortar(a: FloatArray, ax: Float, ay: Float, bx: Float, by: Float, r: Float): List<FloatArray>? {
        val n = a.size / 3
        if (n == 1) return if (d2(a[0], a[1], ax, ay, bx, by) <= r * r) emptyList() else null
        val out = ArrayList<FloatArray>(); var cur = FloatArray(a.size + 6); var k = 0; var tocado = false
        fun put(x: Float, y: Float, p: Float) {
            if (k >= 3 && abs(cur[k - 3] - x) + abs(cur[k - 2] - y) < 0.05f) return
            if (k + 3 > cur.size) cur = cur.copyOf(cur.size * 2); cur[k++] = x; cur[k++] = y; cur[k++] = p }
        fun cierra() {
            if (k >= 6) { var largo = 0f; var i = 3; while (i < k) { largo += abs(cur[i] - cur[i - 3]) + abs(cur[i + 1] - cur[i - 2]); i += 3 }
                if (largo > 0.8f) out += cur.copyOf(k) }
            k = 0 }
        for (i in 0 until n - 1) {
            val j = 3 * i
            val px = a[j]; val py = a[j + 1]; val pp = a[j + 2]; val qx = a[j + 3]; val qy = a[j + 4]; val qp = a[j + 5]
            val c = dentro(px, py, qx, qy, ax, ay, bx, by, r)
            if (c == null) { put(px, py, pp); put(qx, qy, qp); continue }
            tocado = true
            if (c[0] > 0f) { put(px, py, pp); put(px + (qx - px) * c[0], py + (qy - py) * c[0], pp + (qp - pp) * c[0]) }
            cierra()
            if (c[1] < 1f) { put(px + (qx - px) * c[1], py + (qy - py) * c[1], pp + (qp - pp) * c[1]); put(qx, qy, qp) }
        }
        cierra()
        return if (tocado) out else null
    }

    /** Eje principal y caja orientada: cos, sin, centro x, centro y, uMin, uMax, vMin, vMax. */
    private fun caja(a: FloatArray, len: Int): FloatArray {
        val n = len / 3; var mx = 0f; var my = 0f
        for (i in 0 until n) { mx += a[3 * i]; my += a[3 * i + 1] }; mx /= n; my /= n
        var xx = 0f; var yy = 0f; var xy = 0f
        for (i in 0 until n) { val x = a[3 * i] - mx; val y = a[3 * i + 1] - my; xx += x * x; yy += y * y; xy += x * y }
        val ang = 0.5f * atan2(2 * xy, xx - yy); val c = cos(ang); val s = sin(ang)
        val o = floatArrayOf(c, s, mx, my, Float.MAX_VALUE, -Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE)
        for (i in 0 until n) { val x = a[3 * i] - mx; val y = a[3 * i + 1] - my; val u = x * c + y * s; val v = y * c - x * s
            o[4] = min(o[4], u); o[5] = max(o[5], u); o[6] = min(o[6], v); o[7] = max(o[7], v) }
        return o
    }

    /** ¿Es un tachón? Al menos cinco pasadas de ida y vuelta, cada una de casi media anchura, y más largo que alto. */
    fun esTachon(a: FloatArray, len: Int, minimo: Float): Boolean {
        if (len < 36) return false
        val b = caja(a, len); val ancho = b[5] - b[4]
        if (ancho < minimo || b[7] - b[6] > ancho * 1.3f) return false
        val umbral = ancho * 0.45f; var dir = 0; var ext = 0f; var giros = 0; var primero = true; var u0 = 0f
        var i = 0
        while (i + 2 < len) {
            val u = (a[i] - b[2]) * b[0] + (a[i + 1] - b[3]) * b[1]; i += 3
            if (primero) { u0 = u; primero = false; continue }
            when (dir) {
                0 -> if (abs(u - u0) > umbral * 0.5f) { dir = if (u > u0) 1 else -1; ext = u }
                1 -> if (u > ext) ext = u else if (ext - u > umbral) { giros++; dir = -1; ext = u }
                else -> if (u < ext) ext = u else if (u - ext > umbral) { giros++; dir = 1; ext = u }
            }
        }
        return giros >= 4
    }

    private fun cruzan(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, dx: Float, dy: Float): Boolean {
        val d1 = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax); val d2 = (bx - ax) * (dy - ay) - (by - ay) * (dx - ax)
        val d3 = (dx - cx) * (ay - cy) - (dy - cy) * (ax - cx); val d4 = (dx - cx) * (by - cy) - (dy - cy) * (bx - cx)
        return d1 * d2 < 0 && d3 * d4 < 0
    }

    /**
     * Trazos que borra el tachón [a] (vacío si no es un tachón o no tacha nada). Cae un trazo si la mayor parte de él
     * queda bajo el tachón y este lo cruza; una línea larga que solo se roza se queda. Exige tres cruces en total
     * para no confundir una letra escrita encima de otra.
     */
    fun tachados(a: FloatArray, len: Int, trazos: List<FloatArray>, minimo: Float): List<Int> {
        if (!esTachon(a, len, minimo)) return emptyList()
        val b = caja(a, len); val margen = max(6f, (b[5] - b[4]) * 0.08f)
        val out = ArrayList<Int>(); var cruces = 0
        trazos.forEachIndexed { idx, s ->
            val n = s.size / 3; if (n == 0) return@forEachIndexed
            var dentro = 0
            for (i in 0 until n) { val x = s[3 * i] - b[2]; val y = s[3 * i + 1] - b[3]; val u = x * b[0] + y * b[1]; val v = y * b[0] - x * b[1]
                if (u >= b[4] - margen && u <= b[5] + margen && v >= b[6] - margen && v <= b[7] + margen) dentro++ }
            if (dentro < n * 0.6f) return@forEachIndexed
            var c = 0
            for (i in 0 until n - 1) { val px = s[3 * i]; val py = s[3 * i + 1]; val qx = s[3 * i + 3]; val qy = s[3 * i + 4]
                var j = 0; while (j + 5 < len) { if (cruzan(px, py, qx, qy, a[j], a[j + 1], a[j + 3], a[j + 4])) c++; j += 3 } }
            // los puntos y tildes (diminutos) caen aunque el tachón no los cruce
            var corto = 0f; for (i in 1 until n) corto += abs(s[3 * i] - s[3 * i - 3]) + abs(s[3 * i + 1] - s[3 * i - 2])
            if (c > 0 || corto < 8f) { out += idx; cruces += c }
        }
        return if (cruces >= 3) out else emptyList()
    }
}
