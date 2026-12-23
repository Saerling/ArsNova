package com.arsnova

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.arsnova.data.Stroke
import com.arsnova.ink.Ink
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.*

/** Dibuja trazos sintéticos con cada lápiz y los guarda como PNG en build/ink para revisarlos a ojo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InkRenderTest {
    private fun gen(n: Int, f: (Float) -> Triple<Float, Float, Float>): FloatArray {
        val a = FloatArray(n * 3)
        for (i in 0 until n) { val (x, y, p) = f(i / (n - 1f)); a[3 * i] = x; a[3 * i + 1] = y
            val land = min(1f, (i + 1) / 4f) * min(1f, (n - i) / 5f); a[3 * i + 2] = (p * land).coerceIn(0.02f, 1f) }
        return a
    }
    private fun samples(ox: Float, oy: Float): List<FloatArray> = listOf(
        // bucles tipo "eeee" con presión que sube al bajar
        gen(220) { t -> val a = t * 8 * PI.toFloat(); Triple(ox + t * 330 + 22 * sin(a), oy + 26 * cos(a), 0.35f + 0.4f * max(0f, -sin(a))) },
        // zigzag en seco
        gen(60) { t -> val k = t * 6; val f = k - floor(k); Triple(ox + 380 + t * 220, oy - 26 + 52 * (if (k.toInt() % 2 == 0) f else 1 - f), 0.5f) },
        // línea recta con presión creciente
        gen(40) { t -> Triple(ox + 640 + t * 200, oy + 20 - t * 40, 0.1f + 0.9f * t) },
        // punto
        floatArrayOf(ox + 880, oy, 0.6f),
        // giro cerrado sobre sí mismo (prueba de huecos)
        gen(90) { t -> val a = t * 5 * PI.toFloat(); Triple(ox + 940 + 14 * cos(a) * (1 - t * 0.7f), oy + 14 * sin(a) * (1 - t * 0.7f), 0.8f) },
        // trazo rápido con pocas muestras (prueba de curva)
        gen(9) { t -> Triple(ox + 1000 + t * 260, oy + 30 * sin(t * 2 * PI.toFloat()), 0.55f) },
    )

    @Test fun pens() {
        val names = listOf("boligrafo", "pluma", "lapiz", "pincel", "monolinea", "rotulador", "resaltador", "caligrafia", "neon", "acuarela")
        val sc = 2.2f; val rowH = 110f
        val b = Bitmap.createBitmap((1300 * sc).toInt(), (rowH * names.size * sc).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.drawColor(Color.WHITE); c.scale(sc, sc); Ink.darkPaper = false
        listOf(0, 1, 2, 12, 5, 3, 7, 4, 13, 9).forEachIndexed { row, st ->
            val w = if (st == 6) 26f else if (st == 3) 14f else 7f
            samples(20f, rowH * row + rowH / 2).forEachIndexed { i, pts ->
                Ink.drawStroke(c, Stroke(i.toLong(), if (st == 6) 0x66F2B705 else if (i % 2 == 0) 0xFF1D1B18.toInt() else 0xB02D5BD9.toInt(), w, st == 6, pts, style = st)) }
        }
        val out = File("build/ink").apply { mkdirs() }
        File(out, "pens.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Hoja comparativa: cada herramienta escribe lo mismo con el motor real (se publica en la rama "capturas"). */
    @Test fun trazos() {
        // bucles de escritura (aprieta al bajar), una recta que va de suave a fuerte y un latigazo rápido
        fun bucles(y: Float) = gen(150) { t -> val a = t * 6 * PI.toFloat(); Triple(30f + t * 170 - 9 * sin(a), y + 13 * cos(a), 0.25f + 0.5f * max(0f, sin(a))) }
        fun rampa(y: Float) = gen(60) { t -> Triple(235f + t * 110, y, 0.05f + 0.95f * t) }
        fun latigo(y: Float) = gen(12) { t -> Triple(370f + t * 90, y + 12 - 24 * t * t, 0.55f) }
        val filas = listOf(Triple("Bolígrafo", 0, 0.4f * com.arsnova.ui.UNIDADES_MM), Triple("Bolígrafo en guiones", 13, 0.4f * com.arsnova.ui.UNIDADES_MM), Triple("Bolígrafo en puntos", 15, 0.4f * com.arsnova.ui.UNIDADES_MM), Triple("Pluma", 1, 4f),
            Triple("Pluma suave", 14, 4f), Triple("Lápiz", 2, 5f), Triple("Pincel", 3, 9f), Triple("Caligrafía", 7, 7f), Triple("Rotulador", 5, 7f), Triple("Resaltador", 6, 24f))
        val sc = 3f; val alto = 46f
        val b = Bitmap.createBitmap((480 * sc).toInt(), ((alto * filas.size + 8) * sc).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.drawColor(Color.WHITE); c.scale(sc, sc); Ink.darkPaper = false
        val rotulo = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8A8A8A.toInt(); textSize = 8f }
        filas.forEachIndexed { i, (nombre, st, w) ->
            val y = 30f + alto * i; val color = if (st == 6) 0x66F2B705 else 0xFF1D1B18.toInt()
            c.drawText(nombre, 8f, y - 19f, rotulo)
            listOf(bucles(y), rampa(y), latigo(y)).forEachIndexed { k, pts ->
                // el bolígrafo sale con la sensibilidad de fábrica, igual que en la app
                if (com.arsnova.ui.Slots.base(st) == 0) for (j in 2 until pts.size step 3) pts[j] = 0.5f + (pts[j] - 0.5f) * 2f * com.arsnova.ui.Slots.BALL_SENS
                Ink.drawStroke(c, Stroke((i * 10 + k).toLong(), color, w, st == 6, pts, style = st)) }
        }
        File("build/shots").apply { mkdirs() }.let { File(it, "trazos.png").outputStream().use { o -> b.compress(Bitmap.CompressFormat.PNG, 100, o) } }
    }

    /** El bolígrafo en milímetros, sus tres líneas y la estabilización sobre un pulso tembloroso (rama "capturas"). */
    @Test fun boligrafo() {
        val mm = com.arsnova.ui.UNIDADES_MM; val sc = 5f
        val b = Bitmap.createBitmap((330 * sc).toInt(), (330 * sc).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.drawColor(Color.WHITE); c.scale(sc, sc); Ink.darkPaper = false
        val rotulo = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8A8A8A.toInt(); textSize = 8f }
        val negro = 0xFF1D1B18.toInt()
        // letra cursiva pequeña (~3 mm de alto) con un temblor de 0,1 mm, muestreada como un lápiz a 240 Hz
        fun cruda(y: Float): FloatArray { val r = java.util.Random(3)
            return gen(420) { t -> val a = t * 14 * PI.toFloat(); Triple(70f + t * 240 - 8 * sin(a) + (r.nextFloat() - .5f) * 1.3f, y + 10 * cos(a) * (0.7f + 0.3f * sin(a / 5)) + (r.nextFloat() - .5f) * 1.3f, 0.5f) } }
        fun fila(i: Int, nombre: String, ancho: Float, estilo: Int, radio: Float) {
            val y = 22f + 36f * i; val p = cruda(y); val e = com.arsnova.ink.Estabilizador(); val out = p.copyOf()
            for (k in 0 until p.size / 3) e.add(p[3 * k], p[3 * k + 1], out, radio)
            c.drawText(nombre, 6f, y + 3f, rotulo)
            Ink.drawStroke(c, Stroke(i.toLong(), negro, ancho, false, out, style = estilo))
        }
        val medio = 0.5f * 3f   // radio al 50 % en una tablet de densidad 1 px por unidad
        fila(0, "0,30 mm", 0.3f * mm, 0, medio); fila(1, "0,40 mm", 0.4f * mm, 0, medio); fila(2, "0,60 mm", 0.6f * mm, 0, medio)
        fila(3, "Guiones", 0.4f * mm, 13, medio); fila(4, "Puntos", 0.4f * mm, 15, medio)
        fila(5, "Estab. 0 %", 0.4f * mm, 0, 0f); fila(6, "Estab. 50 %", 0.4f * mm, 0, 2.2f); fila(7, "Estab. 100 %", 0.4f * mm, 0, 4.5f)
        File("build/shots").apply { mkdirs() }.let { File(it, "boligrafo.png").outputStream().use { o -> b.compress(Bitmap.CompressFormat.PNG, 100, o) } }
    }

    @Test fun icons() {
        val names = com.arsnova.ui.ArsIcons.defs.keys.toList(); val cell = 96; val cols = 9
        val b = Bitmap.createBitmap(cols * cell, ((names.size + cols - 1) / cols) * cell, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.drawColor(Color.WHITE)
        val st = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = 1.8f; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND; color = Color.BLACK }
        val fl = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        names.forEachIndexed { i, n ->
            c.save(); c.translate((i % cols) * cell + 12f, (i / cols) * cell + 12f); c.scale(3f, 3f)
            for (d in com.arsnova.ui.ArsIcons.defs.getValue(n)) if (d.startsWith("F:")) c.drawPath(androidx.core.graphics.PathParser.createPathFromPathData(d.substring(2)), fl)
                else c.drawPath(androidx.core.graphics.PathParser.createPathFromPathData(d), st)
            c.restore()
        }
        File("build/ink").apply { mkdirs() }.let { File(it, "icons.png").outputStream().use { o -> b.compress(Bitmap.CompressFormat.PNG, 100, o) } }
    }

    @Test fun latex() {
        val b = Bitmap.createBitmap(900, 260, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(Color.WHITE)
        com.arsnova.ink.Latex.init(org.robolectric.RuntimeEnvironment.getApplication())
        val d = ru.noties.jlatexmath.JLatexMathDrawable.builder("\\Delta G = \\Delta H - T\\Delta S \\qquad \\int_{0}^{\\infty} e^{-x^2}dx = \\frac{\\sqrt{\\pi}}{2}").textSize(48f).color(Color.BLACK).padding(0).build()
        d.setBounds(0, 0, d.intrinsicWidth, d.intrinsicHeight); c.translate(20f, 60f); d.draw(c)
        File("build/ink").apply { mkdirs() }.let { File(it, "latex.png").outputStream().use { o -> b.compress(Bitmap.CompressFormat.PNG, 100, o) } }
    }

    /** Un trazo que solo avanza hacia la izquierda y hacia arriba (línea recta, cinta) debe tener límites válidos. */
    @Test fun boundsOfMonotoneStroke() {
        val b = Stroke(1, Color.BLACK, 6f, pts = floatArrayOf(300f, 300f, .5f, 200f, 200f, .5f, 100f, 100f, .5f)).bounds
        org.junit.Assert.assertTrue("límites rotos: $b", b.left < 100f && b.right > 300f && b.top < 100f && b.bottom > 300f)
    }

    /** El resaltador no debe volver transparente la hoja: sobre blanco queda un amarillo claro y opaco. */
    @Test fun highlighterKeepsPaperOpaque() {
        val b = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(Color.WHITE); Ink.darkPaper = false
        Ink.drawStroke(c, Stroke(1, 0x66F2B705, 40f, true, floatArrayOf(20f, 50f, .5f, 100f, 50f, .5f, 180f, 50f, .5f), style = 6))
        val px = b.getPixel(100, 50)
        org.junit.Assert.assertEquals("la hoja quedó transparente", 255, Color.alpha(px))
        org.junit.Assert.assertTrue("no es amarillo claro: ${Integer.toHexString(px)}", Color.red(px) > 230 && Color.green(px) > 200 && Color.blue(px) in 90..200)
    }
}
