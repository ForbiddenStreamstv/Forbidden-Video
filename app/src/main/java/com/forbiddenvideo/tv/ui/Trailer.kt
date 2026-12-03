package com.forbiddenvideo.tv.ui

import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.PlayerConstants
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.YouTubePlayer
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.listeners.AbstractYouTubePlayerListener
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.options.IFramePlayerOptions
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.views.YouTubePlayerView

/**
 * Plays a YouTube trailer with YouTube's own web player (no controls, no related videos).
 * It never takes focus, so the remote keeps working the screen around it.
 * [onEnded] fires when the trailer finishes or can't be played (e.g. embedding disabled).
 */
@Composable
fun TrailerPlayer(
    youtubeId: String,
    muted: Boolean,
    modifier: Modifier = Modifier,
    onStarted: () -> Unit = {},
    onEnded: () -> Unit = {},
) {
    val context = LocalContext.current
    val started = rememberUpdatedState(onStarted)
    val ended = rememberUpdatedState(onEnded)

    val view = remember(youtubeId) {
        YouTubePlayerView(context).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            enableAutomaticInitialization = false
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            val options = IFramePlayerOptions.Builder()
                .controls(0)
                .rel(0)
                .ivLoadPolicy(3)
                .ccLoadPolicy(0)
                .build()
            initialize(object : AbstractYouTubePlayerListener() {
                override fun onReady(youTubePlayer: YouTubePlayer) {
                    if (muted) youTubePlayer.mute() else youTubePlayer.unMute()
                    youTubePlayer.loadVideo(youtubeId, 0f)
                }

                override fun onStateChange(youTubePlayer: YouTubePlayer, state: PlayerConstants.PlayerState) {
                    when (state) {
                        PlayerConstants.PlayerState.PLAYING -> started.value()
                        PlayerConstants.PlayerState.ENDED -> ended.value()
                        else -> Unit
                    }
                }

                override fun onError(youTubePlayer: YouTubePlayer, error: PlayerConstants.PlayerError) {
                    ended.value()
                }
            }, options)
        }
    }

    DisposableEffect(view) { onDispose { view.release() } }

    AndroidView(factory = { view }, modifier = modifier)
}
