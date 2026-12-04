package com.forbiddenvideo.tv.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

val AppJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    explicitNulls = false
    encodeDefaults = true
}

/* ---------------- Addon protocol (Stremio-compatible, the same format Nuvio uses) ---------------- */

@Serializable
data class AddonManifest(
    val id: String,
    val name: String,
    val version: String = "",
    val description: String = "",
    val logo: String? = null,
    val types: List<String> = emptyList(),
    val catalogs: List<CatalogDef> = emptyList(),
    val resources: List<JsonElement> = emptyList(),
    val idPrefixes: List<String>? = null,
)

@Serializable
data class CatalogDef(
    val type: String,
    val id: String,
    val name: String? = null,
    val extra: List<JsonElement>? = null,
    val extraRequired: List<String>? = null,
) {
    private fun extraNamed(name: String): JsonObject? =
        extra?.mapNotNull { it as? JsonObject }?.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull == name }

    /** Catalogs that need a required extra (e.g. search-only catalogs) can't be shown on the home screen. */
    val showOnHome: Boolean
        get() {
            if (!extraRequired.isNullOrEmpty()) return false
            return extra.orEmpty().mapNotNull { it as? JsonObject }
                .none { it["isRequired"]?.jsonPrimitive?.booleanOrNull == true }
        }

    val supportsSearch: Boolean get() = extraNamed("search") != null || extraRequired?.contains("search") == true

    /** Genre choices the addon offers for this catalog (Stremio "genre" extra). */
    val genres: List<String>
        get() = extraNamed("genre")?.get("options")?.let { (it as? kotlinx.serialization.json.JsonArray) }
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()

    /** True when the catalog can only be opened with a genre picked. */
    val genreRequired: Boolean
        get() = extraNamed("genre")?.get("isRequired")?.jsonPrimitive?.booleanOrNull == true || extraRequired?.contains("genre") == true

    /** Can be shown on the Movies / TV Shows pages: nothing required except, at most, a genre. */
    val browsable: Boolean
        get() {
            val required = extra.orEmpty().mapNotNull { it as? JsonObject }
                .filter { it["isRequired"]?.jsonPrimitive?.booleanOrNull == true }
                .mapNotNull { it["name"]?.jsonPrimitive?.contentOrNull } + extraRequired.orEmpty()
            return required.all { it == "genre" }
        }
}

@Serializable
data class InstalledAddon(
    val transportUrl: String,
    val manifest: AddonManifest,
    val enabled: Boolean = true,
) {
    val baseUrl: String get() = transportUrl.removeSuffix("/manifest.json").trimEnd('/')

    /** Mirrors Stremio's rules: a resource can be a plain string or an object with its own types/idPrefixes. */
    fun supports(resource: String, type: String, id: String): Boolean {
        for (r in manifest.resources) {
            val (name, types, prefixes) = when (r) {
                is JsonPrimitive -> Triple(r.content, manifest.types, manifest.idPrefixes)
                is JsonObject -> Triple(
                    r["name"]?.jsonPrimitive?.contentOrNull,
                    r["types"]?.jsonArray?.map { it.jsonPrimitive.content } ?: manifest.types,
                    r["idPrefixes"]?.jsonArray?.map { it.jsonPrimitive.content } ?: manifest.idPrefixes,
                )
                else -> continue
            }
            if (name != resource) continue
            if (types.isNotEmpty() && type !in types) continue
            if (prefixes != null && prefixes.none { id.startsWith(it) }) continue
            return true
        }
        return false
    }
}

@Serializable
data class Meta(
    val id: String,
    val type: String = "movie",
    val name: String = "",
    val poster: String? = null,
    val background: String? = null,
    val logo: String? = null,
    val description: String? = null,
    val releaseInfo: String? = null,
    val imdbRating: String? = null,
    val runtime: String? = null,
    val genres: List<String>? = null,
    val cast: List<String>? = null,
    val videos: List<Video>? = null,
    /** Cinemeta-style trailers: [{"source": "<youtube id>", "type": "Trailer"}] */
    val trailers: List<JsonElement>? = null,
    /** Newer Cinemeta field: [{"title": "...", "ytId": "<youtube id>"}] */
    val trailerStreams: List<JsonElement>? = null,
) {
    /** YouTube id of the first trailer, if the metadata addon provides one. */
    val trailerYoutubeId: String?
        get() = trailerStreams?.mapNotNull { it as? JsonObject }
                ?.firstNotNullOfOrNull { (it["ytId"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
            ?: trailers?.mapNotNull { it as? JsonObject }
                ?.firstOrNull { ((it["type"] as? JsonPrimitive)?.contentOrNull ?: "Trailer") == "Trailer" }
                ?.let { (it["source"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
}

@Serializable
data class Video(
    val id: String,
    val title: String? = null,
    val name: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val released: String? = null,
    val thumbnail: String? = null,
    val overview: String? = null,
) {
    val label: String get() = title ?: name ?: "Episode ${episode ?: "?"}"
}

@Serializable
data class Stream(
    val url: String? = null,
    val name: String? = null,
    val title: String? = null,
    val description: String? = null,
    val infoHash: String? = null,
    val ytId: String? = null,
    val externalUrl: String? = null,
    /** Torrent streams: which file inside the torrent to play. */
    val fileIdx: Int? = null,
    /** Torrent streams: extra peer sources, e.g. "tracker:udp://…" or "dht:<hash>". */
    val sources: List<String>? = null,
    val behaviorHints: JsonObject? = null,
) {
    /** A direct HTTP(S) link the player can open as-is. */
    val isDirect: Boolean get() = !url.isNullOrBlank() && (url.startsWith("http://") || url.startsWith("https://"))

    /** A torrent result (infoHash, no direct link). Only playable through the user's debrid service — never peer-to-peer. */
    val isTorrent: Boolean get() = !isDirect && !infoHash.isNullOrBlank()

    fun canPlay(debridReady: Boolean): Boolean = isDirect || (debridReady && isTorrent)

    val filename: String?
        get() = runCatching { behaviorHints?.get("filename")?.jsonPrimitive?.contentOrNull }.getOrNull()

    fun torrentSource(): TorrentSource? =
        if (isTorrent) TorrentSource(infoHash!!.lowercase(), fileIdx, sources.orEmpty(), filename) else null

    val headers: Map<String, String>
        get() = runCatching {
            behaviorHints?.get("proxyHeaders")?.jsonObject?.get("request")?.jsonObject
                ?.mapValues { it.value.jsonPrimitive.content }
        }.getOrNull() ?: emptyMap()

    val displayTitle: String get() = listOfNotNull(name, title ?: description).joinToString("\n").ifBlank { "Stream" }

    /** Rough quality score used when "Sort streams by quality" is on. */
    val qualityScore: Int
        get() {
            val t = displayTitle.lowercase()
            return when {
                "2160" in t || "4k" in t -> 4
                "1080" in t -> 3
                "720" in t -> 2
                "480" in t -> 1
                else -> 0
            }
        }
}

@Serializable
data class TorrentSource(
    val infoHash: String,
    val fileIdx: Int? = null,
    val sources: List<String> = emptyList(),
    val filename: String? = null,
)

@Serializable
data class AddonSubtitle(val id: String? = null, val url: String, val lang: String = "und")

@Serializable data class SubtitlesResponse(val subtitles: List<AddonSubtitle> = emptyList())

/** A title saved to a profile's My List. */
@Serializable
data class MyListItem(
    val id: String,
    val type: String,
    val name: String,
    val poster: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
)

@Serializable data class CatalogResponse(val metas: List<Meta> = emptyList())
@Serializable data class MetaResponse(val meta: Meta? = null)
@Serializable data class StreamResponse(val streams: List<Stream> = emptyList())

/* ---------------- Profiles, history, settings ---------------- */

@Serializable
data class Profile(
    val id: String,
    val name: String,
    val color: Long = 0xFF5E7D2A,   // no longer shown; kept so older saved profiles still load
    /** Built-in avatar id (see ui/Avatars.kt). */
    val avatar: String = "face",
    val isKids: Boolean = false,
    /** Only used for kids profiles: decides which age ratings are allowed. */
    val age: Int = 18,
    /** Kids profiles hide titles with no known rating unless this is on. */
    val allowUnrated: Boolean = false,
)

@Serializable
data class HistoryItem(
    val metaId: String,
    val type: String,
    val name: String,
    val poster: String? = null,
    val videoId: String,
    val episodeLabel: String? = null,
    val streamUrl: String = "",
    val torrent: TorrentSource? = null,
    val headers: Map<String, String> = emptyMap(),
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class AppSettings(
    // Appearance
    val accentColor: Long = 0xFF7BC13A,
    val showRatingBadges: Boolean = true,
    val posterSize: String = "Medium",          // Small / Medium / Large
    // Playback
    val player: String = "Internal",            // Internal / External
    val autoplayNextEpisode: Boolean = true,
    val resumePlayback: Boolean = true,
    val seekSeconds: Int = 10,
    val preferredAudioLanguage: String = "en",
    val preferredSubtitleLanguage: String = "en",
    val subtitlesEnabled: Boolean = false,
    val subtitleSize: String = "Normal",        // Small / Normal / Large
    val addonSubtitles: Boolean = true,          // load subtitles from addons such as OpenSubtitles
    val skipSegments: String = "Show button",    // Show button / Skip automatically / Off (intro + recap)
    val nextEpisodeAtCredits: Boolean = true,     // "Next episode" button when the end credits start
    // Trailers
    val trailerAutoplay: Boolean = true,          // play the trailer when the title page is left idle
    val trailerDelaySec: Int = 8,
    val trailerSound: Boolean = true,
    val showLoadingScreen: Boolean = true,      // backdrop + filling logo while a stream starts
    val showLoadingStatus: Boolean = false,      // debrid status / % line on the loading screen
    // Streams
    val sortStreamsByQuality: Boolean = true,
    val hideUnplayableStreams: Boolean = true,
    // Home
    val showContinueWatching: Boolean = true,
    val hiddenCatalogs: Set<String> = emptySet(),
    // Debrid (torrent results are only ever played through a debrid service, never peer-to-peer)
    val debridService: String = "None",          // None / Real-Debrid / AllDebrid / Premiumize / TorBox
    val debridApiKey: String = "",
    val debridCachedOnly: Boolean = true,         // only play results the service already has (instant start)
    // Trakt
    val traktScrobble: Boolean = true,            // send what you watch to Trakt
    val traktSyncWatchlist: Boolean = true,       // keep My List and the Trakt watchlist in sync
    // Integrations
    val omdbApiKey: String = "",
    // Watch party
    val watchPartyServer: String = "ws://192.168.1.100:8080",
    val displayName: String = "",
    // Parental controls
    val parentalPin: String = "",
    val lockAdultProfiles: Boolean = true,
    // Updates
    val autoCheckUpdates: Boolean = true,         // look for a new build each time the app opens
) {
    val debridReady: Boolean get() = debridService != "None" && debridApiKey.isNotBlank()
}

/** What the player should open. Set right before navigating to the player screen. */
data class PlaybackRequest(
    val meta: Meta,
    val videoId: String,
    val episodeLabel: String?,
    /** Direct link. Empty for torrent streams until the torrent engine provides a local link. */
    val url: String,
    val headers: Map<String, String>,
    val torrent: TorrentSource? = null,
    val startPositionMs: Long = 0,
    val rated: String? = null,
    /** Addon the stream came from — autoplay-next prefers the same addon for the next episode. */
    val addonId: String? = null,
    val hostWatchParty: Boolean = false,
    val isPartyGuest: Boolean = false,
)
