package com.arsnova.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.arsnova.data.Dictado
import com.arsnova.data.Modelos
import com.arsnova.data.Muestras
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pestaña «Entrenar»: todo lo de enseñarle tu letra a ArsNova en un sitio y en tres pasos.
 * 1. Juntar muestras (cada modelo con su tarjeta y su barra de avance). 2. Exportar y abrir Colab (un botón cada uno).
 * 3. Cargar el archivo que devuelve Colab. Cada paso dice qué hacer y cuándo ya vale la pena.
 */
@Composable
fun EntrenarScreen() {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var sub by rememberSaveable { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) }   // al volver de juntar muestras se recalculan los números
    when (sub) {
        "formulas" -> { androidx.activity.compose.BackHandler { sub = ""; tick++ }; DictadoScreen { sub = ""; tick++ }; return }
        "texto" -> { androidx.activity.compose.BackHandler { sub = ""; tick++ }; TextoScreen { sub = ""; tick++ }; return }
        "figuras" -> { androidx.activity.compose.BackHandler { sub = ""; tick++ }; FigurasScreen { sub = ""; tick++ }; return }
        "starnote" -> { androidx.activity.compose.BackHandler { sub = ""; tick++ }; RevisarStarNote { sub = ""; tick++ }; return }
        "embellecer" -> { androidx.activity.compose.BackHandler { sub = "" }; EmbellecerScreen { sub = "" }; return }
    }
    val p = remember { ctx.getSharedPreferences("ars", 0) }
    val n = remember(tick) { mapOf("formulas" to Dictado.count(ctx), "texto" to Muestras.count(ctx, Muestras.TEXTO),
        "decisor" to Muestras.count(ctx, Muestras.DECISOR), "figuras" to Muestras.count(ctx, Muestras.FIGURAS)) }
    var propios by remember(tick) { mutableStateOf(Modelos.propios(ctx)) }
    var ownText by remember { mutableStateOf(p.getBoolean("ownText", false)) }
    var busy by remember { mutableStateOf(false) }
    fun toast(t: String) = android.widget.Toast.makeText(ctx, t, android.widget.Toast.LENGTH_LONG).show()
    val export = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch { val ok = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { Modelos.exportar(ctx, it) } }.isSuccess }
            toast(if (ok) "Listo. Ahora abre Colab y súbelo" else "No se pudo exportar") } }
    val load = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { busy = true; scope.launch {
            val msg = withContext(Dispatchers.IO) { runCatching { Modelos.instalar(ctx, ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }) }.getOrElse { it.message ?: "No se pudo cargar" } }
            busy = false; propios = Modelos.propios(ctx); ownText = p.getBoolean("ownText", false); toast(msg) } } }

    Ambient(Modifier.fillMaxSize()) {
        LazyVerticalGrid(GridCells.Adaptive(300.dp), Modifier.fillMaxSize().statusBarsPadding().wrapContentWidth().widthIn(max = 1100.dp),
            contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) { Column(Modifier.padding(start = 4.dp, bottom = 4.dp)) {
                Text("Entrenar", style = MaterialTheme.typography.headlineLarge)
                Text("Enséñale tu letra a ArsNova en tres pasos. Todo se queda en tu tablet hasta que tú lo exportas.", color = Ars.Muted) } }
            // ---- los tres pasos
            item(span = { GridItemSpan(maxLineSpan) }) { Column(Modifier.clip(squircle(22)).background(Ars.Card).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Paso(1, "Junta muestras", "Abajo, en cada tarjeta. Llevas ${n.values.sum()} en total.") {}
                Paso(2, "Entrena en Google Colab", "Exporta tus muestras, abre Colab, elige «Entorno de ejecución › Ejecutar todo» y sube el archivo cuando te lo pida. Gratis, unos minutos.") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ export.launch("ArsNova-entrenamiento.zip") }, enabled = n.values.sum() > 0) { Text("Exportar muestras") }
                        OutlinedButton({ ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Modelos.COLAB))) }) { Text("Abrir Colab") } } }
                Paso(3, "Carga tus modelos", if (propios.isEmpty()) "Elige el archivo «ArsNova-modelos.zip» que te descargó Colab." else "En uso, entrenados con tu letra: ${propios.joinToString(", ")}.") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ load.launch(arrayOf("*/*")) }, enabled = !busy) { Text(if (busy) "Cargando…" else "Cargar modelos") }
                        if (Modelos.informe(ctx) != null) TextButton({ ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Modelos.informe(ctx)), "Compartir informe de modelos")) }) { Text("Informe") }
                        if (propios.isNotEmpty()) TextButton({ Modelos.originales(ctx); propios = emptyList(); ownText = false; toast("Volviste a los modelos originales") }) { Text("Volver a los originales") } } }
            } }
            item(span = { GridItemSpan(maxLineSpan) }) { Text("Muestras por modelo", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
            items(listOf(
                Triple("formulas", "Fórmulas", "Copia fórmulas: «A fórmula» y «Convertir página» leerán mejor tus ecuaciones. También cuentan las fórmulas que corriges."),
                Triple("texto", "Texto", "Copia frases cortas: el lector de texto propio aprende tu letra, la ñ y las tildes. También cuenta lo que corriges al revisar."),
                Triple("decisor", "Decisor", "Separa texto, fórmulas y dibujos al convertir una página. Sus muestras salen de «Convertir página › Revisar» en un cuaderno."),
                Triple("figuras", "Figuras", "Dibuja figuras (y cosas que no lo son): así al dejar el lápiz quieto solo se endereza lo que es una figura."),
            )) { (key, name, desc) ->
                val goal = mapOf("formulas" to 300, "texto" to 200, "decisor" to 150, "figuras" to 440)[key]!!; val c = n[key]!!
                Column(Modifier.clip(squircle(22)).background(Ars.Card).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        if (name.lowercase().let { nm -> propios.any { nm.startsWith(it.take(4)) } }) Text("Tuyo", style = MaterialTheme.typography.labelMedium, color = Brand) }
                    Text(desc, style = MaterialTheme.typography.bodyMedium, color = Ars.Muted)
                    LinearProgressIndicator({ (c.toFloat() / goal).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), color = if (c >= goal) Color(0xFF34C759) else Ars.Text, trackColor = Ars.Text.copy(alpha = 0.12f))
                    Text(if (c >= goal) "$c muestras · ya vale la pena entrenar" else "$c de $goal muestras recomendadas", style = MaterialTheme.typography.labelMedium, color = Ars.Muted)
                    if (key == "texto") Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { ownText = !ownText; p.edit().putBoolean("ownText", ownText).apply() }) {
                        Text("Usar el lector propio (sin Google)", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(ownText, { ownText = it; p.edit().putBoolean("ownText", it).apply() }) }
                    if (key == "texto") { val pend = remember(tick) { Muestras.cuantasPendientes(ctx) }
                        if (pend > 0) OutlinedButton({ sub = "starnote" }, Modifier.fillMaxWidth()) { Text("Revisar $pend frases de StarNote") } }
                    if (key == "decisor") Text("Cómo: abre un cuaderno › ⋮ › Vista LaTeX › Convertir esta página › Revisar.", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    else Button({ sub = key }, Modifier.fillMaxWidth()) { Text("Juntar muestras") }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { Text("Tu escritura y la app", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
            item { val est = remember(tick) { com.arsnova.ink.Embellecer.cargar(p) }
                Column(Modifier.clip(squircle(22)).background(Ars.Card).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Embellecer letra", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        if (!est.incl.isNaN()) Text("Tuyo", style = MaterialTheme.typography.labelMedium, color = Brand) }
                    Text("Escribe unas frases con tu mejor letra: ArsNova aprende tu inclinación. Luego, en un cuaderno, selecciona con el lazo y toca «Embellecer».", style = MaterialTheme.typography.bodyMedium, color = Ars.Muted)
                    Text("Se entrena aquí mismo, al instante. No necesita Colab.", style = MaterialTheme.typography.labelMedium, color = Ars.Muted)
                    Button({ sub = "embellecer" }, Modifier.fillMaxWidth()) { Text(if (est.incl.isNaN()) "Enseñar mi mejor letra" else "Ajustar y probar") } } }
            item { var on by remember { mutableStateOf(com.arsnova.ink.Fluidez.on) }; var n by remember { mutableIntStateOf(com.arsnova.ink.Fluidez.cuadros()) }
                Column(Modifier.clip(squircle(22)).background(Ars.Card).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Medir fluidez", style = MaterialTheme.typography.titleLarge)
                    Text("Mientras escribes, mide cada cuadro, el tiempo de pintar y el retraso del lápiz, y anota los tirones con lo que estabas haciendo. Compártelo y lo uso para quitar los tirones.", style = MaterialTheme.typography.bodyMedium, color = Ars.Muted)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { on = !on; com.arsnova.ink.Fluidez.on = on; p.edit().putBoolean("fluidez", on).apply() }) {
                        Text(if (on) "Midiendo · $n cuadros" else "Apagado", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(on, { on = it; com.arsnova.ink.Fluidez.on = it; p.edit().putBoolean("fluidez", it).apply() }) }
                    if (on) Text("Abre un cuaderno (o vuelve a entrar) para que empiece a medir. Usa la app normal: escribe, haz zoom, pasa páginas.", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
                            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, com.arsnova.ink.Fluidez.informe(v)), "Compartir informe")) },
                            enabled = n > 0 || com.arsnova.ink.Fluidez.cuadros() > 0) { Text("Compartir informe") }
                        TextButton({ com.arsnova.ink.Fluidez.reiniciar(); n = 0 }) { Text("Empezar de cero") } } } }
        }
    }
}

@Composable
private fun Paso(num: Int, title: String, body: String, actions: @Composable () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    Box(Modifier.size(32.dp).clip(CircleShape).background(Ars.Text), contentAlignment = Alignment.Center) { Text("$num", color = Ars.Bg, style = MaterialTheme.typography.titleSmall) }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium); Text(body, style = MaterialTheme.typography.bodyMedium, color = Ars.Muted); actions() }
}
