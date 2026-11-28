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
    // ---- frases importadas (StarNote): esperan a que las revises antes de contar como muestras
    private const val PEND = "pendientes_texto"
    private fun enc(label: String, strokes: List<FloatArray>): String? { val ink = strokes.filter { it.size >= 4 }; if (ink.isEmpty()) return null
        val xy = ArrayList<Float>(); val st = ArrayList<Int>(); for (s in ink) { st += xy.size / 2; for (v in s) xy += Math.round(v * 100) / 100f }
        return json.encodeToString(M(label, xy, st)) }
    @Synchronized fun addPendientes(ctx: Context, l: List<StarNote.Pendiente>) { if (l.isEmpty()) return
        file(ctx, PEND).appendText(l.mapNotNull { enc(it.texto, it.trazos) }.joinToString("") { it + "\n" }) }
    @Synchronized fun pendientes(ctx: Context): List<Pair<String, List<FloatArray>>> = file(ctx, PEND).takeIf { it.exists() }?.readLines()?.mapNotNull { l ->
        runCatching { val m = json.decodeFromString<M>(l); m.label to m.starts.indices.map { i -> val a = m.starts[i] * 2; val b = if (i + 1 < m.starts.size) m.starts[i + 1] * 2 else m.xy.size; m.xy.subList(a, b).toFloatArray() } }.getOrNull() } ?: emptyList()
    @Synchronized fun cuantasPendientes(ctx: Context) = file(ctx, PEND).takeIf { it.exists() }?.useLines { s -> s.count { it.isNotBlank() } } ?: 0
    /** Quita la primera pendiente (ya revisada o descartada). */
    @Synchronized fun quitarPendiente(ctx: Context) { val f = file(ctx, PEND); if (f.exists()) f.writeText(f.readLines().filter { it.isNotBlank() }.drop(1).joinToString("") { it + "\n" }) }
    @Synchronized fun borrarPendientes(ctx: Context) { file(ctx, PEND).delete() }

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
