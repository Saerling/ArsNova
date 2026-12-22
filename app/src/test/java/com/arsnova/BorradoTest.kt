package com.arsnova

import com.arsnova.ink.Borrado
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class BorradoTest {
    /** Puntos x,y,presión cada ~3 unidades a lo largo de los vértices dados. */
    private fun linea(vararg v: Float): FloatArray { val o = ArrayList<Float>()
        var i = 0; while (i + 3 < v.size) { val n = (kotlin.math.hypot(v[i + 2] - v[i], v[i + 3] - v[i + 1]) / 3f).toInt().coerceAtLeast(1)
            for (k in 0..n) { o += v[i] + (v[i + 2] - v[i]) * k / n; o += v[i + 1] + (v[i + 3] - v[i + 1]) * k / n; o += 0.6f }; i += 2 }
        return o.toFloatArray() }

    @Test fun cortaEntreDosMuestrasSeparadas() {
        val s = floatArrayOf(0f, 0f, 0.5f, 100f, 0f, 0.5f)   // solo dos muestras, muy lejos
        val r = Borrado.cortar(s, 50f, -20f, 50f, 20f, 10f)!!
        assertEquals(2, r.size)
        assertEquals("corta justo en el borde", 40f, r[0][r[0].size - 3], 0.2f); assertEquals(60f, r[1][0], 0.2f)
    }

    @Test fun elBorradorRapidoNoSaltaTrazos() {
        val s = linea(50f, -30f, 50f, 30f)
        assertTrue("barrido de 0 a 100 en una sola muestra", Borrado.toca(s, 0f, 0f, 100f, 0f, 4f))
        assertFalse(Borrado.toca(s, 0f, 40f, 100f, 40f, 4f))
    }

    @Test fun sinTocarYBorradoEntero() {
        val s = linea(0f, 0f, 20f, 0f)
        assertNull(Borrado.cortar(s, 0f, 50f, 20f, 50f, 8f))
        assertTrue(Borrado.cortar(s, 0f, 0f, 20f, 0f, 8f)!!.isEmpty())
    }

    private val tachon = linea(0f, 0f, 100f, 6f, 2f, 12f, 98f, 18f, 0f, 24f, 100f, 30f, 3f, 34f)

    @Test fun reconoceTachonYNoLetrasNiLineas() {
        assertTrue(Borrado.esTachon(tachon, tachon.size, 20f))
        val recta = linea(0f, 0f, 120f, 10f); assertFalse(Borrado.esTachon(recta, recta.size, 20f))
        val circulo = FloatArray(3 * 61) { i -> val a = 2 * PI * (i / 3) / 60; when (i % 3) { 0 -> (40 * cos(a)).toFloat(); 1 -> (40 * sin(a)).toFloat(); else -> 0.6f } }
        assertFalse(Borrado.esTachon(circulo, circulo.size, 20f))
        // "mmm" cursiva: oscila en vertical pero avanza
        val o = ArrayList<Float>(); for (k in 0..200) { o += k * 0.9f; o += (15 * sin(k / 200.0 * 6 * 2 * PI)).toFloat(); o += 0.6f }
        val mmm = o.toFloatArray(); assertFalse(Borrado.esTachon(mmm, mmm.size, 20f))
        val uve = linea(0f, 0f, 30f, 60f, 60f, 0f, 90f, 60f, 120f, 0f); assertFalse(Borrado.esTachon(uve, uve.size, 20f))
    }

    @Test fun elTachonSoloBorraLoQueTapa() {
        val palabra = linea(20f, -5f, 30f, 40f, 45f, 0f, 60f, 40f, 75f, -5f)
        val punto = floatArrayOf(50f, 12f, 0.6f)
        val subrayadoLargo = linea(-200f, 20f, 400f, 20f)
        val lejos = linea(0f, 200f, 100f, 200f)
        assertEquals(listOf(0, 1), Borrado.tachados(tachon, tachon.size, listOf(palabra, punto, subrayadoLargo, lejos), 20f))
        assertTrue("sobre papel en blanco no borra nada", Borrado.tachados(tachon, tachon.size, listOf(lejos), 20f).isEmpty())
    }
}
