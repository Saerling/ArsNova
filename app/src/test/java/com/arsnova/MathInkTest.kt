package com.arsnova

import com.arsnova.ink.MathInk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Reconocedor de fórmulas en el dispositivo: carga el modelo y lee trazos sintéticos sencillos. */
class MathInkTest {
    private val model by lazy { MathInk.parse(File("src/main/assets/${MathInk.ASSET}").readBytes()) }
    private fun line(x0: Float, y0: Float, x1: Float, y1: Float, n: Int = 24) = FloatArray(n * 2) { i -> val t = (i / 2) / (n - 1f); if (i % 2 == 0) x0 + (x1 - x0) * t else y0 + (y1 - y0) * t }
    private fun arc(cx: Float, cy: Float, r: Float, a0: Double, a1: Double, n: Int = 40) = FloatArray(n * 2) { i -> val a = a0 + (a1 - a0) * (i / 2) / (n - 1); if (i % 2 == 0) cx + r * Math.cos(a).toFloat() else cy + r * Math.sin(a).toFloat() }

    @Test fun arreglosDelLatex() {
        assertEquals("\\frac{a}{b}", MathInk.balanceBraces("\\frac{a}{b"))
        assertEquals("\\left(\\frac{1}{2}\\right)", MathInk.stretchDelimiters("(\\frac{1}{2})"))
    }

    @Test fun leeFormulasSencillas() {
        val casos = mapOf(
            "1+1" to listOf(line(0f, 0f, 0f, 100f), line(40f, 50f, 110f, 50f), line(75f, 15f, 75f, 85f), line(150f, 0f, 150f, 100f)),
            "a=b" to listOf(arc(0f, 60f, 30f, 0.0, 2 * Math.PI) + line(30f, 30f, 30f, 92f), line(70f, 45f, 140f, 45f), line(70f, 75f, 140f, 75f),
                line(180f, -20f, 180f, 92f) + arc(200f, 65f, 25f, Math.PI, 3 * Math.PI)),
            "0" to listOf(arc(0f, 0f, 50f, -Math.PI / 2, 1.5 * Math.PI)),
        )
        for ((nombre, trazos) in casos) {
            val r = model.recognize(trazos)!!
            println("MathInk: $nombre -> «${r.latex}» (confianza ${"%.2f".format(r.confidence)}, ${r.ms} ms)")
            assertTrue("vacío para $nombre", r.latex.isNotBlank())
        }
    }
}

class DictadoTest {
    @Test fun lasFormulasDelDictadoUsanSoloSimbolosConocidos() {
        val m = MathInk.parse(File("src/main/assets/${MathInk.ASSET}").readBytes())
        val malas = com.arsnova.data.Dictado.PROMPTS.associateWith { m.unknown(it) }.filterValues { it.isNotEmpty() }
        assertTrue("Fuera del vocabulario: $malas", malas.isEmpty())
    }
}
