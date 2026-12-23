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

    /** Una nota mínima (solo el título): el fixture trae un PDF que aquí no se puede pintar, y una nota con fondos fallidos sí se deja reimportar. */
    private fun notaMinima(titulo: String): ByteArray {
        val t = titulo.toByteArray(); val campo6 = byteArrayOf(0x32, t.size.toByte()) + t
        val info = byteArrayOf(0x0A, campo6.size.toByte()) + campo6
        return java.io.ByteArrayOutputStream().also { o -> java.util.zip.ZipOutputStream(o).use { z -> z.putNextEntry(java.util.zip.ZipEntry("doc/note/pb/note_info")); z.write(info); z.closeEntry() } }.toByteArray()
    }

    @Test fun reimportarNoDuplica() {
        val repo = Repo(RuntimeEnvironment.getApplication())
        val a = repo.importStarNote(notaMinima("Uno").inputStream(), "StarNote", 0)
        val b = repo.importStarNote(notaMinima("Uno").inputStream(), "StarNote", 0)
        assertEquals(0, b.nuevas); assertEquals(1, b.repetidas); assertEquals(a.primero, b.primero); assertEquals(1, repo.list().size)
        assertEquals(1, repo.importStarNote(notaMinima("Dos").inputStream(), "StarNote", 0).nuevas); assertEquals(2, repo.list().size)
    }

    @Test fun limpiaLoQueDejoUnaImportacionCortada() {
        val app = RuntimeEnvironment.getApplication(); val dir = app.cacheDir
        val restos = listOf("starnote1.zip", "starnote2.note", "starnote3.pdf").map { java.io.File(dir, it).apply { writeBytes(ByteArray(1000)) } }
        val otro = java.io.File(dir, "otra-cosa.pdf").apply { writeBytes(ByteArray(10)) }
        assertEquals(3000L, StarNote.limpiarTemporales(dir))
        assertEquals(0, restos.count { it.exists() }); assertEquals(true, otro.exists())
    }

    @Test fun restaurarNoPisaLoMasNuevoNiSeQuedaAMedias() {
        val repo = Repo(RuntimeEnvironment.getApplication())
        val id = repo.create("Mía", 0, com.arsnova.data.Template.BLANK)
        val copia = java.io.ByteArrayOutputStream().also { repo.exportZip(it) }.toByteArray()
        Thread.sleep(5); repo.rename(id, "Cambiada"); repo.flush()
        val nb = repo.load(id); nb.updated += 1000; repo.put(nb, null)
        val r = repo.importZip(copia.inputStream())
        assertEquals(1, r.aparte); assertEquals("Cambiada", repo.load(id).title); assertEquals(2, repo.list().size)
        runCatching { repo.importZip(copia.copyOf(copia.size / 2).inputStream()) }
        assertEquals("Cambiada", repo.load(id).title); assertEquals(2, repo.list().size)
    }

    @Test fun huerfanosViejosSeBorranYLosCuadernosNo() {
        val repo = Repo(RuntimeEnvironment.getApplication())
        val id = repo.create("Mía", 0, com.arsnova.data.Template.BLANK)
        val suyo = java.io.File(repo.dir, "$id-0.webp").apply { writeBytes(ByteArray(5)) }
        val resto = java.io.File(repo.dir, "00000000-0000-0000-0000-000000000000-0.webp").apply { writeBytes(ByteArray(7)) }
        assertEquals(0L, repo.limpiarHuerfanos())
        assertEquals(7L, repo.limpiarHuerfanos(System.currentTimeMillis() + 48 * 3600_000L))
        assertEquals(true, suyo.exists()); assertEquals(false, resto.exists()); assertEquals(1, repo.list().size)
    }
}
