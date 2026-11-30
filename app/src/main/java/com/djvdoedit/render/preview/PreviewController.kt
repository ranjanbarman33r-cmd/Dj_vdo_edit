package com.djvdoedit.render.preview

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import com.djvdoedit.domain.model.Clip
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Preview playback for the whole timeline: every clip is a clipped MediaItem in one ExoPlayer playlist.
 * Decoding happens on ExoPlayer's own playback thread, so the UI thread is never blocked.
 * The preview surface is capped at 720p; full quality is only rendered during export.
 */
class PreviewController(context: Context) {

    val player: ExoPlayer = ExoPlayer.Builder(context).build().apply {
        trackSelectionParameters = trackSelectionParameters.buildUpon()
            .setMaxVideoSize(PREVIEW_MAX_WIDTH, PREVIEW_MAX_HEIGHT)
            .build()
        repeatMode = Player.REPEAT_MODE_OFF
    }

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private var signature: List<List<Any>> = emptyList()
    private var clips: List<Clip> = emptyList()
    private var starts = LongArray(0)
    private var totalMs = 0L
    private var lastSeekMs = 0L

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) player.pause()
                syncPlaying()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = syncPlaying()
        })
    }

    private fun syncPlaying() {
        _isPlaying.value = player.playWhenReady &&
            player.playbackState != Player.STATE_ENDED &&
            player.playbackState != Player.STATE_IDLE
    }

    /** Rebuilds the playlist only when something that affects playback actually changed. */
    fun setClips(newClips: List<Clip>) {
        val newSignature = newClips.map { listOf(it.id, it.uri, it.trimStartMs, it.trimEndMs) }
        if (newSignature == signature) return
        val keepMs = timelinePositionMs()

        signature = newSignature
        clips = newClips
        starts = LongArray(newClips.size)
        var acc = 0L
        newClips.forEachIndexed { i, c ->
            starts[i] = acc
            acc += c.durationMs
        }
        totalMs = acc

        if (newClips.isEmpty()) {
            player.clearMediaItems()
            return
        }
        val items = newClips.map(::toMediaItem)
        val (index, offset) = locate(keepMs.coerceAtMost(totalMs))
        player.setMediaItems(items, index, offset)
        player.prepare()
    }

    private fun toMediaItem(clip: Clip): MediaItem {
        val end = if (clip.trimEndMs >= clip.sourceDurationMs) C.TIME_END_OF_SOURCE else clip.trimEndMs
        return MediaItem.Builder()
            .setUri(clip.uri)
            .setMediaId(clip.id)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clip.trimStartMs)
                    .setEndPositionMs(end)
                    .build(),
            )
            .build()
    }

    private fun locate(timelineMs: Long): Pair<Int, Long> {
        if (clips.isEmpty()) return 0 to 0L
        for (i in clips.indices) {
            val end = starts[i] + clips[i].durationMs
            if (timelineMs < end || i == clips.lastIndex) {
                return i to (timelineMs - starts[i]).coerceIn(0L, clips[i].durationMs)
            }
        }
        return 0 to 0L
    }

    fun timelinePositionMs(): Long {
        if (clips.isEmpty()) return 0L
        val index = player.currentMediaItemIndex.coerceIn(0, clips.lastIndex)
        return (starts[index] + player.currentPosition.coerceAtLeast(0L)).coerceAtMost(totalMs)
    }

    fun seekToTimeline(timelineMs: Long) {
        if (clips.isEmpty()) return
        lastSeekMs = timelineMs
        val (index, offset) = locate(timelineMs.coerceIn(0L, totalMs))
        player.seekTo(index, offset)
    }

    fun play() {
        if (clips.isEmpty()) return
        if (timelinePositionMs() >= totalMs - 50L) seekToTimeline(0L)
        player.play()
    }

    fun pause() = player.pause()

    /** While the finger is scrubbing, snap to keyframes for instant response. */
    fun beginScrub() {
        player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
    }

    /** When scrubbing ends, do one frame-accurate seek to the final position. */
    fun endScrub() {
        player.setSeekParameters(SeekParameters.EXACT)
        seekToTimeline(lastSeekMs)
    }

    fun release() {
        player.release()
    }

    private companion object {
        const val PREVIEW_MAX_WIDTH = 1280
        const val PREVIEW_MAX_HEIGHT = 720
    }
}
