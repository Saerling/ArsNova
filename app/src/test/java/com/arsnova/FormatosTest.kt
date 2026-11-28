package com.arsnova

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.arsnova.data.Stroke
import com.arsnova.ink.Formatos
import com.arsnova.ui.ArsTheme
import com.arsnova.ui.LatexDoc
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Otros formatos de «Convertir página»: química, listas, tablas y dibujos a TikZ, y cómo se ven en la vista previa. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FormatosTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var id = 1L
    private fun seg(x0: Float, y0: Float, x1: Float, y1: Float, n: Int = 12) = Stroke(id++, -16777216, 3f, pts = FloatArray(n * 3) { k -> val t = (k / 3) / (n - 1f); when (k % 3) { 0 -> x0 + (x1 - x0) * t; 1 -> y0 + (y1 - y0) * t; else -> .5f } })

    @Test fun quimica() {
        assertEquals("\\mathrm{H_{2}SO_{4}}", Formatos.chem("H_{2}SO_{4}"))
        assertNotNull(Formatos.chem("2H_{2}+O_{2}\\rightarrow 2H_{2}O"))
        assertNull("una ecuación no es química", Formatos.chem("x^{2}+y=3"))
        assertNull(Formatos.chem("PV=nRT"))
    }

    @Test fun listas() {
        val out = Formatos.listas(listOf("Título", "- primero", "- segundo", "1. uno", "2) dos", "fin"), List(6) { false })
        assertEquals(listOf("Título", "\\begin{itemize}\n  \\item primero\n  \\item segundo\n\\end{itemize}", "\\begin{enumerate}\n  \\item uno\n  \\item dos\n\\end{enumerate}", "fin"), out)
    }

    @Test fun tablaYDibujo() {
        // cuadrícula 2×2: 3 horizontales y 3 verticales de 300 de largo (letra de 24)
        val grid = listOf(seg(0f, 0f, 300f, 0f), seg(0f, 100f, 300f, 100f), seg(0f, 200f, 300f, 200f), seg(0f, 0f, 0f, 200f), seg(150f, 0f, 150f, 200f), seg(300f, 0f, 300f, 200f))
        val letras = listOf(seg(40f, 30f, 40f, 54f), seg(60f, 30f, 60f, 54f))
        val t = Formatos.tablas(grid + letras, 24f)
        assertEquals(1, t.size); assertEquals(3, t[0].rows.size); assertEquals(3, t[0].cols.size)
        assertEquals(0 to 0, t[0].cell(50f, 42f)); assertEquals(1 to 1, t[0].cell(200f, 150f))
        t[0].cells[0 to 0] = mutableListOf(0f to "A"); t[0].cells[1 to 1] = mutableListOf(0f to "\$x^2\$")
        val tex = Formatos.tabular(t[0]); assertTrue(tex, tex.contains("A &  \\\\") && tex.contains("& \$x^2\$"))
        val tikz = Formatos.tikz(listOf(seg(0f, 0f, 200f, 0f), seg(0f, 0f, 0f, 120f)))
        assertTrue(tikz, tikz.startsWith("\\begin{tikzpicture}") && tikz.contains("\\draw"))
        val doc = "\\section{Formatos}\n\n\\begin{itemize}\n  \\item primero\n  \\item segundo\n\\end{itemize}\n\n$tex\n\n\\[ \\mathrm{H_{2}SO_{4}} \\]\n\n" +
            "\\begin{tikzpicture}\n  \\draw (0,0) -- (3,0) -- (3,2) -- (0,2) -- cycle;\n  \\draw[->] (0,0) -- (3,2);\n  \\draw (1.5,1) ellipse (0.6 and 0.4);\n\\end{tikzpicture}"
        com.arsnova.ink.Latex.init(rule.activity)
        rule.setContent { ArsTheme(2) { androidx.compose.foundation.layout.Box(Modifier.background(com.arsnova.ui.Ars.Card)) { LatexDoc(doc, Modifier.fillMaxWidth().padding(24.dp)) } } }; rule.waitForIdle()
        runCatching { com.github.takahirom.roborazzi.captureScreenRoboImage("build/shots/formatos.png") }
    }
}
