package com.arsnova.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Muestras de tu letra para entrenar el reconocedor de fórmulas (ink/MathInk.kt), en el formato que usan los guiones
 * de entrenamiento de AbelNotes (ml/src/build_user_cache.py): `candidates.json` (trazos de cada muestra) y
 * `labels.tsv` (`índice<TAB>latex`). Salen de dos sitios: la página de dictado (copias una fórmula que ya se conoce)
 * y las correcciones (conviertes tinta a fórmula y corriges el resultado: lo corregido es la etiqueta buena).
 * Todo se queda en la tablet hasta que tú lo exportas.
 */
object Dictado {
    @Serializable class Cand(val notebook: String, val strokes: List<List<List<Float>>>, val guess: String = "")

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private fun dir(ctx: Context) = File(ctx.filesDir, "dictado").apply { mkdirs() }
    private fun cands(ctx: Context): MutableList<Cand> = runCatching { json.decodeFromString<MutableList<Cand>>(File(dir(ctx), "candidates.json").readText()) }.getOrNull() ?: mutableListOf()

    @Synchronized fun count(ctx: Context) = File(dir(ctx), "labels.tsv").takeIf { it.exists() }?.readLines()?.count { it.isNotBlank() } ?: 0

    /** Guarda una muestra. [strokes]: un FloatArray por trazo con x, y intercalados. */
    @Synchronized fun add(ctx: Context, strokes: List<FloatArray>, latex: String, source: String, guess: String = "") {
        val tex = latex.replace('\t', ' ').replace('\n', ' ').trim(); if (tex.isEmpty() || strokes.isEmpty()) return
        val l = cands(ctx); val idx = l.size
        l += Cand("arsnova-$source", strokes.map { s -> List(s.size / 2) { i -> listOf(Math.round(s[2 * i] * 100) / 100f, Math.round(s[2 * i + 1] * 100) / 100f) } }, guess)
        val d = dir(ctx); File(d, "candidates.tmp").apply { writeText(json.encodeToString(l)) }.renameTo(File(d, "candidates.json"))
        File(d, "labels.tsv").appendText("$idx\t$tex\n")
    }

    /** Un .zip con la carpeta lista para `build_user_cache.py`. */
    @Synchronized fun exportZip(ctx: Context, out: java.io.OutputStream) = java.util.zip.ZipOutputStream(out).use { z ->
        for (n in listOf("candidates.json", "labels.tsv")) { val f = File(dir(ctx), n); if (!f.exists()) continue
            z.putNextEntry(java.util.zip.ZipEntry("arsnova/$n")); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
    }

    @Synchronized fun clear(ctx: Context) { dir(ctx).listFiles()?.forEach { it.delete() } }

    /**
     * Fórmulas para copiar. Solo usan símbolos que el modelo conoce (sin \ln, \sin, \lim ni \text: el modelo los
     * escribe letra por letra). Mezcla cálculo, álgebra y las de fluidos, termo e ingeniería económica.
     */
    val PROMPTS = listOf(
        "x^2+y^2=r^2", "\\frac{a}{b}+\\frac{c}{d}", "\\sqrt{x+1}", "e^{-x}", "a_{n+1}=a_n+d", "\\frac{dy}{dx}=k y", "f(x)=3x^2-2x+1",
        "\\int_0^1 x^2 dx=\\frac{1}{3}", "\\sum_{i=1}^{n} i=\\frac{n(n+1)}{2}", "\\frac{\\partial u}{\\partial t}=\\alpha\\frac{\\partial^2 u}{\\partial x^2}",
        "\\Delta x=x_2-x_1", "\\lambda_1+\\lambda_2", "x=\\frac{-b\\pm\\sqrt{b^2-4ac}}{2a}", "\\vec{F}=m\\vec{a}", "y^{\\prime}=2x", "(a+b)^2=a^2+2ab+b^2",
        "\\int\\frac{dx}{x}", "\\theta=\\frac{\\pi}{4}", "|x-3|<\\epsilon", "a\\le b", "x\\ge 0", "n!", "\\frac{1}{1-r}", "\\infty",
        "\\begin{bmatrix} a & b \\\\ c & d \\end{bmatrix}", "|A|=ad-bc", "A^{-1}", "x\\in\\mathbb{R}", "\\nabla\\cdot\\vec{v}=0",
        // fluidos
        "\\rho=\\frac{m}{V}", "P=\\rho g h", "Re=\\frac{\\rho v D}{\\mu}", "Q=v A", "A_1 v_1=A_2 v_2", "P_1+\\frac{1}{2}\\rho v_1^2+\\rho g z_1=P_2+\\frac{1}{2}\\rho v_2^2+\\rho g z_2",
        "h_f=f\\frac{L}{D}\\frac{v^2}{2g}", "\\tau=\\mu\\frac{du}{dy}", "\\nu=\\frac{\\mu}{\\rho}", "F_B=\\rho_f g V", "\\frac{P}{\\rho g}+\\frac{v^2}{2g}+z=H",
        "f=\\frac{64}{Re}", "\\dot{m}=\\rho Q", "\\Delta P=\\frac{32\\mu L v}{D^2}", "Fr=\\frac{v}{\\sqrt{g L}}",
        // termo y química
        "PV=nRT", "\\Delta G=\\Delta H-T\\Delta S", "K_c=\\frac{[C]^c[D]^d}{[A]^a[B]^b}", "Q=m c_p\\Delta T", "W=-\\int_{V_1}^{V_2} P dV", "\\Delta U=Q-W",
        "\\eta=1-\\frac{T_C}{T_H}", "r=k[A]^n", "C_A=C_{A0}e^{-kt}", "y_i P=x_i P_i", "\\dot{Q}=U A\\Delta T", "Z=\\frac{PV}{RT}", "N_A=-D_{AB}\\frac{dC_A}{dz}",
        // ingeniería económica
        "F=P(1+i)^n", "P=\\frac{F}{(1+i)^n}", "A=P\\frac{i(1+i)^n}{(1+i)^n-1}", "VPN=\\sum_{t=0}^{n}\\frac{F_t}{(1+i)^t}", "\\frac{B}{C}=\\frac{VP_B}{VP_C}",
        "Q_e=\\frac{CF}{p-c_v}", "i_e=(1+\\frac{r}{m})^m-1",
        // sueltos para letras y símbolos difíciles
        "\\alpha\\beta\\gamma\\delta", "\\sigma^2", "\\mu\\pm\\sigma", "\\omega=2\\pi f", "\\phi\\psi\\chi", "k K", "0 O o", "\\Sigma\\Pi\\Omega", "x_{ij}", "a^{b^c}",
    )
}
