package com.djvdoedit.render.preview

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.TextureView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import com.djvdoedit.domain.model.AudioClip
import com.djvdoedit.domain.model.Layer
import com.djvdoedit.render.cache.ChunkState
import com.djvdoedit.render.cache.RenderCache
import kotlin.math.abs

/**
 * Real-time preview of the whole layer stack.
 *
 * Every layer that is visible at the playhead gets its own ExoPlayer (decoding runs on ExoPlayer's
 * playback thread, never on the UI thread) rendering into a TextureView. The UI stacks those views
 * in layer order, so z-order changes are instant. A single virtual clock drives all players; they are
 * re-synchronised whenever the layers change (drag, trim, reorder) so the preview follows edits live.
 *
 * Players are pooled: only layers that are active now or start within [PREWARM_MS] own a player, capped
 * at [MAX_SLOTS], so memory and hardware-decoder usage stay bounded. Preview decoding is capped at 720p.
 *
 * Everything here must be called on the main thread.
 */
class LayerPreviewEngine(private val context: Context, private val cache: RenderCache? = null) {

    private class Slot(val layerId: String, val player: ExoPlayer) {
        var uri: String? = null
        var needsSeek = true
        var lastSeekAt = 0L

        /** The first frame of this player has been drawn (the live view is ready to take over). */
        var rendered = false
    }

    private class AudioSlot(val clipId: String, val player: ExoPlayer) {
        var uri: String? = null
        var needsSeek = true
        var lastSeekAt = 0L
    }

    // Background audio: one audio-only player per active (or about to start) audio clip.
    private val audioSlots = HashMap<String, AudioSlot>()
    private var audioClips: List<AudioClip> = emptyList()

    private val slots = LinkedHashMap<String, Slot>()
    private val views = HashMap<String, TextureView>()

    private var layers: List<Layer> = emptyList()
    private var totalMs = 0L
    private var seekParams = SeekParameters.EXACT

    // cached playback: one player plays consecutive pre-rendered chunks
    private var cachedPlayer: ExoPlayer? = null
    private var cachedView: TextureView? = null
    private var cachedFirst = 0
    private var cachedCount = 0
    private var lastChunk = -1

    /**
     * Playing, but the next part of the preview is not rendered yet. Playback waits (like an After Effects
     * RAM preview) instead of stuttering through live decoding, and resumes by itself when the chunk is green.
     */
    var waitingForRender by mutableStateOf(false)
        private set

    // live-mode buffering hold
    private var holding = false
    private var holdStart = 0L

    /** True while the preview comes from pre-rendered chunks (one surface) instead of live layer players. */
    /**
     * Whether the cached-chunk surface is on screen. Switching between the live surfaces and the cached one
     * is a hand-off: the old picture stays until the new source has drawn its first frame, so the preview
     * never goes black while content is swapped.
     */
    var cachedShown by mutableStateOf(false)
        private set

    private val handler = Handler(Looper.getMainLooper())
    private val handoffTimeout = Runnable {
        if (pendingToCached) finishToCached()
        if (pendingToLive) finishToLive()
    }
    private var pendingToCached = false
    private var pendingToLive = false

    /** An effects-only edit while paused: keep showing the old rendered picture until the new chunk is ready. */
    private var holdStale = false

    /** The chunk files changed: the cached playlist must be rebuilt before it is used again. */
    private var playlistStale = false

    var cachedMode by mutableStateOf(false)
        private set

    // virtual master clock
    private var baseMs = 0L
    private var baseRealtime = 0L

    /** Playhead position on the timeline. */
    var positionMs by mutableLongStateOf(0L)
        private set

    var isPlaying by mutableStateOf(false)
        private set

    /** Layer ids that currently own a player; the UI shows one video surface for each. */
    var slotIds by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Display aspect ratio (w/h) of each layer's video, known once its first frame size arrives. */
    val aspects = mutableStateMapOf<String, Float>()

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isPlaying) return
            tick()
            if (isPlaying) Choreographer.getInstance().postFrameCallback(this)
        }
    }

    // --------------------------------------------------------------------------------- public API

    fun setAudio(newAudio: List<AudioClip>) {
        audioClips = newAudio
        reconcileAudio(forceSeek = false)
    }

    fun setLayers(newLayers: List<Layer>) {
        val effectsOnly = !isPlaying && cachedMode &&
            layers.map { it.copy(effects = emptyList()) } == newLayers.map { it.copy(effects = emptyList()) }
        holdStale = effectsOnly
        layers = newLayers
        totalMs = newLayers.maxOfOrNull { it.endMs } ?: 0L
        if (positionMs > totalMs) positionMs = totalMs
        playlistStale = true // chunk files may have changed: rebuild the playlist on next use
        lastChunk = -1
        reconcile(forceSeek = true)
    }

    /** Re-evaluates what to show without seeking (e.g. when a chunk finished rendering while paused). */
    /** While true the clips play live (no cached chunks): the effect screen shows the real players. */
    var forceLive by mutableStateOf(false)
        private set

    fun setForceLive(value: Boolean) {
        if (forceLive == value) return
        forceLive = value
        lastChunk = -1
        reconcile(forceSeek = true)
    }

    /** True when the layer's player has a settled, drawn frame (safe to grab as a still). */
    fun layerReady(layerId: String): Boolean {
        val slot = slots[layerId] ?: return false
        return slot.rendered && slot.player.playbackState == Player.STATE_READY
    }

    /** The frame currently shown by the layer's live view, scaled so its longer side is [maxSide]. */
    fun captureLayerFrame(layerId: String, maxSide: Int): android.graphics.Bitmap? {
        val view = views[layerId] ?: return null
        val aspect = aspects[layerId] ?: return null
        if (!view.isAvailable || aspect <= 0f) return null
        val w = if (aspect >= 1f) maxSide else (maxSide * aspect).toInt()
        val h = if (aspect >= 1f) (maxSide / aspect).toInt() else maxSide
        return runCatching { view.getBitmap(w.coerceAtLeast(2) and 1.inv(), h.coerceAtLeast(2) and 1.inv()) }.getOrNull()
    }

    fun refresh() {
        if (!isPlaying) reconcile(forceSeek = false)
    }

    private var scrubbing = false

    fun seekTo(timelineMs: Long) {
        positionMs = timelineMs.coerceIn(0L, totalMs)
        if (isPlaying) rebaseClock()
        lastChunk = -1
        reconcile(forceSeek = true)
    }

    fun play() {
        if (totalMs <= 0L) return
        if (positionMs >= totalMs - 30L) positionMs = 0L
        isPlaying = true
        rebaseClock()
        lastChunk = -1
        reconcile(forceSeek = true)
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    fun pause() {
        if (!isPlaying && slots.values.none { it.player.playWhenReady } && cachedPlayer?.playWhenReady != true &&
            audioSlots.values.none { it.player.playWhenReady }
        ) return
        isPlaying = false
        waitingForRender = false
        holding = false
        holdStart = 0L
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        slots.values.forEach { it.player.playWhenReady = false }
        cachedPlayer?.playWhenReady = false
        audioSlots.values.forEach { it.player.playWhenReady = false }
    }

    /** While the finger is scrubbing, snap to keyframes for instant response. */
    fun beginScrub() {
        scrubbing = true
        pause()
        applySeekParameters(SeekParameters.CLOSEST_SYNC)
    }

    /** When scrubbing ends, do one frame-accurate seek to the final position. */
    fun endScrub() {
        scrubbing = false
        applySeekParameters(SeekParameters.EXACT)
        reconcile(forceSeek = true)
    }

    fun attachView(layerId: String, view: TextureView) {
        views[layerId] = view
        slots[layerId]?.player?.setVideoTextureView(view)
    }

    fun detachView(layerId: String, view: TextureView) {
        if (views[layerId] === view) views.remove(layerId)
        slots[layerId]?.player?.clearVideoTextureView(view)
    }

    fun attachCachedView(view: TextureView) {
        cachedView = view
        cachedPlayer?.setVideoTextureView(view)
    }

    fun detachCachedView(view: TextureView) {
        if (cachedView === view) cachedView = null
        cachedPlayer?.clearVideoTextureView(view)
    }

    fun release() {
        handler.removeCallbacks(handoffTimeout)
        pause()
        audioSlots.values.forEach { it.player.release() }
        audioSlots.clear()
        cachedPlayer?.release()
        cachedPlayer = null
        slots.values.forEach { it.player.release() }
        slots.clear()
        views.clear()
        slotIds = emptySet()
    }

    // ------------------------------------------------------------------------------------ internals

    private fun rebaseClock() {
        baseMs = positionMs
        baseRealtime = SystemClock.elapsedRealtime()
    }

    /**
     * Live mode: while any layer that should be on screen is still buffering (just seeked, or still
     * opening), the shared clock and the other players wait for it. Without this the clock runs ahead,
     * the drift check seeks again, that buffers again... and the video creeps forward in tiny jumps.
     */
    private fun holdForBuffering(): Boolean {
        val now = SystemClock.elapsedRealtime()
        val waiting = layers.any { layer ->
            layer.visible && layer.isActiveAt(positionMs) &&
                slots[layer.id]?.player?.let { it.playbackState != Player.STATE_READY } == true
        }
        if (!waiting) {
            holdStart = 0L
            if (holding) {
                holding = false
                rebaseClock()
                slots.values.forEach { it.player.playWhenReady = true }
            }
            return false
        }
        if (holdStart == 0L) holdStart = now
        // Never freeze forever on a player that fails to start.
        if (now - holdStart > MAX_HOLD_MS) return false
        if (!holding) {
            holding = true
            slots.values.forEach { it.player.playWhenReady = false }
            audioSlots.values.forEach { it.player.playWhenReady = false }
        }
        rebaseClock()
        return true
    }

    private fun canPlayFrom(idx: Int): Boolean {
        val cache = cache ?: return true
        val next = idx + 1
        if (next >= cache.chunkCount) return true
        return when (cache.state(next)) {
            ChunkState.READY, ChunkState.EMPTY, ChunkState.FAILED, ChunkState.LIVE -> true
            else -> false // keep one chunk of lead so rendering stays ahead of playback
        }
    }

    private fun readyToResume(pos: Long): Boolean {
        val cache = cache ?: return true
        if (pos >= totalMs) return true
        return when (cache.state(cache.chunkAt(pos))) {
            ChunkState.READY -> canPlayFrom(cache.chunkAt(pos))
            ChunkState.EMPTY, ChunkState.FAILED, ChunkState.LIVE -> true
            else -> false
        }
    }

    private fun startWaiting() {
        waitingForRender = true
        holding = false
        slots.values.forEach { it.player.playWhenReady = false }
        cachedPlayer?.playWhenReady = false
        audioSlots.values.forEach { it.player.playWhenReady = false }
        cache?.ensureRendering()
    }

    private fun tick() {
        if (waitingForRender) {
            cache?.ensureRendering()
            if (readyToResume(positionMs)) {
                waitingForRender = false
                rebaseClock()
                lastChunk = -1
                reconcile(forceSeek = true)
            }
            return
        }
        if (!cachedMode && holdForBuffering()) return
        val pos = if (cachedMode) cachedClockMs() else baseMs + (SystemClock.elapsedRealtime() - baseRealtime)
        if (pos >= totalMs) {
            positionMs = totalMs
            pause()
            reconcile(forceSeek = false)
            return
        }
        positionMs = pos
        if (cachedMode && cachedPlayer?.playbackState == Player.STATE_ENDED) rebaseClock()
        reconcile(forceSeek = false)
    }

    /** Timeline position according to the cached player (audio is the master clock there). */
    private fun cachedClockMs(): Long {
        val p = cachedPlayer ?: return positionMs
        val chunk = cachedFirst + p.currentMediaItemIndex
        val offset = p.currentPosition.coerceIn(0L, RenderCache.CHUNK_MS - 1)
        return if (p.playbackState == Player.STATE_ENDED) (cachedFirst + cachedCount) * RenderCache.CHUNK_MS
        else chunk * RenderCache.CHUNK_MS + offset
    }

    private fun applySeekParameters(params: SeekParameters) {
        seekParams = params
        slots.values.forEach { it.player.setSeekParameters(params) }
        cachedPlayer?.setSeekParameters(params)
    }

    /** Brings the pool of players in line with the layers and the playhead. */
    private fun reconcile(forceSeek: Boolean) {
        reconcileVideo(forceSeek)
        reconcileAudio(forceSeek)
    }

    /** Keeps the background-audio players on the playhead, with fades applied as a per-frame volume. */
    private fun reconcileAudio(forceSeek: Boolean) {
        val pos = positionMs
        val wantPlay = isPlaying && !waitingForRender && !holding
        val wanted = audioClips
            .filter { it.isActiveAt(pos) || (it.startMs > pos && it.startMs - pos <= PREWARM_MS) }
            .take(MAX_AUDIO)
        val wantedIds = wanted.map { it.id }.toHashSet()
        val iterator = audioSlots.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in wantedIds) {
                entry.value.player.release()
                iterator.remove()
            }
        }
        val now = SystemClock.elapsedRealtime()
        for (clip in wanted) {
            val slot = audioSlots.getOrPut(clip.id) { AudioSlot(clip.id, createAudioPlayer()) }
            val player = slot.player
            if (slot.uri != clip.uri) {
                slot.uri = clip.uri
                player.setMediaItem(MediaItem.fromUri(clip.uri))
                player.prepare()
                slot.needsSeek = true
            }
            if (clip.isActiveAt(pos)) {
                player.volume = clip.gainAt(pos).coerceIn(0f, 1f)
                val target = clip.sourcePositionAt(pos)
                val drift = abs(player.currentPosition - target)
                val threshold = if (isPlaying) PLAY_DRIFT_MS else IDLE_DRIFT_MS
                if (forceSeek || slot.needsSeek || (drift > threshold && now - slot.lastSeekAt > SEEK_COOLDOWN_MS)) {
                    player.seekTo(target)
                    slot.needsSeek = false
                    slot.lastSeekAt = now
                }
                if (player.playWhenReady != wantPlay) player.playWhenReady = wantPlay
            } else {
                if (player.playWhenReady) player.playWhenReady = false
                if (slot.needsSeek) {
                    player.seekTo(clip.trimStartMs)
                    slot.needsSeek = false
                }
            }
        }
    }

    private fun createAudioPlayer(): ExoPlayer = ExoPlayer.Builder(context).build().apply {
        // Sound only: a video file used as a sound source must not decode its picture.
        trackSelectionParameters = trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .build()
        playWhenReady = false
    }

    private fun reconcileVideo(forceSeek: Boolean) {
        val pos = positionMs
        var suppressLive = false
        if (cache != null && !forceLive) {
            cache.setPlayhead(pos)
            val idx = cache.chunkAt(pos)
            val state = if (pos >= totalMs) ChunkState.EMPTY else cache.state(idx)
            when (state) {
                ChunkState.READY -> {
                    // Entering cached mode mid-playback only happens on a chunk boundary, to avoid a hitch inside a chunk.
                    val mayEnter = !isPlaying || idx != lastChunk || waitingForRender
                    if (isPlaying && !cachedMode && !canPlayFrom(idx)) {
                        startWaiting()
                        return
                    }
                    if (cachedMode || mayEnter) {
                        waitingForRender = false
                        enterOrSyncCached(pos, idx, forceSeek)
                        lastChunk = idx
                        return
                    }
                }
                ChunkState.PENDING, ChunkState.RENDERING -> {
                    if (isPlaying) {
                        startWaiting()
                        return
                    }
                    // Effects edited while paused: the old rendered picture stays up (no black, no flash to the
                    // plain clip) until the re-rendered chunk replaces it.
                    if (cachedMode && holdStale) return
                }
                ChunkState.EMPTY -> suppressLive = true // nothing on screen here: no decoders needed
                ChunkState.FAILED, ChunkState.LIVE -> Unit // nothing to render (or it failed): decode the clip live
            }
            if (cachedMode) leaveCached()
            lastChunk = idx
        } else if (cachedMode) {
            leaveCached()
        }
        val visible = layers.filter { it.visible }
        val active = visible.filter { it.isActiveAt(pos) }.asReversed() // top layer first: it gets a player first
        val upcoming = visible.filter { it.startMs > pos && it.startMs - pos <= PREWARM_MS }.sortedBy { it.startMs }
        val wanted = if (suppressLive) emptyList() else (active + upcoming).take(MAX_SLOTS)
        val wantedIds = wanted.map { it.id }.toHashSet()

        var changed = false
        val iterator = slots.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in wantedIds) {
                entry.value.player.release()
                iterator.remove()
                changed = true
            }
        }
        for (layer in wanted) {
            val slot = slots[layer.id] ?: createSlot(layer).also { slots[layer.id] = it; changed = true }
            configure(slot, layer, pos, forceSeek)
        }
        if (changed) slotIds = slots.keys.toSet()
        checkLiveHandoff()
    }

    private fun enterOrSyncCached(pos: Long, idx: Int, forceSeek: Boolean) {
        val cache = cache ?: return
        if (!cachedMode) {
            // Live -> cached hand-off: the live surfaces stay on screen (paused) until the cached player has
            // drawn its first frame, then they are released.
            cachedMode = true
            pendingToLive = false
            slots.values.forEach { it.player.playWhenReady = false }
            if (!cachedShown) {
                pendingToCached = true
                scheduleHandoffTimeout()
            }
        }
        val player = cachedPlayer ?: createCachedPlayer().also { cachedPlayer = it }
        val offset = (pos - idx * RenderCache.CHUNK_MS).coerceIn(0L, RenderCache.CHUNK_MS - 1)
        val inRange = !playlistStale && cachedCount > 0 && idx >= cachedFirst && idx < cachedFirst + cachedCount
        var rebuilt = false
        if (!inRange) {
            val items = ArrayList<MediaItem>()
            var i = idx
            while (items.size < MAX_PLAYLIST) {
                val file = cache.fileFor(i) ?: break
                items += MediaItem.fromUri(Uri.fromFile(file))
                i++
            }
            if (items.isEmpty()) return
            player.setMediaItems(items, 0, offset)
            player.prepare()
            cachedFirst = idx
            cachedCount = items.size
            rebuilt = true
            playlistStale = false
            holdStale = false
        } else if (forceSeek) {
            player.seekTo(idx - cachedFirst, offset)
        }
        // Chunks that finished rendering while this playlist plays are appended on the fly.
        while (cachedCount < MAX_PLAYLIST) {
            val file = cache.fileFor(cachedFirst + cachedCount) ?: break
            player.addMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            cachedCount++
        }
        if (player.playWhenReady != isPlaying) player.playWhenReady = isPlaying
        // Nothing new will be drawn (same playlist, already on screen): complete the hand-off right away.
        if (pendingToCached && (!rebuilt && cachedShown)) finishToCached()
    }

    private fun leaveCached() {
        cachedPlayer?.playWhenReady = false
        cachedMode = false
        holdStale = false
        pendingToCached = false
        if (cachedShown) {
            // Cached -> live hand-off: the cached picture stays up until the live players show their frames.
            pendingToLive = true
            scheduleHandoffTimeout()
        } else {
            cachedPlayer?.clearMediaItems()
            cachedCount = 0
        }
        rebaseClock()
    }

    private fun scheduleHandoffTimeout() {
        handler.removeCallbacks(handoffTimeout)
        handler.postDelayed(handoffTimeout, HANDOFF_TIMEOUT_MS)
    }

    private fun finishToCached() {
        pendingToCached = false
        cachedShown = true
        slots.values.forEach { it.player.release() }
        slots.clear()
        slotIds = emptySet()
        if (!pendingToLive) handler.removeCallbacks(handoffTimeout)
    }

    private fun finishToLive() {
        pendingToLive = false
        cachedShown = false
        cachedPlayer?.clearMediaItems()
        cachedCount = 0
        if (!pendingToCached) handler.removeCallbacks(handoffTimeout)
    }

    private fun checkLiveHandoff() {
        if (!pendingToLive || cachedMode) return
        val needed = layers.filter { it.visible && it.isActiveAt(positionMs) }
        if (needed.all { slots[it.id]?.rendered == true }) finishToLive()
    }

    private fun createCachedPlayer(): ExoPlayer {
        val loadControl = DefaultLoadControl.Builder().setBufferDurationsMs(2000, 6000, 250, 500).build()
        return ExoPlayer.Builder(context).setLoadControl(loadControl).build().apply {
            setSeekParameters(seekParams)
            playWhenReady = false
            cachedView?.let { setVideoTextureView(it) }
            addListener(
                object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        if (pendingToCached) finishToCached()
                    }
                },
            )
        }
    }

    private fun createSlot(layer: Layer): Slot {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(1000, 3000, 250, 500)
            .build()
        val player = ExoPlayer.Builder(context).setLoadControl(loadControl).build().apply {
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setMaxVideoSize(PREVIEW_MAX_WIDTH, PREVIEW_MAX_HEIGHT)
                .build()
            setSeekParameters(seekParams)
            playWhenReady = false
            addListener(
                object : Player.Listener {
                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (videoSize.width > 0 && videoSize.height > 0) {
                            aspects[layer.id] = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                        }
                    }
                },
            )
        }
        views[layer.id]?.let { player.setVideoTextureView(it) }
        val slot = Slot(layer.id, player)
        player.addListener(
            object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    slot.rendered = true
                    checkLiveHandoff()
                }
            },
        )
        return slot
    }

    private fun configure(slot: Slot, layer: Layer, pos: Long, forceSeek: Boolean) {
        val player = slot.player
        val uri = layer.clip.uri
        if (slot.uri != uri) {
            slot.uri = uri
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            slot.needsSeek = true
        }
        val volume = if (layer.clip.muted) 0f else 1f
        if (player.volume != volume) player.volume = volume
        val speed = layer.clip.speed
        if (player.playbackParameters.speed != speed) player.setPlaybackSpeed(speed)

        val now = SystemClock.elapsedRealtime()
        if (layer.isActiveAt(pos)) {
            val target = layer.sourcePositionAt(pos)
            val drift = abs(player.currentPosition - target)
            val threshold = if (isPlaying) PLAY_DRIFT_MS else IDLE_DRIFT_MS
            val cooledDown = now - slot.lastSeekAt > SEEK_COOLDOWN_MS
            if (forceSeek || slot.needsSeek || (drift > threshold && cooledDown)) {
                player.seekTo(target)
                slot.needsSeek = false
                slot.lastSeekAt = now
            }
            if (!holding && player.playWhenReady != isPlaying) player.playWhenReady = isPlaying
        } else {
            // Warming up for a layer that starts soon: wait on its first frame, paused.
            if (player.playWhenReady) player.playWhenReady = false
            val target = layer.clip.trimStartMs
            if (slot.needsSeek || forceSeek) {
                player.seekTo(target)
                slot.needsSeek = false
                slot.lastSeekAt = now
            }
        }
    }

    private companion object {
        const val HANDOFF_TIMEOUT_MS = 1200L
        const val MAX_SLOTS = 5
        const val PREWARM_MS = 1500L
        const val PLAY_DRIFT_MS = 300L
        const val IDLE_DRIFT_MS = 60L
        const val SEEK_COOLDOWN_MS = 600L
        const val MAX_PLAYLIST = 40
        const val MAX_AUDIO = 3
        const val MAX_HOLD_MS = 3000L
        const val PREVIEW_MAX_WIDTH = 1280
        const val PREVIEW_MAX_HEIGHT = 720
    }
}
