package com.djvdoedit.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.djvdoedit.domain.model.Ease
import com.djvdoedit.domain.model.EffectInstance
import com.djvdoedit.domain.model.Keyframes
import com.djvdoedit.domain.model.Layer
import com.djvdoedit.render.effects.EffectCatalog
import com.djvdoedit.render.effects.EffectEval
import com.djvdoedit.render.effects.EffectSchemas
import com.djvdoedit.render.effects.ParamSpec
import com.djvdoedit.render.effects.ParamType
import com.djvdoedit.ui.theme.EditorPalette
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

private val Accent = Color(0xFF2F8BFF)
private val KeyGold = Color(0xFFFFD66B)
private val PanelBg = Color(0xFF26282B)
private val RowSelected = Color(0xFF223A57)

/** One adjustable value shown as a dial row. [prop] is its keyframe property (null = cannot be keyframed). */
private class DialSpec(
    val id: String,
    val prop: Int?,
    val label: String,
    val value: Float,
    val min: Float,
    val max: Float,
    val scale: Float = 1f,
    val unit: String = "",
    val integer: Boolean = false,
    val special: ((Float) -> String?)? = null,
    val base: ((EffectInstance, Float) -> EffectInstance)?,
)

/**
 * The "Customize" page of one applied effect. The left column holds keyframe and easing buttons for the
 * selected row; every row is a dial ruler (drag sideways) with an editable value box.
 */
@Composable
fun EffectControls(
    layer: Layer,
    instance: EffectInstance,
    onEditBegin: () -> Unit,
    onEdit: (change: (EffectInstance) -> EffectInstance) -> Unit,
    onEditEnd: () -> Unit,
    onRemove: () -> Unit,
    onDuplicate: () -> Unit,
    onBack: () -> Unit,
    playheadMs: () -> Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val def = EffectCatalog.find(instance.effectId)
    if (def == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("This effect is no longer available", color = EditorPalette.TickMajor, fontSize = 12.sp)
        }
        return
    }
    val specs = remember(def.kind) { EffectSchemas.forKind(def.kind) }

    // Keyframe times count from the start of the effect; the playhead is on the project timeline.
    val effectStartOnTimeline = layer.startMs + instance.startMs
    val effectMs = (playheadMs() - effectStartOnTimeline).coerceAtLeast(0L)
    val params = EffectEval.params(instance, def, instance.startMs + effectMs)
    val intensityNow = Keyframes.valueAt(instance.tracks[Keyframes.INTENSITY], effectMs, instance.intensity).coerceIn(0f, 1f)
    val speedNow = Keyframes.valueAt(instance.tracks[Keyframes.SPEED], effectMs, instance.speed)

    val intensityBase = { inst: EffectInstance, v: Float -> inst.copy(intensity = v) }
    val speedBase = { inst: EffectInstance, v: Float -> inst.copy(speed = v) }
    val paramBase = { slot: Int -> { inst: EffectInstance, v: Float ->
        val current = FloatArray(16) { k -> inst.params?.getOrNull(k) ?: def.params[k] }
        current[slot] = v
        inst.copy(params = current.toList())
    } }

    val dials = ArrayList<DialSpec>()
    dials += DialSpec("intensity", Keyframes.INTENSITY, "Intensity", intensityNow, 0f, 1f, 100f, "%", base = intensityBase)
    if (def.animated) dials += DialSpec("speed", Keyframes.SPEED, "Speed", speedNow, 0.1f, 4f, 1f, "×", base = speedBase)
    val layerDur = layer.durationMs.coerceAtLeast(1L).toFloat()
    dials += DialSpec("start", null, "Starts at", instance.startMs.toFloat(), 0f, layerDur, 0.001f, "s",
        base = { inst, v -> inst.copy(startMs = v.toLong()) })
    dials += DialSpec("end", null, "Ends at", instance.endMs.toFloat(), 0f, layerDur, 0.001f, "s",
        special = { if (it <= 0f) "Layer end" else null }, base = { inst, v -> inst.copy(endMs = v.toLong()) })

    var selected by remember(instance.id) { mutableStateOf<String>("intensity") }
    var openColour by remember(instance.id) { mutableStateOf<Int?>(null) }

    // A property without keyframes is constant; once it has any, edits set a key at the playhead.
    fun setProp(spec: DialSpec, value: Float) {
        val base = spec.base ?: return
        val prop = spec.prop
        onEdit { inst ->
            if (prop == null || inst.tracks[prop].isNullOrEmpty()) base(inst, value)
            else inst.copy(tracks = inst.tracks + (prop to Keyframes.upsert(inst.tracks[prop], effectMs, value)))
        }
    }

    fun paramDial(spec: ParamSpec, slot: Int, label: String = spec.label) = DialSpec(
        "p$slot", slot, label, params[slot], spec.min, spec.max, spec.displayScale, spec.unit,
        integer = spec.type == ParamType.INT, base = paramBase(slot),
    )
    val allDials = HashMap<String, DialSpec>()
    allDials.putAll(dials.associateBy { it.id })
    specs.forEach { spec ->
        when (spec.type) {
            ParamType.SLIDER, ParamType.ANGLE, ParamType.INT -> paramDial(spec, spec.slot).let { allDials[it.id] = it }
            ParamType.COLOR -> listOf("Red" to 0, "Green" to 1, "Blue" to 2).forEach { (name, off) ->
                val slot = spec.slot + off
                allDials["p$slot"] = DialSpec("p$slot", slot, name, params[slot], 0f, 1f, 255f, "", base = paramBase(slot))
            }
            else -> Unit
        }
    }

    fun dialRow(d: DialSpec): @Composable () -> Unit = {
        val keys = d.prop?.let { instance.tracks[it] }
        val on = Keyframes.keyAt(keys, effectMs)
        DialRow(
            spec = d,
            selected = selected == d.id,
            keyState = if (on != null) 2 else if (!keys.isNullOrEmpty()) 1 else 0,
            onSelect = { selected = d.id },
            onBegin = { selected = d.id; onEditBegin() },
            onChange = { setProp(d, it) },
            onEnd = onEditEnd,
        )
    }

    Row(modifier.background(PanelBg)) {
        // ----- left column: keyframe + easing for the selected row
        val selSpec = allDials[selected]
        val selKeys = selSpec?.prop?.let { instance.tracks[it] }
        val selOn = Keyframes.keyAt(selKeys, effectMs)
        Column(
            Modifier.width(54.dp).fillMaxHeight().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SideButton("‹", enabled = true, onClick = onBack)
            SideButton(
                if (selOn != null) "◆" else "◇",
                enabled = selSpec?.prop != null,
                tint = if (selOn != null) KeyGold else Color.White,
            ) {
                val s = selSpec ?: return@SideButton
                val prop = s.prop ?: return@SideButton
                val base = s.base ?: return@SideButton
                onEdit { inst ->
                    val ks = inst.tracks[prop]
                    val hit = Keyframes.keyAt(ks, effectMs)
                    if (hit != null) {
                        val rest = ks.orEmpty().filter { it !== hit }
                        if (rest.isEmpty()) base(inst.copy(tracks = inst.tracks - prop), hit.value)
                        else inst.copy(tracks = inst.tracks + (prop to rest))
                    } else inst.copy(tracks = inst.tracks + (prop to Keyframes.upsert(ks, effectMs, s.value)))
                }
            }
            SideButton("∿", enabled = selOn != null) {
                val prop = selSpec?.prop ?: return@SideButton
                val e = selOn?.ease ?: Ease.LINEAR
                val next = Ease.values()[(e.ordinal + 1) % Ease.values().size]
                onEdit { inst -> inst.tracks[prop]?.let { inst.copy(tracks = inst.tracks + (prop to Keyframes.setEase(it, effectMs, next))) } ?: inst }
            }
            Text(
                selOn?.ease?.label ?: "",
                color = Color(0xFF7FD6FF), fontSize = 9.sp, maxLines = 1,
            )
            if (!selKeys.isNullOrEmpty()) {
                val prev = Keyframes.previous(selKeys, effectMs)
                val next = Keyframes.next(selKeys, effectMs)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("◀", color = if (prev != null) Color.White else EditorPalette.Handle, fontSize = 13.sp,
                        modifier = Modifier.clickable(enabled = prev != null) { prev?.let { onSeek(effectStartOnTimeline + it) } }.padding(4.dp))
                    Text("▶", color = if (next != null) Color.White else EditorPalette.Handle, fontSize = 13.sp,
                        modifier = Modifier.clickable(enabled = next != null) { next?.let { onSeek(effectStartOnTimeline + it) } }.padding(4.dp))
                }
            }
        }

        // ----- right: header + rows
        Column(Modifier.weight(1f).fillMaxHeight().padding(end = 8.dp, top = 6.dp)) {
            Row(
                Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF303236)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = "Back", tint = Color.White)
                }
                Text(def.name, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1)
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = Color.White)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Reset all") }, onClick = {
                            menu = false
                            onEdit { it.copy(params = null, intensity = 1f, speed = 1f, startMs = 0L, endMs = 0L, tracks = emptyMap()) }
                        })
                        DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; onDuplicate() })
                    }
                }
                IconButton(onClick = onRemove, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.Delete, contentDescription = "Remove", tint = Color.White)
                }
            }

            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 6.dp)) {
                dials.forEach { dialRow(it)() }
                specs.forEach { spec ->
                    when (spec.type) {
                        ParamType.SLIDER, ParamType.ANGLE, ParamType.INT -> {
                            dialRow(allDials.getValue("p${spec.slot}"))()
                        }
                        ParamType.TOGGLE -> {
                            val on = (params[spec.slot] > 0.5f) != spec.inverted
                            Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(spec.label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Switch(checked = on, onCheckedChange = { checked ->
                                    val stored = if (checked != spec.inverted) 1f else 0f
                                    onEdit { paramBase(spec.slot)(it, stored) }
                                })
                            }
                        }
                        ParamType.CHOICE -> Column(Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
                            Text(spec.label, color = Color.White, fontSize = 13.sp)
                            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                spec.options.forEachIndexed { i, label ->
                                    val sel = params[spec.slot].roundToInt() == i
                                    Text(
                                        label,
                                        color = if (sel) Color.Black else Color.White,
                                        fontSize = 12.sp,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(if (sel) Color.White else EditorPalette.Pill)
                                            .clickable { onEdit { paramBase(spec.slot)(it, i.toFloat()) } }
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                        ParamType.COLOR -> {
                            val r = params[spec.slot].coerceIn(0f, 1f)
                            val g = params[spec.slot + 1].coerceIn(0f, 1f)
                            val b = params[spec.slot + 2].coerceIn(0f, 1f)
                            val open = openColour == spec.slot
                            Row(
                                Modifier.fillMaxWidth().height(48.dp).clickable { openColour = if (open) null else spec.slot }.padding(horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(spec.label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Box(Modifier.size(26.dp).clip(CircleShape).background(Color(r, g, b)).border(1.dp, EditorPalette.Handle, CircleShape))
                            }
                            if (open) {
                                Row(
                                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    EffectSchemas.swatches.forEach { (sr, sg, sb) ->
                                        Box(
                                            Modifier.size(28.dp).clip(CircleShape).background(Color(sr, sg, sb))
                                                .border(1.dp, EditorPalette.Handle, CircleShape)
                                                .clickable {
                                                    onEdit { inst ->
                                                        fun put(i: EffectInstance, slot: Int, v: Float): EffectInstance {
                                                            val keyed = i.tracks[slot]
                                                            return if (keyed.isNullOrEmpty()) paramBase(slot)(i, v)
                                                            else i.copy(tracks = i.tracks + (slot to Keyframes.upsert(keyed, effectMs, v)))
                                                        }
                                                        put(put(put(inst, spec.slot, sr), spec.slot + 1, sg), spec.slot + 2, sb)
                                                    }
                                                },
                                        )
                                    }
                                }
                                for (off in 0..2) dialRow(allDials.getValue("p${spec.slot + off}"))()
                            }
                        }
                    }
                }
                Box(Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun SideButton(text: String, enabled: Boolean, tint: Color = Color.White, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (enabled) Color(0xFF303236) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) tint else Color(0xFF55585C), fontSize = 20.sp)
    }
}

/** Label | dial ruler (drag sideways) | value box (tap to type). */
@Composable
private fun DialRow(
    spec: DialSpec,
    selected: Boolean,
    keyState: Int,
    onSelect: () -> Unit,
    onBegin: () -> Unit,
    onChange: (Float) -> Unit,
    onEnd: () -> Unit,
) {
    val density = LocalDensity.current
    val range = (spec.max - spec.min).coerceAtLeast(1e-6f)
    val rulerPx = with(density) { 520.dp.toPx() }
    val spacingPx = with(density) { 9.dp.toPx() }
    val currentValue by rememberUpdatedState(spec.value)
    val currentSpec by rememberUpdatedState(spec)
    val onChangeNow by rememberUpdatedState(onChange)
    var editing by remember { mutableStateOf(false) }

    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(92.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) RowSelected else Color.Transparent)
                .clickable(onClick = onSelect)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    spec.label,
                    color = if (selected) Accent else Color.White,
                    fontSize = 12.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (keyState != 0) Text(if (keyState == 2) " ◆" else " ◇", color = KeyGold, fontSize = 10.sp)
            }
        }
        Canvas(
            Modifier
                .weight(1f)
                .height(44.dp)
                .pointerInput(spec.id) {
                    var cur = 0f
                    detectHorizontalDragGestures(
                        onDragStart = {
                            cur = currentValue
                            onBegin()
                        },
                        onDragEnd = onEnd,
                        onDragCancel = onEnd,
                    ) { change, dx ->
                        change.consume()
                        val s = currentSpec
                        cur = (cur - dx / rulerPx * (s.max - s.min)).coerceIn(s.min, s.max)
                        onChangeNow(if (s.integer) cur.roundToInt().toFloat() else cur)
                    }
                },
        ) {
            val cx = size.width / 2f
            val offset = ((spec.value - spec.min) / range) * rulerPx
            val first = floor((offset - cx) / spacingPx).toInt()
            val last = floor((offset + cx) / spacingPx).toInt() + 1
            for (n in first..last) {
                val x = cx - offset + n * spacingPx
                if (x < 0f || x > size.width) continue
                val major = n % 5 == 0
                val fade = 1f - (abs(x - cx) / cx).coerceIn(0f, 1f) * 0.75f
                val h = if (major) size.height * 0.5f else size.height * 0.3f
                drawLine(
                    Color.White.copy(alpha = fade * (if (major) 0.95f else 0.55f)),
                    Offset(x, (size.height - h) / 2f), Offset(x, (size.height + h) / 2f), strokeWidth = if (major) 2.5f else 1.8f,
                )
            }
            drawLine(Accent, Offset(cx, size.height * 0.12f), Offset(cx, size.height * 0.88f), strokeWidth = 4f)
            drawCircle(Accent, radius = 5f, center = Offset(cx, size.height * 0.97f))
        }
        Box(Modifier.width(78.dp).padding(start = 6.dp), contentAlignment = Alignment.CenterEnd) {
            if (editing) {
                var text by remember { mutableStateOf(numberText(spec)) }
                fun commit() {
                    text.trim().toFloatOrNull()?.let { typed ->
                        val v = (typed / spec.scale).coerceIn(spec.min, spec.max)
                        onBegin()
                        onChangeNow(if (spec.integer) v.roundToInt().toFloat() else v)
                        onEnd()
                    }
                    editing = false
                }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                    cursorBrush = SolidColor(Color.White),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { commit() }),
                    modifier = Modifier.fillMaxWidth().background(Color(0xFF3A3D41), RoundedCornerShape(6.dp)).padding(6.dp),
                )
            } else {
                Text(
                    spec.special?.invoke(spec.value) ?: (numberText(spec) + spec.unit),
                    color = Color.White,
                    fontSize = 13.sp,
                    maxLines = 1,
                    modifier = Modifier.clickable { onSelect(); editing = true }.padding(vertical = 8.dp),
                )
            }
        }
    }
}

private fun numberText(spec: DialSpec): String {
    val v = spec.value * spec.scale
    return if (spec.integer || abs(v) >= 100f) v.roundToInt().toString() else "%.2f".format(v).trimEnd('0').trimEnd('.').ifEmpty { "0" }
}
