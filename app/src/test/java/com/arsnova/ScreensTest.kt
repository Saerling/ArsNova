package com.arsnova

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import com.arsnova.data.Repo
import com.arsnova.data.Stroke
import com.arsnova.data.Template
import com.arsnova.ui.ArsTheme
import com.arsnova.ui.EditorScreen
import com.arsnova.ui.LibraryScreen
import com.arsnova.ui.SettingsScreen
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Capturas de las pantallas (tablet apaisada) en build/shots para revisar el diseño a ojo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    @get:Rule val rule = createComposeRule()

    private fun repo(): Pair<Repo, String> {
        RuntimeEnvironment.getApplication().getSharedPreferences("ars", 0).edit().putBoolean("autoUpdate", false).commit() // sin red en las capturas
        val r = Repo(RuntimeEnvironment.getApplication()); com.arsnova.ink.Ink.bgDir = r.dir
        val id = r.create("Termodinámica", 0xFF2D5BD9.toInt(), Template.GRID, 0)
        r.create("Balance de materia", 0xFF1C1C1E.toInt(), Template.LINED, 4); r.create("Ideas", 0xFF1F8A5B.toInt(), Template.DOTS, 1)
        val nb = r.load(id)
        repeat(5) { k -> val n = 160; val a = FloatArray(n * 3)
            for (i in 0 until n) { val t = i / (n - 1f); val w = t * 7 * PI.toFloat(); a[3 * i] = 150 + t * 900 + 26 * sin(w); a[3 * i + 1] = 300f + k * 130 + 30 * cos(w); a[3 * i + 2] = 0.3f + 0.5f * t }
            nb.pages[0].strokes += Stroke(k.toLong() + 1, listOf(0xFF1D1B18, 0xFF2D5BD9, 0xFFD9481F, 0xFF1F8A5B, 0xFF8E44AD)[k].toInt(), 6f, pts = a, style = k) }
        r.saveAsync(nb, com.arsnova.ink.Ink.render(nb.pages[0], 0.25f)); Thread.sleep(600)
        return r to id
    }
    private fun shot(name: String) { rule.waitForIdle(); rule.onRoot().captureRoboImage("build/shots/$name.png") }

    @Test fun libraryLight() { val (r, _) = repo(); rule.setContent { ArsTheme(1) { LibraryScreen(r, {}) {} } }; shot("library-light") }
    @Test fun libraryDark() { val (r, _) = repo(); rule.setContent { ArsTheme(2) { LibraryScreen(r, {}) {} } }; shot("library-dark") }
    @Test fun editorLight() { val (r, id) = repo(); rule.setContent { ArsTheme(1) { EditorScreen(r, id) {} } }; shot("editor-light") }
    @Test fun editorDark() { val (r, id) = repo(); rule.setContent { ArsTheme(2) { EditorScreen(r, id) {} } }; shot("editor-dark") }
    @Test fun settingsDark() { rule.setContent { ArsTheme(2) { SettingsScreen(2, {}) {} } }; shot("settings-dark") }

    @Test fun wheel() { rule.setContent { ArsTheme(2) { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(com.arsnova.ui.Ars.Bg)) {
        com.arsnova.ui.ToolWheel(androidx.compose.ui.geometry.Offset(1280f, 760f), com.arsnova.ui.Slots.defaults, 0, listOf(0xFF1D1B18, 0xFF2D5BD9, 0xFF34C759, 0xFFFFCC00, 0xFFFF3B30).map { it.toInt() }, true, false, {}, {}, {}, {}, {}, {}) {} } } }; shot("wheel") }
    @Test fun panel() { val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("ars", 0)
        rule.setContent { ArsTheme(1) { androidx.compose.foundation.layout.Row(androidx.compose.ui.Modifier.fillMaxSize().background(com.arsnova.ui.Ars.Bg).padding(24.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(24.dp)) {
            com.arsnova.ui.ToolSettings(com.arsnova.ui.Slots.defaults[0].copy(style = 1, color = 0xFF2D5BD9.toInt(), width = 6f), listOf(0xFF1D1B18, 0xFF2D5BD9, 0xFF34C759, 0xFFFFCC00, 0xFFFF3B30).map { it.toInt() }, true, prefs, {}, {}, onPicker = {})
            com.arsnova.ui.ToolSettings(com.arsnova.ui.Slots.defaults[1], listOf(0xFF1D1B18, 0xFF2D5BD9, 0xFF34C759, 0xFFFFCC00, 0xFFFF3B30).map { it.toInt() }, true, prefs, {}, {}, onPicker = {})
            com.arsnova.ui.LatexView("\\Delta G = \\Delta H - T\\Delta S \\qquad \\int_{0}^{\\infty} e^{-x^2}\\,dx = \\frac{\\sqrt{\\pi}}{2}", androidx.compose.ui.Modifier.size(420.dp, 140.dp).background(com.arsnova.ui.Ars.Card))
        } } }; shot("panel") }
    @Test fun newNotebook() { val (r, _) = repo(); rule.setContent { ArsTheme(2) { LibraryScreen(r, {}) {} } }
        rule.onNode(androidx.compose.ui.test.hasText("Nueva nota")).performClick(); rule.waitForIdle()
        rule.onAllNodes(androidx.compose.ui.test.isRoot()).onLast().captureRoboImage("build/shots/new-notebook.png") }
    @Test fun latexPane() { val (r, id) = repo(); com.arsnova.ink.Latex.init(RuntimeEnvironment.getApplication())
        val sheet = com.arsnova.ink.Ink.render(r.load(id).pages[0], 0.5f).asImageBitmap()
        val tex = "\\documentclass{article}\n\\begin{document}\n\\section{Energía libre de Gibbs}\nPara un proceso a $ T $ y $ P $ constantes el criterio de espontaneidad es $ \\Delta G < 0 $, donde se cumple la relación fundamental entre entalpía y entropía del sistema.\n\\[ \\Delta G = \\Delta H - T\\Delta S \\]\n\\subsection{Equilibrio}\n\\begin{itemize}\n\\item En el equilibrio $ \\Delta G = 0 $\n\\item La constante es $ K = e^{-\\Delta G^{\\circ}/RT} $\n\\end{itemize}\n\\begin{align} \\ln K &= -\\frac{\\Delta H^{\\circ}}{RT} + \\frac{\\Delta S^{\\circ}}{R} \\end{align}\n\\end{document}"
        rule.setContent { ArsTheme(2) { com.arsnova.ui.LatexPane("Termodinámica", sheet, tex, false, true, com.arsnova.ink.Plantillas.Estilo.ARTICULO, com.arsnova.ink.Plantillas.Datos(), { _, _ -> }, {}, {}, {}, {}, {}) {} } }; shot("latex-pane") }
    @Test fun latexEmpty() { val (r, id) = repo(); val sheet = com.arsnova.ink.Ink.render(r.load(id).pages[0], 0.5f).asImageBitmap()
        rule.setContent { ArsTheme(2) { com.arsnova.ui.LatexPane("Termodinámica", sheet, com.arsnova.ink.Plantillas.inicio("Termodinámica"), false, false, com.arsnova.ink.Plantillas.Estilo.ARTICULO, com.arsnova.ink.Plantillas.Datos(), { _, _ -> }, {}, {}, {}, {}, {}) {} } }; shot("latex-empty") }

    @Test fun libraryNord() { val (r, id) = repo(); RuntimeEnvironment.getApplication().getSharedPreferences("ars", 0).edit().putString("ultimo", id).commit()
        rule.setContent { ArsTheme(3) { com.arsnova.ui.Inicio(r, {}) {} } }; shot("library-nord") }
    @Test fun portada() { val (r, _) = repo(); rule.mainClock.autoAdvance = false
        rule.setContent { ArsTheme(2) { com.arsnova.ui.Inicio(r, {}, abrirConPortada = true) {} } }
        rule.mainClock.advanceTimeBy(300); Thread.sleep(800); rule.mainClock.advanceTimeBy(1400); rule.onRoot().captureRoboImage("build/shots/portada.png") }
    @Test fun signo() { val (r, _) = repo(); rule.mainClock.autoAdvance = false
        rule.setContent { ArsTheme(1) { com.arsnova.ui.Inicio(r, {}, abrirConPortada = true) {} } }
        rule.mainClock.advanceTimeBy(100); Thread.sleep(800); rule.mainClock.advanceTimeBy(200)
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Signo de ArsNova")).performClick(); rule.mainClock.advanceTimeBy(1200); rule.onRoot().captureRoboImage("build/shots/portada-signo.png") }
    @Test fun contexto() { val (r, _) = repo(); rule.setContent { ArsTheme(2) { com.arsnova.ui.Inicio(r, {}) {} } }; rule.waitForIdle()
        rule.onAllNodes(androidx.compose.ui.test.hasText("Ideas")).onLast().performTouchInput { longClick() }; rule.waitForIdle()
        rule.onAllNodes(androidx.compose.ui.test.isRoot()).onLast().captureRoboImage("build/shots/contexto.png") }
}
