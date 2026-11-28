package com.arsnova

import com.arsnova.data.Merge
import com.arsnova.data.Notebook
import com.arsnova.data.Page
import com.arsnova.data.Stroke
import com.arsnova.data.Template
import org.junit.Assert.assertEquals
import org.junit.Test

class MergeTest {
    private fun s(id: Long, c: Int = 1) = Stroke(id, c, 3f, pts = floatArrayOf(id.toFloat(), 0f, 0.5f))
    private fun page(id: Long, vararg st: Stroke) = Page(id, Template.BLANK, st.toMutableList())
    private fun nb(vararg p: Page, title: String = "t") = Notebook("n", title, 0, Template.BLANK, 0, p.toMutableList())
    private fun ids(n: Notebook) = n.pages.map { p -> p.id to p.strokes.map { it.id } }

    @Test fun trazosNuevosDeLosDosLadosSeJuntan() {
        val b = nb(page(1, s(1)))
        val l = nb(page(1, s(1), s(2)))
        val r = nb(page(1, s(1), s(3)))
        assertEquals(listOf(1L to listOf(1L, 2L, 3L)), ids(Merge.notebook(b, l, r)))
    }

    @Test fun borradoEnUnLadoSeRespeta() {
        val b = nb(page(1, s(1), s(2)))
        val l = nb(page(1, s(1), s(2), s(4)))
        val r = nb(page(1, s(1)))
        assertEquals(listOf(1L to listOf(1L, 4L)), ids(Merge.notebook(b, l, r)))
    }

    @Test fun cambioRemotoGanaSiAquiNoSeTocó() {
        val b = nb(page(1, s(1, c = 1)))
        val l = nb(page(1, s(1, c = 1)), page(2))
        val r = nb(page(1, s(1, c = 9)))
        val m = Merge.notebook(b, l, r)
        assertEquals(9, m.pages[0].strokes[0].color)
        assertEquals(listOf(1L, 2L), m.pages.map { it.id })
    }

    @Test fun paginasNuevasRemotasVanDetrasDeSuVecina() {
        val b = nb(page(1), page(2))
        val l = nb(page(1), page(2), page(5))
        val r = nb(page(1), page(9), page(2))
        assertEquals(listOf(1L, 9L, 2L, 5L), Merge.notebook(b, l, r).pages.map { it.id })
    }

    @Test fun tituloSeFusionaPorCampo() {
        val b = nb(page(1), title = "a")
        assertEquals("remoto", Merge.notebook(b, nb(page(1), title = "a"), nb(page(1), title = "remoto")).title)
        assertEquals("local", Merge.notebook(b, nb(page(1), title = "local"), nb(page(1), title = "remoto")).title)
    }

    @Test fun sinBaseSeUneTodo() {
        val m = Merge.notebook(null, nb(page(1, s(1))), nb(page(1, s(2)), page(3)))
        assertEquals(listOf(1L to listOf(1L, 2L), 3L to emptyList<Long>()), ids(m))
    }
}
