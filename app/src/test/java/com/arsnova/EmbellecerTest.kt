package com.arsnova

import com.arsnova.ink.Embellecer
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class EmbellecerTest {
    /** Palito vertical de alto h con inclinación k (dx por dy), de pie sobre la base y0. */
    private fun palo(x: Float, y0: Float, h: Float, k: Float) = FloatArray(30) { i -> val t = (i / 3) / 9f; when (i % 3) { 0 -> x - k * h * t; 1 -> y0 - h * t; else -> 0.5f } }
    private fun base(s: FloatArray) = (1 until s.size step 3).maxOf { s[it] }

    @Test fun alineaTamanoEInclinacion() {
        // tres "palabras" en un renglón: una más arriba, una más grande, inclinaciones distintas
        val st = listOf(palo(0f, 100f, 40f, 0f), palo(10f, 100f, 40f, 0f), palo(200f, 112f, 40f, 0.4f), palo(210f, 112f, 40f, 0.4f), palo(400f, 100f, 60f, 0f), palo(410f, 100f, 60f, 0f))
        val out = Embellecer.aplicar(st, Embellecer.Estilo(incl = 0f, fuerza = 1f, suavizar = 0f))
        val bases = out.map { base(it) }; assertTrue("líneas base parejas: $bases", bases.max() - bases.min() < 3f)
        val ks = out.chunked(2).map { Embellecer.inclinacion(it) }; assertTrue("inclinación pareja: $ks", ks.all { abs(it) < 0.05f })
        assertEquals(6, out.size); out.forEachIndexed { i, s -> assertEquals(st[i].size, s.size) }
    }
    @Test fun renglones() { val st = listOf(palo(0f, 100f, 30f, 0f), palo(100f, 102f, 30f, 0f), palo(0f, 200f, 30f, 0f))
        assertEquals(2, Embellecer.renglones(st).size) }
    @Test fun sinFuerzaNoCambia() { val st = listOf(palo(0f, 100f, 30f, 0.3f), palo(100f, 110f, 50f, 0f))
        val out = Embellecer.aplicar(st, Embellecer.Estilo(fuerza = 0f, suavizar = 0f)); st.indices.forEach { assertArrayEquals(st[it], out[it], 1e-3f) } }
}
