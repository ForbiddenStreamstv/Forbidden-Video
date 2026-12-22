package com.nuvio.tv.core.friends

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text

/**
 * Forbidden Video: number of friends' recommendations that arrived since the Friends page was
 * last opened on this device; shown as a bubble on the Friends button in the side dock.
 */
object FriendsBadge {
    private const val PREFS = "forbidden_friends"
    private const val KEY_LAST_SEEN = "recs_seen_at"
    // Each adult profile has its own friends, so its own "seen" time (main profile keeps the old key).
    private fun seenKey(context: Context): String =
        Friends.activeProfileId(context).let { if (it <= 1) KEY_LAST_SEEN else "${KEY_LAST_SEEN}_p$it" }

    var count by mutableIntStateOf(0)
        private set

    @Volatile private var latestAt = 0L

    suspend fun refresh(context: Context) {
        if (!Friends.isAvailable(context)) { count = 0; return }
        val recs = Friends.recommendations(context).getOrNull() ?: return
        val seenAt = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(seenKey(context), 0L)
        latestAt = recs.maxOfOrNull { it.at } ?: 0L
        count = recs.count { it.at > seenAt }
    }

    /** The Friends page was opened: everything there now counts as seen. */
    fun markSeen(context: Context) {
        val now = maxOf(System.currentTimeMillis(), latestAt)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(seenKey(context), now).apply()
        count = 0
    }
}

/** The little round bubble with the count, drawn over the dock icon. */
@Composable
fun FriendsBadgeBubble(modifier: Modifier = Modifier) {
    val n = FriendsBadge.count
    if (n <= 0) return
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
            .background(Color(0xFFFF3B30), CircleShape)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (n > 99) "99+" else n.toString(),
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}
