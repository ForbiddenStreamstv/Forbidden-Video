package com.nuvio.tv.ui.components

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.repository.WatchProgressRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Forbidden Video: a watch-progress bar along the bottom of a poster, shown only for titles the
 * active profile has started and not finished (a movie, or the episode of a show watched last).
 * Titles with no progress get no bar.
 */
object PosterProgressStore {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ProgressEntryPoint {
        fun watchProgressRepository(): WatchProgressRepository
    }

    private val fractions = mutableStateMapOf<String, Float>()
    @Volatile private var started = false

    fun init(context: Context) {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
            val repo = EntryPointAccessors.fromApplication(context.applicationContext, ProgressEntryPoint::class.java)
                .watchProgressRepository()
            CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
                repo.allProgress.collect { list ->
                    val latest = HashMap<String, Float>()
                    list.groupBy { it.contentId }.forEach { (id, entries) ->
                        val last = entries.maxByOrNull { it.lastWatched } ?: return@forEach
                        if (last.isInProgress()) latest[id] = last.progressPercentage.coerceIn(0.02f, 1f)
                    }
                    (fractions.keys - latest.keys).forEach { fractions.remove(it) }
                    latest.forEach { (k, v) -> if (fractions[k] != v) fractions[k] = v }
                }
            }
        }
    }

    fun fraction(id: String): Float? = fractions[id]
}

@Composable
fun BoxScope.PosterProgressBar(item: MetaPreview) {
    PosterProgressStore.init(LocalContext.current)
    val fraction = PosterProgressStore.fraction(item.id)
        ?: item.imdbId?.let { PosterProgressStore.fraction(it) }
        ?: return
    Box(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .zIndex(1.9f)
            .fillMaxWidth()
            .padding(start = 10.dp, end = 10.dp, bottom = 6.dp)
            .height(4.dp)
            .background(Color.White.copy(alpha = 0.28f), RoundedCornerShape(2.dp))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction)
                .fillMaxHeight()
                .background(Color(0xFF8BFF4A), RoundedCornerShape(2.dp))
        )
    }
}
