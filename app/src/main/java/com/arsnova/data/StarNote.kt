package com.arsnova.data

import com.arsnova.ink.Ink
import kotlinx.serialization.json.*
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.zip.ZipInputStream

/**
 * Importa notas exportadas por StarNote (formato de notas de Onyx/BOOX: un .note que es un zip).
 * - note/pb/note_info (protobuf): título, orden de páginas (pageNameList) y tamaño de cada página.
 * - shape/<página>#<uuid>#<t>.zip (protobuf): un mensaje por trazo: id, color, grosor, tipo, caja…
 * - point/<página>/<…>#points: binario big-endian. Cabecera de 76 bytes, bloques de trazo (4 bytes + n × 16:
 *   x f32, y f32, inclinación u16, presión u16 (máx. 32767), tiempo u32) y al final un índice de 44 bytes por trazo
 *   (uuid ASCII 36, offset, tamaño) cuyo inicio lo da el último entero del archivo.
 * - template/json/<página>.template_json: color del papel y cuadrícula.
 * - ftsContent/pb/…: el texto que StarNote reconoció, por región, con una caja por letra. Sirve para el buscador y
 *   como borrador de muestras de texto (se revisan antes de entrenar: viene en minúscula y con errores).
 * - virtual/page/pb/…: por página, su contenido (import_pdf: archivo en resource/content/ e índice de página) y su caja.
 * - Algunas copias vienen envueltas: un zip con otro .note dentro (y userData/ con la portada); se abre el de dentro.
 * Se ignoran stash/ (historial de deshacer), los trazos con el campo 15 = 1 (borrados), tablas (406657105),
 * audio (23) y enlaces (33).
 */
object StarNote {
    class Pendiente(val texto: String, val trazos: List<FloatArray>)
    /** [pdfs]: archivos temporales (los borra quien los usa). [imagenes]: archivo → bytes, para guardarlos junto al cuaderno (los ítems de imagen ya los nombran). */
    /** Página de PDF que hay que rasterizar como fondo [bg] (archivo del cuaderno): [pagina] de [pdf], con proporción [w]×[h]. */
    class FondoPdf(val bg: String, val pdf: String, val pagina: Int, val w: Float, val h: Float)
    class Resultado(val nb: Notebook, val pendientes: List<Pendiente>, val imagenes: Map<String, ByteArray> = emptyMap(),
                    val pdfs: Map<String, java.io.File> = emptyMap(), val fondos: List<FondoPdf> = emptyList()) {
        /** Calibración de presión sacada de tu escritura real (bolígrafo): (lo, hi) como en CalibrarPresion, o null. */
        val presion: Pair<Float, Float>? get() {
            val v = nb.pages.asSequence().flatMap { it.strokes.asSequence() }.filter { it.style == 0 && !it.hl }.flatMap { s -> (2 until s.pts.size step 3).asSequence().map { s.pts[it] } }
                .filter { it > 0f }.take(400_000).toList().sorted(); if (v.size < 2000) return null
            return com.arsnova.ui.Presion.ajustar(v.subList(0, v.size * 3 / 10), v.subList(v.size * 7 / 10, v.size))
        } }

    /** Lápiz de StarNote → estilo de ArsNova (ver StyleNames): 2 bolígrafo, 47 rotulador, 46 lápiz, 15 resaltador. */
    fun estilo(tipo: Int) = when (tipo) { 47 -> 5; 46 -> 2; 15 -> 6; else -> 0 }

    fun esNote(head: ByteArray) = head.size >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()

    // ---------- protobuf mínimo (solo lo que hace falta: varint, fixed32/64 y bytes)
    class F(val n: Int, val w: Int, val v: Long = 0, val b: ByteArray? = null) { val f get() = java.lang.Float.intBitsToFloat(v.toInt()); val s get() = b?.toString(Charsets.UTF_8) ?: "" }
    fun pb(b: ByteArray): List<F> { val out = ArrayList<F>(); var i = 0
        fun vint(): Long { var r = 0L; var sh = 0; while (true) { val c = b[i++].toInt() and 0xFF; r = r or ((c and 0x7F).toLong() shl sh); sh += 7; if (c < 0x80) return r } }
        while (i < b.size) { val k = vint(); val n = (k ushr 3).toInt(); when ((k and 7).toInt()) {
            0 -> out += F(n, 0, vint())
            1 -> { out += F(n, 1, ByteBuffer.wrap(b, i, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).long); i += 8 }
            5 -> { out += F(n, 5, (ByteBuffer.wrap(b, i, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL)); i += 4 }
            2 -> { val l = vint().toInt(); out += F(n, 2, b = b.copyOfRange(i, i + l)); i += l }
            else -> error("protobuf no válido") } }
        return out }
    private fun List<F>.campo(n: Int) = firstOrNull { it.n == n }

    /** Puntos de un archivo #points: id de trazo → x,y,presión en coordenadas de StarNote. */
    fun puntos(b: ByteArray): Map<String, FloatArray> {
        val bb = ByteBuffer.wrap(b); val io = bb.getInt(b.size - 4); val out = HashMap<String, FloatArray>()
        if (io < 0 || io > b.size - 4) return out
        var k = io; while (k + 44 <= b.size - 4) { val id = String(b, k, 36, Charsets.US_ASCII); val off = bb.getInt(k + 36); val sz = bb.getInt(k + 40); k += 44
            val n = (sz - 4) / 16; if (n <= 0 || off < 0 || off + 4 + n * 16 > b.size) continue
            val p = FloatArray(n * 3); var m = 0
            for (j in 0 until n) { val o = off + 4 + j * 16; val x = bb.getFloat(o); val y = bb.getFloat(o + 4); val pr = (bb.getShort(o + 10).toInt() and 0xFFFF) / 32767f
                if (x.isFinite() && y.isFinite() && kotlin.math.abs(x) < 1e5f && kotlin.math.abs(y) < 1e5f) { p[m] = x; p[m + 1] = y; p[m + 2] = pr.coerceIn(0f, 1f); m += 3 } }
            if (m >= 3) out[id] = p.copyOf(m) }
        return out }

    private class Trazo(val id: String, val mod: Long, val color: Int, val ancho: Float, val tipo: Int, val creado: Long,
        val geo: String?, val matriz: FloatArray?, val recurso: String?, val caja: String?)

    private val IGNORADOS = setOf(23, 33, 406657105)

    /**
     * Borra las copias temporales que una importación dejó a medias (si Android cerraba la app mientras importaba,
     * el `finally` no llegaba a correr y esas copias, tan grandes como la nota, se quedaban ocupando sitio).
     * Solo toca archivos «starnote*» de la carpeta temporal: los cuadernos no viven ahí.
     */
    fun limpiarTemporales(dir: java.io.File, antesDe: Long = Long.MAX_VALUE): Long {
        var liberado = 0L
        dir.listFiles()?.filter { it.isFile && it.name.startsWith("starnote") && (it.name.endsWith(".zip") || it.name.endsWith(".note") || it.name.endsWith(".pdf")) && it.lastModified() < antesDe }
            ?.forEach { val n = it.length(); if (it.delete()) liberado += n }
        return liberado
    }

    /** Lee todas las notas de una copia (normalmente una; las envueltas pueden traer varias). */
    /**
     * Una nota suelta o una copia de seguridad completa de StarNote: varias notas en carpetas (una por id de documento)
     * y/o .note envueltos a cualquier profundidad. Se pasa a un archivo temporal para poder leerla una vez por nota.
     */
    fun leerTodas(inp: InputStream, titulo: String? = null): List<Resultado> =
        ArrayList<Resultado>().also { out -> cadaNota(inp, titulo) { out += it } }

    /**
     * Igual que [leerTodas] pero entrega las notas de una en una, para no tener en memoria toda la copia
     * (una copia trae varios PDF de decenas de MB). Devuelve cuántas notas leyó.
     */
    fun cadaNota(inp: InputStream, titulo: String? = null, usar: (Resultado) -> Unit): Int {
        val tmp = java.io.File.createTempFile("starnote", ".zip")
        val internas = ArrayList<java.io.File>()
        try {
            tmp.outputStream().use { inp.copyTo(it) }
            val docs = LinkedHashSet<String>()
            ZipInputStream(tmp.inputStream().buffered()).use { z -> while (true) { val e = z.nextEntry ?: break
                val p = e.name.split('/'); if (p.size == 4 && p[1] == "note" && p[3] == "note_info") docs += p[0] } }
            var n = 0
            if (docs.size <= 1) tmp.inputStream().buffered().use { leer(it, titulo, internas)?.let { r -> usar(r); n++ } }
            else docs.forEachIndexed { k, d -> tmp.inputStream().buffered().use { leer(it, null, internas, d, raiz = k == 0)?.let { r -> usar(r); n++ } } }
            for (f in internas) n += f.inputStream().buffered().use { cadaNota(it, titulo, usar) }
            if (n == 0) error("No es una nota de StarNote (falta note_info)")
            return n
        } finally { tmp.delete(); internas.forEach { it.delete() } }
    }

    /** Contenido de una entrada: con su tamaño exacto si el zip lo dice (readBytes crece doblando y pide el doble de memoria). */
    private fun bytes(z: ZipInputStream, e: java.util.zip.ZipEntry): ByteArray =
        if (e.size in 0..Int.MAX_VALUE.toLong()) ByteArray(e.size.toInt()).also { b -> var o = 0; while (o < b.size) { val r = z.read(b, o, b.size - o); if (r < 0) break; o += r } }
        else z.readBytes()

    fun leer(inp: InputStream, titulo: String? = null): Resultado = leer(inp, titulo, ArrayList<java.io.File>()) ?: error("No es una nota de StarNote (falta note_info)")

    /** null si la copia no trae note_info propio; entonces los .note de dentro quedan en [internas]. */
    private fun leer(inp: InputStream, titulo: String?, internas: MutableList<java.io.File>, solo: String? = null, raiz: Boolean = true): Resultado? {
        val virt = HashMap<String, List<F>>(); val pdfs = HashMap<String, java.io.File>()
        var info: ByteArray? = null; val shapes = HashMap<String, MutableList<ByteArray>>(); val pts = HashMap<String, HashMap<String, FloatArray>>()
        val plantillas = HashMap<String, String>(); var fts: ByteArray? = null; val recursos = HashMap<String, ByteArray>()
        try { ZipInputStream(inp).use { z -> while (true) { val e = z.nextEntry ?: break; if (e.isDirectory) continue
            val parts = e.name.split('/'); val rel = parts.drop(1)   // la primera carpeta es el id del documento
            if (solo != null && parts[0] != solo && !e.name.endsWith(".note", true)) continue
            when {
                e.name.endsWith(".note", true) -> { if (solo == null || parts[0] == solo || (parts.size == 1 && raiz)) internas += java.io.File.createTempFile("starnote", ".note").also { f -> f.outputStream().use { z.copyTo(it) } } }
                "stash" in parts -> {}
                rel.size == 3 && rel[0] == "note" && rel[2] == "note_info" -> info = bytes(z, e)
                rel.size == 2 && rel[0] == "shape" && rel[1].endsWith(".zip") -> { val page = rel[1].substringBefore('#')
                    ZipInputStream(ByteArrayInputStream(bytes(z, e))).use { zz -> while (zz.nextEntry != null) shapes.getOrPut(page) { mutableListOf() } += zz.readBytes() } }
                rel.size == 3 && rel[0] == "point" && rel[2].endsWith("#points") -> pts.getOrPut(rel[1]) { HashMap() }.putAll(puntos(bytes(z, e)))
                e.name.endsWith(".template_json") -> plantillas[e.name.substringAfterLast('/').removeSuffix(".template_json")] = bytes(z, e).toString(Charsets.UTF_8)
                rel.size == 3 && rel[0] == "ftsContent" -> fts = bytes(z, e)
                rel.size == 3 && rel[0] == "resource" && rel[1] == "data" -> recursos[rel[2]] = bytes(z, e)
                rel.size == 3 && rel[0] == "resource" && rel[1] == "content" && rel[2].endsWith(".pdf", true) -> pdfs[rel[2]] = java.io.File.createTempFile("starnote", ".pdf").also { f -> f.outputStream().use { z.copyTo(it) } }
                rel.size == 4 && rel[0] == "virtual" && rel[1] == "page" -> runCatching { for (m in pb(bytes(z, e))) { val d = pb(m.b ?: continue); d.campo(1)?.s?.let { virt[it] = d } } }
            } } } } catch (e: Throwable) { pdfs.values.forEach { it.delete() }; throw e }
        val ni = info?.let { pb(it).campo(1)?.b?.let(::pb) } ?: run { pdfs.values.forEach { it.delete() }; return null }
        val name = ni.campo(6)?.s?.takeIf { it.isNotBlank() } ?: titulo ?: "StarNote"
        val js = runCatching { Json.parseToJsonElement(ni.campo(12)!!.s).jsonObject }.getOrNull()
        val defW = js?.get("defaultPageRect")?.jsonObject?.get("right")?.jsonPrimitive?.floatOrNull?.takeIf { it > 1 } ?: 2100f
        val defH = js?.get("defaultPageRect")?.jsonObject?.get("bottom")?.jsonPrimitive?.floatOrNull?.takeIf { it > 1 } ?: 2970f
        val nbId = java.util.UUID.randomUUID().toString(); val fondos = ArrayList<FondoPdf>()
        fun caja(j: String?) = j?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
            ?.let { (it["right"]?.jsonPrimitive?.floatOrNull ?: 0f) - (it["left"]?.jsonPrimitive?.floatOrNull ?: 0f) to (it["bottom"]?.jsonPrimitive?.floatOrNull ?: 0f) - (it["top"]?.jsonPrimitive?.floatOrNull ?: 0f) }
            ?.takeIf { it.first > 1 && it.second > 1 }
        val orden = runCatching { Json.parseToJsonElement(ni.campo(20)!!.s).jsonObject["pageNameList"]!!.jsonArray.map { it.jsonPrimitive.content } }.getOrNull()
            ?.takeIf { it.isNotEmpty() } ?: shapes.keys.sorted()
        val textos = fts?.let { leerFts(it) } ?: emptyMap()
        val pendientes = ArrayList<Pendiente>(); val pages = ArrayList<Page>(); val imagenes = HashMap<String, ByteArray>()
        // huella: mismo documento con los mismos trazos (identificador y fecha de cambio) → ya está importado
        val huella = java.security.MessageDigest.getInstance("SHA-1"); fun marcar(s: String) = huella.update(s.toByteArray())
        marcar(name); orden.forEach { marcar(it); virt[it]?.campo(10)?.s?.let(::marcar); virt[it]?.campo(11)?.s?.let(::marcar) }
        for (pid in orden) {
            val pi = js?.get("pageInfoMap")?.jsonObject?.get(pid)?.jsonObject
            // tamaño: el de la página; si viene en 0 (pasa en páginas de PDF), la caja de virtual/page; si no, el del documento
            val vp = virt[pid]; val vc = caja(vp?.campo(6)?.s)
            val W = pi?.get("width")?.jsonPrimitive?.floatOrNull?.takeIf { it > 1 } ?: vc?.first ?: defW
            val H = pi?.get("height")?.jsonPrimitive?.floatOrNull?.takeIf { it > 1 } ?: vc?.second ?: defH
            // centrada en los dos ejes, igual que Ink dibuja el fondo (así la tinta cae justo sobre el PDF)
            val k = minOf(Ink.PAGE_W / W, Ink.PAGE_H / H); val ox = (Ink.PAGE_W - W * k) / 2; val oy = (Ink.PAGE_H - H * k) / 2
            // un trazo puede aparecer en varias versiones del archivo de trazos: gana la más reciente
            val tr = HashMap<String, Trazo>(); val borrados = HashSet<String>()
            for (b in shapes[pid].orEmpty()) for (m in pb(b)) { val d = pb(m.b ?: continue); val id = d.campo(1)?.s ?: continue
                if (d.campo(15)?.v == 1L) { tr.remove(id); borrados += id; continue }   // campo 15 = 1: trazo borrado (StarNote lo guarda igual)
                if (id in borrados) continue
                val mat = d.campo(8)?.s?.let { j -> runCatching { Json.parseToJsonElement(j).jsonObject["values"]!!.jsonArray.map { it.jsonPrimitive.float }.toFloatArray() }.getOrNull() }
                val t = Trazo(id, d.campo(3)?.v ?: 0, (d.campo(4)?.v ?: -16777216L).toInt(), d.campo(5)?.f ?: 4f, (d.campo(12)?.v ?: 2).toInt(), d.campo(2)?.v ?: 0,
                    d.campo(20)?.s, mat, d.campo(14)?.s, d.campo(7)?.s)
                if ((tr[id]?.mod ?: Long.MIN_VALUE) <= t.mod) tr[id] = t }
            for (t in tr.values.sortedBy { it.id }) marcar("${t.id}:${t.mod};")
            val pp = pts[pid].orEmpty(); val page = Page(System.nanoTime() + pages.size, Template.BLANK)
            if (vp?.campo(9)?.s == "import_pdf") { val f = vp.campo(10)?.s?.substringAfterLast('/')
                val idx = runCatching { Json.parseToJsonElement(vp.campo(11)!!.s).jsonObject["pageIndex"]!!.jsonPrimitive.int }.getOrNull()
                if (f != null && idx != null && f in pdfs) { page.bg = "$nbId-sn${pages.size}.webp"; fondos += FondoPdf(page.bg!!, f, idx, W, H) } }
            for (t in tr.values.sortedBy { it.creado }) {
                if (t.tipo in IGNORADOS) continue
                fun pagina(src: FloatArray) = FloatArray(src.size).also { p -> for (i in src.indices step 3) { p[i] = src[i] * k + ox; p[i + 1] = src[i + 1] * k + oy; p[i + 2] = src[i + 2] } }
                val nid = System.nanoTime() + page.strokes.size + page.items.size
                if (t.tipo == 19) { // imagen pegada
                    val nombre = t.recurso?.let { runCatching { Json.parseToJsonElement(it).jsonObject["relativePath"]!!.jsonPrimitive.content.trim('/') }.getOrNull() }
                    val bytes = nombre?.let { recursos[it] }; val r = t.caja?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
                    if (bytes != null && r != null) { val f = "$nbId-sn$nid-$nombre"; imagenes[f] = bytes
                        val l = r["left"]!!.jsonPrimitive.float * k + ox; val tp = r["top"]!!.jsonPrimitive.float * k + oy
                        page.items += Item(nid, 1, l, tp, (r["right"]!!.jsonPrimitive.float * k + ox) - l, r["bottom"]!!.jsonPrimitive.float * k + oy - tp, file = f) }
                    continue }
                if (t.tipo == 40 && t.geo != null) { val g = StarNoteFiguras.leer(t.geo, t.matriz) ?: continue
                    page.strokes += Stroke(nid, g.color, (g.ancho * k).coerceIn(0.6f, 60f), false, pagina(g.pts), t.creado, if (g.discontinua) 13 else 4, fill = g.relleno); continue }
                val src = pp[t.id] ?: continue
                val alpha = t.color ushr 24; val hl = t.tipo == 15 || alpha in 1..0xEF
                page.strokes += Stroke(nid, if (alpha == 0) t.color or 0xFF000000.toInt() else t.color, (t.ancho * k).coerceIn(0.6f, 60f), hl, pagina(src), t.creado, estilo(t.tipo)) }
            plantillas[pid]?.let { aplicarPlantilla(page, it, k) }
            textos[pid]?.let { regs -> page.lines = regs.map { (txt, r) -> OcrLine(txt, r[0] * k + ox, r[1] * k + oy, r[2] * k + ox, r[3] * k + oy) }; page.ocr = regs.joinToString(" ") { it.first }
                pendientes += frases(regs, page.strokes, k, ox, oy) }
            // la portada de StarNote es una imagen de plantilla sin tinta: no se trae una hoja vacía (las de PDF sí)
            if (page.strokes.isNotEmpty() || page.lines.isNotEmpty() || page.bg != null || pages.isNotEmpty()) pages += page
        }
        if (pages.isEmpty()) pages += Page(System.nanoTime(), Template.BLANK)
        val usados = fondos.mapTo(HashSet()) { it.pdf }
        pdfs.filterKeys { it !in usados }.values.forEach { it.delete() }
        val origen = "starnote:" + huella.digest().joinToString("") { "%02x".format(it) }
        return Resultado(Notebook(nbId, name, 0, Template.BLANK, System.currentTimeMillis(), pages, origen = origen), pendientes, imagenes, pdfs.filterKeys { it in usados }, fondos)
    }

    private fun aplicarPlantilla(page: Page, json: String, k: Float) = runCatching {
        val o = Json.parseToJsonElement(json).jsonObject; val pr = o["properties"]?.jsonObject
        val fill = pr?.get("fillAttr")?.jsonObject
        if (fill?.get("enableColor")?.jsonPrimitive?.booleanOrNull == true) fill["color"]?.jsonPrimitive?.intOrNull?.takeIf { it ushr 24 != 0 }?.let { page.paper = it or 0xFF000000.toInt() }
        val tipo = o["universalShapeType"]?.jsonPrimitive?.contentOrNull ?: ""; val sp = (o["spacing"] ?: pr?.get("spacing"))?.jsonPrimitive?.floatOrNull ?: 0f
        page.template = when { "grid" in tipo -> Template.GRID; "dot" in tipo -> Template.DOTS; "line" in tipo -> Template.LINED; else -> Template.BLANK }
        if (page.template != Template.BLANK && sp > 0) page.spacing = sp * k
    }

    /** Página → [(texto, caja l,t,r,b)] y, aparte, las cajas por letra para sacar renglones. */
    private class Region(val texto: String, val caja: FloatArray, val letras: List<FloatArray>)
    private val regiones = HashMap<String, List<Region>>()
    private fun leerFts(b: ByteArray): Map<String, List<Pair<String, FloatArray>>> {
        regiones.clear(); val out = HashMap<String, MutableList<Pair<String, FloatArray>>>()
        fun rect(o: JsonObject) = floatArrayOf(o["left"]!!.jsonPrimitive.float, o["top"]!!.jsonPrimitive.float, o["right"]!!.jsonPrimitive.float, o["bottom"]!!.jsonPrimitive.float)
        for (m in pb(b)) { val d = pb(m.b ?: continue); if (d.campo(4)?.s != "HANDWRITING") continue
            val page = d.campo(5)?.s ?: continue; val t = d.campo(6)?.s?.trim().orEmpty(); if (t.isEmpty()) continue
            val caja = runCatching { rect(Json.parseToJsonElement(d.campo(7)!!.s).jsonObject) }.getOrNull() ?: continue
            val letras = runCatching { Json.parseToJsonElement(d.campo(8)!!.s).jsonArray.map { rect(it.jsonObject) } }.getOrDefault(emptyList())
            out.getOrPut(page) { mutableListOf() } += t to caja
            regiones[page] = regiones[page].orEmpty() + Region(t, caja, letras) }
        return out
    }

    /** Parte cada región reconocida en renglones (con las cajas por letra) y junta los trazos de cada renglón. */
    private fun frases(regs: List<Pair<String, FloatArray>>, strokes: List<Stroke>, k: Float, ox: Float, oy: Float): List<Pendiente> {
        val out = ArrayList<Pendiente>(); val usados = HashSet<Stroke>()
        val rs = regiones.values.flatten().filter { r -> regs.any { it.first == r.texto && it.second.contentEquals(r.caja) } }
        for (r in rs) { val chars = r.texto.filter { !it.isWhitespace() }; if (r.letras.size != chars.length || chars.isEmpty()) continue
            // renglones: una letra empieza renglón nuevo si queda mucho más abajo o vuelve muy a la izquierda
            val lineas = ArrayList<Pair<StringBuilder, FloatArray>>(); var li = 0
            for (c in r.texto) { if (c.isWhitespace()) { lineas.lastOrNull()?.first?.append(' '); continue }
                val b = r.letras[li++]; val h = (b[3] - b[1]).coerceAtLeast(8f); val cur = lineas.lastOrNull()?.second
                if (cur == null || (b[1] + b[3]) / 2 > cur[3] + 0.2f * h || b[0] < cur[0] - 2 * h && (b[1] + b[3]) / 2 > (cur[1] + cur[3]) / 2) lineas += StringBuilder().append(c) to b.copyOf()
                else { lineas.last().first.append(c); cur[0] = minOf(cur[0], b[0]); cur[1] = minOf(cur[1], b[1]); cur[2] = maxOf(cur[2], b[2]); cur[3] = maxOf(cur[3], b[3]) } }
            for ((sb, c) in lineas) { val txt = sb.toString().trim(); if (txt.count { it.isLetter() } < 3) continue
                val h = c[3] - c[1]; val l = c[0] * k + ox - 0.15f * h * k; val t = c[1] * k + oy - 0.2f * h * k; val rr = c[2] * k + ox + 0.15f * h * k; val bb = c[3] * k + oy + 0.2f * h * k
                val ink = strokes.filter { s -> !s.hl && s !in usados && s.bounds.let { b -> b.centerX() in l..rr && b.centerY() in t..bb && b.height() < 3f * h * k } }
                if (ink.isEmpty()) continue; usados += ink
                out += Pendiente(txt, Muestras.xy(ink)) } }
        return out
    }
}
