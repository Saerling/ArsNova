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

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(repo: Repo, onSettings: () -> Unit, onOpen: (String) -> Unit) {
    val ctx0 = androidx.compose.ui.platform.LocalContext.current
    var upd by remember { mutableStateOf<com.arsnova.data.Updater.Rel?>(null) }
    LaunchedEffect(Unit) {
        if (ctx0.getSharedPreferences("ars", 0).getBoolean("autoUpdate", true)) {
            val r = withContext(Dispatchers.IO) { com.arsnova.data.Updater.latest() }
            if (r != null && r.code > com.arsnova.data.Updater.current(ctx0)) upd = r
        }
    }
    upd?.let { UpdateDialog(it) { upd = null } }
    var items by remember { mutableStateOf(repo.list()) }
    // sincronización al abrir la biblioteca (Ajustes › Sincronización)
    LaunchedEffect(Unit) { val p = ctx0.getSharedPreferences("ars", 0); val c = com.arsnova.data.Sync.conf(p)
        if (c != null && p.getBoolean("davAuto", true)) {
            val r = withContext(Dispatchers.IO) { runCatching { com.arsnova.data.Sync(ctx0.applicationContext, repo, c).run() } }
            p.edit().putString("davLast", java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date()) + " · " + r.fold({ it.toString() }, { "Error: " + (it.message ?: it.javaClass.simpleName) })).apply()
            r.getOrNull()?.let { if (it.toString() != "Todo al día") items = repo.list() } } }
    var creating by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<NotebookMeta?>(null) }
    var renaming by remember { mutableStateOf<NotebookMeta?>(null) }
    var importing by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    val seen = com.arsnova.ui.mochy.rememberRevealSeenState()
    val fp = remember { ctx0.getSharedPreferences("ars", 0) }
    var folders by remember { mutableStateOf(fp.getString("folders", "")!!.split("|").filter { it.isNotBlank() }) }
    var folder by remember { mutableStateOf("") }
    var newFolder by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<NotebookMeta?>(null) }
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // PDF o notas de StarNote (.note), una o varias a la vez: se distinguen por los primeros bytes
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) { importing = true; scope.launch {
            var last: String? = null; var ok = 0; var frases = 0; var fallos = 0
            for (uri in uris) { val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Nota"
                val id = runCatching { withContext(Dispatchers.IO) {
                    val head = ctx.contentResolver.openInputStream(uri)!!.use { ByteArray(4).also { b -> it.read(b) } }
                    if (com.arsnova.data.StarNote.esNote(head)) ctx.contentResolver.openInputStream(uri)!!.use { repo.importStarNote(it, name, CoverColors[ok % CoverColors.size]) }.let { frases += it.second; ok += it.third - 1; it.first }
                    else repo.importPdf(uri, name, CoverColors[2]) } }.getOrNull()
                if (id != null) { ok++; last = id } else fallos++ }
            importing = false
            if (uris.size == 1 && last != null && frases == 0) onOpen(last!!)
            else android.widget.Toast.makeText(ctx, buildString { append("Importados: $ok"); if (fallos > 0) append(" · no se pudieron abrir: $fallos")
                if (frases > 0) append(" · $frases frases para revisar en Entrenar › Texto") }, android.widget.Toast.LENGTH_LONG).show()
        } }
    }

    Ambient { Scaffold(
        containerColor = Color.Transparent,
        floatingActionButtonPosition = FabPosition.Center,
        floatingActionButton = { Pill(Modifier.navigationBarsPadding()) {
            IconButton({ pick.launch(arrayOf("application/pdf", "application/zip", "application/octet-stream", "*/*")) }) { Icon(ArsIcons.Import, "Importar PDF o StarNote") }
            Button({ creating = true }, Modifier.padding(vertical = 5.dp).padding(end = 2.dp)) { Icon(ArsIcons.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Nueva nota") }
        } },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Notas", style = MaterialTheme.typography.headlineLarge.copy(fontSize = 44.sp, lineHeight = 48.sp), modifier = Modifier.padding(start = 24.dp, top = 24.dp, bottom = 2.dp).weight(1f))
                Pill(Modifier.padding(top = 20.dp, end = 16.dp)) { IconButton(onSettings) { Icon(ArsIcons.Settings, "Ajustes") } }
            }
            Text(items.count { it.folder != Repo.TRASH }.let { if (it == 1) "1 cuaderno" else "$it cuadernos" }, color = Ars.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 26.dp, bottom = 12.dp))
            OutlinedTextField(q, { q = it }, Modifier.padding(horizontal = 20.dp).fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(50),
                placeholder = { Text("Buscar en títulos y escritura a mano") }, colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Ars.Card, focusedContainerColor = Ars.CardHigh, unfocusedBorderColor = Color.Transparent, focusedBorderColor = Color.Transparent, cursorColor = Ars.Text), leadingIcon = { Icon(ArsIcons.Search, null) })
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf("") + folders).forEach { f -> val on = f == folder
                    val cb by androidx.compose.animation.animateColorAsState(if (on) Ars.Text else Ars.PillFill, label = "chip")
                    val ct by androidx.compose.animation.animateColorAsState(if (on) Ars.Bg else Ars.Text, label = "chipT")
                    Box(Modifier.bounceClick { folder = f }.clip(RoundedCornerShape(50)).background(cb).padding(horizontal = 16.dp, vertical = 9.dp)) { Text(f.ifEmpty { "Todas" }, color = ct, style = MaterialTheme.typography.labelLarge) } }
                if (items.any { it.folder == Repo.TRASH }) { val on = folder == Repo.TRASH
                    Row(Modifier.bounceClick { folder = if (on) "" else Repo.TRASH }.clip(RoundedCornerShape(50)).background(if (on) Ars.Text else Ars.PillFill).padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(ArsIcons.Trash, null, Modifier.size(16.dp), tint = if (on) Ars.Bg else Ars.Text); Spacer(Modifier.width(6.dp))
                        Text("Papelera · ${items.count { it.folder == Repo.TRASH }}", color = if (on) Ars.Bg else Ars.Text, style = MaterialTheme.typography.labelLarge) } }
                Row(Modifier.bounceClick { newFolder = true }.clip(RoundedCornerShape(50)).border(1.dp, Ars.Line, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(ArsIcons.Add, null, Modifier.size(16.dp), tint = Ars.Muted); Spacer(Modifier.width(6.dp)); Text("Carpeta", color = Ars.Muted, style = MaterialTheme.typography.labelLarge) }
            }
            val shown = items.filter { (if (folder.isEmpty()) it.folder != Repo.TRASH else it.folder == folder) && (q.isBlank() || it.title.contains(q, true) || it.text.contains(q, true)) }
            if (items.none { it.folder != Repo.TRASH } && folder != Repo.TRASH) Column(Modifier.fillMaxSize().padding(bottom = 120.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Box(Modifier.size(72.dp).clip(squircle(24)).background(Ars.Card), contentAlignment = Alignment.Center) { Icon(ArsIcons.Pen, null, Modifier.size(30.dp), tint = Ars.Muted) }
                Text("Tu primera nota te espera", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 18.dp))
                Text("Toca «Nueva nota» para empezar a escribir.", color = Ars.Muted, modifier = Modifier.padding(top = 4.dp))
            }
            LazyVerticalGrid(GridCells.Adaptive(150.dp), contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 96.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                items(shown, key = { it.id }) { m ->
                    Box(Modifier.animateItem().revealOnAppear(m.id, seen, cascade = true)) {
                        NotebookCard(repo, m, Modifier.press3D().combinedClickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClick = { onOpen(m.id) }, onLongClick = { menuFor = m }))
                        DropdownMenu(menuFor?.id == m.id, { menuFor = null }) {
                            if (m.folder == Repo.TRASH) {
                                DropdownMenuItem({ Text("Restaurar") }, { repo.setFolder(m.id, ""); items = items.map { if (it.id == m.id) it.copy(folder = "") else it }; menuFor = null })
                                DropdownMenuItem({ Text("Eliminar definitivamente", color = Brand) }, { repo.delete(m.id); items = items - m; menuFor = null })
                            } else {
                                DropdownMenuItem({ Text("Renombrar") }, { renaming = m; menuFor = null })
                                DropdownMenuItem({ Text("Mover a carpeta") }, { moving = m; menuFor = null })
                                DropdownMenuItem({ Text("Mover a la papelera", color = Brand) }, { repo.setFolder(m.id, Repo.TRASH); items = items.map { if (it.id == m.id) it.copy(folder = Repo.TRASH) else it }; menuFor = null })
                            }
                        }
                    }
                }
            }
        }
    }

    }
    if (newFolder) { var n by remember { mutableStateOf("") }
        AlertDialog({ newFolder = false }, title = { Text("Nueva carpeta") }, text = { OutlinedTextField(n, { n = it.replace("|", "") }, singleLine = true, shape = RoundedCornerShape(50)) },
            confirmButton = { TextButton({ if (n.isNotBlank()) { folders = folders + n.trim(); fp.edit().putString("folders", folders.joinToString("|")).apply(); folder = n.trim() }; newFolder = false }) { Text("Crear") } },
            dismissButton = { TextButton({ newFolder = false }) { Text("Cancelar") } }) }
    moving?.let { m -> AlertDialog({ moving = null }, title = { Text("Mover a carpeta") }, confirmButton = { TextButton({ moving = null }) { Text("Cerrar") } }, text = {
        Column { (listOf("") + folders).forEach { f -> Text(f.ifEmpty { "Sin carpeta" }, Modifier.fillMaxWidth().clickable {
            repo.setFolder(m.id, f); items = items.map { if (it.id == m.id) it.copy(folder = f) else it }; moving = null }.padding(12.dp)) } } }) }
    if (importing) AlertDialog({}, confirmButton = {}, title = { if (com.arsnova.fx.fxOn("textshimmer")) com.arsnova.fx.TextoBrillo("Importando PDF…", MaterialTheme.typography.titleLarge, base = Ars.Muted, brillo = Ars.Text) else Text("Importando PDF…") }, text = { ProgresoLinea(null, Modifier.fillMaxWidth()) })
    if (creating) NewNotebookDialog({ creating = false }) { t, c, tpl, pat, pap, sp -> creating = false; onOpen(repo.create(t, c, tpl, pat, folder, pap, sp)) }
    renaming?.let { m ->
        var t by remember { mutableStateOf(m.title) }
        AlertDialog({ renaming = null }, title = { Text("Renombrar") },
            text = { OutlinedTextField(t, { t = it }, singleLine = true) },
            confirmButton = { TextButton({ repo.rename(m.id, t); items = items.map { if (it.id == m.id) it.copy(title = t) else it }; renaming = null }) { Text("Guardar") } },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancelar") } })
    }
}

@Composable
internal fun NotebookCard(repo: Repo, m: NotebookMeta, modifier: Modifier) {
    val thumb by produceState<ImageBitmap?>(null, m.id, m.updated) {
        value = withContext(Dispatchers.IO) { repo.thumb(m.id).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() } }
    }
    val shape = RoundedCornerShape(6.dp, 16.dp, 16.dp, 6.dp)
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
