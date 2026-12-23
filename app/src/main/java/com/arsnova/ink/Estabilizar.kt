package com.arsnova.ink

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Estabilización sin retraso: la punta queda exactamente donde está el lápiz y lo que se asienta es el trazo que
 * va quedando detrás (media ponderada por distancia, con ventana simétrica, así los extremos no se encogen).
 * Un filtro en el tiempo, como el de antes, arrastraba la tinta por detrás de la punta y se sentía gomoso.
 */
class Estabilizador {
    private var rx = FloatArray(256); private var ry = FloatArray(256); private var s = FloatArray(256)
    var size = 0; private set
    fun reset() { size = 0 }

    /** Añade la muestra cruda ([x], [y]) y reescribe en [out] (x, y, presión por punto) los puntos que aún cambian. */
    fun add(x: Float, y: Float, out: FloatArray, r: Float) {
        if (size == rx.size) { rx = rx.copyOf(size * 2); ry = ry.copyOf(size * 2); s = s.copyOf(size * 2) }
        val prev = if (size == 0) 0f else s[size - 1]
        rx[size] = x; ry[size] = y; s[size] = if (size == 0) 0f else prev + hypot(x - rx[size - 1], y - ry[size - 1]); size++
        val end = s[size - 1]
        var i = size - 1
        while (i >= 0 && (i == size - 1 || prev - s[i] < r)) {
            val ri = min(r, min(s[i], end - s[i]))
            var sx = rx[i]; var sy = ry[i]; var w = 1f
            if (ri > 0f) {
                var j = i - 1
                while (j >= 0 && s[i] - s[j] < ri) { val k = 1f - abs(s[i] - s[j]) / ri; sx += rx[j] * k; sy += ry[j] * k; w += k; j-- }
                j = i + 1
                while (j < size && s[j] - s[i] < ri) { val k = 1f - abs(s[j] - s[i]) / ri; sx += rx[j] * k; sy += ry[j] * k; w += k; j++ }
            }
            out[3 * i] = sx / w; out[3 * i + 1] = sy / w; i--
        }
    }
}
