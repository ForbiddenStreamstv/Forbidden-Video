package com.forbiddenvideo.tv.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient

/** A part of an episode or movie that can be skipped, in milliseconds. */
data class Segment(val startMs: Long, val endMs: Long) {
    operator fun contains(posMs: Long) = posMs in startMs until endMs
}

data class Segments(val intro: Segment?, val recap: Segment?, val outro: Segment?)

/**
 * Community skip timestamps from IntroDB (https://introdb.app). Reads need no account or key.
 * GET https://api.introdb.app/segments?imdb_id=tt…&season=1&episode=2  (or &is_movie=true)
 * Intro data provided by IntroDB (introdb.app).
 */
class IntroDb(private val http: OkHttpClient) {

    suspend fun segments(videoId: String, isMovie: Boolean): Segments? {
        val parts = videoId.split(':')
        val imdb = parts.firstOrNull()?.takeIf { it.startsWith("tt") } ?: return null
        val url = if (isMovie || parts.size < 3) {
            "https://api.introdb.app/segments?imdb_id=$imdb&is_movie=true"
        } else {
            val season = parts[parts.size - 2].toIntOrNull() ?: return null
            val episode = parts.last().toIntOrNull() ?: return null
            "https://api.introdb.app/segments?imdb_id=$imdb&season=$season&episode=$episode"
        }
        return runCatching {
            val o = AppJson.parseToJsonElement(http.getText(url)).jsonObject
            Segments(seg(o, "intro"), seg(o, "recap"), seg(o, "outro"))
        }.getOrNull()
    }

    private fun seg(o: JsonObject, key: String): Segment? {
        val s = o[key] as? JsonObject ?: return null
        val start = s["start_ms"]?.jsonPrimitive?.longOrNull ?: return null
        val end = s["end_ms"]?.jsonPrimitive?.longOrNull ?: return null
        return if (end > start) Segment(start, end) else null
    }
}
