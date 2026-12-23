package com.arsnova

import org.robolectric.RuntimeEnvironment
import com.arsnova.data.Repo
import com.arsnova.data.StarNote
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Copia de seguridad de StarNote: un zip con varios .note y extraInfo. El fixture es el cuaderno de ejemplo «Planner» con un PDF mínimo. */
@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [34])
class StarNoteRespaldoTest {
    private fun fixture() = javaClass.classLoader!!.getResourceAsStream("starnote_respaldo.note")!!

    @Test fun leeLaCopia() {
        val r = runCatching { fixture().use { StarNote.leerTodas(it) } }.onFailure { it.printStackTrace() }.getOrThrow()
        println("notas=${r.size} " + r.joinToString { "${it.nb.title}: ${it.nb.pages.size} páginas, fondos=${it.fondos.size}" })
        assertEquals(1, r.size); assertEquals("Planner", r[0].nb.title)
    }

    @Test fun importaLaCopia() {
        val repo = Repo(RuntimeEnvironment.getApplication())
        val t = runCatching { fixture().use { repo.importStarNote(it, "StarNote", 0) } }.onFailure { it.printStackTrace() }.getOrThrow()
        assertEquals(1, t.nuevas)
    }

    @Test fun reimportarNoDuplica() {
        val repo = Repo(RuntimeEnvironment.getApplication())
        val a = fixture().use { repo.importStarNote(it, "StarNote", 0) }
        val b = fixture().use { repo.importStarNote(it, "StarNote", 0) }
        assertEquals(0, b.nuevas); assertEquals(1, b.repetidas); assertEquals(a.primero, b.primero); assertEquals(1, repo.list().size)
    }

    @Test fun limpiaLoQueDejoUnaImportacionCortada() {
        val app = RuntimeEnvironment.getApplication(); val dir = app.cacheDir
        val restos = listOf("starnote1.zip", "starnote2.note", "starnote3.pdf").map { java.io.File(dir, it).apply { writeBytes(ByteArray(1000)) } }
        val otro = java.io.File(dir, "otra-cosa.pdf").apply { writeBytes(ByteArray(10)) }
        assertEquals(3000L, StarNote.limpiarTemporales(dir))
        assertEquals(0, restos.count { it.exists() }); assertEquals(true, otro.exists())
    }
}
