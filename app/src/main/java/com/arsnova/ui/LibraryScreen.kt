package com.arsnova.ui

import com.arsnova.fx.*
import android.graphics.BitmapFactory
import androidx.compose.foundation.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.arsnova.data.NotebookMeta
import com.arsnova.data.Repo
import com.arsnova.data.Template
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import com.arsnova.ui.mochy.press3D
import com.arsnova.ui.mochy.revealOnAppear
import java.text.DateFormat
import java.util.Date

/** Lo que la pantalla principal le pide a la biblioteca: la barra y los iconos de arriba viven fuera de ella. */
class DeInicio(val buscando: Boolean, val onBuscando: (Boolean) -> Unit, val pedido: Int, val atendido: () -> Unit)
const val PEDIR_NOTA = 1
const val PEDIR_IMPORTAR = 2

/** Iconos de arriba: nueva nota, importar y ajustes. */
@Composable
fun AccionesArriba(tinta: Color, onNueva: () -> Unit, onImportar: () -> Unit, onAjustes: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onNueva) { Icon(ArsIcons.Add, "Nueva nota", Modifier.size(24.dp), tint = tinta) }
        IconButton(onImportar) { Icon(ArsIcons.FileDown, "Importar", Modifier.size(24.dp), tint = tinta) }
        IconButton(onAjustes) { Icon(ArsIcons.Settings, "Ajustes", Modifier.size(24.dp), tint = tinta) }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(repo: Repo, onSettings: () -> Unit, inicio: DeInicio? = null, onOpen: (String) -> Unit) {
    val ctx0 = androidx.compose.ui.platform.LocalContext.current
    var upd by remember { mutableStateOf<com.arsnova.data.Updater.Rel?>(null) }
    LaunchedEffect(Unit) {
        if (!com.arsnova.data.Updater.yaMirado && ctx0.getSharedPreferences("ars", 0).getBoolean("autoUpdate", true)) {
            val r = withContext(Dispatchers.IO) { com.arsnova.data.Updater.latest() }
            if (r != null && r.code > com.arsnova.data.Updater.current(ctx0)) upd = r
            if (r != null) com.arsnova.data.Updater.yaMirado = true
        }
    }
    upd?.let { UpdateDialog(it) { upd = null } }
    var items by remember { mutableStateOf(repo.list()) }
    // al volver de una nota, su último guardado puede no haber terminado: se vuelve a leer cuando termine
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { repo.flush() }; items = repo.list() }
    // sincronización al abrir la biblioteca (Ajustes › Sincronización)
    LaunchedEffect(Unit) { val p = ctx0.getSharedPreferences("ars", 0); val c = com.arsnova.data.Sync.conf(p)
        if (c != null && p.getBoolean("davAuto", true)) {
            val r = withContext(Dispatchers.IO) { runCatching { com.arsnova.data.Sync(ctx0.applicationContext, repo, c).run() } }
            p.edit().putString("davLast", java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date()) + " · " + r.fold({ it.toString() }, { "Error: " + (it.message ?: it.javaClass.simpleName) })).apply()
            r.getOrNull()?.let { if (it.toString() != "Todo al día") items = repo.list() } } }
    var creating by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<NotebookMeta?>(null) }
    var renaming by remember { mutableStateOf<NotebookMeta?>(null) }
    var buscandoSolo by rememberSaveable { mutableStateOf(false) }
    val buscando = inicio?.buscando ?: buscandoSolo
    fun buscar(v: Boolean) { if (inicio != null) inicio.onBuscando(v) else buscandoSolo = v }
    var panelImportar by remember { mutableStateOf(false) }
    var revisando by remember { mutableStateOf(false) }
    var q by rememberSaveable { mutableStateOf("") }
    val seen = com.arsnova.ui.mochy.rememberRevealSeenState()
    val fp = remember { ctx0.getSharedPreferences("ars", 0) }
    var folders by remember { mutableStateOf(fp.getString("folders", "")!!.split("|").filter { it.isNotBlank() }) }
    var folder by remember { mutableStateOf("") }
    var newFolder by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<NotebookMeta?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // la biblioteca puede no estar a la vista cuando termina de importar: entonces no salta a la nota
    val visible = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) { visible[0] = true; onDispose { visible[0] = false } }
    LaunchedEffect(Fondo.hechos) { if (Fondo.hechos > 0) items = repo.list() }
    // PDF o notas de StarNote (.note), una o varias a la vez: se distinguen por los primeros bytes
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val app = ctx.applicationContext
        if (uris.isNotEmpty()) Fondo.lanzar("Importando…") {
            var last: String? = null; var ok = 0; var frases = 0; var fallos = 0; var ya = 0
            for (uri in uris) { val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Nota"
                val id = runCatching { withContext(Dispatchers.IO) {
                    val head = app.contentResolver.openInputStream(uri)!!.use { ByteArray(4).also { b -> it.read(b) } }
                    if (com.arsnova.data.StarNote.esNote(head)) app.contentResolver.openInputStream(uri)!!.use { repo.importStarNote(it, name, CoverColors[ok % CoverColors.size]) }.let { frases += it.frases; ya += it.repetidas; ok += it.nuevas - 1; it.primero }
                    else repo.importPdf(uri, name, CoverColors[2]) } }.getOrNull()
                if (id != null) { ok++; last = id } else fallos++ }
            Fondo.hechos++
            if (uris.size == 1 && last != null && frases == 0 && visible[0]) onOpen(last!!)
            else android.widget.Toast.makeText(app, buildString { append("Importados: $ok"); if (ya > 0) append(" · ya estaban: $ya"); if (fallos > 0) append(" · no se pudieron abrir: $fallos")
                if (frases > 0) append(" · $frases frases para revisar en Entrenar › Texto") }, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    val scope = rememberCoroutineScope()
    val restaurar = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        val app = ctx.applicationContext
        if (uri != null) Fondo.lanzar("Restaurando…") { val msg = restaurarCopia(app, repo, uri); Fondo.hechos++
            android.widget.Toast.makeText(app, msg, android.widget.Toast.LENGTH_LONG).show() }
    }
    LaunchedEffect(inicio?.pedido) {
        when (inicio?.pedido) { PEDIR_NOTA -> { creating = true; inicio.atendido() }; PEDIR_IMPORTAR -> { panelImportar = true; inicio.atendido() } }
    }

    val v = androidx.compose.ui.platform.LocalView.current
    val gs = rememberLazyGridState()
    val plegado by remember { derivedStateOf { gs.firstVisibleItemIndex > 0 } }
    val shown = items.filter { (if (folder.isEmpty()) it.folder != Repo.TRASH else it.folder == folder) && (q.isBlank() || it.title.contains(q, true) || it.text.contains(q, true)) }
    fun cerrarBusqueda() { buscar(false); q = "" }
    // la búsqueda se puede cerrar desde fuera (cambiar de pestaña): lo escrito no debe seguir filtrando
    LaunchedEffect(buscando) { if (!buscando) q = "" }
    androidx.activity.compose.BackHandler(buscando) { cerrarBusqueda() }

    Ambient { Box(Modifier.fillMaxSize().statusBarsPadding()) {
        LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize().imePadding(), state = gs, contentPadding = PaddingValues(20.dp, 0.dp, 20.dp, 220.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            item(key = "titulo", span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.padding(start = 4.dp, top = 68.dp), verticalAlignment = Alignment.Bottom) {
                    Text("Tus cuadernos", Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineLarge)
                    Text("${items.count { it.folder != Repo.TRASH }}", Modifier.padding(start = 8.dp).alignByBaseline(), color = Ars.Muted, fontFamily = Serif, fontSize = 18.sp)
                }
            }
            item(key = "carpetas", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (listOf("") + folders).forEach { f -> Chip(f.ifEmpty { "Todas" }, f == folder) { v.tacto(Tacto.ELEGIR); folder = f } }
                        if (items.any { it.folder == Repo.TRASH }) { val on = folder == Repo.TRASH
                            Chip("Papelera · ${items.count { it.folder == Repo.TRASH }}", on, ArsIcons.Trash) { v.tacto(Tacto.ELEGIR); folder = if (on) "" else Repo.TRASH } }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Nueva nota", true, alto = 40) { Origen.x = 0.2f; Origen.y = 0.3f; creating = true }
                        Chip("Nueva carpeta", false, alto = 40) { newFolder = true }
                        Chip("Importar PDF o StarNote", false, alto = 40) { panelImportar = true }
                    }
                }
            }
            // lo que venías haciendo, a un toque
            val ultimo = items.firstOrNull { it.id == fp.getString("ultimo", null) && it.folder != Repo.TRASH }
            if (ultimo != null && folder != Repo.TRASH && q.isBlank()) item(key = "seguir", span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth().clip(squircle(12)).bounceClick(scale = 0.98f) { Origen.x = 0.5f; Origen.y = 0.35f; onOpen(ultimo.id) }.defaultMinSize(minHeight = 48.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Seguir con la última", style = MaterialTheme.typography.bodyLarge)
                        Text(ultimo.title, style = MaterialTheme.typography.bodySmall, color = Ars.Muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    Text("Abrir", color = Ars.Muted, style = MaterialTheme.typography.bodyMedium)
                    Icon(ArsIcons.Forward, null, Modifier.padding(start = 4.dp).size(18.dp), tint = Ars.Muted)
                }
            }
            if (items.none { it.folder != Repo.TRASH } && folder != Repo.TRASH) item(key = "vacio", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().padding(top = 64.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    Box(Modifier.size(72.dp).clip(CircleShape).background(Ars.Card), contentAlignment = Alignment.Center) { Icon(ArsIcons.Pen, null, Modifier.size(30.dp), tint = Ars.Muted) }
                    Text("Tu primera nota te espera", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 18.dp))
                    Text("Toca «Nueva nota» para empezar a escribir.", color = Ars.Muted, fontFamily = Serif, fontSize = 18.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
            items(shown, key = { it.id }) { m ->
                Box(Modifier.animateItem().revealOnAppear(m.id, seen, cascade = true)) {
                    val donde = remember { floatArrayOf(0.5f, 0.5f) }
                    NotebookCard(repo, m, Modifier.onGloballyPositioned { c ->
                            val b = c.boundsInWindow(); val w = v.rootView.width; val h = v.rootView.height
                            if (w > 0 && h > 0) { donde[0] = b.center.x / w; donde[1] = b.center.y / h } }
                        .press3D().combinedClickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null,
                            onClick = { Origen.x = donde[0]; Origen.y = donde[1]; onOpen(m.id) },
                            onLongClick = { v.tacto(Tacto.LIMITE); menuFor = m }))
                }
            }
        }

        // el título grande se pliega en una píldora de vidrio al bajar; los iconos de arriba no se mueven de su sitio
        androidx.compose.animation.AnimatedVisibility(plegado, Modifier.align(Alignment.TopStart).padding(start = if (inicio != null) 62.dp else 16.dp, top = 14.dp),
            enter = fadeIn() + scaleIn(initialScale = 0.85f), exit = fadeOut() + scaleOut(targetScale = 0.85f)) {
            Pill { Text("Tus cuadernos", Modifier.padding(horizontal = 14.dp, vertical = 6.dp), style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp)) }
        }
        if (inicio == null) AccionesArriba(Ars.Text, { Origen.x = 0.9f; Origen.y = 0.08f; creating = true }, { panelImportar = true }, { Origen.x = 0.95f; Origen.y = 0.08f; onSettings() },
            Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp))

        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // trabajo de fondo: una píldora pequeña que se va al terminar
            Fondo.texto?.let { t -> Pill { Orbita(Modifier.padding(start = 12.dp).size(20.dp)); val mt = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                if (fxOn("textshimmer")) TextoBrillo(t, MaterialTheme.typography.labelMedium, mt, base = Ars.Muted, brillo = Ars.Text) else Text(t, mt, style = MaterialTheme.typography.labelMedium) } }
            if (buscando) {
                val foco = remember { androidx.compose.ui.focus.FocusRequester() }
                LaunchedEffect(Unit) { runCatching { foco.requestFocus() } }
                Row(Modifier.widthIn(max = 560.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(Modifier.weight(1f).height(52.dp), shape = CircleShape, color = Ars.Glass, shadowElevation = 8.dp, border = androidx.compose.foundation.BorderStroke(1.dp, Ars.GlassBorder)) {
                        Box(Modifier.padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart) {
                            if (q.isEmpty()) Text("Buscar en títulos y escritura a mano", color = Ars.Muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            androidx.compose.foundation.text.BasicTextField(q, { q = it }, Modifier.fillMaxWidth().focusRequester(foco), singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ars.Text), cursorBrush = androidx.compose.ui.graphics.SolidColor(Ars.Text))
                        }
                    }
                    Esfera(ArsIcons.Close, "Cerrar búsqueda") { cerrarBusqueda() }
                }
            } else if (inicio == null) Esfera(ArsIcons.Search, "Buscar") { buscar(true) }
            else Spacer(Modifier.height(60.dp)) // el sitio de la barra, que dibuja Inicio
        }
    } }

    if (panelImportar) {
        @Composable fun fila(t: String, al: () -> Unit) = Row(Modifier.fillMaxWidth().clip(squircle(12)).clickable { panelImportar = false; al() }.defaultMinSize(minHeight = 46.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically) { Text(t, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge); Icon(ArsIcons.Forward, null, Modifier.size(18.dp), tint = Ars.Muted) }
        AlertDialog({ panelImportar = false }, modifier = Modifier.widthIn(max = 420.dp), title = { Text("Importar") }, confirmButton = { TextButton({ panelImportar = false }) { Text("Cerrar") } }, text = {
            Column {
                fila("Un PDF para escribir encima") { pick.launch(arrayOf("application/pdf")) }
                fila("Un cuaderno de StarNote") { pick.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }
                fila("Revisar lo que llegó de StarNote") { revisando = true }
                fila("Una copia de ArsNova") { restaurar.launch(arrayOf("*/*")) }
            } })
    }
    if (revisando) androidx.compose.ui.window.Dialog({ revisando = false }, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Ars.Bg)) { RevisarStarNote { revisando = false } }
    }

    menuFor?.let { m ->
        fun mover(dest: String) { repo.setFolder(m.id, dest); items = items.map { if (it.id == m.id) it.copy(folder = dest) else it }; v.tacto(Tacto.GUARDAR); menuFor = null }
        TarjetaNota(repo, m, { menuFor = null }, if (m.folder == Repo.TRASH) listOf(
            Accion("Restaurar", ArsIcons.Undo) { mover("") },
            Accion("Eliminar definitivamente", ArsIcons.Trash, true) { repo.delete(m.id); items = items - m; v.tacto(Tacto.ERROR); menuFor = null },
        ) else listOf(
            Accion("Renombrar", ArsIcons.Edit) { renaming = m; menuFor = null },
            Accion("Mover a carpeta", ArsIcons.Folder) { moving = m; menuFor = null },
            Accion("Mover a la papelera", ArsIcons.Trash, true) { mover(Repo.TRASH) },
        ))
    }
    if (newFolder) { var n by remember { mutableStateOf("") }
        AlertDialog({ newFolder = false }, title = { Text("Nueva carpeta") }, text = { OutlinedTextField(n, { n = it.replace("|", "") }, singleLine = true, shape = RoundedCornerShape(50)) },
            confirmButton = { TextButton({ if (n.isNotBlank()) { folders = folders + n.trim(); fp.edit().putString("folders", folders.joinToString("|")).apply(); folder = n.trim() }; newFolder = false }) { Text("Crear") } },
            dismissButton = { TextButton({ newFolder = false }) { Text("Cancelar") } }) }
    moving?.let { m -> AlertDialog({ moving = null }, title = { Text("Mover a carpeta") }, confirmButton = { TextButton({ moving = null }) { Text("Cerrar") } }, text = {
        Column { (listOf("") + folders).forEach { f -> Text(f.ifEmpty { "Sin carpeta" }, Modifier.fillMaxWidth().clickable {
            repo.setFolder(m.id, f); items = items.map { if (it.id == m.id) it.copy(folder = f) else it }; moving = null }.padding(12.dp)) } } }) }
    if (creating) NewNotebookDialog({ creating = false }) { t, c, tpl, pat, pap, sp -> creating = false; onOpen(repo.create(t, c, tpl, pat, folder, pap, sp)) }
    renaming?.let { m ->
        var t by remember { mutableStateOf(m.title) }
        AlertDialog({ renaming = null }, title = { Text("Renombrar") },
            text = { OutlinedTextField(t, { t = it }, singleLine = true) },
            confirmButton = { TextButton({ repo.rename(m.id, t); items = items.map { if (it.id == m.id) it.copy(title = t) else it }; renaming = null }) { Text("Guardar") } },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancelar") } })
    }
}

/** Píldora de carpeta: 32 de alto, responde al toque en 48; la elegida va invertida. */
@Composable
private fun Chip(texto: String, on: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, alto: Int = 32, onClick: () -> Unit) {
    val fondo by androidx.compose.animation.animateColorAsState(if (on) Ars.Text else Ars.PillFill, label = "chip")
    val tinta by androidx.compose.animation.animateColorAsState(if (on) Ars.Bg else Ars.Text, label = "chipT")
    Box(Modifier.height(48.dp).bounceClick(onClick = onClick), contentAlignment = Alignment.Center) {
        Row(Modifier.height(alto.dp).clip(CircleShape).background(fondo).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, Modifier.size(16.dp), tint = tinta); Spacer(Modifier.width(6.dp)) }
            Text(texto, color = tinta, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun NotebookCard(repo: Repo, m: NotebookMeta, modifier: Modifier) {
    val thumb by produceState<ImageBitmap?>(null, m.id, m.updated) {
        value = withContext(Dispatchers.IO) { repo.thumb(m.id).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() } }
    }
    val shape = RoundedCornerShape(6.dp, 20.dp, 20.dp, 6.dp)
    Column(modifier) {
        Box(Modifier.fx("tilt") { inclinar(8f) }.aspectRatio(0.75f).fillMaxWidth().shadow(if (Ars.dark) 0.dp else 8.dp, shape, spotColor = Color.Black.copy(alpha = 0.35f)).clip(shape).background(Color.White).border(1.dp, Ars.GlassBorder, shape).fx("magiccard") { foco(Color.White) }.fx("glare") { destello() }) {
            if (m.pattern > 0) {
                CoverArt(m.cover, m.pattern, Modifier.fillMaxSize())
            } else {
                thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                Box(Modifier.fillMaxHeight().width(12.dp).background(Brush.horizontalGradient(listOf(Color(m.cover), Color(m.cover).copy(alpha = 0.7f)))))
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(m.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.padding(start = 2.dp))
        Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(m.updated)) + " · ${m.pages} pág.",
            style = MaterialTheme.typography.bodySmall, color = Ars.Muted, modifier = Modifier.padding(start = 2.dp))
    }
}

private val PaperColors = listOf(0xFFFFFFFF, 0xFFF3F2EE, 0xFFFBF3E2, 0xFFE4E4E6, 0xFF1C1C1E).map { it.toInt() }
private val TemplateCats get() = listOf(
    "Base" to listOf(Template.BLANK to "En blanco", Template.LINED_N to "Línea estrecha", Template.LINED to "Línea", Template.LINED_W to "Línea ancha",
        Template.GRID_S to "Mini cuadro", Template.GRID to "Cuadro", Template.GRID_L to "Cuadro grande", Template.DOTS to "Puntos", Template.ISO to "Isométrica"),
    "Estudio" to listOf(Template.CORNELL to "Cornell", Template.MARGIN to "Con margen", Template.HANDWRITING to "Caligrafía") +
        (if (com.arsnova.fx.Fx.on("hexpattern")) listOf(Template.HEX to "Hexagonal") else emptyList()) + (if (com.arsnova.fx.Fx.on("graphpaper")) listOf(Template.MM to "Milimetrado") else emptyList()),
    "Plan" to listOf(Template.TODO to "Tareas", Template.WEEKLY to "Semanal"),
    "Música" to listOf(Template.MUSIC to "Pentagrama"))

/** Pantalla "Crear nota" (estilo Huawei/Samsung): tapa + papel, plantillas por categoría, color de papel y espacio de línea. */
@Composable
private fun NewNotebookDialog(onDismiss: () -> Unit, onCreate: (String, Int, Template, Int, Int, Float) -> Unit) {
    val ctxT = androidx.compose.ui.platform.LocalContext.current
    val cs = MaterialTheme.colorScheme
    var title by remember { mutableStateOf("") }
    var cover by remember { mutableIntStateOf(CoverColors[0]) }
    var pattern by remember { mutableIntStateOf(1) }
    var coverOn by remember { mutableStateOf(true) }
    var tpl by remember { mutableStateOf(Template.entries[ctxT.getSharedPreferences("ars", 0).getInt("tpl", 1).coerceIn(0, Template.entries.size - 1)]) }
    var paper by remember { mutableIntStateOf(PaperColors[0]) }
    var lsp by remember { mutableIntStateOf(0) }
    var tab by remember { mutableIntStateOf(1) }
    var cat by remember { mutableIntStateOf(0) }
    val spacing = if (lsp == 0) 0f else 30f + lsp * 8f
    @Composable fun thumb(t: Template, scale: Float) = remember(t, paper, lsp) { com.arsnova.ink.Ink.paperPreview(t, paper, spacing, 360, 480).asImageBitmap() }
    androidx.compose.ui.window.Dialog(onDismiss, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Ambient(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onDismiss) { Text("Cancelar") }
                Text("Crear nota", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Button({ onCreate(title.ifBlank { "Sin título" }, cover, tpl, if (coverOn) pattern else 0, paper, spacing) }, shape = RoundedCornerShape(50)) { Text("Crear") }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(220.dp), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally)) {
                @Composable fun Card(i: Int, label: String, body: @Composable () -> Unit) = Column(Modifier.fillMaxHeight().clip(RoundedCornerShape(20.dp))
                    .border(if (tab == i) 2.dp else 1.dp, if (tab == i) cs.primary else cs.outline.copy(alpha = 0.4f), RoundedCornerShape(20.dp)).clickable { tab = i }.padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.weight(1f).aspectRatio(0.72f).shadow(8.dp, RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp))) { body() }
                    Text(label, Modifier.padding(top = 8.dp), color = if (tab == i) cs.primary else cs.onBackground)
                }
                Card(0, "Tapa") { if (coverOn && pattern > 0) CoverArt(cover, pattern, Modifier.fillMaxSize()) else Box(Modifier.fillMaxSize().background(Color(paper))) { Box(Modifier.fillMaxHeight().width(8.dp).background(Color(cover))) } }
                Card(1, "Papel") { Image(thumb(tpl, 0.12f), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                Surface(Modifier.fillMaxHeight().widthIn(max = 380.dp).weight(1f, false), shape = RoundedCornerShape(20.dp), color = cs.surface.copy(alpha = 0.8f)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), placeholder = { Text("Título de la nota") }, singleLine = true, shape = RoundedCornerShape(50))
                        Row(verticalAlignment = Alignment.CenterVertically) { Text("Tapa", Modifier.weight(1f)); Switch(coverOn, { coverOn = it }) }
                        Row(verticalAlignment = Alignment.CenterVertically) { Text("Formato", Modifier.weight(1f)); Text("Vertical, A4", color = cs.outline) }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Surface(Modifier.fillMaxSize(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = cs.surface.copy(alpha = 0.9f)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
                    if (tab == 1) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Color", style = MaterialTheme.typography.labelLarge)
                            PaperColors.forEach { c -> Box(Modifier.size(28.dp).clip(CircleShape).background(Color(c)).border(if (c == paper) 3.dp else 1.dp, if (c == paper) cs.primary else cs.outline.copy(alpha = 0.4f), CircleShape).clickable { paper = c }) }
                            Spacer(Modifier.width(14.dp)); Text("Espacio de línea", style = MaterialTheme.typography.labelLarge)
                            Pill { IconButton({ if (lsp > 0) lsp-- }) { Text("—") }; Text(if (lsp == 0) "Auto" else "$lsp", Modifier.width(40.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                IconButton({ if (lsp < 8) lsp++ }) { Icon(ArsIcons.Add, null) } }
                        }
                        Row(Modifier.padding(vertical = 14.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TemplateCats.forEachIndexed { i, (n, _) -> Box(Modifier.clip(RoundedCornerShape(50)).background(if (cat == i) cs.primary.copy(alpha = 0.15f) else cs.onSurface.copy(alpha = 0.06f))
                                .border(1.dp, if (cat == i) cs.primary else Color.Transparent, RoundedCornerShape(50)).clickable { cat = i }.padding(horizontal = 18.dp, vertical = 8.dp)) {
                                Text(n, color = if (cat == i) cs.primary else cs.onSurface) } }
                        }
                        TemplateCats.drop(cat).forEach { (n, list) ->
                            Text(n, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 8.dp))
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                list.forEach { (t, l) -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(138.dp).bounceClick(scale = 0.95f) { tpl = t }) {
                                    Box { Image(thumb(t, 0.07f), l, Modifier.size(132.dp, 176.dp).clip(squircle(14)).border(if (t == tpl) 2.5.dp else 1.dp, if (t == tpl) Ars.Text else Ars.Line, squircle(14)), contentScale = ContentScale.Crop)
                                        if (t == tpl) Box(Modifier.align(Alignment.BottomCenter).padding(8.dp).size(22.dp).clip(CircleShape).background(cs.primary), contentAlignment = Alignment.Center) {
                                            Icon(ArsIcons.Check, null, Modifier.size(14.dp), tint = cs.onPrimary) } }
                                    Text(l, Modifier.padding(top = 6.dp), color = if (t == tpl) cs.primary else cs.onSurface, style = MaterialTheme.typography.labelMedium, maxLines = 1) } }
                            }
                        }
                    } else {
                        Text("Color de tapa", style = MaterialTheme.typography.titleMedium)
                        Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CoverColors.forEach { c -> Box(Modifier.size(32.dp).clip(CircleShape).background(Color(c)).clickable { cover = c; coverOn = true }
                                .then(if (c == cover) Modifier.border(3.dp, cs.onSurface, CircleShape) else Modifier)) }
                        }
                        Text("Diseño", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 10.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            PatternNames.indices.forEach { p -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(96.dp, 128.dp).clip(RoundedCornerShape(10.dp)).background(Color(cover)).clickable { pattern = p; coverOn = p > 0 }
                                    .border(if (p == pattern && coverOn) 3.dp else 0.dp, cs.primary, RoundedCornerShape(10.dp))) { if (p > 0) CoverArt(cover, p, Modifier.fillMaxSize()) }
                                Text(PatternNames[p], style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp)) } }
                        }
                    }
                }
            }
        } }
    }
}
