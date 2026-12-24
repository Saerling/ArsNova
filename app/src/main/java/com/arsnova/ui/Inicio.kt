package com.arsnova.ui

import android.app.Activity
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arsnova.data.Repo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pantalla principal: «Inicio» (la portada y, justo debajo, tus cuadernos) y «Entrenar» (enseñarle tu letra a los
 * modelos), con los iconos arriba y la barra flotante abajo.
 * [abrirConPortada]: solo al abrir la app; la hoja sube sola a los dos segundos y [onPortadaVista] lo apunta.
 */
@Composable
fun Inicio(repo: Repo, onSettings: () -> Unit, abrirConPortada: Boolean = false, onPortadaVista: () -> Unit = {}, onOpen: (String) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var buscando by rememberSaveable { mutableStateOf(false) }
    var pedido by remember { mutableIntStateOf(0) }
    val pager = rememberPagerState(initialPage = if (abrirConPortada) 0 else 1) { 2 }
    val scope = rememberCoroutineScope()
    var tocada by remember { mutableStateOf(false) }
    val subida = spring<Float>(dampingRatio = 0.82f, stiffness = Spring.StiffnessLow)
    fun aCuadernos() { tab = 0; scope.launch { pager.animateScrollToPage(1, animationSpec = subida) } }
    LaunchedEffect(Unit) {
        if (abrirConPortada) { delay(2000); if (!tocada && pager.currentPage == 0 && !pager.isScrollInProgress) pager.animateScrollToPage(1, animationSpec = subida) }
    }
    LaunchedEffect(pager.settledPage) { if (pager.settledPage == 1) onPortadaVista() }
    // la otra página se prepara después del primer cuadro: así abrir la app no paga las dos a la vez
    var pintado by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withFrameNanos { }; withFrameNanos { }; pintado = true }
    val sube = { (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, 1f) }
    val enPortada by remember { derivedStateOf { tab == 0 && pager.currentPage + pager.currentPageOffsetFraction < 0.6f } }

    // la portada es oscura también en el tema claro: los iconos del sistema van en blanco mientras se ve
    val view = LocalView.current
    val claro = !Ars.dark && !enPortada
    SideEffect {
        (view.context as? Activity)?.window?.let { w -> androidx.core.view.WindowCompat.getInsetsController(w, view).isAppearanceLightStatusBars = claro }
    }

    Box(Modifier.fillMaxSize().background(Ars.Bg)) {
        if (tab == 0) {
            val notas = remember(Fondo.hechos, pager.settledPage) { repo.list().filter { it.folder != Repo.TRASH } }
            VerticalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = if (pintado) 1 else 0) { pagina ->
                if (pagina == 0) Portada(
                    "${notas.size}", if (notas.size == 1) "cuaderno" else "cuadernos",
                    notas.firstOrNull()?.let { "Guardada" to it.title } ?: ("Lista" to "para tu primera nota"),
                    sube, { tocada = true })
                else LibraryScreen(repo, onSettings, DeInicio(buscando, { buscando = it }, pedido) { pedido = 0 }, onOpen)
            }
        }
        // la barra flota: Entrenar termina por encima de ella y empieza por debajo de los iconos
        else Box(Modifier.fillMaxSize().statusBarsPadding().padding(top = 56.dp).consumeWindowInsets(WindowInsets.statusBars)
            .navigationBarsPadding().padding(bottom = 72.dp).consumeWindowInsets(WindowInsets.navigationBars)) { EntrenarScreen() }

        val tinta = if (enPortada) Color.White else Ars.Text
        // sobre los cuadernos flotan en vidrio, para que no se pierdan encima de una tapa clara
        val vidrio = if (enPortada) Modifier else Modifier.clip(CircleShape).background(Ars.Glass)
        AccionesArriba(tinta, { Origen.x = 0.9f; Origen.y = 0.08f; aCuadernos(); pedido = PEDIR_NOTA }, { aCuadernos(); pedido = PEDIR_IMPORTAR },
            { Origen.x = 0.95f; Origen.y = 0.08f; onSettings() }, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 8.dp, end = 8.dp).then(vidrio))
        if (!enPortada) Box(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 12.dp, top = 8.dp).size(48.dp)
            .bounceClick(scale = 0.88f, role = Role.Button) { buscando = false; tocada = true; tab = 0; scope.launch { pager.animateScrollToPage(0, animationSpec = subida) } }
            .semantics(mergeDescendants = true) { contentDescription = "Portada" }, contentAlignment = Alignment.Center) { MarcaPortada() }

        // con la búsqueda abierta el campo ocupa el sitio de la barra
        if (!(tab == 0 && buscando)) Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 8.dp)) {
            BarraInicio(tab, { tocada = true; buscando = false; tab = it }, enPortada) {
                Esfera(ArsIcons.Search, "Buscar", sobreLuz = enPortada) { tocada = true; aCuadernos(); buscando = true }
            }
        }
    }
}

/** Barra de navegación: una píldora de vidrio; la pestaña elegida dice su nombre y las demás muestran su icono. [lado] es la esfera de buscar. */
@Composable
fun BarraInicio(tab: Int, onTab: (Int) -> Unit, sobreLuz: Boolean = false, lado: @Composable () -> Unit = {}) {
    val v = LocalView.current
    val tinta = if (sobreLuz) Color.White else Ars.Text
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = CircleShape, color = if (sobreLuz) Color(0x24FFFFFF) else Ars.Glass, shadowElevation = if (sobreLuz) 0.dp else 8.dp,
            border = BorderStroke(1.dp, if (sobreLuz) Color(0x38FFFFFF) else Ars.GlassBorder)) {
            Row(Modifier.padding(4.dp).width(208.dp)) {
                listOf("Inicio" to ArsIcons.Home, "Entrenar" to ArsIcons.Cap).forEachIndexed { i, (nombre, icono) ->
                    val elegida = tab == i
                    Box((if (elegida) Modifier else Modifier.weight(1f)).animateContentSize(spring(dampingRatio = 0.7f, stiffness = 500f)).height(44.dp)
                        .clip(CircleShape).background(if (elegida) tinta.copy(alpha = 0.15f) else Color.Transparent)
                        .bounceClick(scale = 0.95f) { if (!elegida) { v.tacto(Tacto.ELEGIR); onTab(i) } }
                        .semantics(mergeDescendants = true) { role = Role.Tab; selected = elegida; contentDescription = nombre }, contentAlignment = Alignment.Center) {
                        if (elegida) Text(nombre, Modifier.padding(horizontal = 16.dp), color = tinta, fontFamily = Serif, fontSize = 19.sp, maxLines = 1)
                        else Icon(icono, null, Modifier.size(22.dp), tint = tinta)
                    }
                }
            }
        }
        lado()
    }
}

/** Esfera: una sola acción aparte (buscar, ajustes, cerrar). */
@Composable
fun Esfera(icon: ImageVector, desc: String, modifier: Modifier = Modifier, sobreLuz: Boolean = false, onClick: () -> Unit) {
    Surface(modifier.size(52.dp).bounceClick(scale = 0.88f, role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = desc },
        shape = CircleShape, color = if (sobreLuz) Color(0x24FFFFFF) else Ars.Glass, shadowElevation = if (sobreLuz) 0.dp else 8.dp,
        border = BorderStroke(1.dp, if (sobreLuz) Color(0x38FFFFFF) else Ars.GlassBorder)) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(24.dp), tint = if (sobreLuz) Color.White else Ars.Text) }
    }
}
