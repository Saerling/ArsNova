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
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
    // cada fila con su ícono en una esfera; las filas de una tarjeta se separan con líneas finas
    @Composable fun Toggle(icon: androidx.compose.ui.graphics.vector.ImageVector, t: String, sub: String, v: Boolean, on: (Boolean) -> Unit) =
        ListItem({ Text(t) }, supportingContent = { Text(sub) }, leadingContent = { Icono(icon) }, trailingContent = { Switch(v, on) }, modifier = Modifier.clickable { on(!v) })
    @Composable fun Choice(t: String, opts: List<String>, sel: Int, on: (Int) -> Unit) = Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(t, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        if (com.arsnova.fx.fxOn("segmented")) androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides Ars.Text) { com.arsnova.fx.SegmentadoDeslizante(opts, sel, on, color = Ars.Accent) }
        else SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            opts.forEachIndexed { i, o -> SegmentedButton(sel == i, { on(i) }, SegmentedButtonDefaults.itemShape(i, opts.size)) { Text(o, maxLines = 1) } }
        }
    }

    // el título grande se pliega en una barra de vidrio al bajar
    val pliegue = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Ambient { Scaffold(Modifier.nestedScroll(pliegue.nestedScrollConnection), containerColor = androidx.compose.ui.graphics.Color.Transparent, topBar = {
        LargeTopAppBar({ Text("Ajustes") }, scrollBehavior = pliegue, colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent, scrolledContainerColor = Ars.Glass),
            navigationIcon = { Esfera(ArsIcons.Back, "Atrás", Modifier.padding(start = 12.dp), onClick = onBack) }) }) { pad ->
        // en la tablet los ajustes no se estiran a todo el ancho: columna legible centrada
        LazyColumn(Modifier.padding(pad).fillMaxSize().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 760.dp)) {
            item { Header("Personalización"); Group {
                Choice("Tema", listOf("Sistema", "Claro", "Oscuro", "Nord"), theme, onTheme)
                Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Transparencia de barras y paneles", Modifier.weight(1f)); Text("${Math.round((1f - Look.glass) * 100)} %", color = Ars.Muted) }
                    Slider(1f - Look.glass, { Look.glass = 1f - it; Look.save(p) }, valueRange = 0f..0.5f)
                    // muestra en vivo
                    // muestra sobre una hoja rayada (lo que de verdad hay detrás de las barras), no un degradado de colores
                    Box(Modifier.fillMaxWidth().height(64.dp).clip(squircle(24)).background(androidx.compose.ui.graphics.Color(0xFFF7F5F0)).drawBehind {
                        var y = 14.dp.toPx(); while (y < size.height) { drawLine(androidx.compose.ui.graphics.Color(0xFFD9D3C7), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 1.dp.toPx()); y += 14.dp.toPx() }
                        drawLine(androidx.compose.ui.graphics.Color(0x66E0533D), androidx.compose.ui.geometry.Offset(28.dp.toPx(), 0f), androidx.compose.ui.geometry.Offset(28.dp.toPx(), size.height), 1.dp.toPx()) }, contentAlignment = Alignment.Center) {
                        Pill { Icon(ArsIcons.Pen, null, Modifier.padding(start = 14.dp)); Text("Así se ven las barras", Modifier.padding(horizontal = 12.dp, vertical = 11.dp), style = MaterialTheme.typography.labelLarge) } }
                }
                HorizontalDivider(); Choice("Esquinas", listOf("Mochy", "Continuas (BitChord)", "Redondas"), Look.corners) { Look.corners = it; Look.save(p) }
                HorizontalDivider(); Choice("Mesa bajo la hoja", listOf("Según el tema", "Clara", "Oscura"), Look.desk) { Look.desk = it; Look.save(p) }
                HorizontalDivider(); ListItem({ Text("Biblioteca de animaciones y funciones") }, leadingContent = { Icono(ArsIcons.Sparkle) }, supportingContent = { Text("${com.arsnova.fx.Fx.count(IdsFxArsNova)} de ${IdsFxArsNova.size} activas · Magic UI, Motion Primitives, NumberFlow y más") },
                    trailingContent = { Text("›", style = MaterialTheme.typography.titleLarge) }, modifier = Modifier.clickable { fxLib = true })
                HorizontalDivider(); Toggle(ArsIcons.Sparkle, "Rebote al pulsar", "Los botones se encogen bajo el dedo y vuelven con un pequeño rebote", Look.bounce) { Look.bounce = it; Look.save(p) }
                var art by remember { mutableStateOf(p.getBoolean("barArt", true)) }; var grp by remember { mutableStateOf(p.getBoolean("grouped", false)) }
                HorizontalDivider(); Toggle(ArsIcons.Pen, "Lápices con forma en la barra", "Cada lápiz asoma de pie, como en Apple; apagado, iconos", art) { art = it; p.edit().putBoolean("barArt", it).apply() }
                HorizontalDivider(); Toggle(ArsIcons.Folder, "Agrupar los lápices en un botón", "La barra muestra solo el lápiz en uso; los demás siguen en la rueda", grp) { grp = it; p.edit().putBoolean("grouped", it).apply() } } }
            item {
                Header("Lápiz"); Group {
                Toggle(ArsIcons.Pen, "Solo lápiz", "Rechazo de palma: el dedo solo mueve y hace zoom", stylus) { stylus = it; p.edit().putBoolean("stylusOnly", it).apply() }
                var lowLat by remember { mutableStateOf(p.getBoolean("lowLatency", false)) }
                HorizontalDivider(); Toggle(ArsIcons.Laser, "Tinta de baja latencia (experimental)", "Jetpack Ink pinta el trazo en curso pegado al lápiz (bolígrafo, pluma, monolínea y rotulador). Se aplica al abrir un cuaderno", lowLat) { lowLat = it; p.edit().putBoolean("lowLatency", it).apply() }
                HorizontalDivider(); Toggle(ArsIcons.Undo, "Gestos con los dedos", "Toque con dos dedos para deshacer, con tres para rehacer", gestures) { gestures = it; p.edit().putBoolean("tapGestures", it).apply() }
                HorizontalDivider(); Choice("Presión del lápiz", listOf("Suave", "Normal", "Firme"), press) { press = it; p.edit().putInt("press", it).apply() }
                var cal by remember { mutableStateOf(false) }; var calOk by remember { mutableStateOf(p.contains("pHi")) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icono(ArsIcons.Edit); Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) { Text("Calibrar a mi mano"); Text(if (calOk) "Calibrado: tu trazo suave y tu trazo fuerte cubren todo el grosor" else "Escribe suave y fuerte unos segundos y el lápiz se ajusta a ti",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline) }
                    if (calOk) TextButton({ p.edit().remove("pLo").remove("pHi").apply(); calOk = false }) { Text("Quitar") }
                    FilledTonalButton({ cal = true }) { Text(if (calOk) "Repetir" else "Calibrar") } }
                if (cal) CalibrarPresion({ cal = false }) { lo, hi -> p.edit().putFloat("pLo", lo).putFloat("pHi", hi).apply(); calOk = true; cal = false }
                HorizontalDivider(); Choice("Doble toque del lápiz", listOf("Rueda", "Borrador", "Deshacer", "Lazo", "Nada"), tapAction) { tapAction = it; p.edit().putInt("tapAction", it).apply() }
                Text("Compatible con Huawei M-Pencil (2.ª/3.ª gen/Pro), S Pen y lápices USI. Si tu lápiz usa otro gesto, configúralo desde ⋯ en el editor.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(horizontal = 20.dp)) } }
            item {
                Header("Escritura"); Group {
                Toggle(ArsIcons.Shapes, "Enderezar líneas y figuras", "Mantén el trazo quieto para convertirlo en línea, círculo, rectángulo o triángulo", shapes) { shapes = it; p.edit().putBoolean("shapes", it).apply() }
                var rec by remember { mutableStateOf("Comprobando…") }
                suspend fun check() { rec = if (com.arsnova.ink.Recognizer.ensure()) "Listo · en el dispositivo, sin internet" else "No disponible: ${com.arsnova.ink.Recognizer.error}" }
                LaunchedEffect(Unit) { check() }
                HorizontalDivider(); ListItem({ Text("Reconocimiento de escritura") }, leadingContent = { Icono(ArsIcons.Search) }, supportingContent = { Text("$rec\nSirve para buscar dentro de tus notas y convertir tinta a texto (modelo de ~20 MB que se descarga una vez)") },
                    trailingContent = { TextButton({ rec = "Descargando…"; scope.launch { check() } }) { Text("Reintentar") } })
                HorizontalDivider(); ListItem({ Text("Entrenar con tu letra") }, leadingContent = { Icono(ArsIcons.Star) }, supportingContent = { Text("Fórmulas, texto, decisor y figuras: en la pestaña «Entrenar» de la pantalla principal") })
                HorizontalDivider(); Choice("Plantilla por defecto", listOf("Blanco", "Rayado", "Cuadrícula", "Puntos"), tpl) { tpl = it; p.edit().putInt("tpl", it).apply() } } }
            item {
                Header("IA en el dispositivo"); Group {
                var have by remember { mutableStateOf(com.arsnova.data.LocalAi.ready(ctx)) }
                var dl by remember { mutableStateOf<Float?>(null) }
                ListItem({ Text(com.arsnova.data.LocalAi.NAME) }, leadingContent = { Icono(ArsIcons.Sparkle) },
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
                        val msg = restaurarCopia(ctx, repo, uri); busy = null
                        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show() } } }
                ListItem({ Text("Exportar todo") }, leadingContent = { Icono(ArsIcons.Export) }, supportingContent = { Text(busy ?: "Guarda todos tus cuadernos en un archivo .zip (tus notas solo viven en esta tablet)") },
                    modifier = Modifier.clickable(enabled = busy == null) { save.launch("ArsNova-copia.zip") })
                HorizontalDivider(); ListItem({ Text("Restaurar una copia") }, leadingContent = { Icono(ArsIcons.Import) }, supportingContent = { Text("Añade los cuadernos de una copia de ArsNova (.zip) o de StarNote (.note)") },
                    modifier = Modifier.clickable(enabled = busy == null) { open.launch(arrayOf("*/*")) }) } }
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
                Toggle(ArsIcons.Redo, "Sincronizar al abrir", "Al entrar a la biblioteca se suben y bajan los cambios", davAuto) { davAuto = it; p.edit().putBoolean("davAuto", it).apply() }
                HorizontalDivider(); ListItem({ Text("Sincronizar ahora") }, leadingContent = { Icono(ArsIcons.Redo) }, supportingContent = { Text(if (syncing) "Sincronizando…" else last.ifBlank { "Fusiona por trazo: puedes escribir en dos dispositivos sin perder nada" }) },
                    trailingContent = { if (syncing) Orbita() },
                    modifier = Modifier.clickable(enabled = !syncing) { val c = com.arsnova.data.Sync.conf(p)
                        if (c == null) { android.widget.Toast.makeText(ctx, "Escribe la dirección y el usuario", android.widget.Toast.LENGTH_SHORT).show(); return@clickable }
                        syncing = true; scope.launch {
                            last = withContext(Dispatchers.IO) { runCatching { com.arsnova.data.Sync(ctx.applicationContext, com.arsnova.data.Repo(ctx.applicationContext), c).run().toString() }.getOrElse { "Error: " + (it.message ?: it.javaClass.simpleName) } }
                                .let { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date()) + " · " + it }
                            p.edit().putString("davLast", last).apply(); syncing = false } }) } }
            item {
                Header("Actualizaciones"); Group {
                Toggle(ArsIcons.Down, "Buscar al abrir", "Avisa cuando hay una versión nueva en GitHub", auto) { auto = it; p.edit().putBoolean("autoUpdate", it).apply() }
                HorizontalDivider(); ListItem({ Text("Buscar actualización ahora") }, leadingContent = { Icono(ArsIcons.Down) }, supportingContent = { Text("Versión instalada: ${Updater.current(ctx)}") },
                    trailingContent = { if (checking) { if (com.arsnova.fx.fxOn("spinner")) com.arsnova.fx.Girador(Modifier.size(22.dp), Ars.Text) else Orbita() } },
                    modifier = Modifier.clickable { checking = true; scope.launch {
                        val r = withContext(Dispatchers.IO) { Updater.latest() }; checking = false
                        if (r != null && r.code > Updater.current(ctx)) upd = r
                        else android.widget.Toast.makeText(ctx, if (r == null) "Sin conexión con GitHub" else "Ya tienes la última versión", android.widget.Toast.LENGTH_SHORT).show()
                    } }) } }
            item { Header("Acerca de"); Group {; ListItem({ Text("ArsNova") }, leadingContent = { Icono(ArsIcons.Pen) }, supportingContent = { Text("github.com/${Updater.REPO}") }) }; Spacer(Modifier.height(40.dp)) }
        }
    }
    }
    upd?.let { UpdateDialog(it) { upd = null } }
}

/** Ícono de una fila de ajustes, dentro de una esfera. */
@Composable
private fun Icono(icon: androidx.compose.ui.graphics.vector.ImageVector) =
    Box(Modifier.size(40.dp).clip(CircleShape).background(Ars.PillFill), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(20.dp), tint = Ars.Text) }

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
            .width(280.dp).clip(RoundedCornerShape(28.dp)).background(Ars.Sheet)) {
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

/** Copia de ArsNova (trae index.json) o copia/nota de StarNote (.note): se distingue por el contenido, no por la extensión. Devuelve qué contar. */
internal suspend fun restaurarCopia(ctx: android.content.Context, repo: com.arsnova.data.Repo, uri: android.net.Uri): String = runCatching { withContext(Dispatchers.IO) {
    val ars = ctx.contentResolver.openInputStream(uri)!!.use { i -> java.util.zip.ZipInputStream(i).use { z -> generateSequence { z.nextEntry }.any { java.io.File(it.name).name == "index.json" } } }
    if (ars) { val r = ctx.contentResolver.openInputStream(uri)!!.use { repo.importZip(it) }
        "Copia restaurada: ${r.cuadernos} cuadernos" + if (r.aparte > 0) " · ${r.aparte} como «(copia)» porque el de la tablet es más nuevo" else "" }
    else { val r = ctx.contentResolver.openInputStream(uri)!!.use { repo.importStarNote(it, "StarNote", CoverColors[0]) }
        "Importadas ${r.nuevas} notas de StarNote" + if (r.repetidas > 0) " · ${r.repetidas} ya estaban" else "" } } }
    .getOrElse { android.util.Log.e("ArsNova", "restaurar", it)
        "No se pudo restaurar: ${it.javaClass.simpleName}${it.message?.let { m -> " · $m" } ?: ""}" }
