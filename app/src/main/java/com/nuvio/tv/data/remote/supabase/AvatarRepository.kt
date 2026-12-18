package com.nuvio.tv.data.remote.supabase

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.nuvio.tv.data.local.MemberCatalogStorage
import com.nuvio.tv.domain.model.ServerConfiguration
import com.nuvio.tv.domain.model.UserProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.storage.Storage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.days

private const val MemberAvatarBucket = "membership-profile-avatars"
private const val MemberAvatarTag = "MemberAvatars"
private const val AvatarCatalogRefreshIntervalMs = 15 * 60_000L

internal fun isAvatarCatalogRefreshDue(lastRefreshAtMs: Long, nowMs: Long): Boolean {
    return lastRefreshAtMs <= 0L ||
        nowMs < lastRefreshAtMs ||
        nowMs - lastRefreshAtMs >= AvatarCatalogRefreshIntervalMs
}

@Serializable
private data class StoredAvatarCatalogPayload(
    val standardItems: List<SupabaseAvatarCatalogItem> = emptyList(),
    val memberItems: List<SupabaseMemberAvatarCatalogItem> = emptyList(),
    val standardLoaded: Boolean = false,
    val memberLoaded: Boolean = false
)

data class AvatarCatalogItem(
    val id: String,
    val displayName: String,
    val imageUrl: String,
    val category: String,
    val sortOrder: Int,
    val bgColor: String? = null,
    val memberOnly: Boolean = false
)

@Singleton
class AvatarRepository @Inject constructor(
    private val postgrest: Postgrest,
    private val storage: Storage,
    private val serverConfiguration: ServerConfiguration,
    private val memberCatalogStorage: MemberCatalogStorage,
    @ApplicationContext private val context: Context
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val storedCatalog = loadStoredCatalog()
    private var standardMetadata = storedCatalog?.standardItems.orEmpty()
    private var memberMetadata = storedCatalog?.memberItems.orEmpty()
    private var standardCatalogLoaded = storedCatalog?.standardLoaded == true
    private var memberCatalogLoaded = storedCatalog?.memberLoaded == true
    private var cachedStandardCatalog = if (standardCatalogLoaded) {
        standardMetadata.map(::toStandardCatalogItem)
    } else {
        null
    }
    private var cachedMemberCatalog = if (memberCatalogLoaded) {
        memberMetadata.mapNotNull(::loadCachedMemberAvatar)
    } else {
        null
    }
    private var standardRefreshJob: Job? = null
    private var memberRefreshJob: Job? = null
    private var lastStandardRefreshAtMs = 0L
    private var lastMemberRefreshAtMs = 0L

    /**
     * Forbidden Video: 30 3D characters (Microsoft Fluent Emoji, MIT), served by
     * forbiddentv.com/avatars/3d. Same ids and pictures in the phone app.
     */
    private val bundledAvatars = listOf(
        AvatarCatalogItem(id = "fv-3d-superman", displayName = "Hero", imageUrl = "https://forbiddentv.com/avatars/3d/superman.png", category = "3d", sortOrder = 0, bgColor = "#2E7D32"),
        AvatarCatalogItem(id = "fv-3d-wonder", displayName = "Wonder", imageUrl = "https://forbiddentv.com/avatars/3d/wonder.png", category = "3d", sortOrder = 1, bgColor = "#5E35B1"),
        AvatarCatalogItem(id = "fv-3d-rocket", displayName = "Rocket", imageUrl = "https://forbiddentv.com/avatars/3d/rocket.png", category = "3d", sortOrder = 2, bgColor = "#1565C0"),
        AvatarCatalogItem(id = "fv-3d-nova", displayName = "Nova", imageUrl = "https://forbiddentv.com/avatars/3d/nova.png", category = "3d", sortOrder = 3, bgColor = "#AD1457"),
        AvatarCatalogItem(id = "fv-3d-merlin", displayName = "Merlin", imageUrl = "https://forbiddentv.com/avatars/3d/merlin.png", category = "3d", sortOrder = 4, bgColor = "#EF6C00"),
        AvatarCatalogItem(id = "fv-3d-raven", displayName = "Raven", imageUrl = "https://forbiddentv.com/avatars/3d/raven.png", category = "3d", sortOrder = 5, bgColor = "#00838F"),
        AvatarCatalogItem(id = "fv-3d-shadow", displayName = "Shadow", imageUrl = "https://forbiddentv.com/avatars/3d/shadow.png", category = "3d", sortOrder = 6, bgColor = "#6D4C41"),
        AvatarCatalogItem(id = "fv-3d-chef", displayName = "Chef", imageUrl = "https://forbiddentv.com/avatars/3d/chef.png", category = "3d", sortOrder = 7, bgColor = "#C62828"),
        AvatarCatalogItem(id = "fv-3d-cookie", displayName = "Cookie", imageUrl = "https://forbiddentv.com/avatars/3d/cookie.png", category = "3d", sortOrder = 8, bgColor = "#283593"),
        AvatarCatalogItem(id = "fv-3d-sherlock", displayName = "Sherlock", imageUrl = "https://forbiddentv.com/avatars/3d/sherlock.png", category = "3d", sortOrder = 9, bgColor = "#558B2F"),
        AvatarCatalogItem(id = "fv-3d-sleuth", displayName = "Sleuth", imageUrl = "https://forbiddentv.com/avatars/3d/sleuth.png", category = "3d", sortOrder = 10, bgColor = "#2E7D32"),
        AvatarCatalogItem(id = "fv-3d-blaze", displayName = "Blaze", imageUrl = "https://forbiddentv.com/avatars/3d/blaze.png", category = "3d", sortOrder = 11, bgColor = "#5E35B1"),
        AvatarCatalogItem(id = "fv-3d-skye", displayName = "Skye", imageUrl = "https://forbiddentv.com/avatars/3d/skye.png", category = "3d", sortOrder = 12, bgColor = "#1565C0"),
        AvatarCatalogItem(id = "fv-3d-maverick", displayName = "Maverick", imageUrl = "https://forbiddentv.com/avatars/3d/maverick.png", category = "3d", sortOrder = 13, bgColor = "#AD1457"),
        AvatarCatalogItem(id = "fv-3d-curie", displayName = "Curie", imageUrl = "https://forbiddentv.com/avatars/3d/curie.png", category = "3d", sortOrder = 14, bgColor = "#EF6C00"),
        AvatarCatalogItem(id = "fv-3d-byte", displayName = "Byte", imageUrl = "https://forbiddentv.com/avatars/3d/byte.png", category = "3d", sortOrder = 15, bgColor = "#00838F"),
        AvatarCatalogItem(id = "fv-3d-pixel", displayName = "Pixel", imageUrl = "https://forbiddentv.com/avatars/3d/pixel.png", category = "3d", sortOrder = 16, bgColor = "#6D4C41"),
        AvatarCatalogItem(id = "fv-3d-crooner", displayName = "Crooner", imageUrl = "https://forbiddentv.com/avatars/3d/crooner.png", category = "3d", sortOrder = 17, bgColor = "#C62828"),
        AvatarCatalogItem(id = "fv-3d-diva", displayName = "Diva", imageUrl = "https://forbiddentv.com/avatars/3d/diva.png", category = "3d", sortOrder = 18, bgColor = "#283593"),
        AvatarCatalogItem(id = "fv-3d-dracula", displayName = "Count", imageUrl = "https://forbiddentv.com/avatars/3d/dracula.png", category = "3d", sortOrder = 19, bgColor = "#558B2F"),
        AvatarCatalogItem(id = "fv-3d-vamp", displayName = "Vamp", imageUrl = "https://forbiddentv.com/avatars/3d/vamp.png", category = "3d", sortOrder = 20, bgColor = "#2E7D32"),
        AvatarCatalogItem(id = "fv-3d-zed", displayName = "Zed", imageUrl = "https://forbiddentv.com/avatars/3d/zed.png", category = "3d", sortOrder = 21, bgColor = "#5E35B1"),
        AvatarCatalogItem(id = "fv-3d-zara", displayName = "Zara", imageUrl = "https://forbiddentv.com/avatars/3d/zara.png", category = "3d", sortOrder = 22, bgColor = "#1565C0"),
        AvatarCatalogItem(id = "fv-3d-prince", displayName = "Prince", imageUrl = "https://forbiddentv.com/avatars/3d/prince.png", category = "3d", sortOrder = 23, bgColor = "#AD1457"),
        AvatarCatalogItem(id = "fv-3d-princess", displayName = "Princess", imageUrl = "https://forbiddentv.com/avatars/3d/princess.png", category = "3d", sortOrder = 24, bgColor = "#EF6C00"),
        AvatarCatalogItem(id = "fv-3d-ivy", displayName = "Ivy", imageUrl = "https://forbiddentv.com/avatars/3d/ivy.png", category = "3d", sortOrder = 25, bgColor = "#00838F"),
        AvatarCatalogItem(id = "fv-3d-legolas", displayName = "Leaf", imageUrl = "https://forbiddentv.com/avatars/3d/legolas.png", category = "3d", sortOrder = 26, bgColor = "#6D4C41"),
        AvatarCatalogItem(id = "fv-3d-flame", displayName = "Flame", imageUrl = "https://forbiddentv.com/avatars/3d/flame.png", category = "3d", sortOrder = 27, bgColor = "#C62828"),
        AvatarCatalogItem(id = "fv-3d-villain", displayName = "Villain", imageUrl = "https://forbiddentv.com/avatars/3d/villain.png", category = "3d", sortOrder = 28, bgColor = "#283593"),
        AvatarCatalogItem(id = "fv-3d-santa", displayName = "Santa", imageUrl = "https://forbiddentv.com/avatars/3d/santa.png", category = "3d", sortOrder = 29, bgColor = "#558B2F")
    )

    /** The cartoon-people set (Dec 17): no longer offered, still shown for profiles that use one. */
    private val cartoonAvatars = listOf(
        AvatarCatalogItem(id = "fv-p-ace", displayName = "Ace", imageUrl = "https://forbiddentv.com/avatars/ace.png", category = "people", sortOrder = 0, bgColor = "#B6E3F4"),
        AvatarCatalogItem(id = "fv-p-buddy", displayName = "Buddy", imageUrl = "https://forbiddentv.com/avatars/buddy.png", category = "people", sortOrder = 1, bgColor = "#C0AEDE"),
        AvatarCatalogItem(id = "fv-p-champ", displayName = "Champ", imageUrl = "https://forbiddentv.com/avatars/champ.png", category = "people", sortOrder = 2, bgColor = "#D1D4F9"),
        AvatarCatalogItem(id = "fv-p-dash", displayName = "Dash", imageUrl = "https://forbiddentv.com/avatars/dash.png", category = "people", sortOrder = 3, bgColor = "#FFD5DC"),
        AvatarCatalogItem(id = "fv-p-echo", displayName = "Echo", imageUrl = "https://forbiddentv.com/avatars/echo.png", category = "people", sortOrder = 4, bgColor = "#FFDFBF"),
        AvatarCatalogItem(id = "fv-p-flash", displayName = "Flash", imageUrl = "https://forbiddentv.com/avatars/flash.png", category = "people", sortOrder = 5, bgColor = "#A7F3D0"),
        AvatarCatalogItem(id = "fv-p-gigi", displayName = "Gigi", imageUrl = "https://forbiddentv.com/avatars/gigi.png", category = "people", sortOrder = 6, bgColor = "#FDE68A"),
        AvatarCatalogItem(id = "fv-p-happy", displayName = "Happy", imageUrl = "https://forbiddentv.com/avatars/happy.png", category = "people", sortOrder = 7, bgColor = "#FECACA"),
        AvatarCatalogItem(id = "fv-p-ivy", displayName = "Ivy", imageUrl = "https://forbiddentv.com/avatars/ivy.png", category = "people", sortOrder = 8, bgColor = "#BAE6FD"),
        AvatarCatalogItem(id = "fv-p-jazz", displayName = "Jazz", imageUrl = "https://forbiddentv.com/avatars/jazz.png", category = "people", sortOrder = 9, bgColor = "#DDD6FE"),
        AvatarCatalogItem(id = "fv-p-kiki", displayName = "Kiki", imageUrl = "https://forbiddentv.com/avatars/kiki.png", category = "people", sortOrder = 10, bgColor = "#B6E3F4"),
        AvatarCatalogItem(id = "fv-p-lucky", displayName = "Lucky", imageUrl = "https://forbiddentv.com/avatars/lucky.png", category = "people", sortOrder = 11, bgColor = "#C0AEDE"),
        AvatarCatalogItem(id = "fv-p-mojo", displayName = "Mojo", imageUrl = "https://forbiddentv.com/avatars/mojo.png", category = "people", sortOrder = 12, bgColor = "#D1D4F9"),
        AvatarCatalogItem(id = "fv-p-nova", displayName = "Nova", imageUrl = "https://forbiddentv.com/avatars/nova.png", category = "people", sortOrder = 13, bgColor = "#FFD5DC"),
        AvatarCatalogItem(id = "fv-p-ozzy", displayName = "Ozzy", imageUrl = "https://forbiddentv.com/avatars/ozzy.png", category = "people", sortOrder = 14, bgColor = "#FFDFBF"),
        AvatarCatalogItem(id = "fv-p-pixie", displayName = "Pixie", imageUrl = "https://forbiddentv.com/avatars/pixie.png", category = "people", sortOrder = 15, bgColor = "#A7F3D0"),
        AvatarCatalogItem(id = "fv-p-quinn", displayName = "Quinn", imageUrl = "https://forbiddentv.com/avatars/quinn.png", category = "people", sortOrder = 16, bgColor = "#FDE68A"),
        AvatarCatalogItem(id = "fv-p-rio", displayName = "Rio", imageUrl = "https://forbiddentv.com/avatars/rio.png", category = "people", sortOrder = 17, bgColor = "#FECACA"),
        AvatarCatalogItem(id = "fv-p-sunny", displayName = "Sunny", imageUrl = "https://forbiddentv.com/avatars/sunny.png", category = "people", sortOrder = 18, bgColor = "#BAE6FD"),
        AvatarCatalogItem(id = "fv-p-tiger", displayName = "Tiger", imageUrl = "https://forbiddentv.com/avatars/tiger.png", category = "people", sortOrder = 19, bgColor = "#DDD6FE"),
        AvatarCatalogItem(id = "fv-p-uno", displayName = "Uno", imageUrl = "https://forbiddentv.com/avatars/uno.png", category = "people", sortOrder = 20, bgColor = "#B6E3F4"),
        AvatarCatalogItem(id = "fv-p-vibe", displayName = "Vibe", imageUrl = "https://forbiddentv.com/avatars/vibe.png", category = "people", sortOrder = 21, bgColor = "#C0AEDE"),
        AvatarCatalogItem(id = "fv-p-wiz", displayName = "Wiz", imageUrl = "https://forbiddentv.com/avatars/wiz.png", category = "people", sortOrder = 22, bgColor = "#D1D4F9"),
        AvatarCatalogItem(id = "fv-p-yoyo", displayName = "Yoyo", imageUrl = "https://forbiddentv.com/avatars/yoyo.png", category = "people", sortOrder = 23, bgColor = "#FFD5DC"),
        AvatarCatalogItem(id = "fv-p-ziggy", displayName = "Ziggy", imageUrl = "https://forbiddentv.com/avatars/ziggy.png", category = "people", sortOrder = 24, bgColor = "#FFDFBF"),
        AvatarCatalogItem(id = "fv-p-bubbles", displayName = "Bubbles", imageUrl = "https://forbiddentv.com/avatars/bubbles.png", category = "people", sortOrder = 25, bgColor = "#A7F3D0"),
        AvatarCatalogItem(id = "fv-p-rocket", displayName = "Rocket", imageUrl = "https://forbiddentv.com/avatars/rocket.png", category = "people", sortOrder = 26, bgColor = "#FDE68A"),
        AvatarCatalogItem(id = "fv-p-sparky", displayName = "Sparky", imageUrl = "https://forbiddentv.com/avatars/sparky.png", category = "people", sortOrder = 27, bgColor = "#FECACA"),
        AvatarCatalogItem(id = "fv-p-peanut", displayName = "Peanut", imageUrl = "https://forbiddentv.com/avatars/peanut.png", category = "people", sortOrder = 28, bgColor = "#BAE6FD"),
        AvatarCatalogItem(id = "fv-p-blaze", displayName = "Blaze", imageUrl = "https://forbiddentv.com/avatars/blaze.png", category = "people", sortOrder = 29, bgColor = "#DDD6FE")
    )

    /** The first avatar set (bundled): no longer offered, still shown for profiles that use one. */
    private val legacyAvatars = listOf(
        AvatarCatalogItem(id = "fv-anime-blaze", displayName = "Blaze", imageUrl = "file:///android_asset/avatars/anime-blaze.webp", category = "anime", sortOrder = 0, bgColor = "#3A2A5A"),
        AvatarCatalogItem(id = "fv-anime-kiko", displayName = "Kiko", imageUrl = "file:///android_asset/avatars/anime-kiko.webp", category = "anime", sortOrder = 1, bgColor = "#3A2A5A"),
        AvatarCatalogItem(id = "fv-anime-shade", displayName = "Shade", imageUrl = "file:///android_asset/avatars/anime-shade.webp", category = "anime", sortOrder = 2, bgColor = "#3A2A5A"),
        AvatarCatalogItem(id = "fv-anime-mecha", displayName = "Vex", imageUrl = "file:///android_asset/avatars/anime-mecha.webp", category = "anime", sortOrder = 3, bgColor = "#3A2A5A"),
        AvatarCatalogItem(id = "fv-anim-fox", displayName = "Rusty Fox", imageUrl = "file:///android_asset/avatars/anim-fox.webp", category = "animation", sortOrder = 4, bgColor = "#2A4A1A"),
        AvatarCatalogItem(id = "fv-anim-bear", displayName = "Bramble", imageUrl = "file:///android_asset/avatars/anim-bear.webp", category = "animation", sortOrder = 5, bgColor = "#2A4A1A"),
        AvatarCatalogItem(id = "fv-anim-cat", displayName = "Mochi", imageUrl = "file:///android_asset/avatars/anim-cat.webp", category = "animation", sortOrder = 6, bgColor = "#2A4A1A"),
        AvatarCatalogItem(id = "fv-anim-bot", displayName = "Bolt Bot", imageUrl = "file:///android_asset/avatars/anim-bot.webp", category = "animation", sortOrder = 7, bgColor = "#2A4A1A"),
        AvatarCatalogItem(id = "fv-movie-astronaut", displayName = "Nova", imageUrl = "file:///android_asset/avatars/movie-astronaut.webp", category = "movie", sortOrder = 8, bgColor = "#2A2A3A"),
        AvatarCatalogItem(id = "fv-movie-detective", displayName = "Marlowe", imageUrl = "file:///android_asset/avatars/movie-detective.webp", category = "movie", sortOrder = 9, bgColor = "#2A2A3A"),
        AvatarCatalogItem(id = "fv-movie-wizard", displayName = "Thorne", imageUrl = "file:///android_asset/avatars/movie-wizard.webp", category = "movie", sortOrder = 10, bgColor = "#2A2A3A"),
        AvatarCatalogItem(id = "fv-movie-pirate", displayName = "Captain Grim", imageUrl = "file:///android_asset/avatars/movie-pirate.webp", category = "movie", sortOrder = 11, bgColor = "#2A2A3A"),
        AvatarCatalogItem(id = "fv-movie-vamp", displayName = "Count Velour", imageUrl = "file:///android_asset/avatars/movie-vamp.webp", category = "movie", sortOrder = 12, bgColor = "#2A2A3A"),
        AvatarCatalogItem(id = "fv-tv-zombie", displayName = "Gus", imageUrl = "file:///android_asset/avatars/tv-zombie.webp", category = "tv", sortOrder = 13, bgColor = "#2A3A2A"),
        AvatarCatalogItem(id = "fv-tv-alien", displayName = "Zib", imageUrl = "file:///android_asset/avatars/tv-alien.webp", category = "tv", sortOrder = 14, bgColor = "#2A3A2A"),
        AvatarCatalogItem(id = "fv-tv-chef", displayName = "Chef Remy", imageUrl = "file:///android_asset/avatars/tv-chef.webp", category = "tv", sortOrder = 15, bgColor = "#2A3A2A"),
        AvatarCatalogItem(id = "fv-tv-rocker", displayName = "Riff", imageUrl = "file:///android_asset/avatars/tv-rocker.webp", category = "tv", sortOrder = 16, bgColor = "#2A3A2A"),
        AvatarCatalogItem(id = "fv-game-knight", displayName = "Sir Gravel", imageUrl = "file:///android_asset/avatars/game-knight.webp", category = "gaming", sortOrder = 17, bgColor = "#3A2A1A"),
        AvatarCatalogItem(id = "fv-game-gamer", displayName = "Pixel", imageUrl = "file:///android_asset/avatars/game-gamer.webp", category = "gaming", sortOrder = 18, bgColor = "#3A2A1A"),
        AvatarCatalogItem(id = "fv-game-slime", displayName = "Gloop", imageUrl = "file:///android_asset/avatars/game-slime.webp", category = "gaming", sortOrder = 19, bgColor = "#3A2A1A"),
        AvatarCatalogItem(id = "fv-game-ghost", displayName = "Boo-8", imageUrl = "file:///android_asset/avatars/game-ghost.webp", category = "gaming", sortOrder = 20, bgColor = "#3A2A1A"),
        AvatarCatalogItem(id = "fv-game-ninja", displayName = "Kage", imageUrl = "file:///android_asset/avatars/game-ninja.webp", category = "gaming", sortOrder = 21, bgColor = "#3A2A1A"),
        AvatarCatalogItem(id = "fv-game-crown", displayName = "Queen Byte", imageUrl = "file:///android_asset/avatars/game-crown.webp", category = "gaming", sortOrder = 22, bgColor = "#3A2A1A")
    )

    @Suppress("UNUSED_PARAMETER")
    suspend fun getAvatarCatalog(hasMemberAccess: Boolean = false): List<AvatarCatalogItem> = bundledAvatars

    @Suppress("unused")
    private suspend fun getServerAvatarCatalog(hasMemberAccess: Boolean = false): List<AvatarCatalogItem> {
        val hadStandardCache = cachedStandardCatalog != null
        val standardCatalog = getStandardAvatarCatalog()
        if (hadStandardCache) refreshStandardCatalogInBackground()
        if (!hasMemberAccess) return standardCatalog
        val hadMemberCache = cachedMemberCatalog != null
        val memberCatalog = getMemberAvatarCatalog()
        if (hadMemberCache) refreshMemberCatalogInBackground()
        return standardCatalog + memberCatalog
    }

    private suspend fun getStandardAvatarCatalog(): List<AvatarCatalogItem> {
        cachedStandardCatalog?.let { return it }
        return fetchStandardAvatarCatalog()
    }

    private suspend fun fetchStandardAvatarCatalog(): List<AvatarCatalogItem> {
        val response = postgrest.rpc("get_avatar_catalog")
        val remote = response.decodeList<SupabaseAvatarCatalogItem>()
        standardMetadata = remote
        standardCatalogLoaded = true
        val catalog = remote.map(::toStandardCatalogItem)
        cachedStandardCatalog = catalog
        lastStandardRefreshAtMs = SystemClock.elapsedRealtime()
        saveStoredCatalog()
        return catalog
    }

    private suspend fun getMemberAvatarCatalog(): List<AvatarCatalogItem> {
        cachedMemberCatalog?.let { return it }
        return fetchMemberAvatarCatalog()
    }

    private suspend fun fetchMemberAvatarCatalog(): List<AvatarCatalogItem> {
        val remote = try {
            postgrest.rpc("get_member_profile_avatar_catalog")
                .decodeList<SupabaseMemberAvatarCatalogItem>()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(MemberAvatarTag, "Unable to load supporter avatar catalog", error)
            return emptyList()
        }
        memberMetadata = remote
        memberCatalogLoaded = true
        lastMemberRefreshAtMs = SystemClock.elapsedRealtime()
        saveStoredCatalog()
        val downloadSemaphore = Semaphore(6)
        val catalog = coroutineScope {
            remote.map { item ->
                async {
                    downloadSemaphore.withPermit {
                        try {
                            toMemberCatalogItem(item, cacheMemberAvatar(item))
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            Log.w(MemberAvatarTag, "Unable to load supporter avatar ${item.id}", error)
                            toMemberCatalogFallbackItem(item)
                        }
                    }
                }
            }.awaitAll()
        }
        cachedMemberCatalog = catalog
        return catalog
    }

    suspend fun shareableImageUrl(profile: UserProfile): String? {
        val storageUrl = "${serverConfiguration.backendUrl.trimEnd('/')}/storage/v1/object/"
        profile.avatarUrl?.takeIf { it.isNotBlank() }?.let { url ->
            return url.takeIf { it.startsWith(storageUrl) }
        }
        val avatarId = profile.avatarId ?: return null
        val standard = standardMetadata.firstOrNull { it.id == avatarId }
        if (standard != null) {
            return avatarImageUrl(standard.storagePath).takeIf { it.startsWith(storageUrl) }
        }
        val avatar = memberMetadata.firstOrNull { it.id == avatarId } ?: return null
        val sanitizedPath = avatar.storagePath.trim().trimStart('/')
        return try {
            storage[MemberAvatarBucket].createSignedUrl(sanitizedPath, 1.days)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(MemberAvatarTag, "Unable to share supporter avatar ${avatar.id}", error)
            null
        }
    }

    fun getAvatarImageUrl(avatarId: String, catalog: List<AvatarCatalogItem>): String? {
        return catalog.find { it.id == avatarId }?.imageUrl
            ?: bundledAvatars.find { it.id == avatarId }?.imageUrl
            ?: cartoonAvatars.find { it.id == avatarId }?.imageUrl
            ?: legacyAvatars.find { it.id == avatarId }?.imageUrl
            ?: latestCachedMemberAvatar(avatarId)?.toFileUriString()
            ?: memberMetadata.firstOrNull { it.id == avatarId }?.let { toMemberCatalogFallbackItem(it).imageUrl }
    }

    fun invalidateCache() {
        standardRefreshJob?.cancel()
        standardRefreshJob = null
        memberRefreshJob?.cancel()
        memberRefreshJob = null
        cachedStandardCatalog = null
        cachedMemberCatalog = null
        standardMetadata = emptyList()
        memberMetadata = emptyList()
        standardCatalogLoaded = false
        memberCatalogLoaded = false
        lastStandardRefreshAtMs = 0L
        lastMemberRefreshAtMs = 0L
    }

    private fun refreshStandardCatalogInBackground() {
        if (standardRefreshJob?.isActive == true) return
        if (!isAvatarCatalogRefreshDue(lastStandardRefreshAtMs, SystemClock.elapsedRealtime())) return
        standardRefreshJob = scope.launch {
            try {
                fetchStandardAvatarCatalog()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(MemberAvatarTag, "Unable to refresh avatar catalog", error)
            }
        }
    }

    private fun refreshMemberCatalogInBackground() {
        if (memberRefreshJob?.isActive == true) return
        if (!isAvatarCatalogRefreshDue(lastMemberRefreshAtMs, SystemClock.elapsedRealtime())) return
        memberRefreshJob = scope.launch {
            try {
                fetchMemberAvatarCatalog()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(MemberAvatarTag, "Unable to refresh supporter avatar catalog", error)
            }
        }
    }

    private fun loadStoredCatalog(): StoredAvatarCatalogPayload? {
        val payload = memberCatalogStorage.loadAvatarCatalogPayload().orEmpty().trim()
        if (payload.isEmpty()) return null
        return runCatching {
            json.decodeFromString<StoredAvatarCatalogPayload>(payload)
        }.getOrNull()
    }

    private fun saveStoredCatalog() {
        memberCatalogStorage.saveAvatarCatalogPayload(
            json.encodeToString(
                StoredAvatarCatalogPayload(
                    standardItems = standardMetadata,
                    memberItems = memberMetadata,
                    standardLoaded = standardCatalogLoaded,
                    memberLoaded = memberCatalogLoaded
                )
            )
        )
    }

    private fun toStandardCatalogItem(item: SupabaseAvatarCatalogItem): AvatarCatalogItem =
        AvatarCatalogItem(
            id = item.id,
            displayName = item.displayName,
            imageUrl = avatarImageUrl(item.storagePath),
            category = item.category,
            sortOrder = item.sortOrder,
            bgColor = item.bgColor
        )

    private fun loadCachedMemberAvatar(item: SupabaseMemberAvatarCatalogItem): AvatarCatalogItem {
        val imageFile = memberAvatarFile(item).takeIf { it.isFile && it.length() > 0L }
        return if (imageFile != null) {
            toMemberCatalogItem(item, imageFile)
        } else {
            toMemberCatalogFallbackItem(item)
        }
    }

    private fun toMemberCatalogFallbackItem(item: SupabaseMemberAvatarCatalogItem): AvatarCatalogItem =
        AvatarCatalogItem(
            id = item.id,
            displayName = item.displayName,
            imageUrl = avatarImageUrl(item.storagePath.trim().trimStart('/')),
            category = item.category,
            sortOrder = item.sortOrder,
            bgColor = item.bgColor,
            memberOnly = true
        )

    private fun toMemberCatalogItem(item: SupabaseMemberAvatarCatalogItem, imageFile: File) =
        AvatarCatalogItem(
            id = item.id,
            displayName = item.displayName,
            imageUrl = imageFile.toFileUriString(),
            category = item.category,
            sortOrder = item.sortOrder,
            bgColor = item.bgColor,
            memberOnly = true
        )

    private fun avatarImageUrl(storagePath: String): String {
        if (storagePath.startsWith("http://") || storagePath.startsWith("https://")) return storagePath
        val baseUrl = serverConfiguration.avatarPublicBaseUrl.orEmpty().trimEnd('/')
        return if (baseUrl.isNotEmpty()) "$baseUrl/$storagePath" else storagePath
    }

    private suspend fun cacheMemberAvatar(item: SupabaseMemberAvatarCatalogItem): File = withContext(Dispatchers.IO) {
        val imageFile = memberAvatarFile(item)
        if (imageFile.isFile && imageFile.length() > 0L) return@withContext imageFile

        val sanitizedPath = item.storagePath.trim().trimStart('/')
        val directory = imageFile.parentFile ?: return@withContext imageFile
        directory.mkdirs()
        val imageBytes = storage[MemberAvatarBucket].downloadAuthenticated(sanitizedPath)
        val temporaryFile = directory.resolve(".${imageFile.name}.tmp")
        temporaryFile.writeBytes(imageBytes)
        if (!temporaryFile.renameTo(imageFile)) {
            temporaryFile.copyTo(imageFile, overwrite = true)
            temporaryFile.delete()
        }
        imageFile
    }

    private fun memberAvatarFile(item: SupabaseMemberAvatarCatalogItem): File {
        val extension = item.storagePath.substringAfterLast('.', "img")
        .takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) }
        ?: "img"
        return context.cacheDir.resolve("member_profile_avatars/${item.id}-v${item.assetVersion}.$extension")
    }

    private fun latestCachedMemberAvatar(avatarId: String): File? {
        val prefix = "$avatarId-v"
        return context.cacheDir.resolve("member_profile_avatars").listFiles()
            ?.filter { file -> file.isFile && file.length() > 0L && file.name.startsWith(prefix) }
            ?.maxByOrNull { file ->
                file.name.removePrefix(prefix).substringBefore('.').toIntOrNull() ?: Int.MIN_VALUE
            }
    }

    private fun File.toFileUriString(): String {
        val uri = toURI().toString()
        return if (uri.startsWith("file:/") && !uri.startsWith("file:///")) {
            uri.replaceFirst("file:/", "file:///")
        } else {
            uri
        }
    }
}
