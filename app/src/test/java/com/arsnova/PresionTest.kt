package com.arsnova

import com.arsnova.ui.Presion
import org.junit.Assert.*
import org.junit.Test

class PresionTest {
    @Test fun estira() {
        val (lo, hi) = Presion.ajustar(List(30) { 0.30f }, List(30) { 0.56f })!!
        assertEquals(0.25f, (0.30f - lo) / (hi - lo), 1e-4f); assertEquals(0.90f, (0.56f - lo) / (hi - lo), 1e-4f)
    }
    @Test fun sinDiferencia() { assertNull(Presion.ajustar(List(30) { 0.4f }, List(30) { 0.42f })) }
}
