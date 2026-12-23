package com.arsnova

import com.arsnova.ink.Estabilizador
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class EstabilizarTest {
    private fun correr(r: Float, f: (Int) -> Pair<Float, Float>, n: Int): FloatArray {
        val e = Estabilizador(); val out = FloatArray(n * 3)
        for (i in 0 until n) { val (x, y) = f(i); out[3 * i] = x; out[3 * i + 1] = y; e.add(x, y, out, r) }
        return out
    }
    private fun temblor(i: Int) = i * 2f to (if (i % 2 == 0) 0.6f else -0.6f)

    @Test fun laPuntaNoSeRetrasaYElTemblorBaja() {
        val n = 80; val o = correr(6f, ::temblor, n)
        assertEquals("la punta está donde el lápiz", (n - 1) * 2f, o[3 * (n - 1)], 1e-4f)
        assertEquals(temblor(n - 1).second, o[3 * (n - 1) + 1], 1e-4f)
        assertEquals("el primer punto no se mueve", 0.6f, o[1], 1e-4f)
        for (i in 10 until n - 10) assertTrue("el temblor de en medio baja: ${o[3 * i + 1]}", abs(o[3 * i + 1]) < 0.25f)
    }

    @Test fun sinEstabilizacionNoCambiaNada() {
        val o = correr(0f, ::temblor, 30)
        for (i in 0 until 30) assertEquals(temblor(i).second, o[3 * i + 1], 0f)
    }

    /** Lo ya asentado no se vuelve a mover al seguir escribiendo (el lienzo guarda esa parte construida). */
    @Test fun loAsentadoNoCambia() {
        fun curva(i: Int) = i * 1.5f to 10f * sin(i / 6f)
        val corto = correr(5f, ::curva, 50); val largo = correr(5f, ::curva, 90)
        for (i in 0 until 40) { assertEquals(corto[3 * i], largo[3 * i], 1e-4f); assertEquals(corto[3 * i + 1], largo[3 * i + 1], 1e-4f) }
    }
}
