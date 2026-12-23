package com.arsnova.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Sincronización con tu propio servidor WebDAV (Nextcloud, ownCloud, Synology, Koofr, InfiniCLOUD…).
 * Local primero: los cuadernos viven en la tablet y el servidor guarda una copia por cuaderno más un manifiesto.
 *
 * En el servidor: `<carpeta>/ArsNova/manifest.json`, `<carpeta>/ArsNova/<id>.json` y `<carpeta>/ArsNova/files/` (fondos
 * de PDF, imágenes, audios). En la tablet se guarda la última versión sincronizada de cada cuaderno (la "base"):
 * si cambió solo un lado se copia ese lado; si cambiaron los dos se fusionan por trazo con [Merge] y se suben ambos.
 */
class Sync(private val ctx: Context, private val repo: Repo, private val conf: Conf) {
    data class Conf(val url: String, val user: String, val pass: String)

    @Serializable data class Rem(val rev: String, val del: Boolean = false, val t: Long = 0)
    @Serializable data class Manifest(val v: Int = 1, val nb: MutableMap<String, Rem> = mutableMapOf(), val files: MutableSet<String> = mutableSetOf())
    @Serializable data class St(val rev: String, val hash: String)

    data class Result(val up: Int, val down: Int, val merged: Int, val deleted: Int) {
        override fun toString() = if (up + down + merged + deleted == 0) "Todo al día" else listOfNotNull(
            up.takeIf { it > 0 }?.let { "$it subidos" }, down.takeIf { it > 0 }?.let { "$it bajados" },
            merged.takeIf { it > 0 }?.let { "$it fusionados" }, deleted.takeIf { it > 0 }?.let { "$it borrados" }).joinToString(" · ")
    }

    companion object {
        private val lock = Any()
        fun conf(p: SharedPreferences): Conf? {
            val url = p.getString("davUrl", "")!!.trim(); val user = p.getString("davUser", "")!!.trim()
            val pass = com.arsnova.Secreto.leer(p, "davPass") ?: ""
            return if (url.startsWith("http") && user.isNotEmpty()) Conf(url, user, pass) else null
        }
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS).build()
    private val auth = Credentials.basic(conf.user, conf.pass)
    private val root = conf.url.trimEnd('/') + "/ArsNova"
    private val local = File(ctx.filesDir, "sync").apply { mkdirs() }
    private val baseDir = File(local, "base").apply { mkdirs() }
    private val stateFile = File(local, "state.json")
    private val octet = "application/octet-stream".toMediaType()

    private fun req(path: String) = Request.Builder().url("$root/$path".trimEnd('/')).header("Authorization", auth)
    private fun call(r: Request): okhttp3.Response = http.newCall(r).execute()

    private fun get(path: String): ByteArray? = call(req(path).get().build()).use { res ->
        when { res.isSuccessful -> res.body!!.bytes(); res.code == 404 -> null; else -> fail(res) } }
    private fun put(path: String, data: ByteArray) = call(req(path).put(data.toRequestBody(octet)).build()).use { if (!it.isSuccessful) fail(it) }
    private fun mkcol(path: String) = call(req(path).method("MKCOL", null).build()).use { res ->
        // 405: ya existe
        if (!res.isSuccessful && res.code != 405) fail(res) }
    private fun fail(r: okhttp3.Response): Nothing = error(when (r.code) {
        401, 403 -> "El servidor rechazó el usuario o la contraseña"
        404, 409 -> "No existe esa carpeta en el servidor"
        507 -> "El servidor no tiene espacio"
        else -> "El servidor respondió ${r.code}" })

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }
    /** El cuaderno en disco; si un guardado quedó a medias, su respaldo (no es lo mismo que haberlo borrado). */
    private fun localFile(id: String) = File(repo.dir, "$id.json").let { f -> if (f.exists()) f else File(repo.dir, "$id.bak").takeIf { it.exists() } ?: f }

    /** Nombres de los archivos adjuntos de un cuaderno (fondos, imágenes, audios), que viven junto a él en la tablet. */
    private fun assets(nb: Notebook) = (nb.pages.mapNotNull { it.bg } + nb.pages.flatMap { p -> p.items.mapNotNull { it.file } } + nb.recs.map { it.file })
        .filter { it.isNotBlank() && !it.contains('/') }.toSet()

    /** Hace una pasada completa. Llamar fuera del hilo de la interfaz y con el editor cerrado. */
    fun run(): Result = synchronized(lock) {
        repo.flush()
        mkcol(""); mkcol("files")
        val man = get("manifest.json")?.let { runCatching { json.decodeFromString<Manifest>(it.decodeToString()) }.getOrNull() } ?: Manifest()
        val state: MutableMap<String, St> = runCatching { json.decodeFromString<MutableMap<String, St>>(stateFile.readText()) }.getOrNull() ?: mutableMapOf()
        var up = 0; var down = 0; var merged = 0; var deleted = 0; var manDirty = false

        fun saveState() { val t = File(local, "state.tmp"); t.writeText(json.encodeToString(state)); t.renameTo(stateFile) }
        fun pushAssets(nb: Notebook) { for (f in assets(nb)) if (f !in man.files) { val lf = File(repo.dir, f); if (lf.isFile) { put("files/$f", lf.readBytes()); man.files += f; manDirty = true } } }
        fun pullAssets(nb: Notebook) { for (f in assets(nb)) { val lf = File(repo.dir, f); if (!lf.exists()) get("files/$f")?.let { b -> File(repo.dir, "$f.tmp").apply { writeBytes(b) }.renameTo(lf) } } }
        fun thumbOf(nb: Notebook) = runCatching { com.arsnova.ink.Ink.render(nb.pages[0], 0.25f) }.getOrNull()
        /** Sube lo que hay ahora en la tablet y lo deja como base. */
        fun upload(id: String) {
            val bytes = localFile(id).readBytes(); val nb = repo.load(id); pushAssets(nb)
            val rev = sha(bytes); put("$id.json", bytes)
            man.nb[id] = Rem(rev, false, nb.updated); manDirty = true
            File(baseDir, "$id.json").writeBytes(bytes); state[id] = St(rev, rev); saveState()
        }
        /** false si mientras se bajaba lo abriste o cambió aquí: no se toca y se sincroniza la próxima vez. */
        fun store(nb: Notebook, rev: String, antes: String?): Boolean {
            pullAssets(nb); if (!repo.ponerSi(nb, thumbOf(nb), antes)) return false
            val bytes = localFile(nb.id).readBytes(); File(baseDir, "${nb.id}.json").writeBytes(bytes)
            state[nb.id] = St(rev, sha(bytes)); saveState()
            return true
        }

        val ids = (repo.list().map { it.id } + man.nb.keys + state.keys).toSet()
        for (id in ids) {
            if (id == Repo.abierto) continue // lo tienes abierto: se sincroniza la próxima vez
            val antes = repo.huella(id)
            val lf = localFile(id); val have = lf.exists(); val st = state[id]; val rm = man.nb[id]
            val changedHere = have && (st == null || st.hash != sha(lf.readBytes()))
            val changedThere = rm != null && (st == null || st.rev != rm.rev)
            when {
                rm == null -> if (have) { upload(id); up++ } else { state.remove(id); saveState() }
                rm.del -> when {
                    !have -> { state.remove(id); saveState() }
                    changedHere -> { upload(id); up++ }   // se borró en otro lado, pero aquí se siguió escribiendo: vuelve
                    else -> if (repo.borrarSi(id, antes)) { File(baseDir, "$id.json").delete(); state.remove(id); saveState(); deleted++ }
                }
                !have -> if (st != null && !changedThere) { man.nb[id] = rm.copy(del = true); manDirty = true; File(baseDir, "$id.json").delete(); state.remove(id); saveState(); deleted++ }
                    else { val b = get("$id.json") ?: continue; if (store(json.decodeFromString<Notebook>(b.decodeToString()), rm.rev, antes)) down++ }
                !changedHere && !changedThere -> {}
                changedHere && !changedThere -> { upload(id); up++ }
                !changedHere -> { val b = get("$id.json") ?: continue; if (store(json.decodeFromString<Notebook>(b.decodeToString()), rm.rev, antes)) down++ }
                else -> {
                    val b = get("$id.json") ?: continue
                    val remote = json.decodeFromString<Notebook>(b.decodeToString())
                    val base = runCatching { json.decodeFromString<Notebook>(File(baseDir, "$id.json").readText()) }.getOrNull()
                    val m = Merge.notebook(base, repo.load(id), remote)
                    pullAssets(remote); if (!repo.ponerSi(m, thumbOf(m), antes)) continue; upload(id); merged++
                }
            }
        }
        if (manDirty) put("manifest.json", json.encodeToString(man).toByteArray())
        Result(up, down, merged, deleted)
    }
}
