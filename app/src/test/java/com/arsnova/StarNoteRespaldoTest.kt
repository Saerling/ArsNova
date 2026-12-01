package com.arsnova

import androidx.test.core.app.ApplicationProvider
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
        val repo = Repo(ApplicationProvider.getApplicationContext())
        val t = runCatching { fixture().use { repo.importStarNote(it, "StarNote", 0) } }.onFailure { it.printStackTrace() }.getOrThrow()
        assertEquals(1, t.third)
    }
}
