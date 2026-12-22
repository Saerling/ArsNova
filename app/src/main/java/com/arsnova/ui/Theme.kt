package com.arsnova.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.arsnova.R
import com.arsnova.ui.mochy.RoundedHighlight

/** Personalización (Ajustes → Personalización): se guarda en las preferencias y toda la interfaz la lee de aquí. */
object Look {
    /** Opacidad del cristal de barras y paneles flotantes (más bajo = más translúcido). */
    var glass by androidx.compose.runtime.mutableFloatStateOf(0.92f)
    /** 0 = superelipse de Mochy, 1 = continuas de BitChord, 2 = redondas clásicas. */
    var corners by androidx.compose.runtime.mutableIntStateOf(0)
    var bounce by mutableStateOf(true)
    /** Mesa bajo la hoja: 0 según el tema, 1 clara, 2 oscura. */
    var desk by androidx.compose.runtime.mutableIntStateOf(0)
    fun load(p: android.content.SharedPreferences) { glass = p.getFloat("lookGlass", 0.92f); corners = p.getInt("lookCorners", 0); bounce = p.getBoolean("lookBounce", true); desk = p.getInt("lookDesk", 0) }
    fun save(p: android.content.SharedPreferences) = p.edit().putFloat("lookGlass", glass).putInt("lookCorners", corners).putBoolean("lookBounce", bounce).putInt("lookDesk", desk).apply()
}

/** Los tres juegos de color: blanco y negro (noche y día) y Nord como opcional. */
private class Paleta(val bg: Long, val card: Long, val high: Long, val sheet: Long, val text: Long, val muted: Long, val line: Long, val accent: Long, val desk: Long)
private val Noche = Paleta(0xFF000000, 0xFF141416, 0xFF1D1D21, 0xFF161618, 0xFFF4F2EC, 0xFFA2A2A8, 0xFF2A2A2E, 0xFFB3A7E0, 0xFF000000)
private val Dia = Paleta(0xFFF4F2EC, 0xFFFBFAF6, 0xFFEBE8DF, 0xFFFBFAF6, 0xFF161614, 0xFF5F5E59, 0xFFDCD8CD, 0xFF5B4B9A, 0xFFE8E5DC)
private val Nord = Paleta(0xFF2E3440, 0xFF3B4252, 0xFF434C5E, 0xFF3B4252, 0xFFECEFF4, 0xFFB8C0CF, 0xFF4C566A, 0xFF88C0D0, 0xFF2E3440)

/**
 * Colores de la filosofía de diseño de las apps: blanco y negro (el color lo pone la tinta de tus notas),
 * Nord opcional y un acento propio de ArsNova (lila tinta) que solo aparece en detalles.
 */
object Ars {
    var dark by mutableStateOf(false)
    var nord by mutableStateOf(false)
    private val p get() = if (nord) Nord else if (dark) Noche else Dia
    val Bg get() = Color(p.bg)
    /** Tarjetas, campos y filas. */
    val Card get() = Color(p.card)
    val CardHigh get() = Color(p.high)
    /** Hojas y menús. */
    val Sheet get() = Color(p.sheet)
    /** Vidrio mate de lo que flota sobre el contenido. */
    val Glass get() = Color(if (dark) p.high else p.card).copy(alpha = Look.glass)
    /** Paneles con texto (ajustes, menús): casi opacos, para que lo escrito detrás no se mezcle con las letras. */
    val Panel get() = Glass.copy(alpha = 0.94f + 0.06f * Look.glass)
    val GlassBorder get() = if (dark) Color(0x14FFFFFF) else Color(0x14000000)
    val Text get() = Color(p.text)
    val Muted get() = Color(p.muted)
    val Accent get() = Color(p.accent)
    /** Botones redondos y píldoras. */
    val PillFill get() = Text.copy(alpha = if (dark) 0.11f else 0.07f)
    val Line get() = Color(p.line)
    val Highlight get() = Text.copy(alpha = if (dark) 0.12f else 0.08f)
    /** Mesa bajo las hojas del cuaderno. */
    val Desk get() = if (Look.desk == 2) 0xFF000000.toInt() else if (Look.desk == 1) Dia.desk.toInt() else p.desk.toInt()
}

/** Geist (OFL): una fuente variable para toda la interfaz. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val Geist = FontFamily(
    listOf(400, 500, 600, 700).map { w -> Font(R.font.geist, FontWeight(w), variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w))) },
)
/** Instrument Serif (OFL): títulos y números grandes. */
val Serif = FontFamily(
    Font(R.font.instrument_serif, FontWeight.Normal, androidx.compose.ui.text.font.FontStyle.Normal),
    Font(R.font.instrument_serif_italic, FontWeight.Normal, androidx.compose.ui.text.font.FontStyle.Italic),
)

/** Rojo de las acciones destructivas y de la grabación. */
val Brand = Color(0xFFE5484D)
val Ink = Color(0xFF161614)
val Paper = Color(0xFFF4F2EC)

val PenColors = listOf(0xFF1D1B18, 0xFF2D5BD9, 0xFFD9481F, 0xFF1F8A5B, 0xFF8E44AD, 0xFFF2B705).map { it.toInt() }
val CoverColors = listOf(0xFF1C1C1E, 0xFF3A3A3C, 0xFF2D5BD9, 0xFF1F8A5B, 0xFFB38B59, 0xFF8E44AD, 0xFFD9481F).map { it.toInt() }

private fun type(): Typography {
    val d = Typography()
    // cifras alineadas (tnum) en todo lo que puede cambiar; sin mayúsculas espaciadas
    fun TextStyle.g(w: FontWeight, size: Int? = null, line: Int? = null) = copy(fontFamily = Geist, fontWeight = w, letterSpacing = (-0.01).em, fontFeatureSettings = "tnum",
        fontSize = size?.sp ?: fontSize, lineHeight = line?.sp ?: lineHeight)
    fun TextStyle.serif(size: Int, line: Int) = copy(fontFamily = Serif, fontWeight = FontWeight.Normal, letterSpacing = 0.em, fontSize = size.sp, lineHeight = line.sp)
    return Typography(
        displayLarge = d.displayLarge.serif(57, 62), displayMedium = d.displayMedium.serif(45, 50), displaySmall = d.displaySmall.serif(40, 44),
        headlineLarge = d.headlineLarge.serif(36, 40), headlineMedium = d.headlineMedium.serif(30, 34), headlineSmall = d.headlineSmall.serif(27, 32),
        titleLarge = d.titleLarge.serif(27, 31), titleMedium = d.titleMedium.g(FontWeight.SemiBold, 17, 22), titleSmall = d.titleSmall.g(FontWeight.SemiBold, 15, 20),
        bodyLarge = d.bodyLarge.g(FontWeight.Medium, 16, 23), bodyMedium = d.bodyMedium.g(FontWeight.Medium, 15, 21), bodySmall = d.bodySmall.g(FontWeight.Medium, 13, 18),
        labelLarge = d.labelLarge.g(FontWeight.SemiBold, 15), labelMedium = d.labelMedium.g(FontWeight.SemiBold, 13), labelSmall = d.labelSmall.g(FontWeight.SemiBold, 11),
    )
}
private val ArsType by lazy { type() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArsTheme(theme: Int = 0, content: @Composable () -> Unit) {
    val nord = theme == 3
    val dark = nord || theme == 2 || (theme == 0 && isSystemInDarkTheme())
    Ars.dark = dark; Ars.nord = nord
    val base = if (dark) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = base.copy(
            primary = Ars.Text, onPrimary = Ars.Bg, secondary = Ars.Text, onSecondary = Ars.Bg, tertiary = Ars.Text,
            primaryContainer = Ars.CardHigh, onPrimaryContainer = Ars.Text, secondaryContainer = Ars.CardHigh, onSecondaryContainer = Ars.Text,
            background = Ars.Bg, onBackground = Ars.Text, surface = Ars.Card, onSurface = Ars.Text, surfaceVariant = Ars.CardHigh, onSurfaceVariant = Ars.Muted,
            surfaceContainerLowest = Ars.Bg, surfaceContainerLow = Ars.Card, surfaceContainer = Ars.Sheet, surfaceContainerHigh = Ars.CardHigh, surfaceContainerHighest = Ars.CardHigh,
            outline = Ars.Muted, outlineVariant = Ars.Line, error = Brand, surfaceTint = Color.Transparent, inverseSurface = Ars.Text, inverseOnSurface = Ars.Bg,
        ),
        typography = ArsType,
    ) {
        // Como en Mochy: sin onda de Material; lo pulsado se resalta con una caja redondeada suave.
        CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.colorScheme.onBackground,
            LocalRippleConfiguration provides null,
            LocalIndication provides RoundedHighlight(16.dp, color = Ars.Highlight),
            content = content,
        )
    }
}
