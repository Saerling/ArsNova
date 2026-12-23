package com.arsnova.data

/**
 * Fusión de 3 vías (base, local, remoto) de un cuaderno, por elemento: páginas, trazos y elementos (texto,
 * imagen, fórmula) se emparejan por su id. Lo que solo cambió en un lado se toma de ese lado; lo que cambió en los
 * dos se queda con la versión local (las páginas se fusionan por dentro). Así dos dispositivos pueden escribir en el
 * mismo cuaderno, incluso en la misma página, sin perder trazos. Idea tomada de AbelNotes (AGPL-3.0); código propio.
 */
object Merge {
    fun notebook(b: Notebook?, l: Notebook, r: Notebook): Notebook {
        val nb = Notebook(l.id, pick(b?.title, l.title, r.title), pick(b?.cover, l.cover, r.cover), pick(b?.template, l.template, r.template),
            maxOf(l.updated, r.updated), list(b?.pages, l.pages, r.pages, { it.id }, ::samePage, ::page).toMutableList(),
            (l.recs + r.recs.filter { x -> l.recs.none { it.file == x.file } }).toMutableList(),
            pick(b?.pattern, l.pattern, r.pattern), pick(b?.folder, l.folder, r.folder), l.origen.ifEmpty { r.origen })
        return nb
    }

    private fun page(b: Page?, l: Page, r: Page): Page {
        val p = Page(l.id, pick(b?.template, l.template, r.template),
            list(b?.strokes, l.strokes, r.strokes, { it.id }, ::sameStroke).toMutableList(), pick(b?.bg, l.bg, r.bg),
            list(b?.items, l.items, r.items, { it.id }, ::sameItem).toMutableList(), "", pick(b?.paper, l.paper, r.paper), pick(b?.spacing, l.spacing, r.spacing),
            emptyList(), pick(b?.tex, l.tex, r.tex))
        // el texto reconocido se toma del lado cuyos trazos sobreviven tal cual; si se mezclaron, se vuelve a reconocer
        val src = listOf(l, r).firstOrNull { s -> s.strokes.size == p.strokes.size && s.strokes.indices.all { s.strokes[it] === p.strokes[it] } }
        if (src != null) { p.ocr = src.ocr; p.lines = src.lines }
        return p
    }

    /** Un valor suelto: si local no cambió respecto a la base, gana el remoto; si no, el local. */
    private fun <T> pick(b: T?, l: T, r: T): T = if (b != null && l == b) r else l

    /**
     * Lista emparejada por id. Respeta el orden local e inserta lo nuevo del remoto detrás de su vecino anterior
     * (en trazos el orden es el de arriba-abajo al pintar; en páginas, el del cuaderno).
     */
    fun <T> list(b: List<T>?, l: List<T>, r: List<T>, key: (T) -> Long, same: (T, T) -> Boolean, deep: ((T?, T, T) -> T)? = null): List<T> {
        val bm = b?.associateBy(key) ?: emptyMap(); val rm = r.associateBy(key); val lm = l.associateBy(key)
        val out = ArrayList<T>(maxOf(l.size, r.size))
        for (x in l) {
            val k = key(x); val y = rm[k]; val base = bm[k]
            if (y == null) { if (base == null || !same(base, x)) out += x; continue }   // borrado en remoto: solo se va si aquí no se tocó
            out += when {
                same(x, y) -> x
                base != null && same(base, x) -> y
                base != null && same(base, y) -> x
                else -> deep?.invoke(base, x, y) ?: x
            }
        }
        val keys = out.mapTo(ArrayList(out.size + 8)) { key(it) }
        var prev: Long? = null
        for (y in r) {
            val k = key(y)
            if (k in lm) { prev = k; continue }
            val base = bm[k]
            if (base != null && same(base, y)) continue   // borrado aquí y sin tocar allí: se va
            // nuevo en remoto (o borrado aquí pero cambiado allí: se conserva), detrás de su vecino anterior
            var i = prev?.let { keys.indexOf(it) } ?: -1
            while (i + 1 < keys.size && keys[i + 1] !in rm) i++   // lo nuevo de aquí va primero, lo de allí detrás
            out.add(i + 1, y); keys.add(i + 1, k); prev = k
        }
        return out
    }

    fun sameStroke(a: Stroke, b: Stroke) = a.id == b.id && a.color == b.color && a.width == b.width && a.hid == b.hid && a.fill == b.fill && a.grupo == b.grupo && a.pts.contentEquals(b.pts)
    fun sameItem(a: Item, b: Item) = a.id == b.id && a.x == b.x && a.y == b.y && a.w == b.w && a.h == b.h && a.text == b.text && a.size == b.size && a.color == b.color && a.align == b.align && a.bold == b.bold && a.file == b.file
    fun samePage(a: Page, b: Page) = a.id == b.id && a.template == b.template && a.bg == b.bg && a.paper == b.paper && a.spacing == b.spacing && a.tex == b.tex &&
        a.strokes.size == b.strokes.size && a.items.size == b.items.size && a.strokes.indices.all { sameStroke(a.strokes[it], b.strokes[it]) } && a.items.indices.all { sameItem(a.items[it], b.items[it]) }
}
