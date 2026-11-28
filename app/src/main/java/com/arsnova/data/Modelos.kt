package com.arsnova.data

import android.content.Context
import com.arsnova.ink.MathInk
import com.arsnova.ink.Router
import com.arsnova.ink.TextInk

/**
 * Entrenamiento en tres pasos, con un solo archivo de ida y uno de vuelta:
 *  1. [exportar] junta todas las muestras (fórmulas, texto, decisor, figuras) en `ArsNova-entrenamiento.zip`;
 *  2. el cuaderno de Colab `tools/entrenar/entrenar_todo.ipynb` entrena lo que tenga muestras y devuelve `ArsNova-modelos.zip`;
 *  3. [instalar] lo carga todo de una vez (también acepta un .ablm, .abnn o el .zip de texto sueltos).
 */
object Modelos {
    const val COLAB = "https://colab.research.google.com/github/Saerling/ArsNova/blob/main/tools/entrenar/entrenar_todo.ipynb"

    fun exportar(ctx: Context, out: java.io.OutputStream) = java.util.zip.ZipOutputStream(out).use { z ->
        java.io.ByteArrayOutputStream().also { Dictado.exportZip(ctx, it) }.toByteArray().let { copy(it, z) }
        java.io.ByteArrayOutputStream().also { Muestras.exportZip(ctx, it) }.toByteArray().let { copy(it, z) }
    }
    private fun copy(zip: ByteArray, z: java.util.zip.ZipOutputStream) = java.util.zip.ZipInputStream(zip.inputStream()).use { i ->
        var e = i.nextEntry; while (e != null) { z.putNextEntry(java.util.zip.ZipEntry(e.name)); i.copyTo(z); z.closeEntry(); e = i.nextEntry } }

    fun total(ctx: Context) = Dictado.count(ctx) + Muestras.count(ctx, Muestras.TEXTO) + Muestras.count(ctx, Muestras.DECISOR) + Muestras.count(ctx, Muestras.FIGURAS)
    fun propios(ctx: Context) = listOfNotNull("fórmulas".takeIf { MathInk.custom(ctx).isFile }, "texto".takeIf { TextInk.custom(ctx).isFile },
        "decisor".takeIf { Router.custom(ctx).isFile }, "figuras".takeIf { Router.figFile(ctx).isFile })

    fun originales(ctx: Context) {
        listOf(MathInk.custom(ctx), Router.custom(ctx), Router.figFile(ctx), TextInk.custom(ctx), TextInk.customMeta(ctx)).forEach { it.delete() }
        ctx.getSharedPreferences("ars", 0).edit().putBoolean("ownText", false).apply(); reset()
    }
    private fun reset() { MathInk.reset(); Router.reset(); TextInk.reset() }

    /** Instala lo que traiga el archivo y dice qué cargó. Falla si no reconoce nada. */
    /** Informe del último lote entrenado (muestras, métricas, huellas de archivo), tal como lo dejó Colab. */
    fun informe(ctx: Context): String? = java.io.File(ctx.filesDir, "models/informe.json").takeIf { it.exists() }?.readText()

    fun instalar(ctx: Context, b: ByteArray): String {
        val hechos = ArrayList<String>()
        fun one(name: String, data: ByteArray, extra: Map<String, ByteArray>) {
            when {
                name.endsWith(".ablm") -> { MathInk.parse(data); MathInk.custom(ctx).apply { parentFile?.mkdirs() }.writeBytes(data); hechos += "fórmulas" }
                name.startsWith("texto") && name.endsWith(".abnn") -> { val js = extra["texto.json"]?.decodeToString() ?: return
                    TextInk.parse(data, js); TextInk.custom(ctx).apply { parentFile?.mkdirs() }.writeBytes(data); TextInk.customMeta(ctx).writeText(js)
                    ctx.getSharedPreferences("ars", 0).edit().putBoolean("ownText", true).apply(); hechos += "texto" }
                name.endsWith(".abnn") -> { val n = Router.parse(data).classes
                    val f = when (n) { 4 -> Router.custom(ctx); Router.FIGURAS.size -> Router.figFile(ctx); else -> return }
                    f.apply { parentFile?.mkdirs() }.writeBytes(data); hechos += if (n == 4) "decisor" else "figuras" }
            }
        }
        val head = String(b, 0, minOf(4, b.size), Charsets.ISO_8859_1)
        if (head == "PK\u0003\u0004") {
            val files = HashMap<String, ByteArray>()
            java.util.zip.ZipInputStream(b.inputStream()).use { z -> var e = z.nextEntry; while (e != null) { if (!e.isDirectory) files[java.io.File(e.name).name] = z.readBytes(); e = z.nextEntry } }
            for ((n, d) in files) runCatching { one(n, d, files) }
            files["informe.json"]?.let { java.io.File(ctx.filesDir, "models/informe.json").apply { parentFile?.mkdirs() }.writeBytes(it) }
        } else runCatching { one(if (head == "ABLM") "m.ablm" else "m.abnn", b, emptyMap()) }
        reset()
        require(hechos.isNotEmpty()) { "Ese archivo no trae modelos de ArsNova" }
        return "Cargado: " + hechos.joinToString(", ")
    }
}
