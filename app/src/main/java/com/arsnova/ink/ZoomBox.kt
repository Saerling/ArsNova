package com.arsnova.ink

/**
 * Ventana de zoom, como la de Goodnotes, Noteshelf, Notability y StarNote: se escribe en grande en un panel
 * abajo y la tinta queda en pequeño en su sitio. Aquí solo va la geometría; [InkView] dibuja y recibe el lápiz.
 */
class ZoomBox {
    var on = false
    /** Zona de la hoja que se ve en grande (coordenadas de página). */
    var left = INICIO; var top = 200f; var w = 420f; var h = 120f
    /** Panel en la pantalla (píxeles). */
    var px = 0f; var py = 0f; var pw = 1f; var ph = 1f
    /** Columna donde empieza cada renglón nuevo. */
    var lineStart = INICIO

    val scale get() = pw / w
    val right get() = left + w
    val bottom get() = top + h

    fun inPanel(x: Float, y: Float) = on && x >= px && x <= px + pw && y >= py && y <= py + ph
    fun inZone(x: Float, y: Float) = on && x >= left && x <= right && y >= top && y <= bottom
    fun pageX(x: Float) = left + (x - px) / scale
    fun pageY(y: Float) = top + (y - py) / scale

    /** Cambia el ancho de la zona (menor = más aumento); el alto sigue la forma del panel. */
    fun resize(width: Float) {
        val cy = top + h / 2
        w = width.coerceIn(MINIMO, Ink.PAGE_W)
        h = w * ph / pw
        top = cy - h / 2
        clamp()
    }

    fun moveTo(x: Float, y: Float) { left = x; top = y; clamp(); lineStart = left.coerceAtMost(Ink.PAGE_W * 0.4f) }

    fun clamp() {
        left = left.coerceIn(0f, (Ink.PAGE_W - w).coerceAtLeast(0f))
        top = top.coerceIn(0f, (Ink.PAGE_H - h).coerceAtLeast(0f))
    }

    /** Avanza hacia la derecha; si ya no cabe, baja al renglón siguiente. */
    fun advance() {
        val limite = Ink.PAGE_W - MARGEN
        if (right >= limite - 1f) newLine() else { left = minOf(left + w * PASO, (limite - w).coerceAtLeast(0f)); clamp() }
    }

    fun back() { left -= w * PASO; clamp() }

    fun newLine() { left = lineStart; top += h * 0.85f; clamp() }

    companion object {
        const val INICIO = 70f
        const val MARGEN = 40f
        const val MINIMO = 160f
        const val PASO = 0.6f
        /** Si un trazo termina más allá de esta fracción del panel, la zona avanza sola tras una pausa. */
        const val BORDE = 0.8f
    }
}
