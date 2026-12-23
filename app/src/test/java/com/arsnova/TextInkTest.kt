package com.arsnova
import com.arsnova.ink.TextInk
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
/** El lector de texto propio (motor Abnn en Kotlin) da lo mismo que el original en C de AbelNotes. */
class TextInkTest { @Test fun igualQueC() {
    val t = TextInk.parse(File("src/test/resources/originales/handwriting_text.abnn").readBytes(), File("src/test/resources/originales/handwriting_text.json").readText())
    val o = Json.parseToJsonElement(File(javaClass.getResource("/text_ref.json")!!.toURI()).readText()).jsonObject
    val st = o["strokes"]!!.jsonArray.map { a -> a.jsonArray.map { it.jsonPrimitive.float }.toFloatArray() }
    val (img, _) = t.input(st)!!; assertEquals(o["imgsum"]!!.jsonPrimitive.float, img.sum(), 0.5f)
    val t0 = System.currentTimeMillis(); val p = t.probs(st)!!; println("TEXTO ms=" + (System.currentTimeMillis() - t0))
    val ref = o["probs"]!!.jsonArray.map { it.jsonPrimitive.float }; var worst = 0f
    ref.forEachIndexed { i, v -> worst = maxOf(worst, Math.abs(v - p.f!![i])) }
    println("TEXTO peor diferencia $worst  lectura=" + t.recognize(st)?.text + " ref=" + o["text"]!!.jsonPrimitive.content)
    assert(worst < 1e-3f)
} }
