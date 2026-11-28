package com.arsnova.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.arsnova.data.Repo

/** Pantalla principal con pestañas abajo: «Inicio» (tus cuadernos) y «Entrenar» (enseñarle tu letra a los modelos). */
@Composable
fun Inicio(repo: Repo, onSettings: () -> Unit, onOpen: (String) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().background(Ars.Bg)) {
        // la barra de abajo ya ocupa el borde inferior: las pantallas de dentro no reservan otra vez ese espacio
        Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars)) {
            AnimatedContent(tab, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(100)) }, label = "pestaña") { t ->
                if (t == 0) LibraryScreen(repo, onSettings, onOpen) else EntrenarScreen() }
        }
        Row(Modifier.fillMaxWidth().background(Ars.Card).navigationBarsPadding().padding(vertical = 6.dp), horizontalArrangement = Arrangement.Center) {
            Pestana("Inicio", ArsIcons.Grid, tab == 0) { tab = 0 }
            Spacer(Modifier.width(24.dp))
            Pestana("Entrenar", ArsIcons.Sparkle, tab == 1) { tab = 1 }
        }
    }
}

@Composable
private fun Pestana(label: String, icon: ImageVector, sel: Boolean, onClick: () -> Unit) {
    val c = if (sel) Ars.Text else Ars.Muted
    Column(Modifier.widthIn(min = 96.dp).clip(squircle(14)).clickable(onClick = onClick).semantics { role = Role.Tab; selected = sel }.padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.clip(squircle(12)).background(if (sel) Ars.Text.copy(alpha = 0.12f) else androidx.compose.ui.graphics.Color.Transparent).padding(horizontal = 18.dp, vertical = 4.dp)) {
            Icon(icon, label, tint = c, modifier = Modifier.size(22.dp)) }
        Text(label, style = MaterialTheme.typography.labelMedium, color = c, modifier = Modifier.padding(top = 2.dp))
    }
}
