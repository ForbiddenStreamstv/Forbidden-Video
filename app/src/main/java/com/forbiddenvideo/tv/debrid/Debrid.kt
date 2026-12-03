package com.forbiddenvideo.tv.debrid

import com.forbiddenvideo.tv.data.AppJson
import com.forbiddenvideo.tv.data.AppSettings
import com.forbiddenvideo.tv.data.TorrentSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import java.io.IOException
import java.net.URLEncoder

/** Shown on the loading screen while the debrid service prepares a link. */
data class LoadProgress(val message: String, val percent: Int = 0)

class DebridException(message: String) : IOException(message)

private data class DebridFile(val id: String, val name: String, val size: Long, val link: String? = null)

/**
 * Turns torrent results (an info hash) into a direct HTTPS link through the user's debrid service.
 * The debrid company downloads the torrent on its own servers — this device never connects to peers.
 *
 * Services: Real-Debrid, AllDebrid, Premiumize, TorBox. Each needs the user's own API key.
 */
class DebridResolver(private val http: OkHttpClient) {

    suspend fun resolve(src: TorrentSource, s: AppSettings, onProgress: (LoadProgress) -> Unit): String = withContext(Dispatchers.IO) {
        val key = s.debridApiKey.trim()
        if (s.debridService == "None" || key.isEmpty()) {
            throw DebridException("Add your debrid service and API key in Settings → Debrid to play this stream.")
        }
        val magnet = "magnet:?xt=urn:btih:${src.infoHash}"
        when (s.debridService) {
            "Real-Debrid" -> realDebrid(key, magnet, src, s.debridCachedOnly, onProgress)
            "AllDebrid" -> allDebrid(key, magnet, src, s.debridCachedOnly, onProgress)
            "Premiumize" -> premiumize(key, magnet, src, onProgress)
            "TorBox" -> torBox(key, magnet, src, s.debridCachedOnly, onProgress)
            else -> throw DebridException("Unknown debrid service: ${s.debridService}")
        }
    }

    /* ------------------------------ Real-Debrid ------------------------------ */

    private suspend fun realDebrid(key: String, magnet: String, src: TorrentSource, cachedOnly: Boolean, onProgress: (LoadProgress) -> Unit): String {
        val base = "https://api.real-debrid.com/rest/1.0"
        onProgress(LoadProgress("Checking Real-Debrid…"))
        val id = call(post("$base/torrents/addMagnet", key, form("magnet" to magnet)))
            .obj()["id"]?.jsonPrimitive?.contentOrNull ?: throw DebridException("Real-Debrid didn't accept this torrent.")
        try {
            var info = call(get("$base/torrents/info/$id", key)).obj()
            var waited = 0
            while (info.str("status") == "magnet_conversion" && waited < 30) { delay(1000); waited++; info = call(get("$base/torrents/info/$id", key)).obj() }

            if (info.str("status") == "waiting_files_selection") {
                val files = info["files"]?.jsonArray.orEmpty().map {
                    val o = it.jsonObject
                    DebridFile(o.str("id") ?: "", o.str("path")?.substringAfterLast('/') ?: "", o["bytes"]?.jsonPrimitive?.longOrNull ?: 0)
                }
                val pick = pickFile(files, src) ?: throw DebridException("No video file found in this torrent.")
                call(post("$base/torrents/selectFiles/$id", key, form("files" to pick.id)))
                info = call(get("$base/torrents/info/$id", key)).obj()
            }

            while (info.str("status") != "downloaded") {
                val status = info.str("status")
                if (status in setOf("magnet_error", "error", "virus", "dead")) throw DebridException("Real-Debrid couldn't get this torrent ($status).")
                if (cachedOnly) throw DebridException("Not cached on Real-Debrid. Try another stream.")
                onProgress(LoadProgress("Real-Debrid is downloading…", info["progress"]?.jsonPrimitive?.intOrNull ?: 0))
                delay(2000)
                info = call(get("$base/torrents/info/$id", key)).obj()
            }
            val hostLink = info["links"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
                ?: throw DebridException("Real-Debrid returned no link.")
            onProgress(LoadProgress("Getting link…", 100))
            return call(post("$base/unrestrict/link", key, form("link" to hostLink))).obj().str("download")
                ?: throw DebridException("Real-Debrid couldn't make a streaming link.")
        } catch (e: Exception) {
            if (cachedOnly || e is DebridException) runCatching { call(delete("$base/torrents/delete/$id", key)) }
            throw e
        }
    }

    /* ------------------------------ AllDebrid ------------------------------ */

    private suspend fun allDebrid(key: String, magnet: String, src: TorrentSource, cachedOnly: Boolean, onProgress: (LoadProgress) -> Unit): String {
        val base = "https://api.alldebrid.com"
        onProgress(LoadProgress("Checking AllDebrid…"))
        val up = call(post("$base/v4/magnet/upload", key, form("magnets[]" to magnet))).obj().data()
            .arr("magnets").firstOrNull()?.jsonObject ?: throw DebridException("AllDebrid didn't accept this torrent.")
        up["error"]?.let { throw DebridException("AllDebrid: ${it.jsonObject.str("message") ?: "upload failed"}") }
        val id = up.str("id") ?: throw DebridException("AllDebrid didn't accept this torrent.")
        val ready = up["ready"]?.jsonPrimitive?.booleanOrNull == true
        if (!ready) {
            if (cachedOnly) {
                runCatching { call(post("$base/v4/magnet/delete", key, form("id" to id))) }
                throw DebridException("Not cached on AllDebrid. Try another stream.")
            }
            while (true) {
                val m = call(post("$base/v4.1/magnet/status", key, form("id" to id))).obj().data()
                    .let { d -> (d["magnets"] as? JsonArray)?.firstOrNull()?.jsonObject ?: d["magnets"]?.jsonObject }
                val code = m?.get("statusCode")?.jsonPrimitive?.intOrNull ?: 0
                if (code == 4) break
                if (code > 4) throw DebridException("AllDebrid couldn't get this torrent.")
                val size = m?.get("size")?.jsonPrimitive?.longOrNull ?: 0
                val done = m?.get("downloaded")?.jsonPrimitive?.longOrNull ?: 0
                onProgress(LoadProgress("AllDebrid is downloading…", if (size > 0) (done * 100 / size).toInt() else 0))
                delay(2000)
            }
        }
        val tree = call(post("$base/v4/magnet/files", key, form("id[]" to id))).obj().data()
            .arr("magnets").firstOrNull()?.jsonObject?.get("files")?.jsonArray.orEmpty()
        val files = mutableListOf<DebridFile>()
        fun walk(nodes: List<JsonElement>) {
            for (n in nodes) {
                val o = n.jsonObject
                val children = o["e"]?.jsonArray
                if (children != null) walk(children)
                else files += DebridFile(files.size.toString(), o.str("n") ?: "", o["s"]?.jsonPrimitive?.longOrNull ?: 0, o.str("l"))
            }
        }
        walk(tree)
        val pick = pickFile(files, src) ?: throw DebridException("No video file found in this torrent.")
        onProgress(LoadProgress("Getting link…", 100))
        var d = call(post("$base/v4/link/unlock", key, form("link" to (pick.link ?: "")))).obj().data()
        d.str("link")?.takeIf { it.isNotBlank() }?.let { return it }
        val delayed = d.str("delayed") ?: throw DebridException("AllDebrid couldn't make a streaming link.")
        repeat(24) {
            delay(5000)
            d = call(post("$base/v4/link/delayed", key, form("id" to delayed))).obj().data()
            d.str("link")?.takeIf { it.isNotBlank() }?.let { return it }
        }
        throw DebridException("AllDebrid took too long to make a link.")
    }

    /* ------------------------------ Premiumize ------------------------------ */

    private fun premiumize(key: String, magnet: String, src: TorrentSource, onProgress: (LoadProgress) -> Unit): String {
        onProgress(LoadProgress("Checking Premiumize…"))
        // directdl only works for content already in Premiumize's cache, which is exactly what streaming needs.
        val res = call(post("https://www.premiumize.me/api/transfer/directdl", key, form("src" to magnet))).obj()
        if (res.str("status") != "success") throw DebridException("Not cached on Premiumize. Try another stream.")
        val files = res["content"]?.jsonArray.orEmpty().mapIndexed { i, e ->
            val o = e.jsonObject
            DebridFile(i.toString(), o.str("path")?.substringAfterLast('/') ?: "", o["size"]?.jsonPrimitive?.longOrNull ?: 0, o.str("link"))
        }
        val pick = pickFile(files, src) ?: throw DebridException("Not cached on Premiumize. Try another stream.")
        onProgress(LoadProgress("Getting link…", 100))
        return pick.link ?: throw DebridException("Premiumize returned no link.")
    }

    /* ------------------------------ TorBox ------------------------------ */

    private suspend fun torBox(key: String, magnet: String, src: TorrentSource, cachedOnly: Boolean, onProgress: (LoadProgress) -> Unit): String {
        val base = "https://api.torbox.app/v1/api"
        onProgress(LoadProgress("Checking TorBox…"))
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("magnet", magnet).build()
        val created = call(post("$base/torrents/createtorrent", key, body)).obj()
        val torrentId = created.data().str("torrent_id") ?: throw DebridException(created.str("detail") ?: "TorBox didn't accept this torrent.")

        var tries = 0
        while (true) {
            val t = call(get("$base/torrents/mylist?id=$torrentId&bypass_cache=true", key)).obj().data()
            if (t["download_finished"]?.jsonPrimitive?.booleanOrNull == true || t["download_present"]?.jsonPrimitive?.booleanOrNull == true) {
                val files = t["files"]?.jsonArray.orEmpty().map {
                    val o = it.jsonObject
                    DebridFile(o.str("id") ?: "0", o.str("short_name") ?: o.str("name")?.substringAfterLast('/') ?: "", o["size"]?.jsonPrimitive?.longOrNull ?: 0)
                }
                val pick = pickFile(files, src) ?: throw DebridException("No video file found in this torrent.")
                onProgress(LoadProgress("Getting link…", 100))
                // Permanent link that redirects to the file; the player follows the redirect.
                return "$base/torrents/requestdl?token=${enc(key)}&torrent_id=$torrentId&file_id=${pick.id}&redirect=true"
            }
            // Cached torrents finish within a few seconds of being added.
            if (cachedOnly && ++tries > 4) throw DebridException("Not cached on TorBox. Try another stream.")
            val progress = ((t["progress"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0) * 100).toInt()
            onProgress(LoadProgress("TorBox is downloading…", progress))
            delay(2000)
        }
    }

    /* ------------------------------ helpers ------------------------------ */

    /** Same file the addon meant: by index, then by name, then the largest video file. */
    private fun pickFile(files: List<DebridFile>, src: TorrentSource): DebridFile? {
        if (files.isEmpty()) return null
        src.filename?.let { n -> files.firstOrNull { it.name.equals(n, ignoreCase = true) }?.let { return it } }
        val videos = files.filter { it.name.substringAfterLast('.').lowercase() in VIDEO_EXT }
        src.fileIdx?.let { idx -> files.getOrNull(idx)?.takeIf { it in videos }?.let { return it } }
        return videos.maxByOrNull { it.size } ?: files.maxByOrNull { it.size }
    }

    private fun form(vararg pairs: Pair<String, String>): RequestBody =
        FormBody.Builder().apply { pairs.forEach { add(it.first, it.second) } }.build()

    private fun get(url: String, key: String) = Request.Builder().url(url).header("Authorization", "Bearer $key").build()
    private fun post(url: String, key: String, body: RequestBody) = Request.Builder().url(url).header("Authorization", "Bearer $key").post(body).build()
    private fun delete(url: String, key: String) = Request.Builder().url(url).header("Authorization", "Bearer $key").delete().build()

    private fun call(req: Request): String = http.newCall(req).execute().use { r ->
        val text = r.body?.string().orEmpty()
        when {
            r.code == 401 || r.code == 403 && text.contains("bad_token") -> throw DebridException("Your debrid API key was rejected. Check it in Settings → Debrid.")
            r.code == 403 -> throw DebridException("Your debrid account isn't premium or is locked.")
            !r.isSuccessful && r.code != 202 -> throw DebridException("Debrid service error (HTTP ${r.code}).")
        }
        text
    }

    private fun String.obj(): JsonObject = if (isBlank()) JsonObject(emptyMap()) else AppJson.parseToJsonElement(this).jsonObject
    private fun JsonObject.str(k: String): String? = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
    private fun JsonObject.data(): JsonObject = this["data"] as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonObject.arr(k: String): List<JsonElement> = (this[k] as? JsonArray).orEmpty()
    private fun enc(v: String) = URLEncoder.encode(v, "UTF-8")

    companion object {
        val SERVICES = listOf("None", "Real-Debrid", "AllDebrid", "Premiumize", "TorBox")
        val VIDEO_EXT = setOf("mkv", "mp4", "m4v", "avi", "mov", "webm", "ts", "m2ts", "wmv", "mpg", "mpeg")
    }
}
