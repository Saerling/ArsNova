package com.arsnova.ink

import kotlin.math.*

/**
 * Regla en pantalla, como la de Notability, StarNote, Noteshelf y Notas de Apple: se arrastra, se gira con
 * el tirador y los trazos que empiezan junto a un borde quedan rectos contra ese borde.
 * Coordenadas en píxeles de pantalla.
 */
class Ruler {
    var on = false
    var cx = 0f; var cy = 0f
    /** Ángulo en grados, 0 = horizontal. */
    var angle = 0f
    var length = 1200f; var width = 120f

    private val rad get() = Math.toRadians(angle.toDouble())
    /** Coordenada a lo largo de la regla. */
    fun u(x: Float, y: Float) = ((x - cx) * cos(rad) + (y - cy) * sin(rad)).toFloat()
    /** Distancia con signo al eje de la regla. */
    fun v(x: Float, y: Float) = (-(x - cx) * sin(rad) + (y - cy) * cos(rad)).toFloat()

    fun onBody(x: Float, y: Float, edge: Float) = on && abs(u(x, y)) <= length / 2 && abs(v(x, y)) < width / 2 - edge

    /** Borde junto al que empieza un trazo: -1 o 1; 0 si no está cerca. [edge] es la tolerancia en píxeles. */
    fun edgeAt(x: Float, y: Float, edge: Float): Int {
        if (!on || abs(u(x, y)) > length / 2) return 0
        val d = v(x, y)
        return if (abs(d) in (width / 2 - edge)..(width / 2 + edge)) (if (d < 0) -1 else 1) else 0
    }

    /** Proyecta el punto sobre el borde [side], separado [offset] para que el trazo no quede bajo la regla. */
    fun project(x: Float, y: Float, side: Int, offset: Float): Pair<Float, Float> {
        val a = u(x, y); val b = side * (width / 2 + offset)
        return (cx + a * cos(rad) - b * sin(rad)).toFloat() to (cy + a * sin(rad) + b * cos(rad)).toFloat()
    }

    /** Centro del tirador de giro. */
    fun handle(): Pair<Float, Float> = (cx + (length * 0.3f) * cos(rad)).toFloat() to (cy + (length * 0.3f) * sin(rad)).toFloat()

    /** Gira para que el tirador apunte a (x, y); se pega a múltiplos de 15°. */
    fun turnTo(x: Float, y: Float) {
        var a = Math.toDegrees(atan2((y - cy).toDouble(), (x - cx).toDouble())).toFloat()
        val s = Math.round(a / 15f) * 15f
        if (abs(a - s) < 3f) a = s
        angle = a
    }
}
