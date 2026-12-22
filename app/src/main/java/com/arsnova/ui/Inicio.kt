package com.arsnova.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.arsnova.data.Repo

/** Pantalla principal: «Inicio» (tus cuadernos) y «Entrenar» (enseñarle tu letra a los modelos), con la barra flotante abajo. */
@Composable
fun Inicio(repo: Repo, onSettings: () -> Unit, onOpen: (String) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize().background(Ars.Bg)) {
        AnimatedContent(tab, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(100)) }, label = "pestaña") { t ->
            if (t == 0) LibraryScreen(repo, onSettings, { tab = it }, onOpen)
            // la barra flota: Entrenar termina por encima de ella
            else Box(Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = 72.dp).consumeWindowInsets(WindowInsets.navigationBars)) { EntrenarScreen() }
        }
        if (tab == 1) Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 8.dp)) { BarraInicio(tab, { tab = it }) { Spacer(Modifier.size(52.dp)) } } // el hueco de «buscar»: la barra no se mueve al cambiar de pestaña
    }
}

/** Barra de navegación: una píldora flotante; [lado] es la esfera de una sola acción que la acompaña (buscar). */
@Composable
fun BarraInicio(tab: Int, onTab: (Int) -> Unit, lado: @Composable () -> Unit = {}) {
    val v = LocalView.current
    val ancho = 112.dp
    val x by animateDpAsState(ancho * tab, spring(dampingRatio = 0.75f, stiffness = 500f), label = "marca")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = CircleShape, color = Ars.Glass, shadowElevation = 8.dp, border = BorderStroke(1.dp, Ars.GlassBorder)) {
            Box(Modifier.padding(4.dp)) {
                // lo elegido va relleno e invertido; la marca se desliza de una opción a otra
                Box(Modifier.offset(x = x).size(ancho, 44.dp).clip(CircleShape).background(Ars.Text))
                Row {
                    listOf("Inicio", "Entrenar").forEachIndexed { i, label ->
                        Box(Modifier.size(ancho, 44.dp).bounceClick(scale = 0.95f) { if (tab != i) { v.tacto(Tacto.ELEGIR); onTab(i) } }
                            .semantics { role = Role.Tab; selected = tab == i }, contentAlignment = Alignment.Center) {
                            Text(label, style = MaterialTheme.typography.labelLarge, color = if (tab == i) Ars.Bg else Ars.Text)
                        }
                    }
                }
            }
        }
        lado()
    }
}

/** Esfera: una sola acción aparte (buscar, ajustes, cerrar). */
@Composable
fun Esfera(icon: ImageVector, desc: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(modifier.size(52.dp).bounceClick(scale = 0.88f, role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = desc },
        shape = CircleShape, color = Ars.Glass, shadowElevation = 8.dp, border = BorderStroke(1.dp, Ars.GlassBorder)) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(24.dp), tint = Ars.Text) }
    }
}
