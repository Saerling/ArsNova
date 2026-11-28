package com.arsnova

import com.arsnova.data.Stroke
import com.arsnova.ink.PageLatex
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Agrupación de la tinta para «Convertir página»: palabras juntas, fracciones juntas, renglones y dibujos aparte. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class PageGroupsTest {
    private var id = 1L
    private fun seg(x0: Float, y0: Float, x1: Float, y1: Float) = Stroke(id++, -16777216, 3f, pts = floatArrayOf(x0, y0, .5f, (x0 + x1) / 2, (y0 + y1) / 2, .5f, x1, y1, .5f))
    /** Una "letra" de 24 de alto en (x, y). */
    private fun letra(x: Float, y: Float) = seg(x, y, x + 14f, y + 24f)

    @Test fun agrupaComoUnaPersona() {
        val palabra1 = listOf(letra(100f, 100f), letra(118f, 100f), letra(136f, 100f))
        val palabra2 = listOf(letra(175f, 102f), letra(193f, 101f))               // a ~1 letra de hueco: misma línea
        val fraccion = listOf(letra(400f, 90f), seg(392f, 120f, 430f, 120f), letra(402f, 126f))   // a/b apilado
        val renglon2 = listOf(letra(100f, 170f), letra(118f, 170f))               // 46 más abajo: otro renglón
        val dibujo = listOf(seg(700f, 60f, 900f, 300f), seg(700f, 300f, 900f, 60f))
        val g = PageLatex.groups(palabra1 + palabra2 + fraccion + renglon2 + dibujo)
        fun grupoDe(s: Stroke) = g.indexOfFirst { s in it }
        assertEquals("palabras de la misma línea", grupoDe(palabra1[0]), grupoDe(palabra2[1]))
        assertEquals("numerador, raya y denominador", setOf(grupoDe(fraccion[0])), fraccion.map(::grupoDe).toSet())
        assert(grupoDe(renglon2[0]) != grupoDe(palabra1[0])) { "el renglón de abajo va aparte" }
        assert(grupoDe(dibujo[0]) != grupoDe(fraccion[0]) && grupoDe(dibujo[0]) != grupoDe(palabra1[0])) { "el dibujo va aparte" }
    }
}
