package com.arsnova
import com.arsnova.ink.Router
import com.arsnova.ink.TextInk
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File
/** Los modelos que vienen en la app cargan y corren en los motores de Kotlin. */
class ModelosDeSerieTest {
    private fun asset(n: String) = File("src/main/assets/$n")
    @Test fun decisorYFiguras() {
        assertEquals(4, Router.parse(asset(Router.ASSET).readBytes()).classes)
        val f = Router.parse(asset(Router.ASSET_FIGURAS).readBytes())
        assertEquals(Router.FIGURAS.size, f.classes)
        assertNotNull(f.classify(FloatArray(40) { it * 3f }, intArrayOf(0)))
    }
    @Test fun texto() {
        val t = TextInk.parse(asset(TextInk.ASSET).readBytes(), asset(TextInk.META).readText())
        val o = Json.parseToJsonElement(javaClass.getResource("/text_ref.json")!!.readText()).jsonObject
        val st = o["strokes"]!!.jsonArray.map { a -> a.jsonArray.map { it.jsonPrimitive.float }.toFloatArray() }
        assertEquals(t.chars.size + 1, t.probs(st)!!.d[2].toInt())
        println("TEXTO de serie: " + t.recognize(st)?.text + " (original: " + o["text"]!!.jsonPrimitive.content + ")")
    }
}
