package com.arsnova

import com.arsnova.data.StarNote
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Importa una nota real de StarNote si está en /tmp/organica.note (no se sube al repo: son apuntes personales). */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [34])
class StarNoteTest {
    @Test fun importa() {
        val f = File("/tmp/organica.note"); assumeTrue(f.exists())
        val r = f.inputStream().use { StarNote.leer(it) }
        println("titulo=${r.nb.title} paginas=${r.nb.pages.size} trazos=${r.nb.pages.sumOf { it.strokes.size }} pendientes=${r.pendientes.size}")
        println("presion=${r.presion} imagenes=${r.imagenes.size} figuras=${r.nb.pages.sumOf { p -> p.strokes.count { it.style == 4 || it.style == 13 } }} rotulador=${r.nb.pages.sumOf { p -> p.strokes.count { it.style == 5 } }} papel=${Integer.toHexString(r.nb.pages[0].paper)} plantilla=${r.nb.pages[0].template} esp=${r.nb.pages[0].spacing}")
        r.pendientes.shuffled(java.util.Random(3)).take(12).forEach { println("  «${it.texto}» ${it.trazos.size} trazos") }
        val out = File("build/shots").apply { mkdirs() }
        for (i in listOf(1, 5, 30, 45, 70, 90)) { val p = r.nb.pages.getOrNull(i) ?: continue
            val b = com.arsnova.ink.Ink.render(p, 0.6f); out.resolve("starnote-$i.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
    }
}
