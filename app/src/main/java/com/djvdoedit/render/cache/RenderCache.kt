package com.djvdoedit.render.cache

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.effect.Presentation
import com.djvdoedit.domain.model.CanvasAspect
import com.djvdoedit.domain.model.Layer
import com.djvdoedit.domain.model.Timeline
import com.djvdoedit.render.effects.EffectCatalog
import com.djvdoedit.render.export.ExportCompositionBuilder
import com.djvdoedit.render.export.ExportSpec
import com.djvdoedit.render.export.OutputSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** How sharp the cached preview is. It never affects the exported video. */
enum class PreviewQuality(val label: String, val shortSide: Int) {
    AUTO("Auto", 0),
    LOW("Low · 360p", 360),
    MEDIUM("Medium · 540p", 540),
    HIGH("High · 720p", 720),
    FULL("Full · 1080p", 1080);

    companion object {
        fun fromName(name: String?): PreviewQuality = entries.firstOrNull { it.name == name } ?: AUTO
    }
}

/** Per-chunk state shown as the coloured line on the timeline. */
enum class ChunkState {
    EMPTY, PENDING, RENDERING, READY, FAILED,

    /** One untouched clip fills the chunk: nothing to render, the clip itself plays (already "green"). */
    LIVE,
}

/**
 * Pre-rendered preview cache.
 *
 * The timeline is cut into [CHUNK_MS] chunks. Each chunk is identified by a hash of everything that
 * affects its pixels (the layers touching it, their trims/speed/position/order, the canvas and the
 * quality). A chunk is rendered once, in the background, by Media3 Transformer (hardware codecs) at
 * preview resolution and stored as a small mp4. Playing a ready chunk needs a single player and no live
 * compositing, so it stays smooth whatever effects/speeds are used. Editing a layer only changes the
 * hashes of the chunks it touches; those turn grey and are rendered again.
 *
 * Everything here runs on the main thread (Transformer requires a Looper); the actual decoding and
 * encoding happen on codec threads.
 */
class RenderCache(private val context: Context, private val scope: CoroutineScope) {

    private val dir = File(context.cacheDir, "preview_cache").apply { mkdirs() }

    private var timeline = Timeline()
    private var canvas = CanvasAspect.LANDSCAPE_16_9
    private var quality = PreviewQuality.AUTO
    private var autoShortSide = 540

    /** Hash per chunk index; null = nothing visible in that chunk. */
    private var hashes: List<String?> = emptyList()

    /** True for chunks that need no render: a single clip without effects covers the whole chunk. */
    private var passthrough: List<Boolean> = emptyList()
    private val ready = HashSet<String>()
    private val failed = HashSet<String>()

    private var renderJob: Job? = null
    private var activeTransformer: Transformer? = null
    private var activeHash: String? = null
    private var paused = false
    private var editing = false

    /** Held from outside (the effect screen previews effects on a still frame, so nothing needs rendering). */
    private var held = false
    private var playheadChunk = 0
    private var renderRatioEma = 0.0
    private var renderedCount = 0

    /** Bumped whenever the ready/rendering state changes; UI reads it to redraw the line. */
    var version by mutableIntStateOf(0)
        private set

    /** Last render error (for diagnostics shown in the quality dialog). */
    var lastError by mutableStateOf<String?>(null)
        private set

    /** Chunk currently being rendered, or -1. */
    var renderingChunk by mutableIntStateOf(-1)
        private set

    /** Effective short side used for rendering (resolves Auto). */
    var effectiveShortSide by mutableIntStateOf(autoShortSide)
        private set

    var chunkCount by mutableIntStateOf(0)
        private set

    init {
        // Files from earlier sessions stay valid because their name is their content hash.
        dir.listFiles()?.forEach { f ->
            if (f.name.endsWith(".tmp")) f.delete() else if (f.name.endsWith(".mp4")) ready += f.name.removeSuffix(".mp4")
        }
    }

    // --------------------------------------------------------------------------------- public API

    fun update(newTimeline: Timeline, newCanvas: CanvasAspect, newQuality: PreviewQuality) {
        timeline = newTimeline
        canvas = newCanvas
        quality = newQuality
        // While a layer is being dragged the hashes change every frame; recompute once when it is dropped.
        if (!editing) recompute()
    }

    fun setHeld(value: Boolean) {
        if (held == value) return
        held = value
        if (value) cancelActive() else kick()
    }

    fun setPlayhead(ms: Long) {
        val idx = (ms / CHUNK_MS).toInt()
        if (idx == playheadChunk) return
        playheadChunk = idx
    }

    /** Stop rendering while the user is dragging (the hashes are changing every frame). */
    fun pauseRendering() {
        paused = true
        editing = true
        cancelActive()
        bump()
    }

    fun resumeRendering() {
        paused = false
        editing = false
        recompute()
    }

    /** Makes sure the background renderer is running (cheap if it already is). */
    fun ensureRendering() = kick()

    fun chunkAt(ms: Long): Int = (ms / CHUNK_MS).toInt().coerceAtLeast(0)

    fun state(index: Int): ChunkState {
        @Suppress("UNUSED_VARIABLE") val observe = version
        val hash = hashes.getOrNull(index) ?: return ChunkState.EMPTY
        if (passthrough.getOrNull(index) == true) return ChunkState.LIVE
        if (editing) return ChunkState.PENDING
        return when {
            hash in ready -> ChunkState.READY
            index == renderingChunk -> ChunkState.RENDERING
            hash in failed -> ChunkState.FAILED
            else -> ChunkState.PENDING
        }
    }

    fun isReady(index: Int): Boolean {
        if (editing) return false
        val hash = hashes.getOrNull(index) ?: return false
        return hash in ready
    }

    fun fileFor(index: Int): File? {
        val hash = hashes.getOrNull(index) ?: return null
        return if (hash in ready) File(dir, "$hash.mp4").takeIf { it.exists() } else null
    }

    fun clear() {
        cancelActive()
        dir.listFiles()?.forEach { it.delete() }
        ready.clear()
        failed.clear()
        bump()
        kick()
    }

    fun release() {
        renderJob?.cancel()
        cancelActive()
    }

    // ----------------------------------------------------------------------------------- hashing

    private fun shortSide(): Int = if (quality == PreviewQuality.AUTO) autoShortSide else quality.shortSide

    private fun recompute() {
        val side = shortSide()
        effectiveShortSide = side
        val visible = timeline.layers.filter { it.visible }
        val total = visible.maxOfOrNull { it.endMs } ?: 0L
        val count = if (total <= 0L) 0 else ((total + CHUNK_MS - 1) / CHUNK_MS).toInt()
        hashes = List(count) { i ->
            val w0 = i * CHUNK_MS
            val w1 = w0 + CHUNK_MS
            val touching = visible.filter { it.startMs < w1 && it.endMs > w0 }
            if (touching.isEmpty()) null else hashOf(touching, w0, w1, side)
        }
        passthrough = List(count) { i ->
            val w0 = i * CHUNK_MS
            val w1 = minOf(w0 + CHUNK_MS, total)
            val touching = visible.filter { it.startMs < w0 + CHUNK_MS && it.endMs > w0 }
            val only = touching.singleOrNull()
            only != null && only.effects.none { it.enabled } && only.startMs <= w0 && only.endMs >= w1
        }
        chunkCount = count
        // A render in flight for a hash nobody wants any more is wasted work.
        val wanted = hashes.filterIndexed { i, _ -> passthrough.getOrNull(i) != true }.filterNotNull().toHashSet()
        if (activeHash != null && activeHash !in wanted) cancelActive()
        trimDisk(wanted)
        bump()
        kick()
    }

    private fun hashOf(touching: List<Layer>, w0: Long, w1: Long, side: Int): String {
        val sb = StringBuilder()
        sb.append(canvas.id).append('|').append(side).append('|').append(w0).append('|').append(HASH_VERSION)
        for (layer in touching) { // already bottom -> top
            val c = layer.clip
            // Only the slice that falls inside the chunk matters, so moving a layer elsewhere
            // doesn't invalidate chunks it no longer touches.
            val a = maxOf(layer.startMs, w0)
            val b = minOf(layer.endMs, w1)
            sb.append('#').append(c.uri).append(',').append(c.speed).append(',').append(c.muted)
                .append(',').append(layer.sourcePositionAt(a))
                .append(',').append(layer.sourcePositionAt(b))
                .append(',').append(a - w0).append(',').append(b - w0)
            // Effects change the pixels. Animated ones also depend on the time into the layer.
            var animated = false
            for (e in layer.effects) {
                if (!e.enabled) continue
                val def = EffectCatalog.find(e.effectId) ?: continue
                sb.append('~').append(def.id).append(':').append((e.intensity * 100f).roundToInt())
                    .append('s').append((e.speed * 100f).roundToInt())
                    .append('r').append(e.startMs).append('-').append(e.endMs)
                e.params?.let { p -> sb.append('p').append(p.joinToString(",") { v -> (v * 1000f).roundToInt().toString() }) }
                // Time-dependent output: animated effects, and effects limited to a time range.
                if (def.animated || e.startMs > 0L || e.endMs > 0L) animated = true
                if (e.tracks.isNotEmpty()) {
                    animated = true
                    for ((prop, keys) in e.tracks.toSortedMap()) {
                        sb.append('k').append(prop).append('[')
                        keys.forEach { k -> sb.append(k.timeMs).append(':').append((k.value * 1000f).roundToInt()).append(k.ease.ordinal).append(';') }
                        sb.append(']')
                    }
                }
            }
            if (animated) sb.append('@').append(a - layer.startMs)
        }
        val digest = MessageDigest.getInstance("SHA-1").digest(sb.toString().toByteArray())
        return digest.take(10).joinToString("") { "%02x".format(it) }
    }

    // ----------------------------------------------------------------------------------- rendering

    private fun kick() {
        if (paused || held || timeline.layers.isEmpty()) return
        if (renderJob?.isActive == true) return
        renderJob = scope.launch {
            // Let a burst of edits settle first: no render is started (and thrown away) for every tap.
            delay(START_DELAY_MS)
            while (!paused && !held) {
                val index = nextChunk() ?: break
                renderChunk(index)
            }
        }
    }

    /** Nearest chunk at/after the playhead first (what the user is about to watch), then earlier ones. */
    private fun nextChunk(): Int? {
        val need = hashes.indices.filter { i ->
            val h = hashes[i]
            h != null && passthrough.getOrNull(i) != true && h !in ready && h !in failed
        }
        return need.firstOrNull { it >= playheadChunk } ?: need.firstOrNull()
    }

    private suspend fun renderChunk(index: Int) {
        val hash = hashes.getOrNull(index) ?: return
        val w0 = index * CHUNK_MS
        val w1 = w0 + CHUNK_MS
        val touching = timeline.layers.filter { it.visible && it.startMs < w1 && it.endMs > w0 }
        if (touching.isEmpty()) return

        val side = shortSide()
        val size = ExportSpec.sizeFor(canvas, side)
        val tmp = File(dir, "$hash.tmp")
        val out = File(dir, "$hash.mp4")
        tmp.delete()

        activeHash = hash
        renderingChunk = index
        bump()
        val startedAt = System.nanoTime()
        val ok = try {
            withTimeout(RENDER_TIMEOUT_MS) {
                var error = runTransformer(buildChunk(touching, w0, w1, size, withAudio = true), tmp, size)
                if (error != null) {
                    // Fallback: a video-only chunk (silent) is better than no cached chunk.
                    Log.w(TAG, "chunk $index failed with audio: $error")
                    tmp.delete()
                    val retry = runTransformer(buildChunk(touching, w0, w1, size, withAudio = false), tmp, size)
                    if (retry != null) error = "$error | video-only: $retry"
                    else error = null
                }
                lastError = error
                if (error != null) Log.w(TAG, "chunk $index failed: $error")
                error == null
            }
        } catch (e: CancellationException) {
            tmp.delete()
            if (activeHash == hash) { activeHash = null; renderingChunk = -1; bump() }
            // A timeout surfaces as TimeoutCancellationException; a real cancel must propagate.
            if (e is kotlinx.coroutines.TimeoutCancellationException) { failed += hash; false } else throw e
        } catch (e: Exception) {
            lastError = e.message ?: e.javaClass.simpleName
            false
        }
        activeTransformer = null
        activeHash = null
        renderingChunk = -1

        if (ok && tmp.exists() && tmp.length() > 0L && tmp.renameTo(out)) {
            ready += hash
            onRenderTime((System.nanoTime() - startedAt) / 1_000_000.0 / CHUNK_MS)
            trimDisk(hashes.filterNotNull().toHashSet())
        } else {
            tmp.delete()
            failed += hash
        }
        bump()
    }

    /** Auto quality: if rendering is far slower than real time, drop to a lighter resolution. */
    private fun onRenderTime(ratio: Double) {
        renderedCount++
        renderRatioEma = if (renderedCount == 1) ratio else renderRatioEma * 0.7 + ratio * 0.3
        if (quality == PreviewQuality.AUTO && renderedCount >= 2 && renderRatioEma > 1.0 && autoShortSide > 360) {
            autoShortSide = 360
            renderedCount = 0
            recompute()
        }
    }

    private fun buildChunk(touching: List<Layer>, w0: Long, w1: Long, size: OutputSize, withAudio: Boolean): Composition {
        val fit = Presentation.createForWidthAndHeight(size.width, size.height, Presentation.LAYOUT_SCALE_TO_FIT)
        val slices = touching.mapNotNull { slice(it, w0, w1) }
        require(slices.isNotEmpty()) { "Empty chunk" }
        // slice() re-bases layers to the chunk, so remember how far into its layer each slice starts.
        val offsets = touching.associate { it.id to (maxOf(it.startMs, w0) - it.startMs) }

        // The last chunk of the timeline is shorter than CHUNK_MS.
        val windowMs = minOf(CHUNK_MS, (timeline.layers.filter { it.visible }.maxOfOrNull { it.endMs } ?: w1) - w0)
        val single = slices.singleOrNull()
        val coversWindow = single != null && single.startMs <= 0L && single.durationMs >= windowMs - 30L
        val builder = if (coversWindow) {
            // Common case: one layer fills the chunk. Same reliable path as a normal export.
            Composition.Builder(
                EditedMediaItemSequence.Builder(listOf(ExportCompositionBuilder.clipItem(single!!, fit, !withAudio, offsets[single.id] ?: 0L, fitBeforeEffects = true))).build(),
            )
        } else {
            // Several layers or a gap: a full-length transparent base (output-sized, so the compositor canvas
            // is the right size) keeps the chunk exactly as long as the window, and every layer is delayed
            // by a transparent still so it lands at the right moment.
            val spacer = ExportCompositionBuilder.transparentSpacer(context, size)
            val sequences = ArrayList<EditedMediaItemSequence>()
            sequences += EditedMediaItemSequence.Builder(listOf(ExportCompositionBuilder.spacerItem(spacer, windowMs))).build()
            for (layer in slices) {
                val items = ArrayList<EditedMediaItem>()
                if (layer.startMs > 0L) items += ExportCompositionBuilder.spacerItem(spacer, layer.startMs)
                items += ExportCompositionBuilder.clipItem(layer, fit, !withAudio, offsets[layer.id] ?: 0L, fitBeforeEffects = true)
                sequences += EditedMediaItemSequence.Builder(items).build()
            }
            Composition.Builder(sequences).also { if (withAudio) it.experimentalSetForceAudioTrack(true) }
        }
        return builder.setEffects(Effects(emptyList<AudioProcessor>(), listOf(fit))).build()
    }

    /** The part of [layer] inside [w0, w1), re-based so the window starts at 0. */
    private fun slice(layer: Layer, w0: Long, w1: Long): Layer? {
        val a = maxOf(layer.startMs, w0)
        val b = minOf(layer.endMs, w1)
        if (b - a < MIN_SLICE_MS) return null
        val srcStart = layer.sourcePositionAt(a)
        val srcEnd = layer.sourcePositionAt(b)
        if (srcEnd <= srcStart) return null
        return layer.copy(
            clip = layer.clip.copy(trimStartMs = srcStart, trimEndMs = srcEnd),
            startMs = a - w0,
        )
    }

    /** Runs one render; returns null on success or an error description. */
    private suspend fun runTransformer(composition: Composition, out: File, size: OutputSize): String? =
        suspendCancellableCoroutine { cont ->
            val bitrate = (size.width * size.height * 30 * 0.2).roundToInt().coerceAtLeast(1_000_000)
            val encoder = DefaultEncoderFactory.Builder(context)
                .setRequestedVideoEncoderSettings(
                    VideoEncoderSettings.Builder()
                        .setBitrate(bitrate)
                        .setiFrameIntervalSeconds(0.5f) // frequent keyframes -> instant scrubbing in cached chunks
                        .build(),
                )
                .build()
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoder)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (cont.isActive) cont.resume(null)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (cont.isActive) cont.resume("${exportException.errorCodeName}: ${exportException.message}".take(300))
                    }
                })
                .build()
            activeTransformer = transformer
            cont.invokeOnCancellation { runCatching { transformer.cancel() } }
            try {
                transformer.start(composition, out.absolutePath)
            } catch (e: Exception) {
                if (cont.isActive) cont.resume("start failed: ${e.message}")
            }
        }

    private fun cancelActive() {
        renderJob?.cancel()
        renderJob = null
        runCatching { activeTransformer?.cancel() }
        activeTransformer = null
        if (activeHash != null || renderingChunk != -1) {
            activeHash = null
            renderingChunk = -1
            bump()
        }
    }

    // ---------------------------------------------------------------------------------------- disk

    private fun trimDisk(keep: Set<String>) {
        scope.launch(Dispatchers.IO) {
            val files = dir.listFiles { f -> f.name.endsWith(".mp4") } ?: return@launch
            var total = files.sumOf { it.length() }
            if (total <= MAX_CACHE_BYTES) return@launch
            val removed = ArrayList<String>()
            for (f in files.sortedBy { it.lastModified() }) {
                if (total <= MAX_CACHE_BYTES) break
                val name = f.name.removeSuffix(".mp4")
                if (name in keep) continue
                total -= f.length()
                if (f.delete()) removed += name
            }
            if (removed.isNotEmpty()) withContext(Dispatchers.Main) { ready.removeAll(removed.toSet()); bump() }
        }
    }

    private fun bump() {
        version++
    }

    companion object {
        const val CHUNK_MS = 2000L
        private const val TAG = "RenderCache"
        private const val HASH_VERSION = 4
        private const val MIN_SLICE_MS = 60L
        private const val START_DELAY_MS = 250L
        private const val RENDER_TIMEOUT_MS = 90_000L
        private const val MAX_CACHE_BYTES = 800L * 1024 * 1024

        fun fileUri(file: File): Uri = Uri.fromFile(file)
    }
}
