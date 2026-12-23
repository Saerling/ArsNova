package com.arsnova

import com.arsnova.ink.Router
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** El decisor da lo mismo que el original en C de AbelNotes, con sus 12 grupos de prueba (test/fixtures/region_router). */
class RouterTest {
    @Test fun igualQueElOriginal() {
        val r = Router.parse(File("src/test/resources/originales/region_router.abnn").readBytes())
        val units = Json.parseToJsonElement(javaClass.getResource("/router_units.json")!!.readText()).jsonObject["units"]!!.jsonArray
        var ok = 0
        for (u in units) { val o = u.jsonObject
            fun fl(k: String) = o[k]!!.jsonArray.map { it.jsonPrimitive.float }.toFloatArray()
            val xy = fl("xy"); val starts = o["starts"]!!.jsonArray.map { it.jsonPrimitive.int }.toIntArray()
            val (f, g, l) = Router.inputs(xy, starts)!!
            fl("feats").forEachIndexed { i, v -> assertEquals("rasgo $i de ${o["label"]}", v, f[i], 2e-3f + 1e-3f * Math.abs(v)) }
            assertEquals(o["glob_sum"]!!.jsonPrimitive.float, g.sum(), 0.05f)
            assertEquals(o["local_sum"]!!.jsonPrimitive.float, l.sum(), 0.05f)
            val lg = r.logits(f, g, l); fl("logits").forEachIndexed { i, v -> assertEquals(v, lg[i], 1e-2f) }
            val p = r.classify(xy, starts)!!
            if (p.top.name.lowercase() == o["label"]!!.jsonPrimitive.content) ok++
            println("Router: ${o["label"]!!.jsonPrimitive.content} -> $p")
        }
        println("Router: $ok/${units.size} aciertos")
    }
}
