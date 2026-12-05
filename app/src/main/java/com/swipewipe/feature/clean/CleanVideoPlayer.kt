package com.swipewipe.feature.clean

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem as PlayerMediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.ui.theme.MeasurementStyle
import com.swipewipe.core.ui.util.formatDuration
import kotlinx.coroutines.delay

@Stable
class CleanVideoPlayerState internal constructor(internal val player: ExoPlayer) {
    var isPlaying by mutableStateOf(false)
        internal set
    var playbackError by mutableStateOf<String?>(null)
        internal set
    var positionMs by mutableLongStateOf(0L)
        internal set
    var isMuted by mutableStateOf(true)
        internal set
    internal var userPlayRequest by mutableStateOf<Boolean?>(null)

    fun togglePlayPause() {
        if (playbackError != null) {
            retry()
            return
        }
        val play = !player.isPlaying
        userPlayRequest = play
        if (play) player.play() else player.pause()
    }

    fun toggleMuted() {
        isMuted = !isMuted
        player.volume = if (isMuted) 0f else 1f
    }

    fun retry() {
        playbackError = null
        player.seekTo(0L)
        player.prepare()
        userPlayRequest = true
        player.play()
    }
}

@Composable
fun rememberCleanVideoPlayerState(
    item: MediaItem,
    active: Boolean,
    autoplay: Boolean,
    muted: Boolean,
): CleanVideoPlayerState {
    val context = LocalContext.current
    val state = remember(item.key) {
        CleanVideoPlayerState(
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(PlayerMediaItem.fromUri(item.uri))
                prepare()
            },
        )
    }

    DisposableEffect(state) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                state.isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                state.positionMs = state.player.currentPosition.coerceAtLeast(0L)
            }

            override fun onPlayerError(error: PlaybackException) {
                state.isPlaying = false
                state.playbackError = error.message ?: "Android could not play this video"
            }
        }
        state.player.addListener(listener)
        onDispose {
            state.player.removeListener(listener)
            state.player.release()
        }
    }

    LaunchedEffect(state, active, autoplay) {
        if (!active) {
            state.player.pause()
        } else if (state.userPlayRequest == true || (state.userPlayRequest == null && autoplay)) {
            state.player.play()
        } else {
            state.player.pause()
        }
    }

    LaunchedEffect(state, muted) {
        state.isMuted = muted
        state.player.volume = if (muted) 0f else 1f
    }

    LaunchedEffect(state, state.isPlaying) {
        while (state.isPlaying) {
            state.positionMs = state.player.currentPosition.coerceAtLeast(0L)
            delay(250L)
        }
    }
    return state
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun CleanVideoPlayer(
    state: CleanVideoPlayerState,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            PlayerView(context).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setBackgroundColor(android.graphics.Color.BLACK)
                setKeepScreenOn(true)
                player = state.player
            }
        },
        update = { view -> view.player = state.player },
        onRelease = { view -> view.player = null },
    )
}

@Composable
fun CleanVideoControls(
    state: CleanVideoPlayerState,
    item: MediaItem,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.76f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        if (state.playbackError != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Video playback failed. The file is unchanged.",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = state::retry,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Text("Retry")
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = state::togglePlayPause,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause video" else "Play video",
                        tint = Color.White,
                    )
                }
                Text(
                    text = "${formatDuration(state.positionMs)} / ${formatDuration(item.durationMs ?: 0L)}",
                    color = Color.White,
                    style = MeasurementStyle,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
                )
                IconButton(
                    onClick = state::toggleMuted,
                    modifier = Modifier.size(48.dp),
                ) {
                    val audible = !state.isMuted
                    Icon(
                        imageVector = if (audible) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                        contentDescription = if (audible) "Mute video" else "Unmute video",
                        tint = Color.White,
                    )
                }
            }
        }
    }
}
