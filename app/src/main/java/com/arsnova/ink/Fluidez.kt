package com.arsnova.ink

import android.os.Build
import kotlin.math.max

/**
 * Medidor de fluidez dentro de la app: cuánto tarda cada cuadro en pantalla, cuánto tarda en pintarse el lienzo y
 * cuánto pasa desde que el lápiz toca hasta que se ve, separado por lo que estabas haciendo (escribir, mover, zoom…).
 * El informe se comparte como texto para analizarlo y corregir los tirones con datos reales del dispositivo.
 */
object Fluidez {
    @Volatile var on = false
    var hz = 60f
    var contexto: () -> String = { "" }
    private class H { val c = IntArray(201); var n = 0
        fun add(ms: Float) { c[ms.toInt().coerceIn(0, 200)]++; n++ }
        fun p(q: Float): Int { if (n == 0) return 0; var acc = 0; val t = (n * q).toInt().coerceAtLeast(1); for (i in c.indices) { acc += c[i]; if (acc >= t) return i }; return 200 }
        fun sobre(ms: Float) = if (n == 0) 0f else (ms.toInt() + 1 until c.size).sumOf { c[it] } * 100f / n }
    private val cuadro = HashMap<String, H>(); private val pinta = HashMap<String, H>(); private val lat = HashMap<String, H>()
    private val peores = ArrayList<Pair<Float, String>>()
    private var desde = System.currentTimeMillis()

    @Synchronized fun cuadro(ms: Float, modo: String) { if (!on) return; cuadro.getOrPut(modo) { H() }.add(ms)
        if (ms > 2.5f * 1000f / hz) { peores += ms to "$modo · ${"%.0f".format(ms)} ms · ${contexto()}"; peores.sortByDescending { it.first }; if (peores.size > 12) peores.removeAt(12) } }
    @Synchronized fun pintado(ms: Float, modo: String) { if (on) pinta.getOrPut(modo) { H() }.add(ms) }
    @Synchronized fun latencia(ms: Float, modo: String) { if (on && ms in 0f..500f) lat.getOrPut(modo) { H() }.add(ms) }
    @Synchronized fun reiniciar() { cuadro.clear(); pinta.clear(); lat.clear(); peores.clear(); desde = System.currentTimeMillis() }
    @Synchronized fun cuadros() = cuadro.values.sumOf { it.n }

    @Synchronized fun informe(version: String): String = buildString {
        val b = 1000f / hz
        appendLine("ArsNova $version · informe de fluidez")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · pantalla ${"%.0f".format(hz)} Hz (presupuesto ${"%.1f".format(b)} ms)")
        appendLine("Medido durante ${(System.currentTimeMillis() - desde) / 60000} min · ${contexto()}")
        for (m in (cuadro.keys + pinta.keys + lat.keys).toSortedSet()) {
            appendLine(); appendLine("[$m]")
            cuadro[m]?.let { appendLine("  cuadros ${it.n}: p50 ${it.p(.5f)} · p95 ${it.p(.95f)} · p99 ${it.p(.99f)} ms · tarde ${"%.1f".format(it.sobre(b))} % · muy tarde ${"%.1f".format(it.sobre(2 * b))} %") }
            pinta[m]?.let { appendLine("  pintar lienzo: p50 ${it.p(.5f)} · p95 ${it.p(.95f)} · máx ${it.p(1f)} ms") }
            lat[m]?.let { appendLine("  lápiz→pantalla: p50 ${it.p(.5f)} · p95 ${it.p(.95f)} ms") }
        }
        if (peores.isNotEmpty()) { appendLine(); appendLine("Peores tirones:"); peores.forEach { appendLine("  ${it.second}") } }
    }
    fun budget() = max(1f, 1000f / hz)
}
