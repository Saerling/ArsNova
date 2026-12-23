package com.arsnova.ink

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.input.motionprediction.MotionEventPredictor
import com.arsnova.data.Page
import com.arsnova.data.Item
import com.arsnova.data.Stroke
import com.arsnova.data.Tool
import kotlin.math.hypot

/** Lienzo de tinta: caché en bitmap, entrada con puntos históricos, rechazo de palma, zoom/paneo. */
@SuppressLint("ViewConstructor")
class InkView(context: Context) : View(context) {
    /** Todas las páginas en un rollo vertical continuo. */
    var pages: List<Page> = emptyList()
        set(v) { if (field === v) return; field = v; page = v.firstOrNull(); pageOy = 0f; sel.clear(); selIt.clear(); curN = 0; mode = Mode.NONE
            fitted = false; hadFit = false; undoStack.clear(); redoStack.clear(); dropCache(); invalidate(); notifyState() }
    var page: Page? = null; private set
    private var pageOy = 0f
    var onPage: (Int) -> Unit = {}
    var onNeedPage: () -> Unit = {}
    private var reported = -1; private var hadFit = false
    var tool = Tool.PEN
        set(v) { if (field == v) return; if (v != Tool.LASSO) clearSelection(); field = v; invalidate() }
    var color = 0xFF1D1B18.toInt()
    var penWidth = 5f
    var hlWidth = 28f
    var eraserRadius = 16f
    var stylusOnly = false
    var penStyle = 0
    var stabilize = 0f
    var shapesOn = true
    var eraserPixel = false
    /** Tachar con el bolígrafo o la pluma (ida y vuelta sobre lo escrito) lo borra, como en Notability y Goodnotes. */
    var scribbleErase = true
    /** Cuánto cambia el grosor con la presión: 0 nada, 0,5 como antes, 1 el doble. */
    var pressSens = 0.5f
    var tapeWidth = 40f
    var tapePattern = 0
    /** Cinta: 0 recta (de extremo a extremo), 1 libre (sigue el trazo), 2 rectángulo (se arrastra de esquina a esquina). */
    var tapeMode = 0
    private val tapeFree get() = tapeMode == 1
    /** Cinta recta solo horizontal o vertical. */
    var tapeAxis = false
    private var rectH = 2f
    /** Borrador: 0 todo, 1 solo resaltador, 2 solo cinta. */
    var eraseOnly = 0
    var onErased: () -> Unit = {}
    var laserDot = false; var laserMs = 700f; var laserWidth = 8f
    /** Lazo rectangular y qué puede seleccionar: 1 escritura, 2 resaltador, 4 cinta, 8 imágenes y texto. */
    var lassoRect = false; var lassoMask = 15
    private var lx0 = 0f; private var ly0 = 0f
    /** Forma que se dibuja arrastrando con el lápiz: 0 ninguna, 1 línea, 2 flecha, 3 rectángulo, 4 elipse, 5 triángulo, 6 rombo. */
    var shape = 0
    /** Relleno de las formas cerradas que se dibujan con la herramienta de formas (0 = solo contorno). */
    var shapeFill = 0
    /** Regla: las rectas se ajustan a múltiplos de 15° y los rectángulos/elipses casi regulares a cuadrado/círculo. */
    var shapeSnap = true
    private val live = Ink.Live()
    /** Ventana de zoom (escribir en grande abajo) y regla en pantalla. */
    val zoomBox = ZoomBox()
    val ruler = Ruler()
    private var boxPage: Page? = null
    private var inBox = false   // el gesto actual empezó dentro del panel de zoom
    private var rulerSide = 0   // el trazo actual va pegado a este borde de la regla
    private var grabX = 0f; private var grabY = 0f
    private var lastSX = 0f
    private var zbBmp: Bitmap? = null; private var zbValid = false; private var zbPage = 0L; private var zbAt = FloatArray(3)
    private val advanceBox = Runnable { zoomBox.advance(); invalidate() }
    /** Aumento con el que se está escribiendo: el de la hoja o el del panel de zoom. */
    private val inkScale get() = if (inBox) zoomBox.scale else scale
    /** Espacio de abajo que ocupa la barra, para que el panel de zoom quede encima. */
    var zoomInsetBottom = 0f
        set(v) { if (field == v) return; field = v; if (zoomBox.on) { layoutPanel(); invalidate() } }

    fun setZoomWindow(on: Boolean) {
        if (zoomBox.on == on) return
        zoomBox.on = on; inBox = false; removeCallbacks(advanceBox)
        if (on) { layoutPanel(); placeZoomBox() } else { zbBmp?.recycle(); zbBmp = null; zbValid = false; clamp(); updateMatrix() }
        invalidate()
    }
    fun zoomWindowBack() { removeCallbacks(advanceBox); zoomBox.back(); invalidate() }
    fun zoomWindowNext() { removeCallbacks(advanceBox); zoomBox.advance(); invalidate() }
    fun zoomWindowNewLine() { removeCallbacks(advanceBox); zoomBox.newLine(); invalidate() }
    /** [factor] menor que 1 = más aumento. */
    fun zoomWindowResize(factor: Float) { zoomBox.resize(zoomBox.w * factor); invalidate() }

    fun setRulerOn(on: Boolean) {
        if (ruler.on == on) return
        ruler.on = on
        if (on) { ruler.cx = width / 2f; ruler.cy = height * 0.42f; ruler.length = maxOf(width, height) * 1.1f; ruler.width = dp(64f); ruler.angle = 0f }
        invalidate()
    }

    private fun layoutPanel() {
        if (width == 0 || height == 0) return
        zoomBox.px = dp(10f); zoomBox.pw = width - dp(20f); zoomBox.ph = height * 0.28f; zoomBox.py = height - zoomInsetBottom - zoomBox.ph
        zoomBox.h = zoomBox.w * zoomBox.ph / zoomBox.pw; zoomBox.clamp()
    }

    /** Pone la zona donde quedó lo último escrito (o arriba de lo que se ve), a 2,5 veces el tamaño de la hoja. */
    private fun placeZoomBox() {
        val p = page ?: return; boxPage = p
        zoomBox.resize(zoomBox.pw / (scale * 2.5f))
        val last = p.strokes.lastOrNull { !it.hl && it.style != 11 }
        val y = last?.let { it.bounds.centerY() - zoomBox.h / 2 } ?: maxOf(toPage(0f, topInset + dp(16f))[1], 40f)
        zoomBox.moveTo(ZoomBox.INICIO, y)
    }

    /** Punto de la hoja [p] en la pantalla. */
    private fun screenOf(p: Page, x: Float, y: Float) = floatArrayOf(x * scale + tx, (y + top(pages.indexOf(p))) * scale + ty)
    private var tiltSum = 0f; private var tiltN = 0
    private fun curTilt() = if ((curStyle == 2 || curStyle == 12) && tiltN > 0) (Math.round(tiltSum / tiltN * 20f) / 20f) else 0f
    /** Resaltador con regla: cada trazo es una recta de donde se apoya a donde se suelta. */
    var hlStraight = false
    private var shaping = false
    private val laser = ArrayList<FloatArray>()   // x, y, instante (ms desde laserT0), 1 = empieza trazo
    private var laserT0 = 0L
    private fun laserNow(): Float { val t = android.os.SystemClock.uptimeMillis(); if (laser.isEmpty()) laserT0 = t; return (t - laserT0).toFloat() }
    private val laserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val pieces = ArrayList<Stroke>()
    var replayTime = -1L
        set(v) { if (field != v) { field = v; cacheDirty = true; invalidate() } }
    var tapMode = false
    var onStrokeTap: (Stroke) -> Unit = {}
    private var snapClosed = false
    private var shapeLocked = false; private var tdx = 0f; private var tdy = 0f
    var desk = DESK
        set(v) { if (field != v) { field = v; cacheDirty = true; invalidate() } }
    var onChange: () -> Unit = {}
    var onState: (Boolean, Boolean, Boolean) -> Unit = { _, _, _ -> }
    var onInking: (Boolean) -> Unit = {}
    /** Doble toque / botón del lápiz: abre la rueda en (x, y) de la vista. */
    var onWheel: (Float, Float) -> Unit = { _, _ -> }
    /** Modo aprender: recibe el código de botón del lápiz. Devuelve true si lo consumió. */
    var onStylusButton: (Int) -> Boolean = { false }
    var lastPenX = -1f; private set
    var lastPenY = -1f; private set
    var hoverX = -1f; private set
    var hoverY = -1f; private set
    /** Predicción de trazo (menos latencia). Se crea al primer toque; si el dispositivo no la soporta, se escribe sin ella. */
    private val predictor by lazy { runCatching { MotionEventPredictor.newInstance(this) }.getOrNull() }
    /** Toque con dos dedos = deshacer, con tres = rehacer. */
    var tapGestures = true
    private var lastStylus = -10_000L; private var navTravel = 0f; private var maxPointers = 1
    private var rawX = 0f; private var rawY = 0f; private var rawP = 0f
    private var fingerP = 0.5f; private var ptT = 0L; private var ptX = 0f; private var ptY = 0f
    private var animating = false
    private var predN = 0

    /**
     * Capa de baja latencia (Jetpack Ink, androidx.ink): pinta el trazo en curso en el front buffer, pegado al lápiz.
     * Solo dibuja la tinta "húmeda": al soltar, el trazo se guarda y se pinta con el motor propio, y la capa lo retira.
     * Si el trazo se convierte en figura, pasa a borrador o se cancela, la capa se descarta y sigue el motor propio.
     */
    var wet: androidx.ink.authoring.InProgressStrokesView? = null
        set(v) { if (field === v) return; dropWet(); field?.clearFinishedStrokesListeners(); field = v
            v?.addFinishedStrokesListener(object : androidx.ink.authoring.InProgressStrokesFinishedListener {
                override fun onStrokesFinished(strokes: Map<androidx.ink.authoring.InProgressStrokeId, androidx.ink.strokes.Stroke>) {
                    // se retira dos cuadros después, cuando el trazo seco ya está pintado debajo: sin parpadeo
                    val ids = strokes.keys.toSet(); postOnAnimation { postOnAnimation { runCatching { v.removeFinishedStrokes(ids) } } } } }) }
    private var wetId: androidx.ink.authoring.InProgressStrokeId? = null
    /** Estilos que la capa sabe imitar: bolígrafo y pluma (con presión), monolínea y rotulador (grosor fijo). */
    private fun wetOk() = wet != null && isStylus && mode == Mode.DRAW && !inBox && rulerSide == 0 && !curHl && !snapped && !shaping && stabilize < 0.5f && kotlin.math.abs(pressSens - 0.5f) < 0.15f && curStyle in WET_STYLES
    private fun wetBrush(): androidx.ink.brush.Brush {
        val fam = if (curStyle == 4 || curStyle == 5) androidx.ink.brush.StockBrushes.marker() else androidx.ink.brush.StockBrushes.pressurePen()
        return androidx.ink.brush.Brush.createWithColorIntArgb(fam, color, (penWidth * scale).coerceAtLeast(1f), 0.1f)
    }
    private fun dropWet() { val id = wetId ?: return; wetId = null; runCatching { wet?.cancelStroke(id) }; invalidate() }

    private sealed class Op {
        var pg: Page? = null
        class Add(val s: Stroke) : Op()
        class Remove(val items: List<Pair<Int, Stroke>>, val its: List<Pair<Int, Item>> = emptyList()) : Op()
        class Move(val s: List<Stroke>, val its: List<Item>, val dx: Float, val dy: Float) : Op()
        class AddItem(val it: Item) : Op()
        class EditText(val it: Item, val old: String, val new: String) : Op()
        class Scale(val s: List<Stroke>, val its: List<Item>, val ox: Float, val oy: Float, val f: Float) : Op()
        class Paste(val s: List<Stroke>, val its: List<Item>) : Op()
        class Rotate(val s: List<Stroke>, val its: List<Item>, val cx: Float, val cy: Float, val deg: Float) : Op()
        class Replace(val removed: List<Pair<Int, Stroke>>, val added: List<Stroke>) : Op()
        class Recolor(val s: List<Stroke>, val old: IntArray, val new: IntArray) : Op()
        class Group(val s: List<Stroke>, val old: LongArray, val new: LongArray) : Op()
        class Order(val before: List<Stroke>, val after: List<Stroke>, val itsBefore: List<Item>, val itsAfter: List<Item>) : Op()
    }
    private val undoStack = ArrayDeque<Op>(); private val redoStack = ArrayDeque<Op>()
    private fun undos() = undoStack
    private fun redos() = redoStack

    private val matrix = Matrix(); private val inv = Matrix(); private val cacheMatrix = Matrix(); private val tmp = Matrix()
    private var scale = 1f; private var tx = 0f; private var ty = 0f; private var fitted = false
    private class PC(val bmp: Bitmap, val res: Float) { var valid = false }
    private val pcache = HashMap<Long, PC>()
    /** Escribir true invalida las páginas cacheadas (se re-renderizan solo las visibles). */
    private var cacheDirty: Boolean
        get() = false
        set(v) { if (v) { for (pc in pcache.values) pc.valid = false; vpValid = false; zbValid = false } }
    private fun dropCache() { pcache.values.forEach { it.bmp.recycle() }; pcache.clear(); vp?.recycle(); vp = null; vpValid = false }
    /** Con mucho zoom las páginas cacheadas se verían borrosas: lo visible se dibuja directo a resolución de pantalla. */
    private var vp: Bitmap? = null; private var vpValid = false; private var vpScale = 0f; private var vpTx = 0f; private var vpTy = 0f
    private val maxRes = 2400f / Ink.PAGE_W
    private fun vpOk() = vpValid && vp != null && vpScale == scale && vpTx == tx && vpTy == ty
    private val vis = RectF()
    private val scroller = android.widget.OverScroller(context)
    private var vt: android.view.VelocityTracker? = null
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x14000000 }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF3478F6.toInt(); strokeWidth = 2f; pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f) }
    private val hoverPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private val livePaint = Paint(Paint.ANTI_ALIAS_FLAG); private val liveFill = Path()
    private val cursor = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x88000000.toInt(); strokeWidth = 2f }

    private enum class Mode { NONE, DRAW, ERASE, LASSO, MOVE_SEL, NAV, TAP, LASER, RULER, TURN, BOX }
    private var mode = Mode.NONE
    private var pid = -1; private var isStylus = false

    private var cur = FloatArray(1536); private var curN = 0; private var curHl = false; private var curStyle = 0
    private var snapped = false; private var sx0 = 0f; private var sy0 = 0f; private var sigX = 0f; private var sigY = 0f
    private val erased = ArrayList<Pair<Int, Stroke>>()
    private var ex = -1f; private var ey = -1f
    private var lex = 0f; private var ley = 0f
    private val lasso = Path()
    private val sel = ArrayList<Stroke>(); private val selIt = ArrayList<Item>(); private val selBounds = RectF()
    private var resizing = false; private var selF = 1f
    private var rotating = false; private var selA = 0f; private var rotA0 = 0f
    private var navLock = false
    private val euroX = OneEuro(4f, 0.012f); private val euroY = OneEuro(4f, 0.012f); private var euroT = 0L
    var onTextEdit: (Item, Boolean) -> Unit = { _, _ -> }
    private var selDx = 0f; private var selDy = 0f; private var lastX = 0f; private var lastY = 0f
    private var lfx = 0f; private var lfy = 0f; private var lspan = 0f
    private val pt = FloatArray(2)

    private val snap = Runnable {
        if (shapesOn && mode == Mode.DRAW && curN >= 18) {
            var fit = Shapes.fit(cur, curN)
            // con un modelo de figuras entrenado: si está seguro de que no es una figura (una letra, un garabato), no se endereza
            if (fit != null && fit.kind != Shapes.NONE) Router.figures(context)?.let { m ->
                val xy = FloatArray(curN / 3 * 2) { i -> cur[(i / 2) * 3 + (i % 2)] }
                m.classify(xy, intArrayOf(0))?.let { p -> if (p.best == Router.FIGURAS.lastIndex && p.p[p.best] > 0.7f) fit = Shapes.Fit(Shapes.NONE, FloatArray(0), false) } }
            // no se parece a ninguna figura (letra, garabato): se deja como está y se puede seguir escribiendo
            if (fit != null && fit.kind == Shapes.NONE) return@Runnable
            dropWet(); snapped = true; sx0 = cur[0]; sy0 = cur[1]; predN = 0; snapClosed = fit?.closed == true
            if (fit != null) { val sh = fit.pts
                var avg = 0f; var i = 2; while (i < curN) { avg += cur[i]; i += 3 }; avg /= (curN / 3)
                curN = 0; var j = 0; while (j < sh.size) { add(sh[j], sh[j + 1], avg); j += 2 }; shapeLocked = true
            } else line(cur[curN - 3], cur[curN - 2])
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); invalidate()
        }
    }

    // ---------- API ----------
    fun canUndo() = page != null && undos().isNotEmpty()
    fun undo() { val op = undos().removeLastOrNull() ?: return; val d = dirtyOf(op); revert(op); redos().addLast(op); after(op, d) }
    fun redo() { val op = redos().removeLastOrNull() ?: return; val d = dirtyOf(op); apply(op); undos().addLast(op); after(op, d) }

    /** Zona de la página que cambia al aplicar o revertir [op] (null = hay que repintar todo). */
    private fun dirtyOf(op: Op): RectF? {
        val r = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        when (op) {
            is Op.Add -> r.union(op.s.bounds)
            is Op.Remove -> { if (op.its.isNotEmpty()) return null; op.items.forEach { r.union(it.second.bounds) } }
            is Op.Replace -> { op.removed.forEach { r.union(it.second.bounds) }; op.added.forEach { r.union(it.bounds) } }
            is Op.Recolor -> op.s.forEach { r.union(it.bounds) }
            is Op.Move -> { if (op.its.isNotEmpty()) return null; op.s.forEach { r.union(it.bounds) }
                val a = RectF(r); a.offset(op.dx, op.dy); val b = RectF(r); b.offset(-op.dx, -op.dy); r.union(a); r.union(b) }
            else -> return null
        }
        return if (r.left > r.right) null else r
    }

    /** Copia la selección un poco desplazada y deja seleccionada la copia. */
    fun duplicateSelection() {
        val p = page ?: return; if (!hasSelection()) return
        val ns = sel.mapIndexed { i, s -> s.copy(System.nanoTime() + i, s.pts.copyOf()).also { it.offset(36f, 36f) } }
        val ni = selIt.mapIndexed { i, t -> Item(System.nanoTime() + 1000 + i, t.kind, t.x + 36f, t.y + 36f, t.w, t.h, t.text, t.file, t.size, t.color, t.align, t.bold) }
        regroup(ns)
        val op = Op.Paste(ns, ni); apply(op); push(op)
        sel.clear(); selIt.clear(); sel += ns; selIt += ni; selBounds.offset(36f, 36f)
        cacheDirty = true; invalidate(); notifyState(); onChange()
    }
    /** Cuaderno abierto: las imágenes que se pegan desde otro cuaderno se copian con su nombre. */
    var nbId = ""
    fun canPaste() = clipS.isNotEmpty() || clipI.isNotEmpty()
    /** Copia la selección al portapapeles de tinta (sirve entre hojas y entre cuadernos). */
    fun copySelection() {
        if (!hasSelection()) return
        clipS.clear(); clipI.clear()
        sel.forEach { clipS += it.copy(it.id, it.pts.copyOf()) }
        selIt.forEach { clipI += clonar(it, it.id, it.file) }
    }
    fun cutSelection() { if (!hasSelection()) return; copySelection(); deleteSelection() }
    private fun clonar(t: Item, id: Long, file: String?) = Item(id, t.kind, t.x, t.y, t.w, t.h, t.text, file, t.size, t.color, t.align, t.bold)
    /** Pega en el centro de lo que se ve y lo deja seleccionado para acomodarlo. */
    fun pasteClipboard() {
        if (!canPaste() || pages.isEmpty()) return
        activateAt(height / 2f); val p = page ?: return; clearSelection()
        val box = RectF(); clipS.forEach { box.union(it.bounds) }; clipI.forEach { box.union(it.bounds()) }
        val centro = toPage(width / 2f, height / 2f)
        var dx = centro[0] - box.centerX(); var dy = centro[1] - box.centerY()
        dx = dx.coerceIn(-box.left, maxOf(-box.left, Ink.PAGE_W - box.right)); dy = dy.coerceIn(-box.top, maxOf(-box.top, Ink.PAGE_H - box.bottom))
        if (kotlin.math.abs(dx) < 24f && kotlin.math.abs(dy) < 24f) { dx += 36f; dy += 36f }
        val ns = clipS.mapIndexed { i, s -> s.copy(System.nanoTime() + i, s.pts.copyOf()).also { it.offset(dx, dy) } }
        val ni = clipI.mapIndexedNotNull { i, t ->
            var file = t.file
            val dir = Ink.bgDir
            if (file != null && dir != null && nbId.isNotEmpty() && !file.startsWith("$nbId-")) {
                val nuevo = "$nbId-img${System.currentTimeMillis()}$i.${file.substringAfterLast('.', "jpg")}"
                if (runCatching { java.io.File(dir, file!!).copyTo(java.io.File(dir, nuevo)) }.isFailure) return@mapIndexedNotNull null
                file = nuevo
            }
            clonar(t, System.nanoTime() + 1000 + i, file).also { it.offset(dx, dy) }
        }
        if (ns.isEmpty() && ni.isEmpty()) return
        regroup(ns)
        val op = Op.Paste(ns, ni); apply(op); push(op)
        sel += ns; selIt += ni; selBounds.setEmpty(); ns.forEach { selBounds.union(it.bounds) }; ni.forEach { selBounds.union(it.bounds()) }
        cacheDirty = true; invalidate(); notifyState(); onChange()
    }
    fun hasSelection() = sel.isNotEmpty() || selIt.isNotEmpty()
    private fun regroup(copias: List<Stroke>) {
        var n = System.nanoTime(); val nuevo = HashMap<Long, Long>()
        copias.forEach { if (it.grupo != 0L) it.grupo = nuevo.getOrPut(it.grupo) { n++ } }
    }
    fun selectionGrouped() = sel.size > 1 && sel[0].grupo != 0L && sel.all { it.grupo == sel[0].grupo }
    /** Agrupa la tinta seleccionada, o la suelta si ya era un solo grupo (se puede deshacer). */
    fun toggleGroup() {
        if (page == null || sel.size < 2) return
        val g = if (selectionGrouped()) 0L else System.nanoTime()
        val op = Op.Group(ArrayList(sel), LongArray(sel.size) { sel[it].grupo }, LongArray(sel.size) { g }); apply(op); push(op); onChange()
    }
    /** Pone lo seleccionado encima de todo (o debajo), sin cambiar el orden entre lo que se mueve. */
    fun reorderSelection(front: Boolean) {
        val p = page ?: return; if (!hasSelection()) return
        val s = sel.toHashSet(); val i = selIt.toHashSet()
        fun <T> mover(l: List<T>, m: Set<T>): List<T> { val (a, b) = l.partition { it in m }; return if (front) b + a else a + b }
        val op = Op.Order(ArrayList(p.strokes), mover(p.strokes, s), ArrayList(p.items), mover(p.items, i))
        apply(op); push(op); cacheDirty = true; invalidate(); onChange()
    }
    /** Si se tocó un trazo de un grupo, entra el grupo entero. */
    private fun expandGroups(p: Page) {
        val g = sel.mapNotNullTo(HashSet()) { s -> s.grupo.takeIf { it != 0L } }
        if (g.isEmpty()) return
        val ya = sel.toHashSet()
        p.strokes.forEach { if (it.grupo in g && it !in ya) { sel += it; selBounds.union(it.bounds) } }
    }

    fun deleteSelection() {
        val p = page ?: return; if (!hasSelection()) return
        val items = ArrayList<Pair<Int, Stroke>>(); val its = ArrayList<Pair<Int, Item>>()
        for (s in sel) { val i = p.strokes.indexOf(s); if (i >= 0) { p.strokes.removeAt(i); items += i to s } }
        for (s in selIt) { val i = p.items.indexOf(s); if (i >= 0) { p.items.removeAt(i); its += i to s } }
        push(Op.Remove(items, its)); after()
    }

    fun recolorSelection(c: Int) {
        if (sel.isEmpty()) return
        val old = IntArray(sel.size) { sel[it].color }
        val new = IntArray(sel.size) { if (sel[it].hl) hlColor(c) else c }
        val op = Op.Recolor(ArrayList(sel), old, new); apply(op); push(op); invalidate(); onChange()
    }

    fun selectedStrokes(): List<Stroke> = ArrayList(sel)

    /** Sustituye los trazos seleccionados por un cuadro de texto (deshacible en dos pasos). */
    fun replaceSelectionWithText(text: String) {
        val p = page ?: return; if (sel.isEmpty() || text.isBlank()) return
        val b = RectF(selBounds); deleteSelection()
        val it = Item(System.nanoTime(), 0, b.left, b.top, b.width().coerceAtLeast(240f), text = text, size = (b.height() / text.lines().size * 0.7f).coerceIn(24f, 90f), color = color)
        p.items.add(it); push(Op.AddItem(it)); cacheDirty = true; invalidate(); onChange()
    }

    fun commitText(it: Item, text: String, isNew: Boolean) {
        val p = page ?: return
        when {
            isNew && text.isNotBlank() -> { it.text = text; p.items.add(it); push(Op.AddItem(it)) }
            !isNew && text.isBlank() -> { val i = p.items.indexOf(it); if (i >= 0) { p.items.removeAt(i); push(Op.Remove(emptyList(), listOf(i to it))) } }
            !isNew && text != it.text -> { val op = Op.EditText(it, it.text, text); apply(op); push(op) }
            else -> return
        }
        cacheDirty = true; invalidate(); onChange()
    }

    /** Sustituye la tinta seleccionada por una fórmula LaTeX del mismo tamaño y color. */
    fun replaceSelectionWithFormula(tex: String): Item? {
        val p = page ?: return null; if (sel.isEmpty() || tex.isBlank()) return null
        val b = RectF(selBounds); val col = sel[0].color or 0xFF000000.toInt(); deleteSelection()
        val it = Item(System.nanoTime(), 2, b.left, b.top, b.width(), text = tex, size = (b.height() * 0.45f).coerceIn(28f, 96f), color = col)
        p.items.add(it); push(Op.AddItem(it)); cacheDirty = true; invalidate(); onChange(); return it
    }

    /** Imagen PNG de la tinta seleccionada (para reconocerla). */
    fun selectionPng(): ByteArray? {
        val p = page ?: return null; if (sel.isEmpty()) return null
        val b = RectF(selBounds); b.inset(-24f, -24f); val k = (1000f / maxOf(b.width(), b.height())).coerceIn(0.5f, 3f)
        val bmp = Bitmap.createBitmap((b.width() * k).toInt().coerceAtLeast(8), (b.height() * k).toInt().coerceAtLeast(8), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); c.drawColor(p.paper); c.scale(k, k); c.translate(-b.left, -b.top); Ink.darkPaper = Ink.isDark(p.paper); sel.forEach { Ink.drawStroke(c, it) }
        val o = java.io.ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.PNG, 100, o); bmp.recycle(); return o.toByteArray()
    }

    /** Elemento nuevo (texto o fórmula) colocado en el centro de lo que se ve. */
    fun centerItem(kind: Int, size: Float, color: Int): Item {
        activateAt(height / 2f); val c = toPage(width / 2f, height / 2f)
        return Item(System.nanoTime(), kind, (c[0] - 160f).coerceIn(40f, Ink.PAGE_W - 360f), c[1] - 40f, 320f, size = size, color = color)
    }

    // ---- buscador: cajas resaltadas sobre la hoja
    class Mark(val page: Page, val r: RectF)
    var marks: List<Mark> = emptyList()
        set(v) { field = v; invalidate() }
    var markSel = -1
        set(v) { field = v; invalidate() }
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    /** Lleva una zona de una página al centro de la pantalla. */
    fun showRect(p: Page, r: RectF) {
        val i = pages.indexOf(p); if (i < 0) return
        val fromX = tx; val fromY = ty; val toX = width / 2f - r.centerX() * scale; val toY = height / 2f - (top(i) + r.centerY()) * scale
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply { duration = 340; interpolator = android.view.animation.DecelerateInterpolator(2f)
            addUpdateListener { val f = it.animatedValue as Float; tx = fromX + (toX - fromX) * f; ty = fromY + (toY - fromY) * f; animating = it.animatedFraction < 1f; clamp(); updateMatrix(); invalidate() }; start() }
    }

    /** Mantener la punta quieta ~medio segundo: ese trazo se vuelve borrador hasta levantar el lápiz. */
    var holdErase = true
    private var downSX = 0f; private var downSY = 0f
    private val holdToErase = Runnable {
        if (holdErase && mode == Mode.DRAW && isStylus && !snapped && curStyle != 11 && page != null) {
            dropWet(); removeCallbacks(snap); curN = 0; predN = 0; mode = Mode.ERASE; erased.clear(); pieces.clear(); ex = downSX; ey = downSY
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); val q = toPage(ex, ey); lex = q[0]; ley = q[1]; eraseAt(q[0], q[1]); invalidate()
        }
    }

    // ---- zoom: porcentaje respecto al ancho ajustado, zooms guardados y bloqueo
    private var fitScale = 1f; private var zoomSent = -1
    var onZoom: (Int) -> Unit = {}
    var zoomLock = false
    private fun notifyZoom() { val z = Math.round(scale / fitScale * 100f); if (z != zoomSent) { zoomSent = z; post { onZoom(z) } } }
    fun zoomTo(pct: Int) {
        val from = scale; val to = (fitScale * pct / 100f).coerceIn(0.2f, 8f); val cx = width / 2f; val cy = height / 2f
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply { duration = 320; interpolator = android.view.animation.DecelerateInterpolator(2f)
            addUpdateListener { val ns = from + (to - from) * (it.animatedValue as Float); val f = ns / scale
                tx = cx - (cx - tx) * f; ty = cy - (cy - ty) * f; scale = ns; animating = it.animatedFraction < 1f; clamp(); updateMatrix(); invalidate(); notifyZoom() }; start() }
    }

    /** Curva de presión del lápiz: <1 más sensible (suave), >1 hay que apretar más (firme). */
    var pressCurve = 1f
    /** Calibración personal: la presión que tú haces suave/fuerte se estira a todo el rango (ver CalibrarPresion). */
    var pLo = 0f; var pHi = 1f
    var topInset = 0f
    fun addSticker(e: String) {
        activateAt(height / 2f); val p = page ?: return; val c = toPage(width / 2f, height / 2f)
        val it = Item(System.nanoTime(), 0, c[0] - 90f, c[1] - 90f, 220f, text = e, size = 150f)
        p.items.add(it); push(Op.AddItem(it)); cacheDirty = true; invalidate(); onChange()
    }

    fun addImage(file: String, bw: Int, bh: Int) {
        activateAt(height / 2f); val p = page ?: return
        val c = toPage(width / 2f, height / 2f); val w = minOf(700f, Ink.PAGE_W * 0.6f); val h = w * bh / bw
        val it = Item(System.nanoTime(), 1, c[0] - w / 2, c[1] - h / 2, w, h, file = file)
        p.items.add(it); push(Op.AddItem(it)); cacheDirty = true; invalidate(); onChange()
    }

    fun fit() { fitted = false; cacheDirty = true; invalidate() }
    fun refresh() { cacheDirty = true; invalidate() }

    private fun hlColor(c: Int) = (c and 0x00FFFFFF) or 0x66000000

    // ---------- ops ----------
    private fun apply(op: Op) {
        val p = op.pg ?: page!!
        when (op) {
            is Op.Add -> p.strokes.add(op.s)
            is Op.Remove -> { op.items.forEach { p.strokes.remove(it.second) }; op.its.forEach { p.items.remove(it.second) } }
            is Op.Move -> { op.s.forEach { it.offset(op.dx, op.dy) }; op.its.forEach { it.offset(op.dx, op.dy) } }
            is Op.AddItem -> p.items.add(op.it)
            is Op.Replace -> { op.removed.forEach { p.strokes.remove(it.second) }; p.strokes.addAll(op.added) }
            is Op.EditText -> op.it.text = op.new
            is Op.Scale -> { op.s.forEach { it.scale(op.ox, op.oy, op.f) }; op.its.forEach { it.scale(op.ox, op.oy, op.f) } }
            is Op.Paste -> { p.strokes.addAll(op.s); p.items.addAll(op.its) }
            is Op.Rotate -> { op.s.forEach { it.rotate(op.cx, op.cy, op.deg) }; op.its.forEach { it.rotate(op.cx, op.cy, op.deg) } }
            is Op.Recolor -> op.s.forEachIndexed { i, s -> s.color = op.new[i] }
            is Op.Group -> op.s.forEachIndexed { i, s -> s.grupo = op.new[i] }
            is Op.Order -> { p.strokes.clear(); p.strokes.addAll(op.after); p.items.clear(); p.items.addAll(op.itsAfter) }
        }
    }
    private fun revert(op: Op) {
        val p = op.pg ?: page!!
        when (op) {
            is Op.Add -> p.strokes.remove(op.s)
            is Op.Remove -> { op.items.asReversed().forEach { (i, s) -> p.strokes.add(i.coerceAtMost(p.strokes.size), s) }
                op.its.asReversed().forEach { (i, s) -> p.items.add(i.coerceAtMost(p.items.size), s) } }
            is Op.Move -> { op.s.forEach { it.offset(-op.dx, -op.dy) }; op.its.forEach { it.offset(-op.dx, -op.dy) } }
            is Op.AddItem -> p.items.remove(op.it)
            is Op.Replace -> { p.strokes.removeAll(op.added.toSet()); op.removed.asReversed().forEach { (i, s) -> p.strokes.add(i.coerceAtMost(p.strokes.size), s) } }
            is Op.EditText -> op.it.text = op.old
            is Op.Scale -> { op.s.forEach { it.scale(op.ox, op.oy, 1f / op.f) }; op.its.forEach { it.scale(op.ox, op.oy, 1f / op.f) } }
            is Op.Paste -> { p.strokes.removeAll(op.s.toSet()); p.items.removeAll(op.its.toSet()) }
            is Op.Rotate -> { op.s.forEach { it.rotate(op.cx, op.cy, -op.deg) }; op.its.forEach { it.rotate(op.cx, op.cy, -op.deg) } }
            is Op.Recolor -> op.s.forEachIndexed { i, s -> s.color = op.old[i] }
            is Op.Group -> op.s.forEachIndexed { i, s -> s.grupo = op.old[i] }
            is Op.Order -> { p.strokes.clear(); p.strokes.addAll(op.before); p.items.clear(); p.items.addAll(op.itsBefore) }
        }
    }
    private fun push(op: Op) { zbValid = false; if (op.pg == null) op.pg = page; val u = undos(); u.addLast(op); if (u.size > 300) u.removeFirst(); redos().clear(); notifyState() }
    private fun after(op: Op? = null, dirty: RectF? = null) {
        val hadSel = hasSelection(); sel.clear(); selIt.clear()
        val pg = op?.pg
        if (!hadSel && dirty != null && pg != null) repaint(pg, dirty) else cacheDirty = true
        invalidate(); notifyState(); onChange()
    }
    private fun notifyState() { if (page != null) onState(undos().isNotEmpty(), redos().isNotEmpty(), hasSelection()) }
    private fun clearSelection() { if (hasSelection()) { sel.clear(); selIt.clear(); cacheDirty = true; invalidate(); notifyState() } }

    // ---------- transform ----------
    private fun updateMatrix() { matrix.setScale(scale, scale); matrix.postTranslate(tx, ty); matrix.invert(inv) }
    private val gap = 44f
    private fun top(i: Int) = i * (Ink.PAGE_H + gap)
    private fun contentH() = (pages.size * (Ink.PAGE_H + gap) - gap).coerceAtLeast(Ink.PAGE_H)
    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun doFit() {
        val m = dp(16f); val cy = if (hadFit) (height / 2f - ty) / scale else -1f
        scale = ((width - 2 * m) / Ink.PAGE_W).coerceAtMost((height * 1.6f) / Ink.PAGE_H).coerceAtLeast(0.1f)
        tx = (width - Ink.PAGE_W * scale) / 2; ty = if (cy >= 0) height / 2f - cy * scale else m + topInset
        fitScale = scale; clamp(); updateMatrix(); fitted = true; hadFit = true; notifyZoom()
    }
    private fun clamp() {
        val m = dp(16f); val w = Ink.PAGE_W * scale
        tx = if (w <= width) (width - w) / 2 else tx.coerceIn(width - w - m, m)
        val maxTy = topInset + m; val panelExtra = if (zoomBox.on) zoomBox.ph + zoomInsetBottom else 0f
        val minTy = (height - contentH() * scale - dp(130f) - panelExtra).coerceAtMost(maxTy)
        ty = ty.coerceIn(minTy, maxTy)
    }
    private fun toPage(x: Float, y: Float): FloatArray {
        if (inBox) { pt[0] = zoomBox.pageX(x); pt[1] = zoomBox.pageY(y); return pt }
        pt[0] = x; pt[1] = y; inv.mapPoints(pt); pt[1] -= pageOy; return pt }
    /** Activa la página bajo un punto de pantalla. */
    private fun activateAt(sy: Float) {
        if (pages.isEmpty()) return
        pt[0] = 0f; pt[1] = sy; inv.mapPoints(pt)
        val i = if (inBox) pages.indexOf(boxPage).let { if (it < 0) pages.indexOf(page).coerceAtLeast(0) else it } else (pt[1] / (Ink.PAGE_H + gap)).toInt().coerceIn(0, pages.size - 1)
        if (pages[i] !== page) { clearSelection(); page = pages[i]; pageOy = top(i); notifyState() }
    }
    fun pagesChanged() {
        if (page !in pages) { clearSelection(); page = pages.firstOrNull() }
        pageOy = top(pages.indexOf(page).coerceAtLeast(0)); clamp(); updateMatrix(); invalidate()
    }
    fun scrollToPage(i: Int) {
        val target = topInset + dp(16f) - top(i) * scale; val from = ty
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply { duration = 380; interpolator = android.view.animation.DecelerateInterpolator(2f)
            addUpdateListener { ty = from + (target - from) * (it.animatedValue as Float); animating = it.animatedFraction < 1f; clamp(); updateMatrix(); invalidate() }; start() }
    }
    override fun computeScroll() {
        if (scroller.computeScrollOffset()) { tx = scroller.currX.toFloat(); ty = scroller.currY.toFloat(); clamp(); updateMatrix(); postInvalidateOnAnimation() }
    }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { fitted = false; if (zoomBox.on) layoutPanel() }
    private fun targetRes() = (scale.coerceIn(0.4f, maxRes) * 8).toInt() / 8f
    private fun pageBitmap(p: Page, res: Float): Bitmap {
        var pc = pcache[p.id]
        if (pc == null || (res > 0 && pc.res != res)) {
            val r = if (res > 0) res else (pc?.res ?: targetRes())
            pc?.bmp?.recycle(); pcache.remove(p.id)
            pc = newBitmap(r); pcache[p.id] = pc
        }
        if (!pc.valid) { val cc = Canvas(pc.bmp); cc.scale(pc.res, pc.res); paintPage(cc, p, null); pc.valid = true }
        return pc.bmp
    }

    /** Bitmap de página; si no hay memoria se sueltan las cachés y se baja la resolución en vez de cerrar la app. */
    private fun newBitmap(res: Float): PC {
        var r = res
        while (true) {
            try { return PC(Bitmap.createBitmap((Ink.PAGE_W * r).toInt().coerceAtLeast(8), (Ink.PAGE_H * r).toInt().coerceAtLeast(8), Bitmap.Config.ARGB_8888), r) }
            catch (e: OutOfMemoryError) { dropCache(); if (r <= 0.2f) throw e; r = (r * 0.6f).coerceAtLeast(0.2f) }
        }
    }

    /** Papel, elementos y trazos de [p] (salvo lo seleccionado). Con [only] se saltan los trazos que no la tocan. */
    private fun paintPage(cc: Canvas, p: Page, only: RectF?) = synchronized(Ink) {
        val on = p === page
        Ink.drawPaper(cc, p)
        for (it in p.items) if (!on || it !in selIt) Ink.drawItem(cc, it)
        val selSet = if (on && sel.isNotEmpty()) sel.toHashSet() else emptySet()
        for (s in p.strokes) if (s !in selSet && (only == null || RectF.intersects(only, s.bounds))) Ink.drawStroke(cc, s, replayTime >= 0 && s.t > replayTime)
    }

    /** Repinta solo una zona de la página en las cachés (borrar, deshacer…): no se redibuja toda la hoja. */
    private fun repaint(p: Page, dirty: RectF) {
        val r = RectF(dirty); r.inset(-3f, -3f); zbValid = false
        pcache[p.id]?.takeIf { it.valid }?.let { pc -> val cc = Canvas(pc.bmp); cc.scale(pc.res, pc.res); cc.clipRect(r); paintPage(cc, p, r) }
        val i = pages.indexOf(p)
        if (vpOk() && i >= 0) { val cc = Canvas(vp!!); cc.concat(matrix); cc.translate(0f, top(i)); cc.clipRect(0f, 0f, Ink.PAGE_W, Ink.PAGE_H); cc.clipRect(r); paintPage(cc, p, r) }
        else vpValid = false
        invalidate()
    }

    private fun drawViewport(c: Canvas, first: Int, last: Int): Boolean {
        var b = vp
        if (b == null || b.width != width || b.height != height) { b?.recycle(); vp = null; vpValid = false
            b = try { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) } catch (e: OutOfMemoryError) { return false }; vp = b }
        if (!vpOk()) {
            val cc = Canvas(b); cc.drawColor(desk)
            for (i in first..last) {
                cc.save(); cc.concat(matrix); cc.translate(0f, top(i)); pageShadow(cc)
                cc.clipRect(0f, 0f, Ink.PAGE_W, Ink.PAGE_H)
                vis.set(0f, 0f, width.toFloat(), height.toFloat()); inv.mapRect(vis); vis.offset(0f, -top(i))
                paintPage(cc, pages[i], vis); cc.restore()
            }
            vpValid = true; vpScale = scale; vpTx = tx; vpTy = ty
        }
        c.drawBitmap(b, 0f, 0f, null); return true
    }
    private fun pageShadow(c: Canvas) {
        c.drawRoundRect(-3f, 3f, Ink.PAGE_W + 3f, Ink.PAGE_H + 9f, 10f, 10f, shadow)
        c.drawRoundRect(-1f, 1f, Ink.PAGE_W + 1f, Ink.PAGE_H + 4f, 6f, 6f, shadow)
    }

    // ---------- draw ----------
    override fun onDraw(c: Canvas) {
        if (!Fluidez.on) { synchronized(Ink) { drawAll(c) }; return }
        val t0 = System.nanoTime(); synchronized(Ink) { drawAll(c) }; val m = modoFluidez()
        Fluidez.pintado((System.nanoTime() - t0) / 1e6f, m)
        if (lastInput > 0) { Fluidez.latencia((android.os.SystemClock.uptimeMillis() - lastInput).toFloat(), m); lastInput = 0 }
    }
    private var lastInput = 0L
    private fun modoFluidez() = when { animating -> "zoom/animación"; mode == Mode.DRAW && wetId != null -> "escribir (baja latencia)"; mode == Mode.DRAW -> "escribir"; mode == Mode.NAV -> "mover/zoom"; mode == Mode.NONE -> "quieto"; else -> mode.name.lowercase() }
    private var frameL: Any? = null
    override fun onAttachedToWindow() { super.onAttachedToWindow()
        Fluidez.hz = display?.refreshRate ?: 60f
        Fluidez.contexto = { "páginas ${pages.size} · trazos en la hoja ${page?.strokes?.size ?: 0} · zoom ${"%.1f".format(scale)}× · baja latencia ${if (wet != null) "sí" else "no"}" }
        if (!Fluidez.on) return
        var c = context; while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
        val w = (c as? android.app.Activity)?.window ?: return
        val l = android.view.Window.OnFrameMetricsAvailableListener { _, fm, _ -> Fluidez.cuadro(fm.getMetric(android.view.FrameMetrics.TOTAL_DURATION) / 1e6f, modoFluidez()) }
        runCatching { w.addOnFrameMetricsAvailableListener(l, android.os.Handler(android.os.Looper.getMainLooper())); frameL = l to w }
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow()
        @Suppress("UNCHECKED_CAST") (frameL as? Pair<android.view.Window.OnFrameMetricsAvailableListener, android.view.Window>)?.let { (l, w) -> runCatching { w.removeOnFrameMetricsAvailableListener(l) } }; frameL = null }

    /** Embellece la tinta seleccionada (deshacible): ver [Embellecer]. */
    fun beautifySelection(e: Embellecer.Estilo): Boolean {
        val p = page ?: return false; val src = sel.filter { !it.hl && it.style != 11 && it.fill == 0 }; if (src.isEmpty()) return false
        val out = Embellecer.aplicar(src.map { it.pts }, e)
        val added = src.mapIndexed { i, s -> s.copy(System.nanoTime() + i, out[i]) }
        val op = Op.Replace(src.map { p.strokes.indexOf(it) to it }, added); apply(op); push(op)
        sel.removeAll(src.toSet()); sel += added
        selBounds.setEmpty(); sel.forEach { selBounds.union(it.bounds) }; selIt.forEach { selBounds.union(it.bounds()) }
        cacheDirty = true; invalidate(); notifyState(); onChange(); return true
    }

    private fun drawAll(c: Canvas) {
        if (pages.isEmpty() || width == 0 || height == 0) return
        if (!fitted) doFit()
        c.drawColor(desk)
        val settled = mode != Mode.NAV && scroller.isFinished && !animating
        val res = if (settled) targetRes() else -1f
        val step = (Ink.PAGE_H + gap) * scale
        val first = (-ty / step).toInt().coerceIn(0, pages.size - 1); val last = ((height - ty) / step).toInt().coerceIn(first, pages.size - 1)
        if (settled && scale > maxRes * 1.12f && drawViewport(c, first, last)) {}
        else for (i in first..last) {
            val b = pageBitmap(pages[i], res)
            c.save(); c.concat(matrix); c.translate(0f, top(i)); pageShadow(c)
            c.scale(Ink.PAGE_W / b.width, Ink.PAGE_H / b.height); c.drawBitmap(b, 0f, 0f, bmpPaint); c.restore()
        }
        marks.forEachIndexed { k, m -> val i = pages.indexOf(m.page)
            if (i in first..last) { c.save(); c.concat(matrix); c.translate(0f, top(i))
                markPaint.style = Paint.Style.FILL; markPaint.color = if (k == markSel) 0x70FFB300 else 0x45FFD54F; c.drawRoundRect(m.r, 8f, 8f, markPaint)
                if (k == markSel) { markPaint.style = Paint.Style.STROKE; markPaint.strokeWidth = dp(2f) / scale; markPaint.color = 0xFFFF9800.toInt(); c.drawRoundRect(m.r, 8f, 8f, markPaint) }
                c.restore() } }
        Ink.darkPaper = Ink.isDark(page?.paper ?: -1)
        // a mucha resolución cada página cacheada pesa ~30 MB: solo se guardan las visibles
        val pad = if (targetRes() > 1.2f) 0 else 1
        if (pcache.size > last - first + 1 + 2 * pad) { val keep = (maxOf(0, first - pad)..minOf(pages.size - 1, last + pad)).map { pages[it].id }.toHashSet()
            pcache.keys.filter { it !in keep }.forEach { pcache.remove(it)?.bmp?.recycle() } }
        val center = ((height / 2f - ty) / step).toInt().coerceIn(0, pages.size - 1)
        if (center != reported) { reported = center; post { onPage(center) } }
        c.save(); c.concat(matrix); c.translate(0f, pageOy)
        if (hasSelection()) {
            c.save(); if (rotating) c.rotate(selA, selBounds.centerX(), selBounds.centerY()) else if (resizing) c.scale(selF, selF, selBounds.left, selBounds.top) else c.translate(selDx, selDy)
            selIt.forEach { Ink.drawItem(c, it) }; sel.forEach { Ink.drawStroke(c, it) }
            val k = if (resizing) selF else 1f
            dash.strokeWidth = 2f / scale / k; c.drawRect(selBounds, dash)
            knob.style = Paint.Style.FILL; knob.color = Color.WHITE; c.drawCircle(selBounds.right, selBounds.bottom, dp(7f) / scale / k, knob)
            knob.style = Paint.Style.STROKE; knob.color = dash.color; knob.strokeWidth = dp(2f) / scale / k; c.drawCircle(selBounds.right, selBounds.bottom, dp(7f) / scale / k, knob)
            // tirador de giro, sobre el borde superior
            val ry = selBounds.top - dp(34f) / scale / k
            c.drawLine(selBounds.centerX(), selBounds.top, selBounds.centerX(), ry, knob)
            knob.style = Paint.Style.FILL; knob.color = Color.WHITE; c.drawCircle(selBounds.centerX(), ry, dp(8f) / scale / k, knob)
            knob.style = Paint.Style.STROKE; knob.color = dash.color; c.drawCircle(selBounds.centerX(), ry, dp(8f) / scale / k, knob)
            c.restore()
        }
        if (mode == Mode.DRAW && curN > 0 && wetId == null) { val tl = curTilt()
            if (shaping && shapeFill != 0 && shape >= 3 && curN >= 9) { livePaint.color = shapeFill; liveFill.rewind(); liveFill.moveTo(cur[0], cur[1]); var i = 3; while (i < curN) { liveFill.lineTo(cur[i], cur[i + 1]); i += 3 }; liveFill.close(); c.drawPath(liveFill, livePaint) }
            Ink.drawLive(c, cur, curN + predN, if (curHl) hlWidth else if (curStyle == 11) (if (tapeMode == 2) rectH else tapeWidth) else Ink.tiltWidth(penWidth, curStyle, tl), curStyle,
                if (curHl) hlColor(color) else Ink.tiltColor(color, curStyle, tl), tapePattern, if (snapped || shaping || tl > 0f) null else live) }
        if (mode == Mode.LASSO) { dash.strokeWidth = 2f / scale; c.drawPath(lasso, dash) }
        c.restore()
        if (zoomBox.on) drawZoomBox(c)
        if (ruler.on) drawRuler(c)
        if (laser.isNotEmpty()) {
            val now = (android.os.SystemClock.uptimeMillis() - laserT0).toFloat()
            laser.removeAll { now - it[2] > laserMs && !(laserDot && mode == Mode.LASER) }
            for (k in 1 until laser.size) { val a0 = laser[k - 1]; val a1 = laser[k]; if (a1[3] == 1f) continue
                if (laserDot) continue; val f = (1f - (now - a1[2]) / laserMs).coerceIn(0f, 1f)
                laserPaint.color = (color and 0x00FFFFFF) or ((90 * f).toInt() shl 24); laserPaint.strokeWidth = dp(laserWidth * 1.25f); c.drawLine(a0[0], a0[1], a1[0], a1[1], laserPaint)
                laserPaint.color = (0x00FFFFFF) or ((230 * f).toInt() shl 24); laserPaint.strokeWidth = dp(laserWidth * 0.375f); c.drawLine(a0[0], a0[1], a1[0], a1[1], laserPaint) }
            if (laserDot) laser.lastOrNull()?.let { a -> val f = if (mode == Mode.LASER) 1f else (1f - (now - a[2]) / laserMs).coerceIn(0f, 1f)
                laserPaint.style = Paint.Style.FILL; laserPaint.color = (color and 0x00FFFFFF) or ((110 * f).toInt() shl 24); c.drawCircle(a[0], a[1], dp(laserWidth * 1.3f), laserPaint)
                laserPaint.color = (color and 0x00FFFFFF) or ((255 * f).toInt() shl 24); c.drawCircle(a[0], a[1], dp(laserWidth * 0.7f), laserPaint)
                laserPaint.color = 0x00FFFFFF or ((235 * f).toInt() shl 24); c.drawCircle(a[0], a[1], dp(laserWidth * 0.32f), laserPaint); laserPaint.style = Paint.Style.STROKE }
            postInvalidateOnAnimation()
        }
        if (mode == Mode.ERASE && ex >= 0) c.drawCircle(ex, ey, eraserRadius, cursor)
        if (mode == Mode.NONE && hoverX >= 0) when (tool) {
            Tool.ERASER -> c.drawCircle(hoverX, hoverY, eraserRadius, cursor)
            Tool.PEN, Tool.HIGHLIGHTER -> {
                hoverPaint.color = if (tool == Tool.HIGHLIGHTER) hlColor(color) else (color and 0x00FFFFFF) or 0x99000000.toInt()
                c.drawCircle(hoverX, hoverY, ((if (tool == Tool.HIGHLIGHTER) hlWidth else penWidth) * (if (zoomBox.inPanel(hoverX, hoverY)) zoomBox.scale else scale) / 2).coerceAtLeast(2.5f), hoverPaint)
            }
            else -> {}
        }
    }

    // ---------- ventana de zoom y regla ----------
    private val boxLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF3478F6.toInt() }
    private val boxFill = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun drawZoomBox(c: Canvas) {
        if (boxPage !in pages) { boxPage = page; zbValid = false }
        val p = boxPage ?: return; val z = zoomBox
        if (z.pw <= 1f) { layoutPanel(); if (z.pw <= 1f) return }
        // la zona sobre la hoja, con la esquina para arrastrarla
        c.save(); c.concat(matrix); c.translate(0f, top(pages.indexOf(p)))
        boxLine.strokeWidth = dp(1.5f) / scale; c.drawRect(z.left, z.top, z.right, z.bottom, boxLine)
        boxFill.color = boxLine.color; c.drawCircle(z.left, z.top, dp(8f) / scale, boxFill); c.restore()
        val bw = z.pw.toInt().coerceAtLeast(1); val bh = z.ph.toInt().coerceAtLeast(1)
        var b = zbBmp
        if (b == null || b.width != bw || b.height != bh) { b?.recycle(); zbValid = false
            b = try { Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888) } catch (e: OutOfMemoryError) { return }; zbBmp = b }
        if (!zbValid || zbPage != p.id || zbAt[0] != z.left || zbAt[1] != z.top || zbAt[2] != z.w) {
            val cc = Canvas(b); cc.drawColor(desk); cc.scale(z.scale, z.scale); cc.translate(-z.left, -z.top)
            cc.clipRect(0f, 0f, Ink.PAGE_W, Ink.PAGE_H)
            paintPage(cc, p, RectF(z.left, z.top, z.right, z.bottom))
            zbValid = true; zbPage = p.id; zbAt[0] = z.left; zbAt[1] = z.top; zbAt[2] = z.w
        }
        boxFill.color = 0x33000000; c.drawRoundRect(z.px - dp(3f), z.py - dp(3f), z.px + z.pw + dp(3f), z.py + z.ph + dp(5f), dp(6f), dp(6f), boxFill)
        c.drawBitmap(b, z.px, z.py, null)
        if (inBox && mode == Mode.DRAW && curN > 0) {
            c.save(); c.clipRect(z.px, z.py, z.px + z.pw, z.py + z.ph); c.translate(z.px, z.py); c.scale(z.scale, z.scale); c.translate(-z.left, -z.top)
            val tl = curTilt()
            Ink.drawLive(c, cur, curN + predN, if (curHl) hlWidth else Ink.tiltWidth(penWidth, curStyle, tl), curStyle, if (curHl) hlColor(color) else Ink.tiltColor(color, curStyle, tl))
            c.restore()
        }
        // a partir de esta raya, al levantar el lápiz la zona avanza sola
        boxFill.color = 0x223478F6; val bx = z.px + z.pw * ZoomBox.BORDE; c.drawRect(bx, z.py, bx + dp(1f), z.py + z.ph, boxFill)
        boxLine.strokeWidth = dp(1.5f); c.drawRect(z.px, z.py, z.px + z.pw, z.py + z.ph, boxLine)
    }

    private val rulerText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = 0xFF2C2C2E.toInt() }

    private fun drawRuler(c: Canvas) {
        val r = ruler; val half = r.length / 2; val h = r.width / 2
        c.save(); c.translate(r.cx, r.cy); c.rotate(r.angle)
        boxFill.color = 0x66D9D6CF; c.drawRect(-half, -h, half, h, boxFill)
        boxFill.color = 0xAA55524C.toInt(); c.drawRect(-half, -h, half, -h + dp(1f), boxFill); c.drawRect(-half, h - dp(1f), half, h, boxFill)
        // marcas en milímetros de la hoja (la hoja mide 21 cm de ancho)
        val mm = Ink.PAGE_W / 210f * scale; val every = if (mm < dp(3f)) 5 else 1
        rulerText.textSize = dp(10f)
        var i = 0
        while (i * mm <= r.length) {
            val x = -half + i * mm
            val len = if (i % 10 == 0) dp(11f) else if (i % 5 == 0) dp(8f) else dp(5f)
            c.drawRect(x, -h, x + 1f, -h + len, boxFill); c.drawRect(x, h - len, x + 1f, h, boxFill)
            if (i % 10 == 0 && i > 0) c.drawText("${i / 10}", x, -h + dp(22f), rulerText)
            i += every
        }
        val hx = r.length * 0.3f
        boxFill.color = Color.WHITE; c.drawCircle(hx, 0f, dp(12f), boxFill)
        boxLine.strokeWidth = dp(1.5f); c.drawCircle(hx, 0f, dp(12f), boxLine); c.drawCircle(hx, 0f, dp(5f), boxLine)
        rulerText.textSize = dp(13f)
        c.drawText("${(((-r.angle) % 180f + 180f) % 180f).toInt()}°", 0f, dp(5f), rulerText)
        c.restore()
    }

    // ---------- input ----------
    private fun stylusAt(e: MotionEvent, i: Int) = e.getToolType(i).let { it == MotionEvent.TOOL_TYPE_STYLUS || it == MotionEvent.TOOL_TYPE_ERASER }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        page ?: return false
        predictor?.record(e); if (Fluidez.on && e.actionMasked == MotionEvent.ACTION_MOVE) lastInput = e.eventTime
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { scroller.forceFinished(true); vt?.recycle(); vt = android.view.VelocityTracker.obtain() }
        vt?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val penNear = hoverX >= 0f || e.eventTime - lastStylus < 600
                requestUnbufferedDispatch(e); hoverX = -1f
                parent?.requestDisallowInterceptTouchEvent(true)
                isStylus = stylusAt(e, 0); maxPointers = 1; navTravel = 0f
                // un apoyo muy grande (canto de la mano) es la palma aunque el lápiz esté lejos
                val palma = !isStylus && e.getTouchMajor(0) > dp(34f)
                navLock = (penNear || palma) && !isStylus   // la mano apoyada mientras escribes: hace falta un segundo dedo para mover la hoja
                if (isStylus) lastStylus = e.eventTime
                // con el lápiz cerca (o recién usado) un dedo es casi seguro la palma: navega, no dibuja
                val escribe = isStylus || (!stylusOnly && !palma && e.eventTime - lastStylus > 1200)
                inBox = zoomBox.inPanel(e.x, e.y)
                if (inBox) { removeCallbacks(advanceBox)
                    // en el panel solo se escribe o se borra; la palma apoyada no mueve la hoja
                    if (escribe && (tool == Tool.PEN || tool == Tool.HIGHLIGHTER || tool == Tool.ERASER)) begin(e, 0) else mode = Mode.NONE
                }
                else if (!palma && grabTool(e)) invalidate()
                else if (escribe) begin(e, 0) else { mode = Mode.NAV; navReset(e, -1) }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex; maxPointers = maxOf(maxPointers, e.pointerCount)
                when {
                    // llega el lápiz con la mano ya apoyada: el lápiz siempre manda
                    stylusAt(e, i) -> if (!(isStylus && mode != Mode.NAV && mode != Mode.NONE)) {
                        if (mode == Mode.NAV) endNav(false) else cancelDraw()
                        isStylus = true; lastStylus = e.eventTime; inBox = zoomBox.inPanel(e.getX(i), e.getY(i)); begin(e, i) }
                    mode == Mode.NAV -> navReset(e, -1)
                    !isStylus -> { cancelDraw(); mode = Mode.NAV; navReset(e, -1) }
                }
            }
            MotionEvent.ACTION_MOVE -> when (mode) {
                Mode.NAV -> navMove(e)
                Mode.RULER -> { ruler.cx = e.x - grabX; ruler.cy = e.y - grabY; invalidate() }
                Mode.TURN -> { ruler.turnTo(e.x, e.y); invalidate() }
                Mode.BOX -> boxPage?.let { p -> val s = screenOf(p, 0f, 0f); zoomBox.moveTo((e.x - s[0]) / scale - grabX, (e.y - s[1]) / scale - grabY); invalidate() }
                else -> moveDraw(e)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (mode == Mode.NAV) navReset(e, e.actionIndex)
                // el sistema avisa (FLAG_CANCELED) cuando decide que ese contacto era la palma: lo dibujado con él se descarta
                else if (e.getPointerId(e.actionIndex) == pid) { if (e.flags and FLAG_CANCELED != 0) cancelDraw() else endDraw(e); mode = Mode.NONE; inBox = false; rulerSide = 0 }
            }
            MotionEvent.ACTION_UP -> {
                if (mode == Mode.NAV) {
                    val tap = tapGestures && navTravel < dp(6f) && e.eventTime - e.downTime < 280 && e.eventTime - lastStylus > 600
                    endNav(!tap)
                    if (tap && maxPointers == 2 && canUndo()) { undo(); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                    else if (tap && maxPointers == 3 && redos().isNotEmpty()) { redo(); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                } else if (mode != Mode.NONE) { if (e.flags and FLAG_CANCELED != 0) cancelDraw() else endDraw(e) }
                mode = Mode.NONE; inBox = false; rulerSide = 0; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { if (mode == Mode.NAV) endNav(false) else cancelDraw(); mode = Mode.NONE; inBox = false; rulerSide = 0 }
        }
        return true
    }

    /** ¿El gesto agarra la regla (cuerpo o tirador) o la esquina de la zona de zoom? */
    private fun grabTool(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        if (ruler.on) {
            val (hx, hy) = ruler.handle()
            if (hypot(x - hx, y - hy) < dp(24f)) { mode = Mode.TURN; pid = e.getPointerId(0); return true }
            if (ruler.onBody(x, y, dp(18f))) { mode = Mode.RULER; pid = e.getPointerId(0); grabX = x - ruler.cx; grabY = y - ruler.cy; return true }
        }
        val p = boxPage
        if (zoomBox.on && p != null && p in pages) {
            val s = screenOf(p, zoomBox.left, zoomBox.top)
            if (hypot(x - s[0], y - s[1]) < dp(26f)) { mode = Mode.BOX; pid = e.getPointerId(0); grabX = (x - s[0]) / scale; grabY = (y - s[1]) / scale; return true }
        }
        return false
    }

    private fun begin(e: MotionEvent, i: Int) {
        pid = e.getPointerId(i); scroller.forceFinished(true); activateAt(e.getY(i))
        if (isStylus) { lastPenX = e.getX(i); lastPenY = e.getY(i) }
        fingerP = 0.5f; ptT = e.eventTime; ptX = e.getX(i); ptY = e.getY(i)
        val eraserBtn = e.getToolType(i) == MotionEvent.TOOL_TYPE_ERASER || (e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
        val t = if (eraserBtn) Tool.ERASER else tool
        var sx = e.getX(i); var sy = e.getY(i)
        rulerSide = if (ruler.on && !inBox && (t == Tool.PEN || t == Tool.HIGHLIGHTER)) ruler.edgeAt(sx, sy, dp(18f)) else 0
        if (rulerSide != 0) { val r = ruler.project(sx, sy, rulerSide, rulerGap(t == Tool.HIGHLIGHTER)); sx = r.first; sy = r.second }
        lastSX = sx
        val q = toPage(sx, sy); val x = q[0]; val y = q[1]
        if (tapMode) { mode = Mode.TAP; tdx = sx; tdy = sy; lastX = x; lastY = y; return }
        when (t) {
            Tool.PEN, Tool.HIGHLIGHTER -> {
                clearSelection(); mode = Mode.DRAW; curHl = t == Tool.HIGHLIGHTER; curStyle = if (curHl) 6 else penStyle; curN = 0; snapped = false; shapeLocked = false
                live.reset(); tiltSum = 0f; tiltN = 0; snapClosed = false; predN = 0
                shaping = (shape > 0 && !curHl) || (curHl && hlStraight); if (shaping) { snapped = true; sx0 = x; sy0 = y }
                euroX.reset(); euroY.reset(); euroX.filter(x, 0.004f); euroY.filter(y, 0.004f); euroT = e.eventTime
                rawX = x; rawY = y; rawP = pressure(e.getPressure(i)); add(x, y, rawP); sigX = sx; sigY = sy; if (rulerSide == 0) postSnap(); onInking(true)
                downSX = sx; downSY = sy; removeCallbacks(holdToErase); if (isStylus && holdErase && !eraserBtn) postDelayed(holdToErase, 480)
                if (wetOk()) wetId = runCatching { wet!!.startStroke(e, pid, wetBrush()) }.getOrNull()
            }
            Tool.ERASER -> { mode = Mode.ERASE; erased.clear(); pieces.clear(); ex = sx; ey = sy; lex = x; ley = y; eraseAt(x, y); onInking(true) }
            Tool.TAPE -> { val hitT = tapeAt(x, y)
                if (hitT != null) { hitT.hid = !hitT.hid; repaint(page!!, hitT.bounds); mode = Mode.NONE; onChange() }
                else { clearSelection(); mode = Mode.DRAW; curHl = false; curStyle = 11; curN = 0; snapped = true; shapeLocked = false; shaping = false; rectH = 2f; sx0 = x; sy0 = y; add(x, y, 0.5f); add(x, y, 0.5f) } }
            Tool.LASER -> { mode = Mode.LASER; val t = laserNow(); laser.add(floatArrayOf(sx, sy, t, 1f)) }
            Tool.TEXT -> { mode = Mode.TAP; tdx = sx; tdy = sy; lastX = x; lastY = y }
            Tool.LASSO -> if (hasSelection() && hypot(x - selBounds.centerX(), y - (selBounds.top - dp(34f) / scale)) < dp(22f) / scale) {
                mode = Mode.MOVE_SEL; rotating = true; resizing = false; selA = 0f; rotA0 = kotlin.math.atan2(y - selBounds.centerY(), x - selBounds.centerX()) }
                else if (hasSelection() && RectF(selBounds).apply { inset(-30f / scale, -30f / scale) }.contains(x, y)) {
                mode = Mode.MOVE_SEL; lastX = x; lastY = y; selF = 1f; rotating = false
                resizing = hypot(x - selBounds.right, y - selBounds.bottom) < dp(26f) / scale }
                else { clearSelection(); mode = Mode.LASSO; lasso.reset(); lasso.moveTo(x, y); lx0 = x; ly0 = y }
        }
        invalidate()
    }

    /** El lápiz da presión real; con el dedo se simula con la velocidad (rápido = fino). */
    private fun pressure(p: Float): Float { if (!isStylus) return fingerP
        val n = if (pLo == 0f && pHi == 1f) p else ((p - pLo) / (pHi - pLo)).coerceIn(0.03f, 1f)   // calibrada a tu mano
        val v = if (pressCurve == 1f) n else Math.pow(n.coerceIn(0f, 1f).toDouble(), pressCurve.toDouble()).toFloat()
        return if (curHl || pressSens == 0.5f) v else (0.5f + (v - 0.5f) * 2f * pressSens).coerceIn(0.03f, 1f) }

    private fun moveDraw(e: MotionEvent) {
        val i = e.findPointerIndex(pid); if (i < 0) return
        for (h in 0 until e.historySize) point(e.getHistoricalX(i, h), e.getHistoricalY(i, h), e.getHistoricalPressure(i, h), e.getHistoricalEventTime(h))
        point(e.getX(i), e.getY(i), e.getPressure(i), e.eventTime)
        if (isStylus && mode == Mode.DRAW) {
            // inclinación: 0 = lápiz vertical. Al escribir normal se lleva a ~35-50°, así que solo cuenta cuando se tumba de verdad (sombrear)
            val tl = e.getAxisValue(MotionEvent.AXIS_TILT, i); tiltSum += ((tl - 0.95f) / 0.4f).coerceIn(0f, 1f); tiltN++ }
        predN = 0
        val pred = if (mode == Mode.DRAW && !snapped && rulerSide == 0 && curN >= 3) predictor?.predict() else null
        wetId?.let { id -> if (snapped || mode != Mode.DRAW) dropWet() else if (runCatching { wet!!.addToStroke(e, pid, id, pred) }.isFailure) dropWet() }
        pred?.let { pe ->
            val pi = pe.findPointerIndex(pid).coerceAtLeast(0)
            val q = toPage(pe.getX(pi), pe.getY(pi))
            // con estabilización la punta predicha (cruda) se adelantaba torcida: se acerca al trazo ya filtrado
            if (stabilize > 0.01f) { q[0] = cur[curN - 3] + (q[0] - cur[curN - 3]) * (1f - stabilize); q[1] = cur[curN - 2] + (q[1] - cur[curN - 2]) * (1f - stabilize) }
            if (curN + 3 > cur.size) cur = cur.copyOf(cur.size * 2)
            cur[curN] = q[0]; cur[curN + 1] = q[1]; cur[curN + 2] = cur[curN - 1]; predN = 3
            pe.recycle()
        }
        invalidate()
    }

    private fun rulerGap(hl: Boolean) = (if (hl) hlWidth else penWidth) * scale / 2 + 1f

    private fun point(rx: Float, ry: Float, pr: Float, time: Long) {
        var sx = rx; var sy = ry
        if (rulerSide != 0 && mode == Mode.DRAW) { val r = ruler.project(rx, ry, rulerSide, rulerGap(curHl)); sx = r.first; sy = r.second }
        lastSX = sx
        if (isStylus) { lastPenX = sx; lastPenY = sy; lastStylus = time }
        else if (time > ptT) {
            val v = hypot(sx - ptX, sy - ptY) / resources.displayMetrics.density / (time - ptT)
            fingerP += ((0.85f - 0.3f * v).coerceIn(0.28f, 0.85f) - fingerP) * 0.25f
        }
        ptT = time; ptX = sx; ptY = sy
        val q = toPage(sx, sy); val x = q[0]; val y = q[1]
        when (mode) {
            Mode.DRAW -> {
                if (hypot(sx - downSX, sy - downSY) > dp(5f)) removeCallbacks(holdToErase)
                if (curStyle == 11 && !tapeFree) {
                    if (tapeMode == 2) { val l = minOf(sx0, x); val r = maxOf(sx0, x); val t = minOf(sy0, y); val b = maxOf(sy0, y)
                        rectH = (b - t).coerceAtLeast(2f); curN = 0; add(l, (t + b) / 2, 0.5f); add(r, (t + b) / 2, 0.5f) }
                    else { curN = 3; if (!tapeAxis) add(x, y, 0.5f) else if (kotlin.math.abs(x - cur[0]) >= kotlin.math.abs(y - cur[1])) add(x, cur[1], 0.5f) else add(cur[0], y, 0.5f) }
                    return }
                if (shaping) { shapeTo(x, y); return }
                if (snapped) { if (!shapeLocked) line(x, y); return }
                if (rulerSide == 0 && hypot(sx - sigX, sy - sigY) > 6f) { sigX = sx; sigY = sy; postSnap() }
                rawX = x; rawY = y; rawP = pressure(pr)
                if (hypot(x - cur[curN - 3], y - cur[curN - 2]) * inkScale < 0.8f) { if (rawP > cur[curN - 1]) cur[curN - 1] = rawP; return }
                // Estabilización: filtro 1 € (suaviza el temblor cuando vas despacio y no frena cuando vas rápido).
                // En la mitad alta del control se suma una "cuerda" corta para líneas y curvas largas muy limpias.
                val bx = cur[curN - 3]; val by = cur[curN - 2]; var gx = x; var gy = y
                if (stabilize > 0.01f) {
                    val dt = (time - euroT).coerceIn(1L, 40L) / 1000f; euroT = time
                    val cut = 0.9f + 13f * (1f - stabilize) * (1f - stabilize); euroX.minCutoff = cut; euroY.minCutoff = cut
                    gx = euroX.filter(x, dt); gy = euroY.filter(y, dt)
                    val rope = Math.pow(((stabilize - 0.5f) * 2f).coerceAtLeast(0f).toDouble(), 1.5).toFloat() * dp(8f) / inkScale
                    if (rope > 0.01f) { val d = hypot(gx - bx, gy - by); if (d <= rope) { if (rawP > cur[curN - 1]) cur[curN - 1] = rawP; return }
                        val f = (d - rope) / d; gx = bx + (gx - bx) * f; gy = by + (gy - by) * f }
                }
                add(gx, gy, pressure(pr))
            }
            Mode.ERASE -> { ex = sx; ey = sy; eraseAt(x, y) }
            Mode.LASER -> { if (laserDot) laser.clear(); val t = laserNow(); laser.add(floatArrayOf(sx, sy, t, 0f)) }
            Mode.LASSO -> if (lassoRect) { lasso.reset(); lasso.addRect(minOf(lx0, x), minOf(ly0, y), maxOf(lx0, x), maxOf(ly0, y), Path.Direction.CW) } else lasso.lineTo(x, y)
            Mode.TAP -> if (hypot(sx - tdx, sy - tdy) > 16f) mode = Mode.NONE
            Mode.MOVE_SEL -> if (rotating) selA = Math.toDegrees((kotlin.math.atan2(y - selBounds.centerY(), x - selBounds.centerX()) - rotA0).toDouble()).toFloat()
                else if (resizing) selF = (hypot(x - selBounds.left, y - selBounds.top) / hypot(selBounds.width(), selBounds.height()).coerceAtLeast(1f)).coerceIn(0.15f, 8f)
                else { selDx += x - lastX; selDy += y - lastY; lastX = x; lastY = y }
            else -> {}
        }
    }

    private fun postSnap() { removeCallbacks(snap); postDelayed(snap, 550) }

    private fun add(x: Float, y: Float, p: Float) {
        if (curN + 3 > cur.size) cur = cur.copyOf(cur.size * 2)
        cur[curN++] = x; cur[curN++] = y; cur[curN++] = p
    }

    /** Forma elegida, de donde se apoyó el lápiz hasta donde está ahora. */
    private fun shapeTo(x1: Float, y1: Float) {
        val x0 = sx0; val y0 = sy0; curN = 0
        fun seg(ax: Float, ay: Float, bx: Float, by: Float) { val n = (hypot(bx - ax, by - ay) / 4f).toInt().coerceIn(1, 400)
            val s0 = if (curN >= 3 && cur[curN - 3] == ax && cur[curN - 2] == ay) 1 else 0
            for (k in s0..n) { val t = k.toFloat() / n; add(ax + (bx - ax) * t, ay + (by - ay) * t, 0.5f) } }
        fun poly(vararg q: Float) { var i = 0; while (i + 3 < q.size) { seg(q[i], q[i + 1], q[i + 2], q[i + 3]); i += 2 } }
        val kind = if (curHl) 1 else shape
        var x1 = x1; var y1 = y1
        if (shapeSnap && kind <= 2) { val e = Shapes.snapAngle(x0, y0, x1, y1); x1 = e[0]; y1 = e[1] }
        else if (shapeSnap) { val w = kotlin.math.abs(x1 - x0); val h = kotlin.math.abs(y1 - y0); val m = maxOf(w, h)
            if (m > 12f && kotlin.math.abs(w - h) < 0.07f * m) { val sd = (w + h) / 2; x1 = x0 + sd * Math.signum(x1 - x0); y1 = y0 + sd * Math.signum(y1 - y0) } }
        fun xy(a: FloatArray) { var i = 0; while (i + 1 < a.size) { add(a[i], a[i + 1], 0.5f); i += 2 } }
        val l = minOf(x0, x1); val r = maxOf(x0, x1); val t = minOf(y0, y1); val b = maxOf(y0, y1); val cx = (l + r) / 2; val cy = (t + b) / 2
        when (kind) {
            7 -> xy(Shapes.regular(5, l, t, r, b))
            8 -> xy(Shapes.regular(6, l, t, r, b))
            9 -> xy(Shapes.star(l, t, r, b))
            2 -> { seg(x0, y0, x1, y1); val a = kotlin.math.atan2(y1 - y0, x1 - x0); val h = (hypot(x1 - x0, y1 - y0) * 0.18f).coerceIn(10f, 46f)
                val ax = x1 - h * kotlin.math.cos(a - 0.45f); val ay = y1 - h * kotlin.math.sin(a - 0.45f); val bx = x1 - h * kotlin.math.cos(a + 0.45f); val by = y1 - h * kotlin.math.sin(a + 0.45f)
                seg(x1, y1, ax, ay); seg(ax, ay, x1, y1); seg(x1, y1, bx, by) }
            3 -> poly(l, t, r, t, r, b, l, b, l, t)
            4 -> { val n = 96; for (i in 0..n) { val a = (2 * Math.PI * i / n).toFloat(); add(cx + (r - l) / 2 * kotlin.math.cos(a), cy + (b - t) / 2 * kotlin.math.sin(a), 0.5f) } }
            5 -> if (y1 >= y0) poly(cx, t, r, b, l, b, cx, t) else poly(cx, b, r, t, l, t, cx, b)
            6 -> poly(cx, t, r, cy, cx, b, l, cy, cx, t)
            else -> seg(x0, y0, x1, y1)
        }
    }
    private fun line(ex1: Float, ey1: Float) {
        val e = if (shapeSnap) Shapes.snapAngle(sx0, sy0, ex1, ey1) else floatArrayOf(ex1, ey1); val x1 = e[0]; val y1 = e[1]
        var avg = 0f; var k = 0; var i = 2; while (i < curN) { avg += cur[i]; k++; i += 3 }
        val p = if (k > 0) (avg / k) else 0.5f
        val steps = (hypot(x1 - sx0, y1 - sy0) / 4f).toInt().coerceIn(1, 500)
        curN = 0
        for (s in 0..steps) { val t = s.toFloat() / steps; add(sx0 + (x1 - sx0) * t, sy0 + (y1 - sy0) * t, p) }
    }

    private fun eraseAt(x: Float, y: Float) {
        val p = page!!; val r = eraserRadius / inkScale; var hit = false; val dirty = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        // se borra todo lo barrido desde la muestra anterior, no solo el círculo de ahora
        val ax = lex; val ay = ley; lex = x; ley = y
        for (idx in p.strokes.indices.reversed()) {
            val s = p.strokes[idx]; val b = s.bounds
            if (maxOf(ax, x) < b.left - r || minOf(ax, x) > b.right + r || maxOf(ay, y) < b.top - r || minOf(ay, y) > b.bottom + r) continue
            if (tool == Tool.ERASER && ((eraseOnly == 1 && !s.hl) || (eraseOnly == 2 && s.style != 11))) continue
            val lim = r + s.width / 2
            if (eraserPixel && s.style != 11) {
                // Borrador de píxel: corta el trazo justo en el borde del círculo.
                val keep = Borrado.cortar(s.pts, ax, ay, x, y, lim) ?: continue
                p.strokes.removeAt(idx); if (!pieces.remove(s)) erased += idx to s
                keep.forEachIndexed { k, a -> val np = s.copy(System.nanoTime() + k, a).also { it.fill = 0 }; p.strokes.add(np); pieces += np }
                hit = true; dirty.union(b); continue
            }
            if (Borrado.toca(s.pts, ax, ay, x, y, lim)) { p.strokes.removeAt(idx); erased += idx to s; hit = true; dirty.union(b) }
        }
        if (hit) repaint(p, dirty)
        invalidate()
    }

    /** Si el trazo que se acaba de hacer es un tachón sobre algo escrito, borra eso (y el tachón no queda). */
    private fun scribble(p: Page): Boolean {
        if (!scribbleErase || !isStylus || curHl || snapped || shaping || curStyle !in SCRIBBLE_STYLES) return false
        val cand = p.strokes.filter { !it.hl && it.style != 11 && it.fill == 0 }
        val hits = Borrado.tachados(cur, curN, cand.map { it.pts }, dp(20f) / inkScale)
        if (hits.isEmpty()) return false
        val gone = ArrayList<Pair<Int, Stroke>>(); val dirty = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (h in hits) { val s = cand[h]; val i = p.strokes.indexOf(s); if (i >= 0) { p.strokes.removeAt(i); gone += i to s; dirty.union(s.bounds) } }
        push(Op.Remove(gone)); curN = 0; repaint(p, dirty); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onChange()
        return true
    }

    private fun endDraw(e: MotionEvent? = null) {
        removeCallbacks(holdToErase); removeCallbacks(snap); predN = 0; onInking(false)
        val p = page ?: return
        if (mode == Mode.DRAW && scribble(p)) { dropWet(); invalidate(); return }
        wetId?.let { id -> wetId = null; if (e == null || runCatching { wet!!.finishStroke(e, pid, id) }.isFailure) runCatching { wet?.cancelStroke(id) } }
        when (mode) {
            Mode.DRAW -> if (curN >= 3 && !(curStyle == 11 && (curN <= 3 || (!tapeFree && hypot(cur[curN - 3] - cur[0], cur[curN - 2] - cur[1]) * scale < dp(6f))))) {
                // el estabilizador va un poco por detrás: el trazo termina donde de verdad se levantó el lápiz
                if (!snapped && curStyle != 11 && hypot(rawX - cur[curN - 3], rawY - cur[curN - 2]) * inkScale > 1f) add(rawX, rawY, minOf(rawP, cur[curN - 1]))
                val s = Stroke(if (curStyle == 11) (System.nanoTime() and 0x0FFFFFFFFFFFFFFFL) or (tapePattern.toLong() shl 60) else System.nanoTime(), if (curHl) hlColor(color) else color, if (curHl) hlWidth else if (curStyle == 11) (if (tapeMode == 2) rectH else tapeWidth) else penWidth, curHl, if (curStyle == 11 && !tapeFree) floatArrayOf(cur[0], cur[1], 0.5f, cur[curN - 3], cur[curN - 2], 0.5f) else cur.copyOf(curN), System.currentTimeMillis(), curStyle,
                    fill = if (!curHl && curStyle != 11 && shapeFill != 0 && ((shaping && shape >= 3) || (shapeLocked && snapClosed && shape > 0))) shapeFill else 0, tilt = if (snapped || shaping) 0f else curTilt())
                p.strokes.add(s); push(Op.Add(s))
                Ink.darkPaper = Ink.isDark(p.paper)
                synchronized(Ink) {
                pcache[p.id]?.takeIf { it.valid }?.let { val cc = Canvas(it.bmp); cc.scale(it.res, it.res); Ink.drawStroke(cc, s) }
                if (vpOk()) { val cc = Canvas(vp!!); cc.concat(matrix); cc.translate(0f, pageOy); cc.clipRect(0f, 0f, Ink.PAGE_W, Ink.PAGE_H); Ink.drawStroke(cc, s) } else vpValid = false }
                if (p === pages.lastOrNull()) onNeedPage()
                curN = 0; onChange()
                if (inBox && lastSX > zoomBox.px + zoomBox.pw * ZoomBox.BORDE) postDelayed(advanceBox, 700)
            }
            Mode.ERASE -> { ex = -1f; if (commitErase() && tool == Tool.ERASER) { if (isAttachedToWindow) post { onErased() } else onErased() } }
            Mode.LASER -> postInvalidateOnAnimation()
            Mode.LASSO -> {
                lasso.close()
                val rg = Region().apply { setPath(lasso, Region(-20000, -20000, 40000, 40000)) }
                selBounds.setEmpty()
                // un toque con el lazo selecciona el trazo (o la imagen o el texto) que hay debajo
                val lb = RectF(); lasso.computeBounds(lb, true)
                if (lb.width() * scale < dp(8f) && lb.height() * scale < dp(8f)) {
                    val hit = hitStroke(lb.centerX(), lb.centerY())
                    if (hit != null) { sel += hit; selBounds.union(hit.bounds) }
                    else p.items.lastOrNull { it.bounds().contains(lb.centerX(), lb.centerY()) }?.let { selIt += it; selBounds.union(it.bounds()) }
                } else {
                    for (s in p.strokes) {
                        if (lassoMask and (if (s.style == 11) 4 else if (s.hl) 2 else 1) == 0) continue
                        var inside = 0; var tot = 0; var j = 0
                        while (j < s.pts.size) { tot++; if (rg.contains(s.pts[j].toInt(), s.pts[j + 1].toInt())) inside++; j += 3 }
                        if (tot > 0 && inside * 2 >= tot) { sel += s; selBounds.union(s.bounds) }
                    }
                    if (lassoMask and 8 != 0) for (it in p.items) { val b = it.bounds(); if (rg.contains(b.centerX().toInt(), b.centerY().toInt())) { selIt += it; selBounds.union(b) } }
                }
                expandGroups(p)
                lasso.reset(); cacheDirty = true; notifyState()
            }
            Mode.TAP -> if (tool == Tool.TEXT && !tapMode) {
                val hit = p.items.lastOrNull { it.kind != 1 && it.bounds().contains(lastX, lastY) }
                if (hit != null) onTextEdit(hit, false) else onTextEdit(Item(System.nanoTime(), 0, lastX, lastY, (Ink.PAGE_W - lastX - 60f).coerceAtLeast(240f), color = color), true)
            } else hitStroke(lastX, lastY)?.let(onStrokeTap)
            Mode.MOVE_SEL -> if (rotating) {
                rotating = false
                if (kotlin.math.abs(selA) > 0.5f) {
                    val op = Op.Rotate(ArrayList(sel), ArrayList(selIt), selBounds.centerX(), selBounds.centerY(), selA); apply(op); push(op)
                    selBounds.setEmpty(); sel.forEach { selBounds.union(it.bounds) }; selIt.forEach { selBounds.union(it.bounds()) }; notifyState(); onChange()
                }
                selA = 0f
            } else if (resizing) {
                resizing = false
                if (kotlin.math.abs(selF - 1f) > 0.01f) {
                    val op = Op.Scale(ArrayList(sel), ArrayList(selIt), selBounds.left, selBounds.top, selF); apply(op); push(op)
                    selBounds.set(selBounds.left, selBounds.top, selBounds.left + selBounds.width() * selF, selBounds.top + selBounds.height() * selF); notifyState(); onChange()
                }
                selF = 1f
            } else if (selDx != 0f || selDy != 0f) {
                val op = Op.Move(ArrayList(sel), ArrayList(selIt), selDx, selDy); apply(op); push(op)
                selBounds.offset(selDx, selDy); selDx = 0f; selDy = 0f; notifyState(); onChange()
            }
            else -> {}
        }
        invalidate()
    }

    /** Cierra el borrado en curso como un solo paso de deshacer (también si el gesto se cancela a medias). */
    private fun commitErase(): Boolean {
        if (erased.isEmpty() && pieces.isEmpty()) return false
        push(if (pieces.isNotEmpty() || eraserPixel) Op.Replace(ArrayList(erased), ArrayList(pieces)) else Op.Remove(ArrayList(erased)))
        erased.clear(); pieces.clear(); onChange(); return true
    }

    private fun hitStroke(x: Float, y: Float): Stroke? {
        val r = 24f / scale
        for (s in page!!.strokes.asReversed()) {
            val b = s.bounds; if (x < b.left - r || x > b.right + r || y < b.top - r || y > b.bottom + r) continue
            if (dist2(s, x, y) <= (r + s.width / 2).let { it * it }) return s
        }
        return null
    }
    /** Distancia² de un punto a la línea del trazo (por tramos: una cinta recta solo guarda sus dos extremos). */
    private fun dist2(s: Stroke, x: Float, y: Float): Float {
        val a = s.pts; var best = Float.MAX_VALUE; var j = 0
        if (a.size in 3..5) { val dx = a[0] - x; val dy = a[1] - y; return dx * dx + dy * dy }
        while (j + 5 < a.size) {
            val ax = a[j]; val ay = a[j + 1]; val vx = a[j + 3] - ax; val vy = a[j + 4] - ay; val l = vx * vx + vy * vy
            val t = if (l <= 0f) 0f else (((x - ax) * vx + (y - ay) * vy) / l).coerceIn(0f, 1f)
            val dx = ax + t * vx - x; val dy = ay + t * vy - y; val d = dx * dx + dy * dy; if (d < best) best = d; j += 3
        }
        return best
    }
    /** La cinta que hay bajo el punto: basta tocar en cualquier parte de su ancho. */
    private fun tapeAt(x: Float, y: Float): Stroke? { val slop = 6f / scale
        return page?.strokes?.lastOrNull { it.style == 11 && dist2(it, x, y) <= (it.width / 2 + slop).let { r -> r * r } } }
    /** Muestra u oculta de golpe todas las cintas de la página (repasar / autoevaluarse). */
    fun tapesAll(reveal: Boolean) { val p = page ?: return; var any = false
        for (s in p.strokes) if (s.style == 11 && s.hid != reveal) { s.hid = reveal; any = true }
        if (any) { refresh(); onChange() } }
    /** Quita de la página (con deshacer) los trazos que cumplan la condición; `items` se lleva también imágenes y textos. */
    private fun removeWhere(items: Boolean, f: (Stroke) -> Boolean) { val p = page ?: return
        val gone = p.strokes.withIndex().filter { f(it.value) }.map { it.index to it.value }.asReversed()
        val its = if (items) p.items.withIndex().map { it.index to it.value }.asReversed() else emptyList()
        if (gone.isEmpty() && its.isEmpty()) return
        clearSelection(); p.strokes.removeAll { f(it) }; if (items) p.items.clear()
        push(Op.Remove(ArrayList(gone), ArrayList(its))); refresh(); onChange() }
    fun clearPage() = removeWhere(true) { true }
    fun removeTapes() = removeWhere(false) { it.style == 11 }
    fun tapeCount() = page?.strokes?.count { it.style == 11 } ?: 0

    private fun cancelDraw() {
        dropWet(); removeCallbacks(holdToErase); removeCallbacks(snap); onInking(false)
        if (mode == Mode.ERASE) commitErase()
        curN = 0; predN = 0; lasso.reset(); selDx = 0f; selDy = 0f; selF = 1f; resizing = false; rotating = false; selA = 0f; ex = -1f; invalidate()
    }

    // ---------- hover / botones del lápiz ----------
    override fun onHoverEvent(e: MotionEvent): Boolean {
        if (!stylusAt(e, 0)) return super.onHoverEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> { hoverX = e.x; hoverY = e.y; lastPenX = e.x; lastPenY = e.y; lastStylus = e.eventTime }
            MotionEvent.ACTION_HOVER_EXIT -> hoverX = -1f
        }
        invalidate(); return true
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_BUTTON_PRESS && stylusAt(e, 0) && mode == Mode.NONE) {
            val code = 1000 + e.actionButton
            if (!onStylusButton(code)) onWheel(e.x, e.y)
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    // ---------- nav ----------
    private fun navReset(e: MotionEvent, skip: Int) {
        var sx = 0f; var sy = 0f; var n = 0
        for (i in 0 until e.pointerCount) if (i != skip) { sx += e.getX(i); sy += e.getY(i); n++ }
        if (n == 0) return
        lfx = sx / n; lfy = sy / n
        lspan = if (n >= 2) { var d = 0f; for (i in 0 until e.pointerCount) if (i != skip) d += hypot(e.getX(i) - lfx, e.getY(i) - lfy); d / n } else 0f
    }
    private fun navMove(e: MotionEvent) {
        val n = e.pointerCount; var sx = 0f; var sy = 0f
        for (i in 0 until n) { sx += e.getX(i); sy += e.getY(i) }
        val fx = sx / n; val fy = sy / n
        if (navLock) { if (n >= 2) { navLock = false; navReset(e, -1) }; return }
        if (navTravel < dp(6f)) {
            // umbral: un toque (o la palma apoyada) no mueve la hoja
            var sp = 0f; if (n >= 2) { for (i in 0 until n) sp += hypot(e.getX(i) - fx, e.getY(i) - fy); sp /= n }
            navTravel = maxOf(navTravel, kotlin.math.abs(fx - lfx) + kotlin.math.abs(fy - lfy) + (if (n >= 2 && lspan > 0f) kotlin.math.abs(sp - lspan) else 0f))
            if (navTravel >= dp(6f)) navReset(e, -1)
            return
        }
        tx += fx - lfx; ty += fy - lfy
        if (n >= 2) {
            var d = 0f; for (i in 0 until n) d += hypot(e.getX(i) - fx, e.getY(i) - fy); val span = d / n
            if (lspan > 8f && !zoomLock) {
                val ns = (scale * span / lspan).coerceIn(0.2f, 8f); val f = ns / scale
                if ((ns == 0.2f || ns == 8f) && ns != scale) performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                tx = fx - (fx - tx) * f; ty = fy - (fy - ty) * f; scale = ns
            }
            lspan = span
        }
        lfx = fx; lfy = fy; clamp(); updateMatrix(); invalidate(); notifyZoom()
    }
    private fun endNav(fling: Boolean = true) {
        if (fling) vt?.let { v -> v.computeCurrentVelocity(1000); val vx = v.xVelocity; val vy = v.yVelocity
            if (kotlin.math.abs(vy) > 300 || kotlin.math.abs(vx) > 300)
                scroller.fling(tx.toInt(), ty.toInt(), vx.toInt(), vy.toInt(), Int.MIN_VALUE / 2, Int.MAX_VALUE / 2, Int.MIN_VALUE / 2, Int.MAX_VALUE / 2) }
        mode = Mode.NONE; postInvalidateOnAnimation()
    }

    companion object { private val clipS = ArrayList<Stroke>(); private val clipI = ArrayList<Item>(); private val WET_STYLES = setOf(0, 1, 4, 5); private val SCRIBBLE_STYLES = setOf(0, 1, 4, 13, 14, 15); const val DESK = 0xFFE9E5DC.toInt()
        /** MotionEvent.FLAG_CANCELED (API 33). */
        private const val FLAG_CANCELED = 0x20 }
}
