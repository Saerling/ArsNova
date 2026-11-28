package com.arsnova.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.arsnova.data.Template
import com.arsnova.data.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(theme: Int, onTheme: (Int) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val p = remember { ctx.getSharedPreferences("ars", Context.MODE_PRIVATE) }
    var stylus by remember { mutableStateOf(p.getBoolean("stylusOnly", false)) }
    var tapAction by remember { mutableIntStateOf(p.getInt("tapAction", 0)) }
    var shapes by remember { mutableStateOf(p.getBoolean("shapes", true)) }
    var press by remember { mutableIntStateOf(p.getInt("press", 1)) }
    var gestures by remember { mutableStateOf(p.getBoolean("tapGestures", true)) }
    var auto by remember { mutableStateOf(p.getBoolean("autoUpdate", true)) }
    var tpl by remember { mutableIntStateOf(p.getInt("tpl", 1)) }
    var key by remember { mutableStateOf(com.arsnova.Secreto.leer(p, "aiKey") ?: "") }
    var upd by remember { mutableStateOf<Updater.Rel?>(null) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var fxLib by remember { mutableStateOf(false) }
    var dictado by remember { mutableStateOf(false) }
    var figuras by remember { mutableStateOf(false) }
    var textoDict by remember { mutableStateOf(false) }
    if (textoDict) { androidx.activity.compose.BackHandler { textoDict = false }; TextoScreen { textoDict = false }; return }
    if (figuras) { androidx.activity.compose.BackHandler { figuras = false }; FigurasScreen { figuras = false }; return }
    if (dictado) { androidx.activity.compose.BackHandler { dictado = false }; DictadoScreen { dictado = false }; return }
    if (fxLib) { androidx.activity.compose.BackHandler { fxLib = false }; com.arsnova.fx.BibliotecaFxPantalla(remember { catalogoArsNova(p) }, { fxLib = false }); return }

    @Composable fun Header(t: String) = Text(t, style = MaterialTheme.typography.labelLarge, color = Ars.Muted, modifier = Modifier.padding(start = 30.dp, top = 26.dp, bottom = 8.dp))
    @Composable fun Toggle(t: String, sub: String, v: Boolean, on: (Boolean) -> Unit) =
        ListItem({ Text(t) }, supportingContent = { Text(sub) }, trailingContent = { Switch(v, on) }, modifier = Modifier.clickable { on(!v) })
    @Composable fun Choice(t: String, opts: List<String>, sel: Int, on: (Int) -> Unit) = Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(t, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        if (com.arsnova.fx.fxOn("segmented")) androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides Ars.Text) { com.arsnova.fx.SegmentadoDeslizante(opts, sel, on, color = Brand) }
        else SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            opts.forEachIndexed { i, o -> SegmentedButton(sel == i, { on(i) }, SegmentedButtonDefaults.itemShape(i, opts.size)) { Text(o, maxLines = 1) } }
        }
    }

    Ambient { Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = { TopAppBar({ Text("Ajustes", style = MaterialTheme.typography.headlineLarge) }, colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent), navigationIcon = { IconButton(onBack) { Icon(ArsIcons.Back, "Atrás") } }) }) { pad ->
        // en la tablet los ajustes no se estiran a todo el ancho: columna legible centrada
        LazyColumn(Modifier.padding(pad).fillMaxSize().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 760.dp)) {
            item { Header("Personalización"); Group {
                Choice("Tema", listOf("Sistema", "Claro", "Oscuro"), theme, onTheme)
                Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Transparencia de barras y paneles", Modifier.weight(1f)); Text("${Math.round((1f - Look.glass) * 100)} %", color = Ars.Muted) }
                    Slider(1f - Look.glass, { Look.glass = 1f - it; Look.save(p) }, valueRange = 0f..0.5f)
                    // muestra en vivo
                    // muestra sobre una hoja rayada (lo que de verdad hay detrás de las barras), no un degradado de colores
                    Box(Modifier.fillMaxWidth().height(64.dp).clip(squircle(18)).background(androidx.compose.ui.graphics.Color(0xFFF7F5F0)).drawBehind {
                        var y = 14.dp.toPx(); while (y < size.height) { drawLine(androidx.compose.ui.graphics.Color(0xFFD9D3C7), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 1.dp.toPx()); y += 14.dp.toPx() }
                        drawLine(androidx.compose.ui.graphics.Color(0x66E0533D), androidx.compose.ui.geometry.Offset(28.dp.toPx(), 0f), androidx.compose.ui.geometry.Offset(28.dp.toPx(), size.height), 1.dp.toPx()) }, contentAlignment = Alignment.Center) {
                        Pill { Icon(ArsIcons.Pen, null, Modifier.padding(start = 14.dp)); Text("Así se ven las barras", Modifier.padding(horizontal = 12.dp, vertical = 11.dp), style = MaterialTheme.typography.labelLarge) } }
                }
                Choice("Esquinas", listOf("Mochy", "Continuas (BitChord)", "Redondas"), Look.corners) { Look.corners = it; Look.save(p) }
                Choice("Mesa bajo la hoja", listOf("Según el tema", "Clara", "Oscura"), Look.desk) { Look.desk = it; Look.save(p) }
                ListItem({ Text("Biblioteca de animaciones y funciones") }, supportingContent = { Text("${com.arsnova.fx.Fx.count(IdsFxArsNova)} de ${IdsFxArsNova.size} activas · Magic UI, Motion Primitives, NumberFlow y más") },
                    trailingContent = { Text("›", style = MaterialTheme.typography.titleLarge) }, modifier = Modifier.clickable { fxLib = true })
                Toggle("Rebote al pulsar", "Los botones se encogen bajo el dedo y vuelven con un pequeño rebote", Look.bounce) { Look.bounce = it; Look.save(p) }
                var art by remember { mutableStateOf(p.getBoolean("barArt", true)) }; var grp by remember { mutableStateOf(p.getBoolean("grouped", false)) }
                Toggle("Lápices con forma en la barra", "Cada lápiz asoma de pie, como en Apple; apagado, iconos", art) { art = it; p.edit().putBoolean("barArt", it).apply() }
                Toggle("Agrupar los lápices en un botón", "La barra muestra solo el lápiz en uso; los demás siguen en la rueda", grp) { grp = it; p.edit().putBoolean("grouped", it).apply() } } }
            item {
                Header("Lápiz"); Group {
                Toggle("Solo lápiz", "Rechazo de palma: el dedo solo mueve y hace zoom", stylus) { stylus = it; p.edit().putBoolean("stylusOnly", it).apply() }
                var lowLat by remember { mutableStateOf(p.getBoolean("lowLatency", false)) }
                Toggle("Tinta de baja latencia (experimental)", "Jetpack Ink pinta el trazo en curso pegado al lápiz (bolígrafo, pluma, monolínea y rotulador). Se aplica al abrir un cuaderno", lowLat) { lowLat = it; p.edit().putBoolean("lowLatency", it).apply() }
                Toggle("Gestos con los dedos", "Toque con dos dedos para deshacer, con tres para rehacer", gestures) { gestures = it; p.edit().putBoolean("tapGestures", it).apply() }
                Choice("Presión del lápiz", listOf("Suave", "Normal", "Firme"), press) { press = it; p.edit().putInt("press", it).apply() }
                Choice("Doble toque del lápiz", listOf("Rueda", "Borrador", "Deshacer", "Lazo", "Nada"), tapAction) { tapAction = it; p.edit().putInt("tapAction", it).apply() }
                Text("Compatible con Huawei M-Pencil (2.ª/3.ª gen/Pro), S Pen y lápices USI. Si tu lápiz usa otro gesto, configúralo desde ⋯ en el editor.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(horizontal = 20.dp)) } }
            item {
                Header("Escritura"); Group {
                Toggle("Enderezar líneas y figuras", "Mantén el trazo quieto para convertirlo en línea, círculo, rectángulo o triángulo", shapes) { shapes = it; p.edit().putBoolean("shapes", it).apply() }
                var rec by remember { mutableStateOf("Comprobando…") }
                suspend fun check() { rec = if (com.arsnova.ink.Recognizer.ensure()) "Listo · en el dispositivo, sin internet" else "No disponible: ${com.arsnova.ink.Recognizer.error}" }
                LaunchedEffect(Unit) { check() }
                ListItem({ Text("Reconocimiento de escritura") }, supportingContent = { Text("$rec\nSirve para buscar dentro de tus notas y convertir tinta a texto (modelo de ~20 MB que se descarga una vez)") },
                    trailingContent = { TextButton({ rec = "Descargando…"; scope.launch { check() } }) { Text("Reintentar") } })
                ListItem({ Text("Entrenar el reconocedor de fórmulas") }, supportingContent = { Text("Copia fórmulas con tu letra para que «A fórmula» te entienda mejor · ${com.arsnova.data.Dictado.count(ctx)} muestras") },
                    trailingContent = { Text("›", style = MaterialTheme.typography.titleLarge) }, modifier = Modifier.clickable { dictado = true })
                var mine by remember { mutableStateOf(com.arsnova.ink.MathInk.custom(ctx).isFile || com.arsnova.ink.Router.custom(ctx).isFile || com.arsnova.ink.Router.figFile(ctx).isFile || com.arsnova.ink.TextInk.custom(ctx).isFile) }
                val pickModel = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) scope.launch {
                        // .ablm = fórmulas; .abnn = decisor (4 clases) o figuras (11 clases), según lo que traiga el archivo
                        val msg = withContext(Dispatchers.IO) { runCatching { val b = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                            when (String(b, 0, 4, Charsets.US_ASCII)) {
                                // lector de texto: un .zip con texto.abnn + texto.json (sus letras)
                                "PK\u0003\u0004" -> { val dir = com.arsnova.ink.TextInk.custom(ctx).parentFile!!.apply { mkdirs() }; var mdl: ByteArray? = null; var js: String? = null
                                    java.util.zip.ZipInputStream(b.inputStream()).use { z -> var e = z.nextEntry; while (e != null) { val n = java.io.File(e.name).name
                                        if (n.endsWith(".abnn")) mdl = z.readBytes() else if (n.endsWith(".json")) js = z.readBytes().decodeToString(); e = z.nextEntry } }
                                    com.arsnova.ink.TextInk.parse(mdl!!, js!!); com.arsnova.ink.TextInk.custom(ctx).writeBytes(mdl!!); com.arsnova.ink.TextInk.customMeta(ctx).writeText(js!!); com.arsnova.ink.TextInk.reset()
                                    p.edit().putBoolean("ownText", true).apply(); "Lector de texto cargado y activado" }
                                "ABLM" -> { com.arsnova.ink.MathInk.parse(b); com.arsnova.ink.MathInk.custom(ctx).apply { parentFile?.mkdirs() }.writeBytes(b); "Modelo de fórmulas cargado" }
                                "ABNN" -> { val n = com.arsnova.ink.Router.parse(b).classes
                                    val f = when (n) { 4 -> com.arsnova.ink.Router.custom(ctx); com.arsnova.ink.Router.FIGURAS.size -> com.arsnova.ink.Router.figFile(ctx); else -> error("$n clases") }
                                    f.apply { parentFile?.mkdirs() }.writeBytes(b); if (n == 4) "Decisor cargado" else "Modelo de figuras cargado" }
                                else -> error("formato") } }.getOrElse { "Ese archivo no es un modelo de ArsNova" } }
                        com.arsnova.ink.MathInk.reset(); com.arsnova.ink.Router.reset(); mine = com.arsnova.ink.MathInk.custom(ctx).isFile || com.arsnova.ink.Router.custom(ctx).isFile || com.arsnova.ink.Router.figFile(ctx).isFile
                        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show() } }
                val saveSamples = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                    if (uri != null) scope.launch { val ok = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { com.arsnova.data.Muestras.exportZip(ctx, it) } }.isSuccess }
                        android.widget.Toast.makeText(ctx, if (ok) "Muestras exportadas" else "No se pudo exportar", android.widget.Toast.LENGTH_SHORT).show() } }
                var ownText by remember { mutableStateOf(p.getBoolean("ownText", false)) }
                Toggle("Lector de texto propio", "Lee la letra sin Google, con un modelo que puedes entrenar con tu letra. Apagado: ML Kit de Google", ownText) { ownText = it; p.edit().putBoolean("ownText", it).apply() }
                ListItem({ Text("Dictado de texto") }, supportingContent = { Text("Copia frases para entrenar el lector propio · ${com.arsnova.data.Muestras.count(ctx, com.arsnova.data.Muestras.TEXTO)} renglones") },
                    trailingContent = { Text("›", style = MaterialTheme.typography.titleLarge) }, modifier = Modifier.clickable { textoDict = true })
                ListItem({ Text("Dibujar figuras") }, supportingContent = { Text("Para entrenar el modelo de figuras · ${com.arsnova.data.Muestras.count(ctx, com.arsnova.data.Muestras.FIGURAS)} muestras") },
                    trailingContent = { Text("›", style = MaterialTheme.typography.titleLarge) }, modifier = Modifier.clickable { figuras = true })
                ListItem({ Text("Exportar muestras de texto, decisor y figuras") }, supportingContent = { Text("${com.arsnova.data.Muestras.count(ctx, com.arsnova.data.Muestras.TEXTO)} de texto · ${com.arsnova.data.Muestras.count(ctx, com.arsnova.data.Muestras.DECISOR)} del decisor (al revisar «Convertir página») · ${com.arsnova.data.Muestras.count(ctx, com.arsnova.data.Muestras.FIGURAS)} de figuras") },
                    modifier = Modifier.clickable { saveSamples.launch("ArsNova-grupos.zip") })
                ListItem({ Text("Cargar modelo entrenado") }, supportingContent = { Text(if (mine) "Usando modelos entrenados con tu letra" else "Lo que sale de Colab: .ablm (fórmulas), .abnn (decisor, figuras) o .zip (texto)") },
                    trailingContent = { if (mine) TextButton({ com.arsnova.ink.MathInk.custom(ctx).delete(); com.arsnova.ink.Router.custom(ctx).delete(); com.arsnova.ink.Router.figFile(ctx).delete(); com.arsnova.ink.TextInk.custom(ctx).delete(); com.arsnova.ink.TextInk.customMeta(ctx).delete(); com.arsnova.ink.MathInk.reset(); com.arsnova.ink.Router.reset(); com.arsnova.ink.TextInk.reset(); mine = false }) { Text("Originales") } },
                    modifier = Modifier.clickable { pickModel.launch(arrayOf("*/*")) })
                Choice("Plantilla por defecto", listOf("Blanco", "Rayado", "Cuadrícula", "Puntos"), tpl) { tpl = it; p.edit().putInt("tpl", it).apply() } } }
            item {
                Header("IA en el dispositivo"); Group {
                var have by remember { mutableStateOf(com.arsnova.data.LocalAi.ready(ctx)) }
                var dl by remember { mutableStateOf<Float?>(null) }
                ListItem({ Text(com.arsnova.data.LocalAi.NAME) },
                    supportingContent = { Column {
                        Text(if (have) "Descargado · funciona sin internet" else "≈547 MB · resúmenes y preguntas de estudio sin conexión")
                        dl?.let { ProgresoLinea(it, Modifier.fillMaxWidth().padding(top = 6.dp)) } } },
                    trailingContent = {
                        if (have) TextButton({ com.arsnova.data.LocalAi.delete(ctx); have = false }) { Text("Borrar") }
                        else TextButton({ dl = 0f; scope.launch {
                            val ok = runCatching { withContext(Dispatchers.IO) { com.arsnova.data.LocalAi.download(ctx) { dl = it } } }.isSuccess
                            dl = null; have = com.arsnova.data.LocalAi.ready(ctx)
                            if (!ok) android.widget.Toast.makeText(ctx, "Falló la descarga", android.widget.Toast.LENGTH_SHORT).show()
                        } }, enabled = dl == null) { Text("Descargar") }
                    }) } }
            item {
                Header("IA en la nube (para LaTeX y resúmenes)"); Group {
                OutlinedTextField(key, { key = it; com.arsnova.Secreto.poner(p.edit(), "aiKey", it.trim()).apply() }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    label = { Text("Clave de API de Gemini o de Claude") }, singleLine = true, supportingText = { Text("Gemini tiene nivel gratuito: crea la clave en aistudio.google.com/apikey. Se guarda solo en este dispositivo.") }) } }
            item {
                Header("Copia de seguridad"); Group {
                val repo = remember { com.arsnova.data.Repo(ctx.applicationContext) }
                var busy by remember { mutableStateOf<String?>(null) }
                val save = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                    if (uri != null) { busy = "Exportando…"; scope.launch {
                        val ok = runCatching { withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri)!!.use { repo.exportZip(it) } } }.isSuccess; busy = null
                        android.widget.Toast.makeText(ctx, if (ok) "Copia guardada" else "No se pudo guardar la copia", android.widget.Toast.LENGTH_SHORT).show() } } }
                val open = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) { busy = "Restaurando…"; scope.launch {
                        val n = runCatching { withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { repo.importZip(it) } } }.getOrNull(); busy = null
                        android.widget.Toast.makeText(ctx, if (n != null) "Copia restaurada" else "Ese archivo no es una copia de ArsNova", android.widget.Toast.LENGTH_LONG).show() } } }
                ListItem({ Text("Exportar todo") }, supportingContent = { Text(busy ?: "Guarda todos tus cuadernos en un archivo .zip (tus notas solo viven en esta tablet)") },
                    modifier = Modifier.clickable(enabled = busy == null) { save.launch("ArsNova-copia.zip") })
                ListItem({ Text("Restaurar una copia") }, supportingContent = { Text("Añade los cuadernos de un .zip exportado antes") },
                    modifier = Modifier.clickable(enabled = busy == null) { open.launch(arrayOf("application/zip", "application/octet-stream")) }) } }
            item {
                Header("Sincronización (WebDAV / Nextcloud)"); Group {
                var url by remember { mutableStateOf(p.getString("davUrl", "")!!) }
                var user by remember { mutableStateOf(p.getString("davUser", "")!!) }
                var pass by remember { mutableStateOf(com.arsnova.Secreto.leer(p, "davPass") ?: "") }
                var davAuto by remember { mutableStateOf(p.getBoolean("davAuto", true)) }
                var last by remember { mutableStateOf(p.getString("davLast", "")!!) }
                var syncing by remember { mutableStateOf(false) }
                OutlinedTextField(url, { url = it; p.edit().putString("davUrl", it.trim()).apply() }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), label = { Text("Dirección WebDAV") }, singleLine = true,
                    supportingText = { Text("Nextcloud: https://tu-servidor/remote.php/dav/files/USUARIO/ · se crea la carpeta ArsNova") })
                OutlinedTextField(user, { user = it; p.edit().putString("davUser", it.trim()).apply() }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), label = { Text("Usuario") }, singleLine = true)
                OutlinedTextField(pass, { pass = it; com.arsnova.Secreto.poner(p.edit(), "davPass", it).apply() }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), label = { Text("Contraseña de aplicación") }, singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), supportingText = { Text("Se guarda cifrada solo en este dispositivo") })
                Toggle("Sincronizar al abrir", "Al entrar a la biblioteca se suben y bajan los cambios", davAuto) { davAuto = it; p.edit().putBoolean("davAuto", it).apply() }
                ListItem({ Text("Sincronizar ahora") }, supportingContent = { Text(if (syncing) "Sincronizando…" else last.ifBlank { "Fusiona por trazo: puedes escribir en dos dispositivos sin perder nada" }) },
                    trailingContent = { if (syncing) CircularProgressIndicator(Modifier.size(20.dp)) },
                    modifier = Modifier.clickable(enabled = !syncing) { val c = com.arsnova.data.Sync.conf(p)
                        if (c == null) { android.widget.Toast.makeText(ctx, "Escribe la dirección y el usuario", android.widget.Toast.LENGTH_SHORT).show(); return@clickable }
                        syncing = true; scope.launch {
                            last = withContext(Dispatchers.IO) { runCatching { com.arsnova.data.Sync(ctx.applicationContext, com.arsnova.data.Repo(ctx.applicationContext), c).run().toString() }.getOrElse { "Error: " + (it.message ?: it.javaClass.simpleName) } }
                                .let { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date()) + " · " + it }
                            p.edit().putString("davLast", last).apply(); syncing = false } }) } }
            item {
                Header("Actualizaciones"); Group {
                Toggle("Buscar al abrir", "Avisa cuando hay una versión nueva en GitHub", auto) { auto = it; p.edit().putBoolean("autoUpdate", it).apply() }
                ListItem({ Text("Buscar actualización ahora") }, supportingContent = { Text("Versión instalada: ${Updater.current(ctx)}") },
                    trailingContent = { if (checking) { if (com.arsnova.fx.fxOn("spinner")) com.arsnova.fx.Girador(Modifier.size(22.dp), Ars.Text) else CircularProgressIndicator(Modifier.size(20.dp)) } },
                    modifier = Modifier.clickable { checking = true; scope.launch {
                        val r = withContext(Dispatchers.IO) { Updater.latest() }; checking = false
                        if (r != null && r.code > Updater.current(ctx)) upd = r
                        else android.widget.Toast.makeText(ctx, if (r == null) "Sin conexión con GitHub" else "Ya tienes la última versión", android.widget.Toast.LENGTH_SHORT).show()
                    } }) } }
            item { Header("Acerca de"); Group {; ListItem({ Text("ArsNova") }, supportingContent = { Text("github.com/${Updater.REPO}") }) }; Spacer(Modifier.height(40.dp)) }
        }
    }
    }
    upd?.let { UpdateDialog(it) { upd = null } }
}

/**
 * Ventana de actualización con la forma de la de BitChord (github.com/kushagrasinghx/BitChord, GPL-3.0,
 * ui/components/UpdateAvailableDialog.kt): tarjeta estrecha tipo alerta de iOS, líneas finísimas, acciones a
 * todo el ancho apiladas bajo el mensaje y el progreso de la descarga como un relleno fino.
 */
@Composable
fun UpdateDialog(r: Updater.Rel, onDismiss: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var prog by remember { mutableStateOf<Float?>(null) }
    val appear = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, androidx.compose.animation.core.tween(220)) }
    androidx.compose.ui.window.Dialog({ if (prog == null) onDismiss() }) {
        Column(Modifier.graphicsLayer { val k = 1.12f - 0.12f * appear.value; scaleX = k; scaleY = k; alpha = appear.value }
            .width(280.dp).clip(RoundedCornerShape(18.dp)).background(Ars.Sheet)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Nueva versión disponible", style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp), textAlign = TextAlign.Center)
                Text("ArsNova ${r.tag}", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = Ars.Muted, textAlign = TextAlign.Center)
                if (r.notes.isNotBlank()) Text(r.notes, Modifier.padding(top = 10.dp).heightIn(max = 200.dp).verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall.copy(lineHeight = 17.sp), textAlign = TextAlign.Center)
                prog?.let { v ->
                    Box(Modifier.padding(top = 14.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(Ars.Text.copy(alpha = 0.14f))) {
                        Box(Modifier.fillMaxWidth(v.coerceIn(0f, 1f)).height(4.dp).clip(CircleShape).background(Ars.Text)) }
                }
            }
            @Composable fun Action(t: String, strong: Boolean, enabled: Boolean, on: () -> Unit) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Ars.Line))
                Box(Modifier.fillMaxWidth().height(46.dp).clickable(enabled = enabled, onClick = on), contentAlignment = Alignment.Center) {
                    Text(t, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Medium), color = Ars.Text.copy(alpha = if (enabled) 1f else 0.4f)) }
            }
            Action(if (prog == null) "Actualizar" else "Descargando…", true, prog == null) { prog = 0f; scope.launch {
                val f = runCatching { withContext(Dispatchers.IO) { Updater.download(ctx, r) { v -> prog = v } } }.getOrNull()
                prog = null
                if (f != null) { Updater.install(ctx, f); onDismiss() } else android.widget.Toast.makeText(ctx, "Falló la descarga", android.widget.Toast.LENGTH_SHORT).show()
            } }
            Action("Más tarde", false, prog == null, onDismiss)
        }
    }
}
