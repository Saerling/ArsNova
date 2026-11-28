package com.arsnova.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Muestras etiquetadas para los clasificadores de grupos de trazos (el decisor y el de figuras). Una línea JSON por
 * muestra en `files/muestras/<tarea>.jsonl`: etiqueta, puntos y dónde empieza cada trazo. Es lo que lee
 * tools/entrenar/entrenar_grupos.py. Todo se queda en la tablet hasta que lo exportas.
 */
object Muestras {
    const val DECISOR = "decisor"; const val FIGURAS = "figuras"; const val TEXTO = "texto"
    @Serializable class M(val label: String, val xy: List<Float>, val starts: List<Int>)
    private val json = Json { encodeDefaults = true }
    private fun file(ctx: Context, task: String) = File(File(ctx.filesDir, "muestras").apply { mkdirs() }, "$task.jsonl")

    @Synchronized fun add(ctx: Context, task: String, label: String, strokes: List<FloatArray>) {
        val ink = strokes.filter { it.size >= 4 }; if (ink.isEmpty()) return
        val xy = ArrayList<Float>(); val st = ArrayList<Int>()
        for (s in ink) { st += xy.size / 2; for (v in s) xy += Math.round(v * 100) / 100f }
        file(ctx, task).appendText(json.encodeToString(M(label, xy, st)) + "\n")
    }
    /** Desde trazos de ArsNova (x, y, presión). */
    fun xy(strokes: List<Stroke>) = strokes.map { st -> FloatArray(st.pts.size / 3 * 2) { i -> st.pts[(i / 2) * 3 + (i % 2)] } }

    @Synchronized fun counts(ctx: Context, task: String): Map<String, Int> = file(ctx, task).takeIf { it.exists() }?.readLines()
        ?.mapNotNull { l -> Regex("\"label\":\"([^\"]+)\"").find(l)?.groupValues?.get(1) }?.groupingBy { it }?.eachCount() ?: emptyMap()
    fun count(ctx: Context, task: String) = counts(ctx, task).values.sum()

    @Synchronized fun exportZip(ctx: Context, out: java.io.OutputStream) = java.util.zip.ZipOutputStream(out).use { z ->
        for (t in listOf(DECISOR, FIGURAS, TEXTO)) { val f = file(ctx, t); if (!f.exists()) continue
            z.putNextEntry(java.util.zip.ZipEntry("grupos/$t.jsonl")); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
    }
}
