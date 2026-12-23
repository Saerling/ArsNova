package com.arsnova.ink

import android.graphics.*
import com.arsnova.data.Page
import com.arsnova.data.Stroke
import com.arsnova.data.Template
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.atan2

/**
 * Renderizado de tinta. Los lápices de ancho variable se dibujan como un contorno relleno que arma [Nib];
 * rotulador, resaltador, neón, acuarela y cinta se trazan sobre la línea central.
 */
object Ink {
    const val PAGE_W = 1404f
    const val PAGE_H = 1872f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hlPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    // PorterDuff.MULTIPLY de Android también multiplica la opacidad: dejaba la hoja semitransparente bajo el resaltador
    // y, con la mesa oscura detrás, el amarillo se veía marrón. BlendMode.MULTIPLY (o DARKEN en Android < 10) no toca la hoja.
    private val hlDarken = PorterDuffXfermode(PorterDuff.Mode.DARKEN)
    private val hlScr = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    /** Papel oscuro bajo el trazo: el resaltador aclara en vez de multiplicar (si no, desaparece). */
    @Volatile var darkPaper = false
    fun isDark(paper: Int) = Color.red(paper) * 0.3f + Color.green(paper) * 0.59f + Color.blue(paper) * 0.11f < 110
    private val white = Paint().apply { color = Color.WHITE }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    var bgDir: java.io.File? = null
    /**
     * Fondos (páginas de PDF, imágenes) en memoria, limitados por tamaño y no por cantidad: ocho páginas de PDF a 2106 px
     * son ~200 MB y cerraban la app con cuadernos importados largos.
     */
    private val bgCache = object : android.util.LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 6).coerceIn(24L shl 20, 160L shl 20).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val dst = RectF()
    /** Suelta las imágenes de fondo guardadas en memoria (se releen del disco al volver). */
    fun soltarMemoria() = bgCache.evictAll()
    fun bg(name: String): Bitmap? = bgCache.get(name) ?: decode(name)?.also { bgCache.put(name, it) }
    /** Si no hay memoria para la imagen entera se suelta la caché y, si aún no cabe, se abre a la mitad de resolución en vez de cerrar la app. */
    private fun decode(name: String): Bitmap? { val f = java.io.File(bgDir, name).path
        return try { BitmapFactory.decodeFile(f) } catch (e: OutOfMemoryError) { bgCache.evictAll()
            try { BitmapFactory.decodeFile(f, BitmapFactory.Options().apply { inSampleSize = 2 }) } catch (e: OutOfMemoryError) { null } } }
    private val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFDCD6CB.toInt(); strokeWidth = 1.5f }

    private val grain: BitmapShader by lazy {
        val n = 96; val b = Bitmap.createBitmap(n, n, Bitmap.Config.ALPHA_8); val r = java.util.Random(7)
        // diente del papel: algunos puntos casi no toman grafito
        val px = ByteArray(n * n) { (if (r.nextInt(100) < 14) 55 + r.nextInt(80) else 170 + r.nextInt(86)).toByte() }; b.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(px))
        BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply { setLocalMatrix(Matrix().apply { setScale(1.1f, 1.1f) }) }
    }
    /** Opacidad de cada pasada del grafito: suave .58, normal .71, firme .81, a fondo .89. */
    private val pasadas = floatArrayOf(0.58f, 0.32f, 0.34f, 0.40f)
    private fun drawGrafito(c: Canvas, capas: Array<Path>, color: Int) {
        val a = color ushr 24; fill.shader = grain
        for (k in capas.indices) { if (capas[k].isEmpty) continue; fill.color = (color and 0x00FFFFFF) or ((a * pasadas[k]).toInt() shl 24); c.drawPath(capas[k], fill) }
        fill.shader = null
    }
    /** Cera: grano grueso e irregular, como un crayón sobre papel. */
    private val wax: BitmapShader by lazy {
        val n = 64; val b = Bitmap.createBitmap(n, n, Bitmap.Config.ALPHA_8); val r = java.util.Random(11)
        val px = ByteArray(n * n) { val v = r.nextInt(100); (if (v < 14) 70 + r.nextInt(60) else 185 + r.nextInt(70)).toByte() }; b.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(px))
        BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply { setLocalMatrix(Matrix().apply { setScale(1.9f, 1.9f) }) }
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private var hidOf = false
    private val tapeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.BUTT }
    var tapePatternOf = 0
    val TapeNames = listOf("Liso", "Puntos", "Cuadrícula", "Rayas", "Zigzag", "Ondas")
    private val tapeTiles = HashMap<Int, BitmapShader>()
    /** Mosaico del dibujo de la cinta (blanco translúcido sobre el color). */
    private fun tapeTile(pat: Int): BitmapShader? = if (pat <= 0) null else tapeTiles.getOrPut(pat) {
        val n = 28; val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x70FFFFFF; strokeWidth = 2.6f; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        when (pat) {
            1 -> { p.style = Paint.Style.FILL; c.drawCircle(7f, 7f, 2.8f, p); c.drawCircle(21f, 21f, 2.8f, p) }
            2 -> { p.strokeWidth = 1.8f; c.drawLine(0f, 14f, 28f, 14f, p); c.drawLine(14f, 0f, 14f, 28f, p) }
            3 -> { p.strokeWidth = 5f; p.strokeCap = Paint.Cap.SQUARE; for (k in 0..4) c.drawLine(14f * k, 0f, 14f * k - 28f, 28f, p) }
            4 -> for (y in listOf(9f, 23f)) c.drawPath(Path().apply { moveTo(-7f, y); var x = 0f; var up = true; while (x <= 35f) { lineTo(x, if (up) y - 5f else y); up = !up; x += 7f } }, p)
            else -> for (y in listOf(7f, 21f)) c.drawPath(Path().apply { moveTo(0f, y); quadTo(7f, y - 8f, 14f, y); quadTo(21f, y + 8f, 28f, y) }, p)
        }
        BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
    /** Cinta para ocultar (estudio): opaca cuando oculta, translúcida al tocarla. Recta (2 puntos) o libre (sigue el trazo). */
    private fun drawTape(c: Canvas, path: Path, width: Float, color: Int, revealed: Boolean) {
        tapeP.strokeWidth = width; tapeP.shader = null
        tapeP.color = if (revealed) (color and 0xFFFFFF) or 0x30000000 else color or 0xFF000000.toInt(); c.drawPath(path, tapeP)
        if (revealed) { tapeP.color = (color and 0xFFFFFF) or 0x66000000; tapeP.strokeWidth = 1.5f; tapeP.pathEffect = tapeDash
            tapeFill.reset(); tapeOut.strokeWidth = width; tapeOut.getFillPath(path, tapeFill); c.drawPath(tapeFill, tapeP); tapeP.pathEffect = null }
        else tapeTile(tapePatternOf)?.let { tapeP.shader = it; tapeP.color = -1; c.drawPath(path, tapeP); tapeP.shader = null }
    }
    private val tapeDash = DashPathEffect(floatArrayOf(7f, 6f), 0f)
    private val tapeFill = Path()
    private val tapeOut = Paint().apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.BUTT }
    private val core = Path()
    private val flat = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    fun styleOf(s: Stroke) = if (s.hl) 6 else s.style
    /** El patrón de la cinta se guarda en los bits altos del id (sin cambiar el formato de archivo). */
    private fun tapeStyleOf(s: Stroke) = ((s.id ushr 60) and 7).toInt()

    /** Ancho efectivo: el lápiz y el crayón inclinados pintan con el costado de la mina (más ancho). */
    fun tiltWidth(width: Float, style: Int, tilt: Float) = if ((style == 2 || style == 12) && tilt > 0f) width * (1f + 1.6f * tilt) else width
    /** …y más claro. */
    fun tiltColor(color: Int, style: Int, tilt: Float) = if ((style == 2 || style == 12) && tilt > 0f) (color and 0x00FFFFFF) or (((color ushr 24) * (1f - 0.5f * tilt)).toInt() shl 24) else color

    private val shapeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    /** Relleno de una forma cerrada: el polígono de sus puntos, bajo el contorno. */
    private fun drawFill(c: Canvas, s: Stroke, faded: Boolean) {
        if (s.fill == 0 || s.pts.size < 9) return
        val p = s.fillPath ?: Path().also { p -> p.moveTo(s.pts[0], s.pts[1]); var i = 3; while (i + 1 < s.pts.size) { p.lineTo(s.pts[i], s.pts[i + 1]); i += 3 }; p.close(); s.fillPath = p }
        shapeFill.color = if (faded) (s.fill and 0x00FFFFFF) or (((s.fill ushr 24) * 0.2f).toInt() shl 24) else s.fill; c.drawPath(p, shapeFill)
    }

    fun drawStroke(c: Canvas, s: Stroke, faded: Boolean = false) {
        val st = styleOf(s); val w = tiltWidth(s.width, st, s.tilt)
        if (st == 2 && s.capas == null) s.capas = Nib.capasGrafito(s.pts, s.pts.size, w).also { s.path = it[0] }
        val path = s.path ?: buildPath(s.pts, s.pts.size, w, st).also { s.path = it }
        drawFill(c, s, faded)
        hidOf = s.hid; tapePatternOf = if (st == 11) tapeStyleOf(s) else 0
        val base = tiltColor(s.color, st, s.tilt)
        val col = if (faded) (base and 0x00FFFFFF) or (((base ushr 24) * 0.2f).toInt() shl 24) else base
        if (st == 2) drawGrafito(c, s.capas!!, col) else draw(c, path, s.pts, s.pts.size, w, st, col)
    }

    /**
     * Trazo en curso con la parte ya definitiva guardada: cada cuadro solo se arma la cola, así un trazo largo
     * (sombrear, subrayar una página entera) cuesta lo mismo que uno corto. Técnica de "trazo húmedo / trazo seco".
     */
    class Live { internal val frozen = Path(); internal val tail = Path(); internal var node = 0; internal var rawN = 0; internal val st = IntArray(1)
        fun reset() { frozen.rewind(); node = 0; rawN = 0 } }

    fun drawLive(c: Canvas, pts: FloatArray, n: Int, width: Float, style: Int, color: Int, tapePattern: Int = 0, live: Live? = null) {
        hidOf = false; tapePatternOf = tapePattern
        if (style == 2) { if (n >= 3) drawGrafito(c, Nib.capasGrafito(pts, n, width), color); return }
        val nib = !(style == 5 || style == 6 || style in 8..11 || style == 13 || style == 15)
        if (live == null || !nib || (color ushr 24) != 255 || n < 9) { draw(c, buildPath(pts, n, width, style), pts, n, width, style, color); return }
        if (n < live.rawN) live.reset(); live.rawN = n
        val nd = Nib.nodes(pts, n, width, style, live.st); val last = nd.size / 3 - 1; val s = live.st[0] - 1
        if (s < live.node) live.reset()
        if (s - live.node >= 16) { Nib.addRange(live.frozen, nd, live.node, s, width, style); live.node = s }
        live.tail.rewind(); Nib.addRange(live.tail, nd, live.node, last, width, style)
        fill.color = color; fill.shader = if (style == 12) wax else null
        if (live.node > 0) c.drawPath(live.frozen, fill)
        c.drawPath(live.tail, fill); fill.shader = null
    }

    private fun draw(c: Canvas, path: Path, pts: FloatArray, n: Int, width: Float, style: Int, color: Int) {
        if (n < 3) return
        when (style) {
            6 -> { hlPaint.color = color; hlPaint.strokeWidth = width; if (darkPaper) hlPaint.xfermode = hlScr else if (android.os.Build.VERSION.SDK_INT >= 29) hlPaint.blendMode = BlendMode.MULTIPLY else hlPaint.xfermode = hlDarken
                c.drawPath(path, hlPaint); return }
            5 -> { flat.color = color; flat.strokeWidth = width; c.drawPath(path, flat); return }
            8 -> { glow.color = color; glow.strokeWidth = width * 1.6f; glow.maskFilter = BlurMaskFilter(width * 0.9f, BlurMaskFilter.Blur.NORMAL); c.drawPath(path, glow)
                glow.maskFilter = null; glow.strokeWidth = width * 0.7f; c.drawPath(path, glow); glow.color = 0xEEFFFFFF.toInt(); glow.strokeWidth = width * 0.28f; c.drawPath(path, glow); return }
            9 -> { val a = (color ushr 24) / 255f; glow.color = (color and 0xFFFFFF) or ((a * 90).toInt() shl 24); glow.strokeWidth = width * 1.3f
                glow.maskFilter = BlurMaskFilter(width * 0.35f, BlurMaskFilter.Blur.NORMAL); c.drawPath(path, glow); glow.strokeWidth = width * 0.8f; c.drawPath(path, glow); glow.maskFilter = null; return }
            10 -> { fill.color = color; fill.shader = null; val rnd = java.util.Random(pts[0].toLong() * 31 + n); var dist = 0f
                for (k in 1 until n / 3) { val x0 = pts[3 * k - 3]; val y0 = pts[3 * k - 2]; val x1 = pts[3 * k]; val y1 = pts[3 * k + 1]; dist += hypot(x1 - x0, y1 - y0)
                    while (dist > width * 0.8f) { dist -= width * 0.8f; c.drawCircle(x1 + (rnd.nextFloat() - .5f) * width * 0.5f, y1 + (rnd.nextFloat() - .5f) * width * 0.5f, width * (0.25f + 0.25f * pts[3 * k + 2]), fill) } }; return }
            11 -> { drawTape(c, path, width, color, hidOf); return }
            13 -> { flat.color = color; flat.strokeWidth = width; flat.pathEffect = DashPathEffect(floatArrayOf(width * 3f, width * 3f), 0f); c.drawPath(path, flat); flat.pathEffect = null; return }
            // puntos: trazos mínimos con punta redonda, cada punto del diámetro del grosor
            15 -> { flat.color = color; flat.strokeWidth = width; flat.pathEffect = DashPathEffect(floatArrayOf(0.01f, width * 2.5f), 0f); c.drawPath(path, flat); flat.pathEffect = null; return }
        }
        if (style == 2) { if (n >= 3) drawGrafito(c, Nib.capasGrafito(pts, n, width), color); return }
        fill.color = color; fill.shader = if (style == 12) wax else null
        c.drawPath(path, fill)
        fill.shader = null
    }

    fun buildPath(pts: FloatArray, n: Int, width: Float, style: Int): Path {
        val path = Path(); val cnt = n / 3
        if (cnt == 0) return path
        if (style == 5 || style == 6 || style in 8..11 || style == 13 || style == 15) {
            var px = pts[0]; var py = pts[1]; path.moveTo(px, py)
            if (cnt == 1) path.lineTo(px + 0.1f, py)
            for (i in 1 until cnt) {
                val x = pts[3 * i]; val y = pts[3 * i + 1]
                path.quadTo(px, py, (px + x) / 2, (py + y) / 2); px = x; py = y
            }
            path.lineTo(px, py); return path
        }
        return Nib.path(pts, n, width, style)
    }

    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f; pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f) }
    private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2f; color = 0x66E0533D }
    fun drawPaper(c: Canvas, p: Page) = drawPaper(c, p.template, p.bg, p.paper, p.spacing)
    /** Miniatura de un tipo de hoja: se ve de cerca (o la hoja entera en las plantillas con estructura) y con las líneas reforzadas. */
    fun paperPreview(t: Template, paper: Int, spacing: Float, w: Int, h: Int): Bitmap {
        val whole = t == Template.CORNELL || t == Template.WEEKLY || t == Template.TODO || t == Template.MUSIC || t == Template.HANDWRITING || t == Template.MARGIN
        val k = w / (if (whole) PAGE_W else 520f)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(paper); c.scale(k, k); if (!whole) c.translate(-30f, -120f)
        synchronized(this) { drawPaper(c, t, null, paper, spacing, if (whole) 3.4f else 1.6f); rule.strokeWidth = 1.5f; dash.strokeWidth = 1.5f; red.strokeWidth = 2f }
        return b
    }

    fun drawPaper(c: Canvas, t: Template, bgName: String? = null, paper: Int = -1, spacing: Float = 0f, boost: Float = 1f) {
        if (boost != 1f) { rule.strokeWidth = 1.5f * boost; dash.strokeWidth = 1.5f * boost; red.strokeWidth = 2f * boost }
        white.color = paper; c.drawRect(0f, 0f, PAGE_W, PAGE_H, white)
        val darkP = isDark(paper); darkPaper = darkP
        rule.color = if (darkP) 0x40FFFFFF else 0xFFDCD6CB.toInt(); dash.color = rule.color
        if (boost != 1f) { rule.color = if (darkP) 0x80FFFFFF.toInt() else 0xFF9E988D.toInt(); dash.color = rule.color }
        bgName?.let { bg(it) }?.let { b ->
            val s = minOf(PAGE_W / b.width, PAGE_H / b.height); val w = b.width * s; val h = b.height * s
            dst.set((PAGE_W - w) / 2, (PAGE_H - h) / 2, (PAGE_W + w) / 2, (PAGE_H + h) / 2)
            c.drawBitmap(b, null, dst, bmpPaint)
        }
        fun sp(d: Float) = if (spacing > 0) spacing else d
        fun lines(st: Float, x0: Float = 70f, y0: Float = 160f, x1: Float = PAGE_W - 70f, y1: Float = PAGE_H - 60f) { var y = y0; while (y < y1) { c.drawLine(x0, y, x1, y, rule); y += st } }
        when (t) {
            Template.BLANK -> {}
            Template.LINED, Template.LINED_N, Template.LINED_W -> lines(sp(when (t) { Template.LINED_N -> 42f; Template.LINED_W -> 74f; else -> 56f }))
            Template.GRID, Template.GRID_S, Template.GRID_L -> {
                val st = sp(when (t) { Template.GRID_S -> 36f; Template.GRID_L -> 78f; else -> 52f })
                var x = 0f; while (x <= PAGE_W) { c.drawLine(x, 0f, x, PAGE_H, rule); x += st }
                var y = 0f; while (y <= PAGE_H) { c.drawLine(0f, y, PAGE_W, y, rule); y += st }
            }
            Template.DOTS -> { val st = sp(52f); var y = st; while (y < PAGE_H) { var x = st; while (x < PAGE_W) { c.drawCircle(x, y, 2.4f * boost, rule); x += st }; y += st } }
            Template.MARGIN -> { lines(sp(56f), 0f, 160f, PAGE_W); c.drawLine(170f, 0f, 170f, PAGE_H, red) }
            Template.CORNELL -> { c.drawLine(70f, 150f, PAGE_W - 70f, 150f, rule); lines(sp(56f), 430f, 210f, PAGE_W - 70f, PAGE_H - 420f)
                c.drawLine(400f, 150f, 400f, PAGE_H - 400f, rule); c.drawLine(70f, PAGE_H - 400f, PAGE_W - 70f, PAGE_H - 400f, rule) }
            Template.TODO -> { val st = sp(70f); var y = 180f; while (y < PAGE_H - 80) { c.drawRoundRect(80f, y - 40f, 112f, y - 8f, 6f, 6f, rule.apply { style = Paint.Style.STROKE }); rule.style = Paint.Style.FILL
                c.drawLine(140f, y, PAGE_W - 70f, y, rule); y += st } }
            Template.WEEKLY -> { val names = listOf("Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo", "Notas")
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 28f; color = rule.color or 0xFF000000.toInt(); alpha = 160 }
                val bw = (PAGE_W - 140f) / 2; val bh = (PAGE_H - 200f) / 4
                for (i in 0 until 8) { val x = 70f + (i % 2) * bw; val y = 120f + (i / 2) * bh
                    rule.style = Paint.Style.STROKE; c.drawRoundRect(x + 8, y + 8, x + bw - 8, y + bh - 8, 18f, 18f, rule); rule.style = Paint.Style.FILL
                    c.drawText(names[i], x + 30f, y + 52f, tp) } }
            Template.MUSIC -> { var y = 180f; while (y < PAGE_H - 120) { for (k in 0 until 5) c.drawLine(70f, y + k * 16f, PAGE_W - 70f, y + k * 16f, rule); y += 150f } }
            Template.HANDWRITING -> { val st = sp(36f); var y = 180f; while (y < PAGE_H - 120) { c.drawLine(70f, y, PAGE_W - 70f, y, rule); c.drawLine(70f, y + st, PAGE_W - 70f, y + st, dash)
                c.drawLine(70f, y + 2 * st, PAGE_W - 70f, y + 2 * st, rule); y += 3 * st + 40f } }
            // Biblioteca de animaciones: Hexagon Pattern (Magic UI) y Graph Paper (opensourceui).
            Template.HEX -> { val r = sp(34f); val w = Math.sqrt(3.0).toFloat() * r; var fila = 0; var y = 0f; val path = android.graphics.Path(); rule.style = Paint.Style.STROKE
                while (y < PAGE_H + r) { var x = if (fila % 2 == 0) 0f else w / 2; while (x < PAGE_W + w) { path.reset(); for (i in 0..5) { val a = Math.toRadians((60 * i - 30).toDouble()); val px = x + r * Math.cos(a).toFloat(); val py = y + r * Math.sin(a).toFloat(); if (i == 0) path.moveTo(px, py) else path.lineTo(px, py) }; path.close(); c.drawPath(path, rule); x += w }; y += r * 1.5f; fila++ }
                rule.style = Paint.Style.FILL }
            // Isométrica (idea de AbelNotes): verticales y diagonales a ±30°, para dibujo técnico y estructuras en 3D
            Template.ISO -> { val st = sp(48f); val dx = st * 0.8660254f; val span = PAGE_W * 0.57735026f
                var x = 0f; while (x <= PAGE_W) { c.drawLine(x, 0f, x, PAGE_H, rule); x += dx }
                var k = -span; while (k <= PAGE_H + span) { c.drawLine(0f, k, PAGE_W, k + span, rule); c.drawLine(0f, k + span, PAGE_W, k, rule); k += st } }
            Template.MM -> { val st = sp(10f); var i = 0; var x = 0f; while (x <= PAGE_W) { c.drawLine(x, 0f, x, PAGE_H, if (i % 5 == 0) rule else dash); x += st; i++ }; i = 0; var y = 0f; while (y <= PAGE_H) { c.drawLine(0f, y, PAGE_W, y, if (i % 5 == 0) rule else dash); y += st; i++ } }
        }
        // Biblioteca de animaciones: Fine Grain (opensourceui) — grano de papel en todas las hojas.
        if (com.arsnova.fx.Fx.on("finegrain") || granoPrevia) {
            val g = Paint(); val rnd = java.util.Random(7); val oscuro = darkP
            for (n in 0 until 9000) { g.color = if (rnd.nextBoolean() == oscuro) 0x0F000000 else 0x14FFFFFF; c.drawCircle(rnd.nextFloat() * PAGE_W, rnd.nextFloat() * PAGE_H, 1.3f, g) }
        }
    }

    /** Solo para la vista previa de la biblioteca de animaciones: fuerza el grano sin tocar el ajuste. */
    @Volatile var granoPrevia = false

    /** Las brochas son compartidas: quien dibuje fuera del lienzo (miniaturas en segundo plano, exportar) pasa por aquí con el cerrojo puesto. */
    fun drawPage(c: Canvas, p: Page) = synchronized(this) { drawPaper(c, p); p.items.toList().forEach { drawItem(c, it) }; p.strokes.toList().forEach { drawStroke(c, it) } }

    private val tp = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)
    fun drawItem(c: Canvas, it: com.arsnova.data.Item) {
        if (it.kind == 1) { it.file?.let { f -> bg(f) }?.let { b -> dst.set(it.x, it.y, it.x + it.w, it.y + it.h); c.drawBitmap(b, null, dst, bmpPaint) }; return }
        if (it.kind == 2) {
            val d = synchronized(Latex) { Latex.get(it.text, it.size, it.color) }
            if (d != null) { it.w = d.intrinsicWidth.toFloat(); it.h = d.intrinsicHeight.toFloat(); c.save(); c.translate(it.x, it.y); d.setBounds(0, 0, d.intrinsicWidth, d.intrinsicHeight); synchronized(Latex) { d.draw(c) }; c.restore(); return }
        }
        tp.textSize = it.size; tp.color = it.color; tp.typeface = if (it.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        val al = when (it.align) { 1 -> android.text.Layout.Alignment.ALIGN_CENTER; 2 -> android.text.Layout.Alignment.ALIGN_OPPOSITE; else -> android.text.Layout.Alignment.ALIGN_NORMAL }
        val l = android.text.StaticLayout.Builder.obtain(it.text, 0, it.text.length, tp, it.w.toInt().coerceAtLeast(10)).setAlignment(al).build()
        it.h = l.height.toFloat(); c.save(); c.translate(it.x, it.y); l.draw(c); c.restore()
    }

    fun render(p: Page, scale: Float): Bitmap {
        val b = Bitmap.createBitmap((PAGE_W * scale).toInt(), (PAGE_H * scale).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.scale(scale, scale); drawPage(c, p); return b
    }
}
