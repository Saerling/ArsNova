package com.arsnova.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.arsnova.data.NotebookMeta
import com.arsnova.data.Repo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** Punto de la pantalla (0..1) desde el que se abrió la última pantalla: de ahí crece y ahí vuelve. */
object Origen { var x = 0.5f; var y = 0.5f }

/** Trabajo en segundo plano (importar): sigue aunque cambies de pantalla y se anuncia con una píldora. */
object Fondo {
    var texto by mutableStateOf<String?>(null)
        private set
    /** Sube al terminar cada trabajo, para que la biblioteca vuelva a leer. */
    var hechos by mutableIntStateOf(0)
    private val scope: CoroutineScope by lazy { MainScope() }
    private var activos = 0
    fun lanzar(t: String, bloque: suspend () -> Unit) {
        activos++; texto = t
        scope.launch { try { bloque() } finally { if (--activos == 0) texto = null } }
    }
}

class Accion(val texto: String, val icon: ImageVector, val peligro: Boolean = false, val hacer: () -> Unit)

/** Mantener presionado un cuaderno: su contexto en una tarjeta flotante que se cierra arrastrando hacia abajo. */
@Composable
fun TarjetaNota(repo: Repo, m: NotebookMeta, onDismiss: () -> Unit, acciones: List<Accion>) {
    val thumb by produceState<ImageBitmap?>(null, m.id) {
        value = withContext(Dispatchers.IO) { repo.thumb(m.id).takeIf { it.exists() }?.let { android.graphics.BitmapFactory.decodeFile(it.path)?.asImageBitmap() } }
    }
    androidx.compose.ui.window.Dialog(onDismiss) {
        val a = remember { Animatable(0f) }
        LaunchedEffect(Unit) { a.animateTo(1f, spring(dampingRatio = 0.75f, stiffness = 500f)) }
        var baja by remember { mutableFloatStateOf(0f) }
        Surface(Modifier.width(320.dp).graphicsLayer { val k = 0.85f + 0.15f * a.value; scaleX = k; scaleY = k; alpha = a.value.coerceIn(0f, 1f); translationY = baja }
            .pointerInput(Unit) { detectVerticalDragGestures(onDragEnd = { if (baja > 90.dp.toPx()) onDismiss() else baja = 0f }, onDragCancel = { baja = 0f }) { c, d -> c.consume(); baja = (baja + d).coerceAtLeast(0f) } },
            shape = squircle(32), color = Ars.Sheet, border = BorderStroke(1.dp, Ars.GlassBorder), shadowElevation = 18.dp) {
            Column(Modifier.padding(16.dp)) {
                Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(72.dp, 96.dp).clip(RoundedCornerShape(4.dp, 12.dp, 12.dp, 4.dp)).background(androidx.compose.ui.graphics.Color.White)) {
                        if (m.pattern > 0) CoverArt(m.cover, m.pattern, Modifier.fillMaxSize())
                        else thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    }
                    Column(Modifier.padding(start = 16.dp)) {
                        Text(m.title, style = MaterialTheme.typography.titleLarge, maxLines = 2)
                        Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(m.updated)) + " · " + (if (m.pages == 1) "1 página" else "${m.pages} páginas"),
                            style = MaterialTheme.typography.bodySmall, color = Ars.Muted)
                        if (m.folder.isNotBlank() && m.folder != Repo.TRASH) Text("En ${m.folder}", style = MaterialTheme.typography.bodySmall, color = Ars.Muted)
                    }
                }
                acciones.forEach { x ->
                    Row(Modifier.fillMaxWidth().height(48.dp).clip(squircle(16)).clickable(onClick = x.hacer).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val c = if (x.peligro) Brand else Ars.Text
                        Icon(x.icon, null, Modifier.size(20.dp), tint = c)
                        Text(x.texto, Modifier.padding(start = 14.dp), style = MaterialTheme.typography.bodyLarge, color = c)
                    }
                }
            }
        }
    }
}
