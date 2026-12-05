package com.djvdoedit.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.djvdoedit.domain.model.EffectInstance
import com.djvdoedit.domain.model.Layer
import com.djvdoedit.render.effects.EffectCatalog
import com.djvdoedit.render.effects.EffectSchemas
import com.djvdoedit.render.effects.ParamSpec
import com.djvdoedit.render.effects.ParamType
import com.djvdoedit.ui.theme.EditorPalette
import kotlin.math.roundToInt

/**
 * Every control of one applied effect: strength, speed, time range, and all the effect's own parameters
 * (amounts, sizes, angles, colours, modes). Drags are one undo step; taps change straight away.
 */
@Composable
fun EffectControls(
    layer: Layer,
    instance: EffectInstance,
    onEditBegin: () -> Unit,
    onEdit: (change: (EffectInstance) -> EffectInstance) -> Unit,
    onEditEnd: () -> Unit,
    onRemove: () -> Unit,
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
    val params = FloatArray(16) { k -> instance.params?.getOrNull(k) ?: def.params[k] }
    fun setParam(slot: Int, value: Float) = onEdit { inst ->
        val current = FloatArray(16) { k -> inst.params?.getOrNull(k) ?: def.params[k] }
        current[slot] = value
        inst.copy(params = current.toList())
    }

    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(def.name, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                onEdit { it.copy(params = null, intensity = 1f, speed = 1f, startMs = 0L, endMs = 0L) }
            }) { Text("Reset", fontSize = 12.sp) }
            TextButton(onClick = onRemove) { Text("Remove", fontSize = 12.sp, color = EditorPalette.Marker) }
        }

        SliderRow(
            "Intensity", instance.intensity, 0f, 1f, "${(instance.intensity * 100).roundToInt()}%",
            onEditBegin, { v -> onEdit { it.copy(intensity = v) } }, onEditEnd,
        )
        if (def.animated) {
            SliderRow(
                "Speed", instance.speed, 0.1f, 4f, "${"%.1f".format(instance.speed)}×",
                onEditBegin, { v -> onEdit { it.copy(speed = v) } }, onEditEnd,
            )
        }
        val durationMs = layer.durationMs.coerceAtLeast(1L).toFloat()
        SliderRow(
            "Starts at", instance.startMs.toFloat(), 0f, durationMs, "${"%.1f".format(instance.startMs / 1000f)}s",
            onEditBegin, { v -> onEdit { it.copy(startMs = v.toLong()) } }, onEditEnd,
        )
        SliderRow(
            "Ends at", instance.endMs.toFloat(), 0f, durationMs,
            if (instance.endMs <= 0L) "Layer end" else "${"%.1f".format(instance.endMs / 1000f)}s",
            onEditBegin, { v -> onEdit { it.copy(endMs = v.toLong()) } }, onEditEnd,
        )

        if (specs.isNotEmpty()) {
            Text("Effect settings", color = EditorPalette.TickMajor, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
        }
        specs.forEach { spec -> ParamControl(spec, params, onEditBegin, ::setParam, onEditEnd) }
        Box(Modifier.size(12.dp))
    }
}

@Composable
private fun ParamControl(
    spec: ParamSpec,
    params: FloatArray,
    onBegin: () -> Unit,
    onSet: (slot: Int, value: Float) -> Unit,
    onEnd: () -> Unit,
) {
    val value = params[spec.slot]
    when (spec.type) {
        ParamType.SLIDER, ParamType.ANGLE -> SliderRow(
            spec.label, value, spec.min, spec.max, format(value * spec.displayScale, spec.unit),
            onBegin, { onSet(spec.slot, it) }, onEnd,
        )
        ParamType.INT -> SliderRow(
            spec.label, value, spec.min, spec.max, value.roundToInt().toString(),
            onBegin, { onSet(spec.slot, it.roundToInt().toFloat()) }, onEnd,
            steps = (spec.max - spec.min).roundToInt().coerceIn(1, 400) - 1,
        )
        ParamType.TOGGLE -> Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(spec.label, color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Switch(checked = value > 0.5f, onCheckedChange = { onSet(spec.slot, if (it) 1f else 0f) })
        }
        ParamType.CHOICE -> Column(Modifier.padding(vertical = 4.dp)) {
            Text(spec.label, color = Color.White, fontSize = 12.sp)
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                spec.options.forEachIndexed { i, label ->
                    val selected = value.roundToInt() == i
                    Text(
                        label,
                        color = if (selected) Color.Black else Color.White,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) Color.White else EditorPalette.Pill)
                            .clickable { onSet(spec.slot, i.toFloat()) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
        ParamType.COLOR -> ColorControl(spec, params, onBegin, onSet, onEnd)
    }
}

@Composable
private fun ColorControl(
    spec: ParamSpec,
    params: FloatArray,
    onBegin: () -> Unit,
    onSet: (slot: Int, value: Float) -> Unit,
    onEnd: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val r = params[spec.slot].coerceIn(0f, 1f)
    val g = params[spec.slot + 1].coerceIn(0f, 1f)
    val b = params[spec.slot + 2].coerceIn(0f, 1f)
    Column(Modifier.padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Text(spec.label, color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color(r.coerceIn(0f, 1f), g, b))
                    .border(1.dp, EditorPalette.Handle, CircleShape),
            )
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EffectSchemas.swatches.forEach { (sr, sg, sb) ->
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color(sr, sg, sb))
                        .border(1.dp, EditorPalette.Handle, CircleShape)
                        .clickable {
                            onSet(spec.slot, sr)
                            onSet(spec.slot + 1, sg)
                            onSet(spec.slot + 2, sb)
                        },
                )
            }
            Text(
                if (open) "Hide RGB" else "RGB…",
                color = Color(0xFF7FD6FF),
                fontSize = 12.sp,
                modifier = Modifier.clickable { open = !open }.padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
        if (open) {
            SliderRow("Red", r, 0f, 1f, "${(r * 255).roundToInt()}", onBegin, { onSet(spec.slot, it) }, onEnd)
            SliderRow("Green", g, 0f, 1f, "${(g * 255).roundToInt()}", onBegin, { onSet(spec.slot + 1, it) }, onEnd)
            SliderRow("Blue", b, 0f, 1f, "${(b * 255).roundToInt()}", onBegin, { onSet(spec.slot + 2, it) }, onEnd)
        }
    }
}

/** A labelled slider. A drag calls [onBegin] once, [onChange] while moving and [onEnd] when released. */
@Composable
private fun SliderRow(
    label: String,
    value: Float,
    min: Float,
    max: Float,
    valueText: String,
    onBegin: () -> Unit,
    onChange: (Float) -> Unit,
    onEnd: () -> Unit,
    steps: Int = 0,
) {
    var dragging by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, fontSize = 12.sp, modifier = Modifier.width(104.dp), maxLines = 1)
        Slider(
            value = value.coerceIn(min, max),
            onValueChange = {
                if (!dragging) {
                    dragging = true
                    onBegin()
                }
                onChange(it)
            },
            onValueChangeFinished = {
                dragging = false
                onEnd()
            },
            valueRange = min..max,
            steps = steps,
            modifier = Modifier.weight(1f),
        )
        Text(valueText, color = EditorPalette.TickMajor, fontSize = 11.sp, modifier = Modifier.width(62.dp))
    }
}

private fun format(v: Float, unit: String): String {
    val text = if (kotlin.math.abs(v) >= 100f) v.roundToInt().toString() else "%.2f".format(v).trimEnd('0').trimEnd('.')
    return text + unit
}
