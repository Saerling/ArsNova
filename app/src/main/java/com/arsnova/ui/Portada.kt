package com.arsnova.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.arsnova.R
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * La portada: una luz con grano, el signo de ArsNova (un trazo, cuatro presiones) y un dato con su frase.
 * El signo descansa cortado en sus cuatro trazos; cuando se toca se cierra en una gota, abre los ojos y lo dice.
 */

private fun mezcla(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun sm(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

/**
 * El signo, con centro en [c] y radio [r]. [j] 0 = cortado en sus cuatro trazos, 1 = cerrado en una gota.
 * [m] > 0 escribe los trazos uno a uno. [ojos] 0..1 los abre (son huecos: necesita una capa aparte).
 */
fun DrawScope.signo(c: Offset, r: Float, color: Color, j: Float = 0f, m: Float = 0f, ojos: Float = 0f) {
    val z = r * .92f
    withTransform({ translate(c.x, c.y); scale(z, z, Offset.Zero) }) {
        val corte = maxOf(1f - j, sm(0f, .14f, m)).coerceIn(0f, 1f)
        val g = sm(.2f, 1f, 1f - corte)
        if (g > .01f) withTransform({ translate(0f, .26f * (1 - g)); scale(g, g, Offset.Zero) }) {
            drawPath(Path().apply {
                moveTo(0f, -1.12f); cubicTo(.2f, -.66f, .78f, -.28f, .78f, .24f)
                arcTo(Rect(-.78f, .24f - .78f, .78f, .24f + .78f), 0f, 180f, false)
                cubicTo(-.78f, -.28f, -.2f, -.66f, 0f, -1.12f); close()
            }, color)
        }
        var y = -.93f
        val inicio = floatArrayOf(.02f, .2f, .42f, .3f)
        floatArrayOf(.11f, .22f, .35f, .5f).forEachIndexed { i, w ->
            y += w / 2
            val x = mezcla(inicio[i], .95f - w / 2, corte)
            val n = if (m > 0f) (m * 4 - i).coerceIn(.06f, 1f) else 1f
            val fin = mezcla(-x + .01f, x, n)
            drawPath(Path().apply {
                moveTo(-x, y + .05f)
                cubicTo(mezcla(-x, fin, .33f), y - .2f * corte, mezcla(-x, fin, .67f), y + .2f * corte, fin, y - .05f)
            }, color, style = Stroke(w, cap = StrokeCap.Round))
            y += w / 2 + .19f
        }
    }
    val a = ojos.coerceIn(0f, 1.2f) * (1f - sm(0f, .14f, m))
    if (a > .03f) {
        val alto = maxOf(.4f * z * .95f * a, 1.4f); val ancho = .15f * z * .95f
        for (s in floatArrayOf(-1f, 1f)) drawRoundRect(Color.Black, Offset(c.x + s * .26f * z - ancho / 2, c.y + .22f * z - alto / 2),
            Size(ancho, alto), CornerRadius(ancho / 2), blendMode = BlendMode.Clear)
    }
}

/** El signo pequeño sobre su luz: vuelve a la portada. */
@Composable
fun MarcaPortada(modifier: Modifier = Modifier) {
    val l = ImageBitmap.imageResource(R.drawable.luz_ancha)
    Canvas(modifier.size(34.dp).clip(squircle(11))) {
        drawImage(l, srcOffset = IntOffset(l.width / 5, l.height / 2), srcSize = IntSize(l.height / 3, l.height / 3),
            dstSize = IntSize(size.width.toInt(), size.height.toInt()))
        signo(center, size.width * .31f, Color.White)
    }
}

/**
 * @param sube cuánto se ha ido la portada (0 = entera, 1 = ya no se ve): el signo sube, se encoge y el dato se apaga.
 * @param aviso lo que dice el signo al tocarlo (título y detalle).
 */
@Composable
fun Portada(cifra: String, frase: String, aviso: Pair<String, String>, sube: () -> Float, onToque: () -> Unit, modifier: Modifier = Modifier) {
    var dice by remember { mutableStateOf(false) }
    val escribe = remember { Animatable(.001f) }
    val cierra = remember { Animatable(0f) }
    val ojos = remember { Animatable(0f) }
    LaunchedEffect(Unit) { escribe.animateTo(1f, tween(900, easing = LinearEasing)); escribe.snapTo(0f) }
    // cada vez que habla: se cierra con rebote, abre los ojos, parpadea y vuelve a cortarse. En reposo no se mueve nada.
    LaunchedEffect(dice) {
        if (dice) {
            escribe.snapTo(0f)
            launch { cierra.animateTo(1f, spring(dampingRatio = .55f, stiffness = 190f)) }
            delay(260); ojos.animateTo(1f, spring(dampingRatio = .6f, stiffness = 260f))
            delay(1400); ojos.animateTo(.1f, tween(80)); ojos.animateTo(1f, tween(90))
            delay(1400); dice = false
        } else { ojos.animateTo(0f, tween(120)); cierra.animateTo(0f, spring(dampingRatio = .6f, stiffness = 190f)) }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val w = maxWidth; val h = maxHeight
        val apaisada = w > h
        val luz = ImageBitmap.imageResource(if (apaisada) R.drawable.luz_ancha else R.drawable.luz_alta)
        val cy = if (apaisada) .28f else .32f; val ny = if (apaisada) .59f else .57f; val fy = if (apaisada) .715f else .65f
        val radio = minOf(w.value * .24f, h.value * .14f).dp
        Canvas(Modifier.fillMaxSize()) {
            // se recorta por el centro para llenar la pantalla sin deformarse
            val k = maxOf(size.width / luz.width, size.height / luz.height)
            val corte = IntSize((size.width / k).toInt(), (size.height / k).toInt())
            drawImage(luz, srcOffset = IntOffset((luz.width - corte.width) / 2, (luz.height - corte.height) / 2), srcSize = corte,
                dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Low)
        }
        // la capa aparte (una pantalla entera de memoria) solo hace falta mientras hay ojos, que son huecos en el signo
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = if (ojos.value > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto }) {
            val s = sube().coerceIn(0f, 1f)
            val r = radio.toPx()
            signo(Offset(size.width / 2, size.height * cy * (1f - .34f * s)), mezcla(r, r * .6f, s), Color.White, cierra.value, if (escribe.value >= 1f) 0f else escribe.value, ojos.value)
        }
        // tocar el signo: que diga lo último
        Box(Modifier.offset(x = w / 2 - radio * 1.2f, y = h * cy - radio * 1.2f).size(radio * 2.4f)
            .clickable(remember { MutableInteractionSource() }, null) { dice = !dice; onToque() }
            .semantics { contentDescription = "Signo de ArsNova" })
        val grande = (h.value * .115f).coerceIn(64f, 104f).sp
        Box(Modifier.fillMaxWidth().offset(y = h * ny - 60.dp).height(120.dp).graphicsLayerApaga(sube), contentAlignment = Alignment.Center) {
            AnimatedContent(if (dice) aviso.first else cifra, transitionSpec = { (slideInVertically(spring(dampingRatio = .65f)) { it / 2 } + fadeIn()) togetherWith (slideOutVertically { -it / 2 } + fadeOut()) }, label = "cifra") { t ->
                Text(t, color = Color.White, fontFamily = Serif, fontSize = if (t.length > 4) grande * .6f else grande, maxLines = 1, textAlign = TextAlign.Center)
            }
        }
        Text(if (dice) aviso.second else frase, Modifier.fillMaxWidth().offset(y = h * fy - 14.dp).padding(horizontal = 24.dp).graphicsLayerApaga(sube),
            color = Color.White.copy(alpha = .92f), fontFamily = Serif, fontSize = 22.sp, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun Modifier.graphicsLayerApaga(sube: () -> Float) = this.then(Modifier.graphicsLayer { val s = sube().coerceIn(0f, 1f); alpha = 1f - sm(.05f, .5f, s); translationY = -40.dp.toPx() * s })
