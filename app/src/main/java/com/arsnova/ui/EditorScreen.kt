package com.arsnova.ui

import android.content.Context
import android.content.Intent
import android.graphics.pdf.PdfDocument
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import com.arsnova.data.*
import com.arsnova.ink.Ink as InkR
import com.arsnova.ink.InkView
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(repo: Repo, id: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("ars", Context.MODE_PRIVATE) }
    // marcado como abierto antes de leerlo, y después de lo que quedara por guardar: ni la sincronización ni un guardado anterior se cuelan
    val loaded = remember(id) { Repo.abierto = id; repo.flush(); runCatching { repo.load(id) }.getOrNull().also { if (it == null) Repo.abierto = null } }
    if (loaded == null) { LaunchedEffect(Unit) { android.widget.Toast.makeText(ctx, "No se pudo abrir este cuaderno", android.widget.Toast.LENGTH_LONG).show(); onBack() }; return }
    val nb: Notebook = loaded
    var pageIdx by remember { mutableIntStateOf(0) }
    var stylusOnly by remember { mutableStateOf(prefs.getBoolean("stylusOnly", false)) }
    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }
    var hasSel by remember { mutableStateOf(false) }
    var agrupada by remember { mutableStateOf(false) }
    var dirty by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    val view = remember { InkView(ctx) }
    var hayCopia by remember { mutableStateOf(view.canPaste()) }
    // Tinta de baja latencia (Ajustes): la capa de Jetpack Ink va encima del lienzo y solo pinta el trazo en curso
    val wetView = remember { if (prefs.getBoolean("lowLatency", false)) runCatching { androidx.ink.authoring.InProgressStrokesView(ctx) }.getOrNull() else null }
    DisposableEffect(wetView) { view.wet = wetView; onDispose { view.wet = null } }
    var editing by remember { mutableStateOf<Pair<Item, Boolean>?>(null) }
    // última fórmula leída en el dispositivo: si la corriges, la tinta y lo corregido se guardan para entrenar (Dictado)
    var lastFix by remember { mutableStateOf<Triple<Long, List<FloatArray>, String>?>(null) }
    val scope = rememberCoroutineScope()
    val pickImg = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching {
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                ctx.contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
                var ss = 1; while (maxOf(o.outWidth, o.outHeight) / ss > 2000) ss *= 2
                val b = ctx.contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = ss }) }!!
                val name = "${nb.id}-img${System.currentTimeMillis()}.jpg"
                File(repo.dir, name).outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
                Triple(name, b.width, b.height)
            }.getOrNull() }
            r?.let { (n, w, h) -> view.addImage(n, w, h) }
        }
    }
    val audio = remember { AudioCtl(ctx, repo.dir, nb) }
    val micPerm = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) runCatching { audio.startRec() } }
    var wheelAt by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var learning by remember { mutableStateOf(false) }
    var learned by remember { mutableIntStateOf(prefs.getInt("tapCode", -1)) }

    val deskColor = Ars.Desk
    var slots by remember { mutableStateOf(Slots.load(prefs)) }
    var active by remember { mutableIntStateOf(prefs.getInt("slot", 0).coerceIn(0, slots.size - 1)) }
    var swatches by remember { mutableStateOf(Slots.loadSwatches(prefs)) }
    var textTool by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf<Int?>(null) } // -1 = color actual, 0..4 = editar muestra
    var shapesOn by remember { mutableStateOf(prefs.getBoolean("shapes", true)) }
    val slot = slots[active.coerceIn(0, slots.size - 1)]
    var lastPen by remember { mutableIntStateOf(slots.indexOfFirst { it.tool == Tool.PEN }.coerceAtLeast(0)) }
    if (slot.tool == Tool.PEN && lastPen != active) lastPen = active
    var grouped by remember { mutableStateOf(prefs.getBoolean("grouped", false)) }
    var barArt by remember { mutableStateOf(prefs.getBoolean("barArt", true)) }
    var sync by remember { mutableIntStateOf(0) }          // sube cuando un panel cambia una preferencia que el lienzo debe releer
    var shapeFill by remember { mutableStateOf(prefs.getBoolean("shapeFill", false)) }
    var shapeTool by remember { mutableIntStateOf(0) }     // forma a dibujar con el lápiz (0 = escritura normal)
    var wheelAll by remember { mutableStateOf(prefs.getBoolean("wheelAll", false)) }     // el dial ofrece todos los tipos de lápiz, no solo los de la barra
    var wheelPen by remember { mutableIntStateOf(0) }      // lápiz que cambia de tipo al elegir en el dial uno que no está en la barra
    var editBar by remember { mutableStateOf(false) }
    var zoom by remember { mutableIntStateOf(100) }
    var zoomMenu by remember { mutableStateOf(false) }
    var zoomLock by remember { mutableStateOf(prefs.getBoolean("zoomLock", false)) }
    var zooms by remember { mutableStateOf(prefs.getString("zooms", "")!!.split(",").mapNotNull { it.toIntOrNull() }) }
    var boxH by remember { mutableFloatStateOf(1f) }
    var zoomWin by remember { mutableStateOf(false) }      // ventana de zoom para escribir en grande
    var regla by remember { mutableStateOf(false) }
    val tool = if (textTool) Tool.TEXT else slot.tool
    val color = slot.color
    fun updSlot(s: Slot) { slots = slots.toMutableList().also { it[active] = s }; Slots.save(prefs, slots) }
    /** Mover una herramienta de sitio (arrastrándola en la barra) sin perder cuál está en uso. */
    fun moveSlot(f: Int, t: Int) { if (f == t || f !in slots.indices || t !in slots.indices) return
        fun map(i: Int) = when { i == f -> t; f < t && i in (f + 1)..t -> i - 1; t < f && i in t until f -> i + 1; else -> i }
        val a = map(active); val lp = map(lastPen); slots = slots.toMutableList().also { it.add(t, it.removeAt(f)) }; active = a; lastPen = lp
        Slots.save(prefs, slots); prefs.edit().putInt("slot", a).apply() }
    fun pick(i: Int) { view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); textTool = false; if (i == active) showSettings = !showSettings else { active = i; showSettings = false; prefs.edit().putInt("slot", i).apply() } }
    fun setColor(c: Int) { if (slot.tool == Tool.PEN || slot.tool == Tool.HIGHLIGHTER) updSlot(slot.copy(color = (c and 0x00FFFFFF) or (slot.color and 0xFF000000.toInt()).let { if (it == 0) 0xFF000000.toInt() else it })) else { val k = lastPen.coerceIn(0, slots.size - 1); if (slots[k].tool == Tool.PEN) { active = k; updSlot(slots[k].copy(color = c)) } }; if (hasSel) view.recolorSelection(c) }
    var lastTap by remember { mutableLongStateOf(0L) }
    var inking by remember { mutableStateOf(false) }
    var palMenu by remember { mutableStateOf(false) }
    var stickers by remember { mutableStateOf(false) }
    var lines by remember { mutableStateOf(false) }
    var autoMin by remember { mutableStateOf(prefs.getBoolean("autoMin", false)) }
    var beautify by remember { mutableStateOf(prefs.getBoolean("beautify", true)) }
    var dock by remember { mutableIntStateOf(prefs.getInt("dock", 0)) }
    var boxW by remember { mutableFloatStateOf(1f) }
    var collapsed by remember { mutableStateOf(false) }
    var lastPage by remember { mutableIntStateOf(0) }
    var prevSlot by remember { mutableIntStateOf(0) }
    fun onDoubleTap() {
        val now = System.currentTimeMillis(); if (now - lastTap < 450) return; lastTap = now
        when (prefs.getInt("tapAction", 0)) {
            0 -> wheelAt = if (wheelAt == null) androidx.compose.ui.geometry.Offset(if (view.lastPenX >= 0) view.lastPenX else view.width / 2f, if (view.lastPenY >= 0) view.lastPenY else view.height / 2f) else null
            1 -> { val er = slots.indexOfFirst { it.tool == Tool.ERASER }; if (er < 0) return; if (active == er) active = prevSlot else { prevSlot = active; active = er } }
            2 -> view.undo()
            3 -> { val la = slots.indexOfFirst { it.tool == Tool.LASSO }; if (la < 0) return; if (active == la) active = prevSlot else { prevSlot = active; active = la } }
        }
    }
    // La miniatura se redibuja al salir (y mientras la primera hoja sea ligera); guardar ya no frena la escritura.
    fun save(thumb: Boolean = nb.pages[0].strokes.size < 300) = repo.saveAsync(nb, if (thumb) InkR.render(nb.pages[0], 0.25f) else null)
    fun exportTex(tex: String) {
        val f = File(File(ctx.cacheDir, "exports").apply { mkdirs() }, nb.title.replace(Regex("[^\\w\\- ]"), "_") + ".tex").apply { writeText(tex) }
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(ctx, "com.arsnova.files", f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Exportar LaTeX"))
    }
    var borrarPagina by remember { mutableStateOf(false) }
    fun quitarPagina() { nb.pages.removeAt(pageIdx); pageIdx = pageIdx.coerceAtMost(nb.pages.size - 1); view.refresh(); view.pagesChanged(); dirty++ }
    if (borrarPagina) AlertDialog({ borrarPagina = false }, title = { Text("¿Eliminar la página ${pageIdx + 1}?") }, text = { Text("Se borra lo que tiene y no se puede deshacer.") },
        confirmButton = { TextButton({ borrarPagina = false; if (nb.pages.size > 1) quitarPagina() }) { Text("Eliminar", color = Brand) } },
        dismissButton = { TextButton({ borrarPagina = false }) { Text("Cancelar") } })
    var latexView by remember { mutableStateOf(false) }
    var texBusy by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<List<com.arsnova.ink.PageLatex.Grupo>>(emptyList()) }
    var reviewing by remember { mutableStateOf(false) }
    // ---- buscador dentro de la nota
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf(listOf<InkView.Mark>()) }
    var hitIdx by remember { mutableIntStateOf(0) }
    var indexing by remember { mutableStateOf<String?>(null) }
    fun norm(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
    fun go(k: Int) { if (hits.isEmpty()) return; hitIdx = ((k % hits.size) + hits.size) % hits.size; view.markSel = hitIdx; hits[hitIdx].let { view.showRect(it.page, it.r) } }
    fun search() {
        val q = norm(query.trim())
        hits = if (q.length < 2) emptyList() else nb.pages.flatMap { p ->
            p.lines.filter { norm(it.text).contains(q) }.map { InkView.Mark(p, android.graphics.RectF(it.l, it.t, it.r, it.b)) } +
                p.items.filter { it.kind != 1 && norm(it.text).contains(q) }.map { InkView.Mark(p, it.bounds()) } }
        view.marks = hits; if (hits.isEmpty()) view.markSel = -1 else go(0)
    }
    var indexed by remember { mutableIntStateOf(-1) }
    var pages by remember { mutableStateOf(false) }
    var converting by remember { mutableStateOf(false) }
    var aiOut by remember { mutableStateOf<String?>(null) }
    var askKey by remember { mutableStateOf(false) }
    fun runAi() {
        val key = com.arsnova.Secreto.leer(prefs, "aiKey"); val local = com.arsnova.data.LocalAi.ready(ctx)
        if (!local && key.isNullOrBlank()) { askKey = true; return }
        aiOut = "…"
        scope.launch {
            val text = nb.pages.joinToString("\n\n") { p -> (if (p.ocr.isBlank()) "" else p.ocr) + p.items.joinToString("\n", "\n") { it.text } }
                .ifBlank { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { "" } }
            val src = if (text.isBlank()) com.arsnova.ink.Recognizer.recognize(nb.pages.flatMap { it.strokes }) else text
            aiOut = if (src.isBlank()) "No hay texto reconocible en este cuaderno todavía."
                else runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    if (local) com.arsnova.data.LocalAi.generate(ctx, com.arsnova.data.LocalAi.studyPrompt(src)) else Ai.ask(key!!, Ai.studyPrompt(src)) } }.getOrElse { "Error: ${it.message}" }
        }
    }
    // Indexa el texto manuscrito de la página actual en segundo plano (búsqueda).
    LaunchedEffect(dirty, pageIdx) { delay(4000); val p = nb.pages.getOrNull(pageIdx) ?: return@LaunchedEffect
        val l = com.arsnova.ink.Recognizer.lines(p.strokes.toList()); if (com.arsnova.ink.Recognizer.error != null) return@LaunchedEffect
        val t = l.joinToString("\n") { it.text }; if (t != p.ocr || p.lines.size != l.size) { p.ocr = t; p.lines = l; save() } }
    // al abrir el buscador se reconocen las páginas que aún no lo estén
    LaunchedEffect(finding) { if (finding) {
        nb.pages.forEachIndexed { i, p -> if (p.strokes.isNotEmpty() && p.lines.isEmpty()) { indexing = "${i + 1}/${nb.pages.size}"
            val l = com.arsnova.ink.Recognizer.lines(p.strokes.toList()); if (com.arsnova.ink.Recognizer.error == null) { p.lines = l; p.ocr = l.joinToString("\n") { it.text } } } }
        if (indexing != null) { indexing = null; dirty++ }; search() } else { view.marks = emptyList(); view.markSel = -1 } }
    LaunchedEffect(query) { if (finding) { delay(220); search() } }

    val density = androidx.compose.ui.platform.LocalDensity.current
    // el panel de zoom queda encima de la barra de herramientas cuando está abajo
    val zoomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + (if (dock == 0 && !collapsed) (if (barArt) 164.dp else 86.dp) else 12.dp)
    val syncN = sync
    // se leen aquí, no dentro de SideEffect: si no, encender la ventana o la regla no llegaba al lienzo
    val zoomOn = zoomWin; val reglaOn = regla
    SideEffect {
        view.onState = { u, r, s -> canUndo = u; canRedo = r; hasSel = s; agrupada = view.selectionGrouped() }
        view.onChange = { dirty++ }
        view.onPage = { pageIdx = it }
        view.onNeedPage = { nb.pages.add(nb.pages.last().next()); view.pagesChanged(); dirty++ }
        view.onInking = { inking = it; if (it) showSettings = false }
        view.onTextEdit = { it, isNew -> editing = it to isNew }
        view.tapMode = audio.open
        view.replayTime = audio.replayTime()
        view.onStrokeTap = { s -> audio.jumpTo(s.t) }
        view.onWheel = { x, y -> wheelAt = if (wheelAt == null) androidx.compose.ui.geometry.Offset(x, y) else null }
        view.onStylusButton = { code ->
            if (learning) { learned = code; prefs.edit().putInt("tapCode", code).apply(); learning = false } else onDoubleTap(); true
        }
        view.pages = nb.pages; view.nbId = nb.id; view.tool = tool; view.color = color
        view.desk = deskColor
        view.penWidth = if (slot.tool == Tool.PEN) slot.width else view.penWidth
        view.hlWidth = if (slot.tool == Tool.HIGHLIGHTER) slot.width else view.hlWidth
        if (slot.tool == Tool.ERASER) { view.eraserRadius = slot.width; view.eraserPixel = slot.style == 1 }
        if (slot.tool == Tool.TAPE) { view.tapeWidth = slot.width; view.tapePattern = slot.style; view.tapeMode = slot.mode }
        if (slot.tool == Tool.LASER) { view.laserDot = slot.style == 1; view.laserWidth = slot.width.coerceIn(3f, 24f) }
        view.eraseOnly = prefs.getInt("eraseOnly", 0) + 0 * syncN; view.tapeAxis = prefs.getBoolean("tapeAxis", false); view.laserMs = prefs.getFloat("laserSecs", 0.7f) * 1000f
        view.lassoRect = prefs.getBoolean("lassoRect", false); view.lassoMask = prefs.getInt("lassoMask", 15)
        view.shape = if (slot.tool == Tool.PEN && !textTool) shapeTool else 0
        view.shapeFill = if (shapeFill) (color and 0x00FFFFFF) or 0x40000000 else 0; view.shapeSnap = prefs.getBoolean("shapeSnap", true)
        view.hlStraight = slot.tool == Tool.HIGHLIGHTER && slot.mode == 1
        view.onErased = { if (prefs.getBoolean("eraseBack", false) && slot.tool == Tool.ERASER) { active = lastPen.coerceIn(0, slots.size - 1); prefs.edit().putInt("slot", active).apply() } }
        view.setZoomWindow(zoomOn); view.setRulerOn(reglaOn); view.zoomInsetBottom = with(density) { zoomInset.toPx() }
        view.penStyle = slot.style; view.pressSens = slot.sens; view.scribbleErase = prefs.getBoolean("scribbleErase", true); view.stabilize = if (beautify) maxOf(slot.stab, 0.4f) else slot.stab; view.shapesOn = shapesOn; view.stylusOnly = stylusOnly
        view.tapGestures = prefs.getBoolean("tapGestures", true); view.holdErase = prefs.getBoolean("holdErase", true); view.zoomLock = zoomLock; view.onZoom = { zoom = it }; view.pressCurve = when (prefs.getInt("press", 1)) { 0 -> 0.7f; 2 -> 1.45f; else -> 1f }; view.pLo = prefs.getFloat("pLo", 0f); view.pHi = prefs.getFloat("pHi", 1f)
    }
    LaunchedEffect(dirty) { if (dirty > 0) { delay(1200); save() } }
    // Al pasar a segundo plano se guarda ya (sin esperar la pausa de 1,2 s): si el sistema mata el proceso no se pierde lo último escrito.
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    var savedAt by remember { mutableIntStateOf(0) }
    val enPagina = remember { booleanArrayOf(false) }   // hasta volver a la página guardada no se pisa con la primera
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, ev -> if (ev == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
            if (enPagina[0]) prefs.edit().putInt("pag_$id", pageIdx).apply()
            if (dirty != savedAt) { savedAt = dirty; save(false) } } }
        owner.lifecycle.addObserver(obs); onDispose { owner.lifecycle.removeObserver(obs) } }
    DisposableEffect(repo) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        repo.onSaveError = { e -> main.post { android.widget.Toast.makeText(ctx, "No se pudo guardar: ${e.message ?: e.javaClass.simpleName}", android.widget.Toast.LENGTH_LONG).show() } }
        onDispose { repo.onSaveError = null } }
    // «Seguir»: se recuerda el último cuaderno y la página en la que ibas
    LaunchedEffect(id) { Repo.abierto = id; prefs.edit().putString("ultimo", id).apply()
        val p = prefs.getInt("pag_$id", 0)
        if (p in 1 until nb.pages.size) { delay(250); view.scrollToPage(p); delay(450) }
        enPagina[0] = true }
    DisposableEffect(Unit) {
        val keyHandler: (android.view.KeyEvent) -> Boolean = { e ->
            val c = e.keyCode
            val sys = c == android.view.KeyEvent.KEYCODE_BACK || c == android.view.KeyEvent.KEYCODE_VOLUME_UP || c == android.view.KeyEvent.KEYCODE_VOLUME_DOWN
            when {
                learning && !sys -> { if (e.action == android.view.KeyEvent.ACTION_UP) { learned = c; prefs.edit().putInt("tapCode", c).apply(); learning = false }; true }
                c == learned || c in StylusKeys.NATIVE -> { if (e.action == android.view.KeyEvent.ACTION_UP) onDoubleTap(); true }
                else -> false
            }
        }
        StylusKeys.handler = keyHandler
        onDispose { if (StylusKeys.handler === keyHandler) StylusKeys.handler = null
            val grababa = audio.recording; audio.release()
            // abrir y cerrar sin tocar nada no reescribe el cuaderno (ni le cambia la fecha, ni lo vuelve a subir)
            if (dirty > 0 || grababa) save(true)
            if (Repo.abierto == id) Repo.abierto = null
            prefs.edit().putBoolean("stylusOnly", stylusOnly).apply { if (enPagina[0]) putInt("pag_$id", pageIdx) }.apply() } }

    Scaffold(
        // con la vista LaTeX abierta la barra del editor se oculta: antes se pintaba encima de la cabecera de la vista
        topBar = { if (!latexView) {
            TopAppBar(
                title = { Pill { Text(nb.title, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), maxLines = 1, style = MaterialTheme.typography.titleMedium) } },
                navigationIcon = { Pill(Modifier.padding(start = 8.dp)) { IconButton(onBack) { Icon(ArsIcons.Back, "Atrás") } } },
                actions = { Pill(Modifier.padding(end = 8.dp)) {
                    // en un teléfono angosto la barra taparía «Atrás»: íconos más juntos y audífonos solo si hay grabaciones
                    val angosto = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 440
                    val mi = if (angosto) Modifier.size(44.dp) else Modifier
                    IconButton({ if (audio.recording) { audio.stopRec(); dirty++ } else micPerm.launch(android.Manifest.permission.RECORD_AUDIO) }, mi) {
                        Icon(if (audio.recording) ArsIcons.Stop else ArsIcons.Mic, "Grabar", tint = if (audio.recording) Brand else LocalContentColor.current) }
                    if (audio.recording && com.arsnova.fx.fxOn("audiorecorder")) com.arsnova.fx.OndaAudio(true, Modifier.align(Alignment.CenterVertically).size(70.dp, 24.dp), Brand)
                    // los controles no se mueven: sin grabaciones se ve apagado, no desaparece
                    if (!angosto || nb.recs.isNotEmpty()) IconButton({ audio.open = !audio.open }, mi, enabled = nb.recs.isNotEmpty()) { Icon(ArsIcons.Headphones, "Reproducir") }
                    IconButton({ finding = !finding }, mi) { Icon(ArsIcons.Search, "Buscar en la nota") }
                    if (!angosto) {
                        IconButton({ zoomWin = !zoomWin }, mi) { Icon(ArsIcons.ZoomBox, "Ventana de zoom", tint = if (zoomWin) Brand else LocalContentColor.current) }
                        IconButton({ regla = !regla }, mi) { Icon(ArsIcons.Ruler, "Regla", tint = if (regla) Brand else LocalContentColor.current) }
                    }
                    if (com.arsnova.fx.fxOn("timers")) TemporizadorEditor()
                    Box { TextButton({ zoomMenu = true }) { if (com.arsnova.fx.fxOn("nf_zoom")) com.arsnova.fx.NumeroFlow(zoom, MaterialTheme.typography.labelLarge, sufijo = " %") else Text("$zoom %", style = MaterialTheme.typography.labelLarge) }
                        DropdownMenu(zoomMenu, { zoomMenu = false }) {
                            DropdownMenuItem({ Text("Ajustar al ancho") }, { view.zoomTo(100); zoomMenu = false }, leadingIcon = { Icon(ArsIcons.Fit, null) })
                            (listOf(150, 200, 300) + zooms).distinct().sorted().forEach { z ->
                                DropdownMenuItem({ Text("$z %") }, { view.zoomTo(z); zoomMenu = false },
                                    trailingIcon = if (z in zooms) { { IconButton({ zooms = zooms - z; prefs.edit().putString("zooms", zooms.joinToString(",")).apply() }) { Icon(ArsIcons.Close, "Quitar", Modifier.size(16.dp)) } } } else null) }
                            DropdownMenuItem({ Text("Guardar zoom actual ($zoom %)") }, { zooms = (zooms + zoom).distinct(); prefs.edit().putString("zooms", zooms.joinToString(",")).apply(); zoomMenu = false }, leadingIcon = { Icon(ArsIcons.Star, null) })
                            DropdownMenuItem({ Text("Bloquear zoom") }, { zoomLock = !zoomLock; prefs.edit().putBoolean("zoomLock", zoomLock).apply() }, trailingIcon = { Checkbox(zoomLock, null) })
                        } }
                    TextButton({ pages = true }) { if (com.arsnova.fx.fxOn("nf_page")) com.arsnova.fx.NumeroFlowGrupo(pageIdx + 1, nb.pages.size, MaterialTheme.typography.labelLarge, sep = "/") else Text("${pageIdx + 1}/${nb.pages.size}", style = MaterialTheme.typography.labelLarge) }
                    IconButton({ menu = true }, mi) { Icon(ArsIcons.MoreV, "Menú de la nota") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Añadir página") }, { nb.pages.add(pageIdx + 1, nb.pages[pageIdx].next()); view.pagesChanged(); view.scrollToPage(pageIdx + 1); dirty++; menu = false },
                            leadingIcon = { Icon(ArsIcons.PageAdd, null) })
                        if (nb.pages.size > 1) DropdownMenuItem({ Text("Eliminar página") }, {
                            menu = false
                            // no se puede deshacer: si la página tiene algo, se pregunta antes
                            val p = nb.pages[pageIdx]
                            if (p.strokes.isEmpty() && p.items.isEmpty() && p.bg == null && p.tex.isBlank()) quitarPagina() else borrarPagina = true
                        }, leadingIcon = { Icon(ArsIcons.Trash, null) })
                        DropdownMenuItem({ Text("Plantilla: ${nb.pages[pageIdx].template.label()}") }, {
                            val p = nb.pages[pageIdx]; p.template = Template.entries[(p.template.ordinal + 1) % Template.entries.size]
                            view.fit(); dirty++
                        }, leadingIcon = { Icon(ArsIcons.Grid, null) })
                        DropdownMenuItem({ Text("Solo lápiz (rechazo de palma)") }, { stylusOnly = !stylusOnly },
                            leadingIcon = { Icon(ArsIcons.Pen, null) }, trailingIcon = { if (com.arsnova.fx.fxOn("checkbox")) com.arsnova.fx.CasillaCoss(stylusOnly, color = Brand) else Checkbox(stylusOnly, null) })
                        DropdownMenuItem({ Text("Configurar doble toque del lápiz") }, { learning = true; menu = false },
                            leadingIcon = { Icon(ArsIcons.Edit, null) })
                        DropdownMenuItem({ Text("Ajustar a pantalla") }, { view.fit(); menu = false }, leadingIcon = { Icon(ArsIcons.Fit, null) })
                        DropdownMenuItem({ Text(if (zoomWin) "Cerrar ventana de zoom" else "Ventana de zoom") }, { zoomWin = !zoomWin; menu = false }, leadingIcon = { Icon(ArsIcons.ZoomBox, null) })
                        DropdownMenuItem({ Text(if (regla) "Quitar regla" else "Regla") }, { regla = !regla; menu = false }, leadingIcon = { Icon(ArsIcons.Ruler, null) })
                        DropdownMenuItem({ Text("Resumen y tarjetas (IA)") }, { menu = false; runAi() }, leadingIcon = { Icon(ArsIcons.Sparkle, null) })
                        DropdownMenuItem({ Text("Vista LaTeX") }, { menu = false; latexView = true }, leadingIcon = { Icon(ArsIcons.Sigma, null) })
                        DropdownMenuItem({ Text("Exportar PDF") }, { exportPdf(ctx, nb); menu = false }, leadingIcon = { Icon(ArsIcons.Export, null) })
                    }
                } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
            )
        } },
    ) { pad ->
        val topPx = with(androidx.compose.ui.platform.LocalDensity.current) { pad.calculateTopPadding().toPx() }
        SideEffect { if (view.topInset != topPx) { view.topInset = topPx; view.fit() } }
        val topPad = pad.calculateTopPadding()
        Box(Modifier.fillMaxSize().onSizeChanged { boxW = it.width.toFloat(); boxH = it.height.toFloat() }) {
            AndroidView({ c -> android.widget.FrameLayout(c).apply {
                (view.parent as? android.view.ViewGroup)?.removeView(view); addView(view)
                wetView?.let { w -> (w.parent as? android.view.ViewGroup)?.removeView(w); w.isClickable = false; w.isFocusable = false; addView(w) } } }, Modifier.fillMaxSize())
            if (zoomWin && !latexView) {
                val alto = with(density) { (boxH * 0.28f).toDp() }
                Pill(Modifier.align(Alignment.BottomEnd).padding(bottom = zoomInset + alto + 8.dp, end = 12.dp)) {
                    IconButton({ view.zoomWindowResize(1.25f) }) { Text("−", style = MaterialTheme.typography.headlineSmall) }
                    IconButton({ view.zoomWindowResize(0.8f) }) { Icon(ArsIcons.Add, "Más aumento") }
                    IconButton({ view.zoomWindowBack() }) { Icon(ArsIcons.Back, "Retroceder") }
                    IconButton({ view.zoomWindowNext() }) { Icon(ArsIcons.Forward, "Avanzar") }
                    IconButton({ view.zoomWindowNewLine() }) { Text("↵", style = MaterialTheme.typography.headlineSmall) }
                    IconButton({ zoomWin = false }) { Icon(ArsIcons.Close, "Cerrar la ventana de zoom") }
                }
            }
            if (pages) PageGrid(nb, pageIdx, { view.scrollToPage(it); pages = false }, { nb.pages.add(nb.pages.last().next()); view.pagesChanged(); view.scrollToPage(nb.pages.size - 1); dirty++; pages = false }) { pages = false }
            editing?.takeIf { it.first.kind == 2 }?.let { (item, isNew) ->
                FormulaDialog(item.text, { editing = null }) { t -> lastFix?.takeIf { it.first == item.id && t.isNotBlank() && t.replace(" ", "") != it.third.replace(" ", "") }?.let { f ->
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) { com.arsnova.data.Dictado.add(ctx, f.second, t, "correccion", f.third) }; lastFix = null }
                    view.commitText(item, t, isNew); view.refresh(); dirty++; editing = null } }
            editing?.takeIf { it.first.kind != 2 }?.let { (item, isNew) ->
                var txt by remember(item) { mutableStateOf(item.text) }
                var size by remember(item) { mutableFloatStateOf(item.size) }
                var align by remember(item) { mutableIntStateOf(item.align) }
                var bold by remember(item) { mutableStateOf(item.bold) }
                AlertDialog({ editing = null }, title = { Text(if (isNew) "Nuevo texto" else "Editar texto") },
                    text = { Column {
                        OutlinedTextField(txt, { txt = it }, Modifier.fillMaxWidth(), minLines = 3)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                            listOf(28f to "S", 40f to "M", 60f to "L", 88f to "XL").forEach { (v, l) -> FilterChip(size == v, { size = v }, { Text(l) }) }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                            listOf(ArsIcons.AlignLeft, ArsIcons.AlignCenter, ArsIcons.AlignRight).forEachIndexed { i, ic ->
                                IconToggleButton(align == i, { align = i }) { Icon(ic, null) } }
                            IconToggleButton(bold, { bold = it }) { Icon(ArsIcons.Bold, "Negrita") }
                        }
                    } },
                    confirmButton = { TextButton({ item.size = size; item.align = align; item.bold = bold; view.commitText(item, txt, isNew); view.refresh(); dirty++; editing = null }) { Text("Listo") } },
                    dismissButton = { TextButton({ editing = null }) { Text("Cancelar") } })
            }
            if (askKey) {
                var k by remember { mutableStateOf("") }
                AlertDialog({ askKey = false }, title = { Text("Clave de API") },
                    text = { Column { Text("Descarga la IA en el dispositivo desde Ajustes (sin internet, gratis) o pega una clave de Gemini (gratis en aistudio.google.com/apikey) o de Claude."); OutlinedTextField(k, { k = it }, singleLine = true, modifier = Modifier.padding(top = 8.dp)) } },
                    confirmButton = { TextButton({ com.arsnova.Secreto.poner(prefs.edit(), "aiKey", k.trim()).apply(); askKey = false; runAi() }) { Text("Guardar") } },
                    dismissButton = { TextButton({ askKey = false }) { Text("Cancelar") } })
            }
            aiOut?.let { out ->
                AlertDialog({ aiOut = null }, title = { Text("Resumen y tarjetas") },
                    text = { if (out == "…") ProgresoLinea(null, Modifier.fillMaxWidth()) else Text(out, Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) },
                    confirmButton = { if (out != "…" && !out.startsWith("Error") ) TextButton({
                        val p = Page(System.nanoTime(), Template.BLANK); p.items.add(Item(System.nanoTime(), 0, 80f, 80f, InkR.PAGE_W - 160f, text = out, size = 30f))
                        nb.pages.add(p); view.pagesChanged(); view.scrollToPage(nb.pages.size - 1); dirty++; aiOut = null }) { Text("Insertar como página") } },
                    dismissButton = { TextButton({ aiOut = null }) { Text("Cerrar") } })
            }
            if (learning) Surface(Modifier.align(Alignment.TopCenter).padding(top = topPad + 8.dp), // bajo la barra superior: encima de ella no se podía pulsar «Cancelar»
                 shape = squircle(20), shadowElevation = 8.dp, color = MaterialTheme.colorScheme.primary) {
                Row(Modifier.padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Haz doble toque en tu lápiz ahora…", color = MaterialTheme.colorScheme.onPrimary)
                    TextButton({ learning = false }) { Text("Cancelar", color = MaterialTheme.colorScheme.onPrimary) }
                }
            }
            if (editBar) BarEditor(slots, grouped, barArt, { l -> slots = l; Slots.save(prefs, l); active = active.coerceIn(0, l.size - 1); lastPen = l.indexOfFirst { it.tool == Tool.PEN }.coerceAtLeast(0) },
                { grouped = it; prefs.edit().putBoolean("grouped", it).apply() }, { barArt = it; prefs.edit().putBoolean("barArt", it).apply() }) { editBar = false }
            // Un solo panel a la vez: abrir uno cierra los demás (antes se apilaban, se tapaban entre sí y se salían por arriba)
            LaunchedEffect(picker != null) { if (picker != null) { showSettings = false; lines = false; palMenu = false } }
            LaunchedEffect(showSettings) { if (showSettings) { picker = null; lines = false; palMenu = false } }
            LaunchedEffect(lines) { if (lines) { picker = null; showSettings = false; palMenu = false } }
            LaunchedEffect(palMenu) { if (palMenu) { picker = null; showSettings = false; lines = false } }
            // Atrás cierra primero lo que esté abierto, en vez de salir de la nota
            androidx.activity.compose.BackHandler(picker != null || showSettings || lines || palMenu || editBar || wheelAt != null || learning) {
                picker = null; showSettings = false; lines = false; palMenu = false; editBar = false; wheelAt = null; learning = false }
            if (palMenu) PaletteMenu(autoMin, !stylusOnly, beautify, { autoMin = it; prefs.edit().putBoolean("autoMin", it).apply() },
                { stylusOnly = !it; prefs.edit().putBoolean("stylusOnly", !it).apply() }, { beautify = it; prefs.edit().putBoolean("beautify", it).apply() },
                { palMenu = false; lines = true }, { palMenu = false; showSettings = true }, { palMenu = false; editBar = true },
                dockAlign(dock), dockPad(dock, topPad, barArt)) { palMenu = false }
            if (stickers) AlertDialog({ stickers = false }, confirmButton = { TextButton({ stickers = false }) { Text("Cerrar") } }, title = { Text("Stickers") }, text = {
                Column { "⭐️🌟✨💡📌📎✏️📚📝✅❌❗️❓💯🔥❤️💙💚💛💜🌸🌿🍀☀️🌙⚡️🎯🎓🧪🧬⚗️🔬📐📏🧠💭🗓️⏰🎉👍👀🙌".let { str ->
                    val list = java.text.BreakIterator.getCharacterInstance().let { bi -> bi.setText(str); var st = bi.first(); val out = ArrayList<String>(); var en = bi.next(); while (en != java.text.BreakIterator.DONE) { out += str.substring(st, en); st = en; en = bi.next() }; out }
                    list.chunked(8).forEach { row -> Row { row.forEach { e -> Text(e, Modifier.weight(1f).clickable { view.addSticker(e); stickers = false }.padding(6.dp), style = MaterialTheme.typography.headlineSmall) } } }
                } }
            })
            if (lines) LinesSheet(nb.pages[pageIdx].template, { t -> nb.pages.forEach { it.template = t }; view.refresh(); dirty++; lines = false }) { lines = false }
            val panelAlign = dockAlign(dock)
            val panelPad = dockPad(dock, topPad, barArt)
            // el panel nunca es más alto que el hueco libre entre la barra superior y la de herramientas
            val panelMax = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp - topPad - (if (dock == 0 || dock == 2) (if (barArt) 148.dp else 98.dp) else 0.dp) - 40.dp).coerceIn(260.dp, 640.dp)
            Column(Modifier.align(panelAlign).navigationBarsPadding().padding(panelPad).padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                AnimatedVisibility(audio.open) { AudioBar(audio, nb.recs) }
                AnimatedVisibility(picker != null, enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(dampingRatio = 0.75f, stiffness = 500f), 0.85f, androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)),
                    exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.scaleOut(targetScale = 0.9f)) {
                    val k = picker ?: -1
                    ColorPopover(if (k < 0) color else swatches[k], swatches, { c ->
                        if (k >= 0) { swatches = swatches.toMutableList().also { it[k] = c or 0xFF000000.toInt() }; Slots.saveSwatches(prefs, swatches) }
                        else if (slot.tool == Tool.PEN || slot.tool == Tool.HIGHLIGHTER) { updSlot(slot.copy(color = c)); if (hasSel) view.recolorSelection(c) } else setColor(c)
                    }, { c -> swatches = (swatches.drop(1) + c); Slots.saveSwatches(prefs, swatches) }) { picker = null }
                }
                AnimatedVisibility(shapeTool > 0 && slot.tool == Tool.PEN && !textTool && !collapsed && !showSettings && picker == null) { ShapeStrip(shapeTool, shapeFill, { shapeFill = it; prefs.edit().putBoolean("shapeFill", it).apply() }) { shapeTool = it } }
                AnimatedVisibility(showSettings && !collapsed,
                    enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(dampingRatio = 0.7f, stiffness = 500f), 0.85f, androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)),
                    exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.scaleOut(targetScale = 0.9f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f))) {
                    ToolSettings(slot, swatches, shapesOn, prefs, { shapesOn = it; prefs.edit().putBoolean("shapes", it).apply() }, ::updSlot, maxH = panelMax,
                        onAction = { a -> when (a) { "sync" -> sync++; "tapeShow" -> view.tapesAll(true); "tapeHide" -> view.tapesAll(false); "tapeClear" -> view.removeTapes(); "clearPage" -> view.clearPage()
                            "tapeClearAll" -> { nb.pages.forEach { pg -> pg.strokes.removeAll { it.style == 11 } }; view.refresh(); dirty++ } } },
                        onFav = { slots = slots + slot.copy(); Slots.save(prefs, slots); android.widget.Toast.makeText(ctx, "Guardado como favorito: está en la barra y en la rueda", android.widget.Toast.LENGTH_SHORT).show() }) { picker = -1 }
                }
                if (hayCopia && !hasSel && slot.tool == Tool.LASSO) Pill(Modifier.padding(bottom = 10.dp)) {
                    TextButton(view::pasteClipboard) { Icon(ArsIcons.Copy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Pegar") }
                }
                AnimatedVisibility(hasSel, enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(dampingRatio = 0.7f, stiffness = 520f), 0.85f),
                    exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.scaleOut(targetScale = 0.9f)) {
                    Pill(Modifier.padding(bottom = 10.dp).horizontalScroll(rememberScrollState())) {
                        TextButton(view::duplicateSelection) { Icon(ArsIcons.Copy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Duplicar") }
                        TextButton({ view.copySelection(); hayCopia = true; android.widget.Toast.makeText(ctx, "Copiado: ve a la hoja que quieras y toca Pegar con el lazo", android.widget.Toast.LENGTH_SHORT).show() }) { Text("Copiar") }
                        TextButton({ view.cutSelection(); hayCopia = true }) { Text("Cortar") }
                        TextButton({ view.toggleGroup(); agrupada = view.selectionGrouped() }) { Text(if (agrupada) "Desagrupar" else "Agrupar") }
                        TextButton({ view.reorderSelection(true) }) { Text("Al frente") }
                        TextButton({ view.reorderSelection(false) }) { Text("Atrás") }
                        TextButton({ if (!view.beautifySelection(com.arsnova.ink.Embellecer.cargar(prefs))) android.widget.Toast.makeText(ctx, "Selecciona escritura a mano para embellecerla", android.widget.Toast.LENGTH_SHORT).show() }) {
                            Icon(ArsIcons.Sparkle, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Embellecer") }
                        TextButton({ converting = true; scope.launch {
                            val t = com.arsnova.ink.Recognizer.recognize(view.selectedStrokes())
                            converting = false
                            if (t.isBlank()) android.widget.Toast.makeText(ctx, "No se reconoció texto (la primera vez se descarga el modelo, ~20 MB)", android.widget.Toast.LENGTH_LONG).show()
                            else view.replaceSelectionWithText(t)
                        } }, enabled = !converting) { Icon(ArsIcons.Text, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("A texto") }
                        // A fórmula: modelo en el dispositivo (port del de AbelNotes), sin internet ni clave
                        TextButton({ converting = true; scope.launch {
                            val src = view.selectedStrokes().filter { it.style != 11 }.map { st -> FloatArray(st.pts.size / 3 * 2) { i -> st.pts[(i / 2) * 3 + (i % 2)] } }
                            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching { com.arsnova.ink.MathInk.get(ctx)?.recognize(src) }.getOrNull() }
                            converting = false
                            if (r == null || r.latex.isBlank()) android.widget.Toast.makeText(ctx, "No se pudo leer la fórmula" + (com.arsnova.ink.MathInk.error?.let { " ($it)" } ?: ""), android.widget.Toast.LENGTH_LONG).show()
                            else { view.replaceSelectionWithFormula(r.latex)?.let { lastFix = Triple(it.id, src, r.latex) }
                                if (r.confidence < 0.5f) android.widget.Toast.makeText(ctx, "Revisa la fórmula: no estoy seguro. Tócala con el texto para corregirla, o deshaz para recuperar la tinta", android.widget.Toast.LENGTH_LONG).show() }
                        } }, enabled = !converting) { Icon(ArsIcons.Sigma, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("A fórmula") }
                        if (!com.arsnova.Secreto.leer(prefs, "aiKey").isNullOrBlank()) TextButton({
                            val key = com.arsnova.Secreto.leer(prefs, "aiKey")!!
                            run { converting = true; scope.launch {
                                val r = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Ai.latex(key, view.selectionPng()!!) } }
                                converting = false
                                r.onSuccess { view.replaceSelectionWithFormula(it) }.onFailure { android.widget.Toast.makeText(ctx, "No se pudo convertir: ${it.message}", android.widget.Toast.LENGTH_LONG).show() } } }
                        }, enabled = !converting) { Icon(ArsIcons.Sigma, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Con IA") }
                        TextButton(view::deleteSelection) { Icon(ArsIcons.Trash, null, Modifier.size(18.dp), tint = Brand); Spacer(Modifier.width(6.dp)); Text("Eliminar", color = Brand) }
                    }
                }
            }
            AnimatedVisibility(finding, Modifier.align(Alignment.TopCenter).padding(top = topPad + 6.dp),
                enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { -it / 2 }, exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { -it / 2 }) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Pill {
                        Icon(ArsIcons.Search, null, Modifier.padding(start = 12.dp).size(20.dp), tint = Ars.Muted)
                        val fr = remember { androidx.compose.ui.focus.FocusRequester() }
                        LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
                        Box(Modifier.width(if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 480) 124.dp else 260.dp).padding(horizontal = 10.dp, vertical = 12.dp)) {
                            if (query.isEmpty()) Text("Buscar en esta nota", color = Ars.Muted, maxLines = 1)
                            androidx.compose.foundation.text.BasicTextField(query, { query = it }, Modifier.fillMaxWidth().focusRequester(fr), singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ars.Text), cursorBrush = androidx.compose.ui.graphics.SolidColor(Ars.Text),
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { go(hitIdx + 1) }))
                        }
                        Text(if (hits.isEmpty()) (if (query.trim().length < 2) "" else "0") else "${hitIdx + 1}/${hits.size}", color = Ars.Muted, style = MaterialTheme.typography.labelLarge)
                        IconButton({ go(hitIdx - 1) }, enabled = hits.size > 1) { Icon(ArsIcons.Up, "Anterior") }
                        IconButton({ go(hitIdx + 1) }, enabled = hits.size > 1) { Icon(ArsIcons.Down, "Siguiente") }
                        IconButton({ finding = false }) { Icon(ArsIcons.Close, "Cerrar") }
                    }
                    val leyendo = indexing != null
                    val note = indexing?.let { "Leyendo tu letra… página $it" } ?: com.arsnova.ink.Recognizer.error?.let { "El reconocimiento de escritura no está disponible ($it). Revísalo en Ajustes." }
                    if (note != null) Pill(Modifier.padding(top = 6.dp)) { if (leyendo) Orbita(Modifier.padding(start = 12.dp).size(18.dp)); Text(note, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium, color = Ars.Muted) }
                }
            }
            // ---- Barra: se arrastra del tirador a cualquiera de los cuatro bordes; minimizada es un botón que se mueve libremente.
            var drag by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            var gripAt by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            var finger by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
            fun zone(f: androidx.compose.ui.geometry.Offset) = when { f.x < boxW * 0.16f -> 1; f.x > boxW * 0.84f -> -1; f.y < boxH * 0.4f -> 2; else -> 0 }
            val handle = Modifier.onGloballyPositioned { gripAt = it.positionInRoot() }.pointerInput(Unit) {
                detectDragGestures(onDragStart = { finger = gripAt + it; showSettings = false; picker = null }, onDragCancel = { drag = androidx.compose.ui.geometry.Offset.Zero; finger = null }, onDragEnd = {
                    finger?.let { f -> val z = zone(f); if (z != dock) { dock = z; prefs.edit().putInt("dock", z).apply(); view.tacto(Tacto.ELEGIR) } }
                    drag = androidx.compose.ui.geometry.Offset.Zero; finger = null
                }) { c, d -> c.consume(); drag += d; finger = gripAt + c.position }
            }
            fun dockMod(d: Int) = Modifier.align(dockAlign(d)).navigationBarsPadding().padding(top = if (d == 2) topPad else 0.dp).padding(12.dp)
            val target = finger?.let { zone(it) }
            AnimatedVisibility(target != null && target != dock, dockMod(target ?: 0),
                enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(initialScale = 0.9f), exit = androidx.compose.animation.fadeOut()) {
                val horiz = target == 0 || target == 2
                Box(Modifier.size(if (horiz) 420.dp else 60.dp, if (horiz) 60.dp else 420.dp).clip(squircle(28)).background(Ars.Text.copy(alpha = 0.10f)).border(1.5.dp, Ars.Text.copy(alpha = 0.35f), squircle(28)))
            }
            val lift by androidx.compose.animation.core.animateFloatAsState(if (finger != null) 1.04f else 1f, androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 500f), label = "lift")
            AnimatedVisibility(!collapsed, dockMod(dock).offset { androidx.compose.ui.unit.IntOffset(drag.x.toInt(), drag.y.toInt()) }.graphicsLayer { scaleX = lift; scaleY = lift },
                enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(dampingRatio = 0.7f, stiffness = 480f), 0.7f),
                exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)) + androidx.compose.animation.scaleOut(targetScale = 0.7f)) {
                AppleToolbar(slots, if (textTool) -1 else active, swatches, canUndo, canRedo, ::pick, view::undo, view::redo, ::setColor, { picker = it }, { picker = -1 },
                    insertMenu = { open, close ->
                        DropdownMenu(open, close) {
                            DropdownMenuItem({ Text("Texto") }, { textTool = true; showSettings = false; close() }, leadingIcon = { Icon(ArsIcons.Text, null) })
                            DropdownMenuItem({ Text("Fórmula (LaTeX)") }, { close(); editing = view.centerItem(2, 46f, if (slot.tool == Tool.PEN) slot.color or 0xFF000000.toInt() else 0xFF1D1B18.toInt()) to true }, leadingIcon = { Icon(ArsIcons.Sigma, null) })
                            DropdownMenuItem({ Text("Imagen") }, { close(); pickImg.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }, leadingIcon = { Icon(ArsIcons.Image, null) })
                            DropdownMenuItem({ Text("Página") }, { close(); nb.pages.add(pageIdx + 1, nb.pages[pageIdx].next()); view.pagesChanged(); view.scrollToPage(pageIdx + 1); dirty++ }, leadingIcon = { Icon(ArsIcons.PageAdd, null) })
                            DropdownMenuItem({ Text("Líneas y cuadrículas") }, { close(); lines = true }, leadingIcon = { Icon(ArsIcons.Grid, null) })
                            DropdownMenuItem({ Text("Formas") }, { close(); textTool = false; showSettings = false; if (shapeTool == 0) shapeTool = 3
                                if (slot.tool != Tool.PEN) { active = lastPen.coerceIn(0, slots.size - 1); prefs.edit().putInt("slot", active).apply() } }, leadingIcon = { Icon(ArsIcons.Shapes, null) })
                            DropdownMenuItem({ Text("Stickers") }, { close(); stickers = true }, leadingIcon = { Icon(ArsIcons.Smile, null) })
                        }
                    }, onMore = { palMenu = true }, onCollapse = { collapsed = true; showSettings = false; picker = null }, dock = dock, handle = handle, grouped = grouped, penIdx = lastPen, art = barArt, onMove = ::moveSlot)
            }
            // abrir el dial o el editor de barra cierra lo demás (antes quedaban encima unos de otros)
            LaunchedEffect(wheelAt != null, editBar) { if (wheelAt != null || editBar) { palMenu = false; picker = null; showSettings = false; lines = false }
                if (wheelAt != null) wheelPen = (if (slot.tool == Tool.PEN) active else lastPen).coerceIn(0, slots.size - 1) }
            wheelAt?.let { at ->
                // «Todos los lápices»: el anillo ofrece cada tipo de lápiz y herramienta, esté o no en la barra
                fun same(a: Slot, b: Slot) = a.tool == b.tool && (a.tool != Tool.PEN || Slots.base(a.style) == Slots.base(b.style))
                val wp = slots.getOrNull(wheelPen)?.takeIf { it.tool == Tool.PEN }
                val catalog = if (!wheelAll) slots else Slots.penOrder.map { st -> slots.firstOrNull { it.tool == Tool.PEN && Slots.base(it.style) == st } ?: (wp?.copy(style = st) ?: Slots.fresh(Tool.PEN, st)) } +
                    listOf(Tool.HIGHLIGHTER, Tool.ERASER, Tool.LASSO, Tool.TAPE, Tool.LASER).map { t -> slots.firstOrNull { it.tool == t } ?: Slots.fresh(t) }
                key(wheelAll) { ToolWheel(at, catalog, if (textTool) -1 else if (!wheelAll) active else catalog.indexOfFirst { same(it, slot) }, swatches, canUndo, canRedo,
                    onSlot = { j -> textTool = false; showSettings = false
                        if (!wheelAll) active = j else catalog.getOrNull(j)?.let { c -> val k = slots.indexOfFirst { same(it, c) }
                            if (k >= 0) active = k
                            else if (wp != null) { slots = slots.toMutableList().also { it[wheelPen] = it[wheelPen].copy(style = c.style) }; active = wheelPen; Slots.save(prefs, slots) }  // el lápiz en uso cambia de tipo
                            else { slots = slots + c; active = slots.size - 1; Slots.save(prefs, slots) } }
                        prefs.edit().putInt("slot", active).apply() },
                    onColor = { setColor(it) }, onPicker = { picker = -1 }, onWidth = { w -> updSlot(slots[active.coerceIn(0, slots.size - 1)].copy(width = w)) }, onUndo = view::undo, onRedo = view::redo,
                    onEdit = { editBar = true }, all = wheelAll, onAll = { wheelAll = it; prefs.edit().putBoolean("wheelAll", it).apply() }) { wheelAt = null } } }
            if (latexView) {
                val pg = nb.pages[pageIdx.coerceIn(0, nb.pages.size - 1)]
                // formato y datos del documento, guardados por cuaderno; el autor se recuerda de un cuaderno a otro
                val P = com.arsnova.ink.Plantillas
                var datos by remember { mutableStateOf(runCatching { kotlinx.serialization.json.Json.decodeFromString<com.arsnova.ink.Plantillas.Datos>(prefs.getString("doc_${nb.id}", "")!!) }
                    .getOrElse { com.arsnova.ink.Plantillas.Datos(titulo = nb.title, autor = prefs.getString("docAutor", "")!!) }) }
                var estilo by remember { mutableStateOf(runCatching { com.arsnova.ink.Plantillas.Estilo.valueOf(datos.estilo) }.getOrDefault(com.arsnova.ink.Plantillas.Estilo.ARTICULO)) }
                fun guardarDatos(d: com.arsnova.ink.Plantillas.Datos) { datos = d; prefs.edit().putString("doc_${nb.id}", kotlinx.serialization.json.Json.encodeToString(com.arsnova.ink.Plantillas.Datos.serializer(), d)).putString("docAutor", d.autor).apply() }
                // como un proyecto nuevo de Overleaf: si la página aún no tiene LaTeX, arranca con el documento base
                var tex by remember(pg) { mutableStateOf(pg.tex.ifBlank { P.documento(estilo, datos, "") }) }
                fun armar(cuerpo: String) = P.documento(estilo, datos, cuerpo)
                fun poner(t: String) { tex = t; pg.tex = t; dirty++ }
                val sheet = remember(pg) { InkR.render(pg, 0.7f).asImageBitmap() }
                val hasKey = remember { !com.arsnova.Secreto.leer(prefs, "aiKey").isNullOrBlank() }
                fun convert() {
                    val key = com.arsnova.Secreto.leer(prefs, "aiKey") ?: return
                    texBusy = true; val bmp = InkR.render(pg, 0.85f); scope.launch {
                        val r = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { val o = java.io.ByteArrayOutputStream(); bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o); bmp.recycle(); Ai.latexDoc(key, o.toByteArray()) } }
                        texBusy = false
                        r.onSuccess { poner(armar(P.cuerpo(it))) }.onFailure { android.widget.Toast.makeText(ctx, "No se pudo convertir: ${it.message}", android.widget.Toast.LENGTH_LONG).show() } }
                }
                fun local(pages: List<com.arsnova.data.Page>) { texBusy = true; scope.launch {
                    // sin internet: el decisor separa texto, fórmulas y dibujos, y cada parte la lee su reconocedor
                    val r = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { pages.map { com.arsnova.ink.PageLatex.convert(ctx, it, nb.title) } } }; texBusy = false
                    r.onSuccess { os -> val t = os.sumOf { it.text }; val m = os.sumOf { it.math }; val d = os.sumOf { it.drawings }
                        if (t + m == 0) android.widget.Toast.makeText(ctx, com.arsnova.ink.Recognizer.error?.let { "Reconocimiento no disponible: $it" } ?: "No encontré texto ni fórmulas", android.widget.Toast.LENGTH_LONG).show()
                        else { poner(armar(os.joinToString("\n\n") { it.tex.trim() })); review = os.flatMap { it.groups }
                            android.widget.Toast.makeText(ctx, "$t renglones de texto · $m fórmulas" + (if (d > 0) " · $d dibujos" else ""), android.widget.Toast.LENGTH_SHORT).show() } }
                        .onFailure { android.widget.Toast.makeText(ctx, "No se pudo convertir: ${it.message}", android.widget.Toast.LENGTH_LONG).show() } } }
                LatexPane(nb.title, sheet, tex, texBusy, hasKey, estilo, datos,
                    onFormato = { e, d -> guardarDatos(d.copy(estilo = e.name)); estilo = e; poner(P.documento(e, datos, P.cuerpo(tex))) },
                    onTranscribe = { local(listOf(pg)) }, onWhole = { local(nb.pages.toList()) },
                    onTex = { poner(it) }, onConvert = { if (hasKey) convert() },
                    onExport = { exportTex(tex) }, onReview = if (review.isNotEmpty()) ({ reviewing = true }) else null) { latexView = false }
                if (reviewing) com.arsnova.ui.RevisarDecisor(review) { reviewing = false }
            }
            if (collapsed) {
                // posición libre, guardada como fracción de la pantalla
                var mp by remember { mutableStateOf(androidx.compose.ui.geometry.Offset(prefs.getFloat("miniX", 0.5f), prefs.getFloat("miniY", 0.93f))) }
                val pop = remember { androidx.compose.animation.core.Animatable(0.5f) }
                LaunchedEffect(Unit) { pop.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 460f)) }
                val szPx = with(androidx.compose.ui.platform.LocalDensity.current) { 60.dp.toPx() }
                Surface(Modifier.offset { androidx.compose.ui.unit.IntOffset(((boxW - szPx) * mp.x).toInt(), ((boxH - szPx) * mp.y).toInt()) }.size(60.dp)
                    .graphicsLayer { scaleX = pop.value; scaleY = pop.value }
                    .pointerInput(Unit) { detectDragGestures(onDragEnd = { prefs.edit().putFloat("miniX", mp.x).putFloat("miniY", mp.y).apply() }) { c, d -> c.consume()
                        mp = androidx.compose.ui.geometry.Offset((mp.x + d.x / (boxW - szPx).coerceAtLeast(1f)).coerceIn(0f, 1f), (mp.y + d.y / (boxH - szPx).coerceAtLeast(1f)).coerceIn(0.08f, 0.97f)) } }
                    .bounceClick { collapsed = false }, shape = CircleShape, shadowElevation = 12.dp, color = Ars.Glass, border = androidx.compose.foundation.BorderStroke(1.dp, Ars.GlassBorder)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(toolIcon(tool), "Mostrar herramientas")
                        if (slot.tool == Tool.PEN || slot.tool == Tool.HIGHLIGHTER) Box(Modifier.align(Alignment.BottomEnd).padding(11.dp).size(11.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color(slot.color).copy(alpha = 1f)).border(1.5.dp, Ars.Glass.copy(alpha = 1f), CircleShape))
                    }
                }
            }
        }
    }
}

private fun dockAlign(d: Int) = when (d) { 1 -> Alignment.CenterStart; -1 -> Alignment.CenterEnd; 2 -> Alignment.TopCenter; else -> Alignment.BottomCenter }
/** Hueco que dejan los paneles para no quedar debajo de la barra (la de lápices dibujados, de dos filas, es más alta). */
private fun dockPad(d: Int, top: androidx.compose.ui.unit.Dp, two: Boolean = false) = when (d) { 1 -> PaddingValues(start = 96.dp); -1 -> PaddingValues(end = 96.dp)
    2 -> PaddingValues(top = top + if (two) 142.dp else 92.dp); else -> PaddingValues(bottom = if (two) 148.dp else 98.dp) }

private fun Template.label() = when (this) { Template.BLANK -> "en blanco"; Template.LINED -> "rayado"; Template.GRID -> "cuadrícula"; Template.DOTS -> "puntos"; else -> "líneas y cuadrícula" }

private fun exportPdf(ctx: Context, nb: Notebook) = runCatching { exportPdfOrThrow(ctx, nb) }.onFailure {
    android.widget.Toast.makeText(ctx, "No se pudo exportar el PDF: ${it.message ?: it.javaClass.simpleName}", android.widget.Toast.LENGTH_LONG).show() }

private fun exportPdfOrThrow(ctx: Context, nb: Notebook) {
    val doc = PdfDocument(); val s = 595f / InkR.PAGE_W
    nb.pages.forEachIndexed { i, p ->
        val pg = doc.startPage(PdfDocument.PageInfo.Builder(595, (InkR.PAGE_H * s).toInt(), i + 1).create())
        pg.canvas.scale(s, s); InkR.drawPage(pg.canvas, p); doc.finishPage(pg)
    }
    val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
    val f = File(dir, nb.title.replace(Regex("[^\\w\\- ]"), "_") + ".pdf")
    f.outputStream().use { doc.writeTo(it) }; doc.close()
    val uri = FileProvider.getUriForFile(ctx, "com.arsnova.files", f)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/pdf")
        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Exportar PDF"))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PageGrid(nb: Notebook, cur: Int, onPick: (Int) -> Unit, onAdd: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismiss) {
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Adaptive(110.dp),
            contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.heightIn(max = 560.dp)) {
            items(nb.pages.size) { i ->
                val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, i) {
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { InkR.render(nb.pages[i], 0.1f).asImageBitmap() } }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { onPick(i) }) {
                    Box(Modifier.aspectRatio(0.75f).fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Color.White)
                        .border(if (i == cur) 2.5.dp else 1.dp, if (i == cur) Ars.Text else Ars.Line, RoundedCornerShape(6.dp))) {
                        bmp?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize()) }
                    }
                    Text("${i + 1}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
                }
            }
            item {
                Box(Modifier.aspectRatio(0.75f).fillMaxWidth().clip(RoundedCornerShape(6.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp)).clickable { onAdd() },
                    contentAlignment = Alignment.Center) { Icon(ArsIcons.Add, "Añadir página") }
            }
        }
    }
}
