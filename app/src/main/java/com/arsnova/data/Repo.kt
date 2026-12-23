package com.arsnova.data

import android.content.Context
import android.graphics.Bitmap
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

class Repo(private val ctx: Context) {
    companion object {
        /** Carpeta interna de la papelera. */ const val TRASH = "\u0001papelera"
        // un solo candado y un solo hilo de guardado para todos los Repo: Ajustes y la biblioteca escriben el mismo índice
        private val candado = Any()
        private val io = Executors.newSingleThreadExecutor()
        /** El cuaderno abierto en el editor: la sincronización no lo toca mientras tanto. */
        @Volatile var abierto: String? = null
    }
    val dir = File(ctx.filesDir, "nb").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val indexFile = File(dir, "index.json")

    /** Aviso (en el hilo de guardado) cuando un guardado falla: sin esto el error se perdía en silencio. */
    @Volatile var onSaveError: ((Throwable) -> Unit)? = null

    fun list(): List<NotebookMeta> = synchronized(candado) {
        (runCatching { json.decodeFromString<List<NotebookMeta>>(indexFile.readText()) }.getOrNull() ?: rebuildIndex())
            .sortedByDescending { it.updated } }

    /**
     * Índice perdido o dañado: se reconstruye leyendo los cuadernos que hay en disco. Antes se tomaba como
     * "biblioteca vacía" y el siguiente guardado dejaba el índice con un solo cuaderno (los demás desaparecían de la lista).
     */
    private fun rebuildIndex(): List<NotebookMeta> {
        val ids = dir.listFiles()?.filter { it.isFile && (it.name.endsWith(".json") || it.name.endsWith(".bak")) && !it.name.startsWith("index") }
            ?.map { it.name.substringBeforeLast('.') }?.distinct() ?: return emptyList()
        val l = ids.mapNotNull { id -> runCatching { meta(load(id)) }.getOrNull() }
        if (l.isNotEmpty()) runCatching { saveIndex(l) }
        return l
    }

    fun thumb(id: String) = File(dir, "$id.png")

    /** Copia de seguridad: todos los cuadernos, imágenes, PDF y audios en un .zip. */
    fun exportZip(out: java.io.OutputStream) = java.util.zip.ZipOutputStream(out).use { z ->
        dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") && !it.name.endsWith(".bak") }?.forEach { f ->
            z.putNextEntry(java.util.zip.ZipEntry(f.name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
    }

    /** Lo que trajo una copia: cuadernos añadidos y cuántos entraron aparte porque los de la tablet eran más nuevos. */
    class Restaurada(val cuadernos: Int, val aparte: Int)

    /**
     * Restaura una copia. Primero se descomprime entera en una carpeta aparte: si está cortada o dañada no se toca nada.
     * Un cuaderno que en la tablet es más nuevo que en la copia no se pisa: el de la copia entra al lado, como «(copia)».
     */
    fun importZip(inp: java.io.InputStream): Restaurada {
        val tmp = File(ctx.cacheDir, "restaurar").apply { deleteRecursively(); mkdirs() }
        try {
            var total = 0L
            java.util.zip.ZipInputStream(inp).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    val name = File(e.name).name   // solo el nombre: nada puede escribirse fuera de la carpeta
                    if (!e.isDirectory && name.isNotBlank() && !name.startsWith(".") && !name.endsWith(".tmp") && !name.endsWith(".bak")) {
                        // Tope de 512 MB por archivo y 4 GB por copia: un .zip manipulado no puede llenar el almacenamiento.
                        val f = File(tmp, name); var escritos = 0L
                        f.outputStream().use { o -> val buf = ByteArray(64 * 1024); while (true) { val r = z.read(buf); if (r < 0) break; escritos += r; total += r
                            if (escritos > 512L shl 20 || total > 4L shl 30) error("La copia es demasiado grande o está dañada")
                            o.write(buf, 0, r) } }
                    }
                    e = z.nextEntry
                }
            }
            return synchronized(candado) { pasar(tmp) }
        } finally { tmp.deleteRecursively() }
    }

    private fun pasar(tmp: File): Restaurada {
        val archivos = tmp.listFiles()?.toList().orEmpty()
        val indice = archivos.firstOrNull { it.name == "index.json" }?.let { f -> runCatching { json.decodeFromString<List<NotebookMeta>>(f.readText()) }.getOrNull() }.orEmpty()
        val antes = list(); val nuevos = ArrayList<NotebookMeta>(); var n = 0; var aparte = 0
        val usados = HashSet<String>()
        for (f in archivos.filter { it.name.endsWith(".json") && it.name != "index.json" }) {
            val nb = runCatching { read(f) }.getOrNull() ?: continue
            val id = f.name.removeSuffix(".json"); val local = runCatching { load(id) }.getOrNull()
            val suyos = archivos.filter { it.name == "$id.json" || it.name == "$id.png" || it.name.startsWith("$id-") }
            usados += suyos.map { it.name }
            if (local != null && local.updated > nb.updated) {
                val otro = UUID.randomUUID().toString()
                fun nombre(x: String) = if (x.startsWith("$id-")) otro + x.substring(id.length) else x
                suyos.filter { it.name != f.name }.forEach { poner(it, File(dir, if (it.name == "$id.png") "$otro.png" else nombre(it.name))) }
                val pages = nb.pages.mapTo(ArrayList()) { p -> Page(p.id, p.template, p.strokes, p.bg?.let(::nombre),
                    p.items.mapTo(ArrayList()) { i -> Item(i.id, i.kind, i.x, i.y, i.w, i.h, i.text, i.file?.let(::nombre), i.size, i.color, i.align, i.bold) }, p.ocr, p.paper, p.spacing, p.lines, p.tex) }
                val copia = Notebook(otro, nb.title + " (copia)", nb.cover, nb.template, nb.updated, pages,
                    nb.recs.mapTo(ArrayList()) { r -> Rec(nombre(r.file), r.start, r.dur) }, nb.pattern, nb.folder)
                write(copia, null); aparte++
            } else {
                // el .json va al final: hasta entonces el cuaderno de la tablet sigue como estaba
                suyos.sortedBy { if (it.name == f.name) 1 else 0 }.forEach { poner(it, File(dir, it.name)) }
                nuevos += indice.firstOrNull { it.id == id } ?: meta(nb); n++
            }
        }
        // lo que no es de ningún cuaderno de la copia (imágenes de versiones anteriores) solo se añade, no se pisa
        archivos.filter { it.name !in usados && !it.name.endsWith(".json") }.forEach { val d = File(dir, it.name); if (!d.exists()) poner(it, d) }
        val ids = nuevos.map { it.id }.toSet()
        saveIndex(list().filter { it.id !in ids } + nuevos)
        return Restaurada(n + aparte, aparte)
    }

    /** Pone [de] en el sitio de [a] de una sola vez: nunca queda el archivo borrado o a medias, ni hace falta el doble de espacio. */
    private fun poner(de: File, a: File) {
        if (de.renameTo(a)) return
        val t = File(a.path + ".tmp")
        java.io.FileOutputStream(t).use { o -> de.inputStream().use { it.copyTo(o) }; o.fd.sync() }
        if (!t.renameTo(a)) error("No se pudo restaurar la copia")
    }

    /** Huella del cuaderno tal como está en disco (o null si no está). */
    fun huella(id: String): String? = synchronized(candado) {
        File(dir, "$id.json").takeIf { it.exists() }?.let { f -> java.security.MessageDigest.getInstance("SHA-1").digest(f.readBytes()).joinToString("") { "%02x".format(it) } }
    }

    /**
     * Para la sincronización: escribe o borra solo si el cuaderno sigue como cuando se leyó ([antes]) y no está abierto.
     * Se comprueba y se hace en el hilo de guardado, así que un guardado del editor no puede colarse en medio.
     */
    fun ponerSi(nb: Notebook, thumb: Bitmap?, antes: String?): Boolean =
        io.submit(java.util.concurrent.Callable { synchronized(candado) { if (abierto == nb.id || huella(nb.id) != antes) false else { write(nb, thumb); true } } }).get()
    fun borrarSi(id: String, antes: String?): Boolean =
        io.submit(java.util.concurrent.Callable { synchronized(candado) { if (abierto == id || huella(id) != antes) false else { borrar(id); true } } }).get()

    /** Archivos (fondos, imágenes, audios) de cuadernos que ya no existen: lo que deja una importación cortada a medias. */
    fun limpiarHuerfanos(ahora: Long = System.currentTimeMillis()): Long = synchronized(candado) {
        val conocidos = list().mapTo(HashSet()) { it.id }
        val forma = Regex("^([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})-.+")
        var liberado = 0L
        dir.listFiles()?.filter { it.isFile }?.forEach { f ->
            val id = forma.matchEntire(f.name)?.groupValues?.get(1) ?: return@forEach
            if (id in conocidos || ahora - f.lastModified() < 24 * 3600_000L) return@forEach
            if (listOf("json", "bak", "tmp").any { File(dir, "$id.$it").exists() }) return@forEach
            val n = f.length(); if (f.delete()) liberado += n
        }
        liberado
    }

    /** Si el archivo principal está dañado, se abre la copia del guardado anterior. */
    fun load(id: String): Notebook = synchronized(candado) { runCatching { read(File(dir, "$id.json")) }.getOrElse { read(File(dir, "$id.bak")) } }

    /** Lee por flujo (sin cargar el archivo entero como texto): un cuaderno grande ocupa la mitad de memoria al abrir. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    private fun read(f: File): Notebook = f.inputStream().buffered(1 shl 16).use { json.decodeFromStream<Notebook>(it) }

    fun create(title: String, cover: Int, t: Template, pattern: Int = 0, folder: String = "", paper: Int = -1, spacing: Float = 0f): String {
        val nb = Notebook(UUID.randomUUID().toString(), title, cover, t, System.currentTimeMillis(),
            mutableListOf(Page(System.nanoTime(), t, paper = paper, spacing = spacing)), pattern = pattern, folder = folder)
        write(nb, null)
        return nb.id
    }

    /** Toma una copia ligera en el hilo de la interfaz (solo listas) y serializa y escribe en segundo plano: guardar no frena la escritura. */
    fun saveAsync(nb: Notebook, thumb: Bitmap?) {
        nb.updated = System.currentTimeMillis()
        val snap = Notebook(nb.id, nb.title, nb.cover, nb.template, nb.updated,
            nb.pages.mapTo(ArrayList()) { Page(it.id, it.template, ArrayList(it.strokes), it.bg, ArrayList(it.items), it.ocr, it.paper, it.spacing, it.lines, it.tex) }, ArrayList(nb.recs), nb.pattern, nb.folder, nb.origen)
        io.execute { try { write(snap, thumb) } catch (e: Throwable) { onSaveError?.invoke(e) } }
    }

    /** Escribe un cuaderno tal cual llega (sincronización), sin cambiar su fecha, en el mismo hilo que los guardados. */
    fun put(nb: Notebook, thumb: Bitmap?) { io.submit { write(nb, thumb) }.get() }

    /** Espera a que terminen los guardados pendientes (al salir de la app o en pruebas). */
    fun flush(ms: Long = 4000) { runCatching { io.submit {}.get(ms, java.util.concurrent.TimeUnit.MILLISECONDS) } }

    fun rename(id: String, title: String) = io.execute {
        runCatching { val nb = load(id); nb.title = title; write(nb, null) }
    }

    fun setFolder(id: String, folder: String) = io.execute {
        runCatching { val nb = load(id); nb.folder = folder; write(nb, null) }
    }

    fun delete(id: String) = io.execute { borrar(id) }

    private fun borrar(id: String) = synchronized(candado) {
        File(dir, "$id.json").delete(); File(dir, "$id.bak").delete(); File(dir, "$id.tmp").delete(); thumb(id).delete()
        dir.listFiles { f -> f.name.startsWith("$id-") }?.forEach { it.delete() }
        saveIndex(list().filter { it.id != id })
    }

    /** Importa un PDF: cada página se rasteriza como fondo anotable. Llamar fuera del hilo UI. */
    /** [primero]: el cuaderno a abrir. [repetidas]: notas que ya estaban tal cual y no se volvieron a copiar. */
    class Importado(val primero: String, val frases: Int, val nuevas: Int, val repetidas: Int)

    /** Nota o copia de seguridad de StarNote (.note): un cuaderno nuevo por nota + frases reconocidas que quedan pendientes de revisar para entrenar. */
    fun importStarNote(inp: java.io.InputStream, title: String, cover: Int): Importado {
        var primero: String? = null; var frases = 0; var n = 0; var repetidas = 0
        StarNote.cadaNota(inp, title) { r -> r.nb.cover = cover
            // la misma nota, sin cambios, ya está en la biblioteca: no se duplica (en la papelera no cuenta)
            val ya = list().firstOrNull { it.origen == r.nb.origen && it.folder != TRASH }
            if (ya != null) { r.pdfs.values.forEach { it.delete() }; repetidas++; if (primero == null) primero = ya.id; return@cadaNota }
            try {
            r.imagenes.forEach { (f, b) -> File(dir, f).writeBytes(b) }
            fondosPdf(r)
            // si aún no calibraste el lápiz, se calibra con tu presión real en StarNote (se puede quitar en Ajustes › Lápiz)
            val pr = ctx.getSharedPreferences("ars", 0); if (!pr.contains("pHi")) r.presion?.let { (lo, hi) -> pr.edit().putFloat("pLo", lo).putFloat("pHi", hi).apply() }
            write(r.nb, com.arsnova.ink.Ink.render(r.nb.pages[0], 0.25f)); Muestras.addPendientes(ctx, r.pendientes)
            } catch (e: Throwable) { descartar(r.nb.id); r.pdfs.values.forEach { it.delete() }; throw e }
            primero = primero ?: r.nb.id; frases += r.pendientes.size; n++ }
        return Importado(primero!!, frases, n, repetidas)
    }

    /** Quita lo que alcanzó a escribir una importación que falló (solo del cuaderno recién creado). */
    private fun descartar(id: String) { if (list().none { it.id == id }) dir.listFiles()?.filter { it.name.startsWith("$id-") || it.name.startsWith("$id.") }?.forEach { it.delete() } }

    /** Fondo de una página de PDF: WebP ocupa unas cuatro veces menos que el JPEG que se guardaba antes, con la misma nitidez a la vista. */
    private fun guardarFondo(b: Bitmap, f: File) = f.outputStream().use {
        @Suppress("DEPRECATION")
        b.compress(if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP, 85, it)
    }

    /** Páginas de StarNote hechas sobre un PDF: se rasteriza cada página usada como fondo, igual que importPdf. */
    private fun fondosPdf(r: StarNote.Resultado) {
        for ((nombre, tmp) in r.pdfs) {
            try {
                android.os.ParcelFileDescriptor.open(tmp, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> android.graphics.pdf.PdfRenderer(fd).use { pdf ->
                    for (f in r.fondos) { if (f.pdf != nombre || f.pagina !in 0 until pdf.pageCount) continue
                        runCatching { pdf.openPage(f.pagina).use { pg ->
                            val w = 2106; val h = (w * f.h / f.w).toInt().coerceIn(1, 6000)
                            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); b.eraseColor(android.graphics.Color.WHITE)
                            pg.render(b, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            guardarFondo(b, File(dir, f.bg)); b.recycle() } } } } }
            } catch (_: Exception) { } finally { tmp.delete() }
        }
        // si un fondo no se pudo hacer, la página queda en blanco en vez de apuntar a un archivo que no existe
        r.nb.pages.forEach { p -> if (p.bg != null && r.fondos.any { it.bg == p.bg } && !File(dir, p.bg!!).exists()) { p.bg = null; r.nb.origen = "" } }
    }

    fun importPdf(uri: android.net.Uri, title: String, cover: Int): String {
        val id = UUID.randomUUID().toString(); val pages = mutableListOf<Page>()
        try {
        ctx.contentResolver.openFileDescriptor(uri, "r")!!.use { fd ->
            android.graphics.pdf.PdfRenderer(fd).use { r ->
                if (r.pageCount == 0) error("El PDF no tiene páginas")
                for (i in 0 until r.pageCount) r.openPage(i).use { pg ->
                    val w = 2106; val h = (w.toFloat() * pg.height / pg.width).toInt().coerceIn(1, 6000)
                    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); b.eraseColor(android.graphics.Color.WHITE)
                    pg.render(b, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val name = "$id-$i.webp"
                    guardarFondo(b, File(dir, name)); b.recycle()
                    pages += Page(System.nanoTime(), Template.BLANK, bg = name)
                }
            }
        }
        val nb = Notebook(id, title, cover, Template.BLANK, System.currentTimeMillis(), pages)
        write(nb, com.arsnova.ink.Ink.render(pages[0], 0.25f))
        } catch (e: Throwable) { descartar(id); throw e }
        return id
    }

    private fun meta(nb: Notebook) = NotebookMeta(nb.id, nb.title, nb.cover, nb.updated, nb.pages.size,
        nb.pages.joinToString(" ") { p -> p.ocr + " " + p.items.joinToString(" ") { it.text } + " " + p.tex }.take(6000), nb.pattern, nb.folder, nb.origen)

    /**
     * Guardado atómico: se escribe a un temporal, se fuerza a disco (fsync) y solo entonces sustituye al archivo
     * principal; el guardado anterior queda como .bak. Si el proceso muere a mitad, queda el principal o el respaldo, nunca un archivo a medias.
     */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    private fun write(nb: Notebook, thumb: Bitmap?): Unit = synchronized(candado) {
        val id = nb.id; val tmp = File(dir, "$id.tmp")
        java.io.FileOutputStream(tmp).use { fo -> val bo = fo.buffered(1 shl 16); json.encodeToStream(nb, bo); bo.flush(); fo.fd.sync() }
        if (tmp.length() < 2L) { tmp.delete(); error("No se pudo escribir el cuaderno") }
        val main = File(dir, "$id.json"); val bak = File(dir, "$id.bak")
        // el respaldo solo se pisa con un archivo que se puede leer: un principal dañado no borra el último respaldo bueno
        if (main.length() > 0 && (!bak.exists() || legible(main))) main.renameTo(bak)
        if (!tmp.renameTo(main)) { main.delete(); if (!tmp.renameTo(main)) error("No se pudo guardar el cuaderno") }
        thumb?.let { b -> runCatching { val t = File(dir, "$id.png.tmp"); t.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }; t.renameTo(thumb(id)) } }
        saveIndex(list().filter { it.id != id } + meta(nb))
    }

    /** Comprobación barata de que un cuaderno guardado está entero (termina cerrando el objeto JSON). */
    private fun legible(f: File): Boolean = runCatching {
        java.io.RandomAccessFile(f, "r").use { r -> if (r.length() < 2) return false; r.seek(r.length() - 1); var c = r.read(); var back = 2L
            while ((c == 10 || c == 13 || c == 32) && back <= r.length()) { r.seek(r.length() - back); c = r.read(); back++ }; c == '}'.code }
    }.getOrDefault(false)

    private fun saveIndex(l: List<NotebookMeta>) {
        val tmp = File(dir, "index.tmp")
        java.io.FileOutputStream(tmp).use { fo -> fo.write(json.encodeToString(l).toByteArray()); fo.fd.sync() }
        if (!tmp.renameTo(indexFile)) { indexFile.delete(); tmp.renameTo(indexFile) }
    }
}
