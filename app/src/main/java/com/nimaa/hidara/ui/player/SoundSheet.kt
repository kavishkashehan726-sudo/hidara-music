package com.nimaa.hidara.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.Prefs
import com.nimaa.hidara.graph
import com.nimaa.hidara.player.FxPreset
import com.nimaa.hidara.player.FxProcessor
import com.nimaa.hidara.player.FxSettings
import com.nimaa.hidara.player.OrbitMotion
import com.nimaa.hidara.ui.components.IosSlider
import com.nimaa.hidara.ui.components.IosSwitch
import com.nimaa.hidara.ui.components.SheetGrabber
import com.nimaa.hidara.ui.theme.hidara
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Sound, over Now Playing: every control is here and heard as it moves, so the
 * song never has to stop for Settings. Presets on top, then three pages:
 * 8D (with a dial that shows where the sound is), Tune and the equalizer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoundSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = hidara.bg1,
        dragHandle = { SheetGrabber() },
    ) {
        // Always full height, so switching pages never makes the sheet jump
        Column(Modifier.fillMaxHeight().navigationBarsPadding().padding(bottom = 12.dp)) {
            SoundControls()
        }
    }
}

private const val PAGE_8D = 0
private const val PAGE_TUNE = 1
private const val PAGE_EQ = 2

/** The whole sound panel; also the Settings › Sound effects page. */
@Composable
fun SoundControls(scroll: Boolean = true) {
    val graph = LocalContext.current.graph
    val prefs by graph.settings.prefs.collectAsState()
    val fx = FxSettings.decode(prefs.fx)
    fun change(next: FxSettings) = graph.settings.update { copy(fx = next.encode(), fxPreset = "Custom", fxOn = true) }
    fun set(change: Prefs.() -> Prefs) = graph.settings.update(change)
    var page by rememberSaveable { mutableIntStateOf(if (fx.orbit > 0f || prefs.fxPreset == FxPreset.EightD.label) PAGE_8D else PAGE_TUNE) }

    Column(if (scroll) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
        // Title, what's on, and the one switch for all of it
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.fx_title), style = MaterialTheme.typography.titleLarge, color = hidara.fg0, fontWeight = FontWeight.SemiBold)
                Text(
                    if (prefs.fxOn) prefs.fxPreset else stringResource(R.string.fx_off),
                    style = MaterialTheme.typography.bodySmall,
                    color = hidara.fg2,
                )
            }
            Text(
                stringResource(R.string.fx_reset),
                style = MaterialTheme.typography.labelLarge,
                color = hidara.fg1,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { set { copy(fx = FxSettings.FLAT.encode(), fxPreset = FxPreset.Flat.label) } }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
            Spacer(Modifier.width(6.dp))
            IosSwitch(checked = prefs.fxOn, onCheckedChange = { on -> set { copy(fxOn = on) } })
        }
        Spacer(Modifier.height(14.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(FxPreset.entries) { preset ->
                val selected = prefs.fxOn && prefs.fxPreset == preset.label
                Pill(preset.label, selected) {
                    set { copy(fx = preset.settings.encode(), fxPreset = preset.label, fxOn = true) }
                    if (preset == FxPreset.EightD) page = PAGE_8D
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Tabs(page, listOf(stringResource(R.string.fx_tab_8d), stringResource(R.string.fx_tab_tune), stringResource(R.string.fx_tab_eq))) { page = it }
        Spacer(Modifier.height(6.dp))
        val body = Modifier.fillMaxWidth().let { if (scroll) it.verticalScroll(rememberScrollState()) else it }
        AnimatedContent(page, modifier = if (scroll) Modifier.weight(1f) else Modifier, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) }, label = "page") { shown ->
            Column(body.padding(horizontal = 20.dp).alpha(if (prefs.fxOn) 1f else 0.5f)) {
                when (shown) {
                    PAGE_8D -> EightD(fx, ::change)
                    PAGE_TUNE -> Tune(fx, prefs.widen, ::change) { w -> set { copy(widen = w) } }
                    else -> Equalizer(fx, ::change)
                }
            }
        }
    }
}

@Composable
private fun EightD(fx: FxSettings, change: (FxSettings) -> Unit) {
    OrbitDial(fx, Modifier.fillMaxWidth().height(208.dp).padding(vertical = 8.dp)) {
        // A tap on the dial switches 8D on or off
        change(fx.copy(orbit = if (fx.orbit > 0f) 0f else 1f))
    }
    Text(
        stringResource(R.string.fx_8d_headphones),
        style = MaterialTheme.typography.bodySmall,
        color = hidara.fg2,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
    Knob(stringResource(R.string.fx_8d), fx.orbit, 0f..1f, if (fx.orbit == 0f) stringResource(R.string.fx_off) else stringResource(R.string.fx_percent, (fx.orbit * 100).roundToInt())) {
        change(fx.copy(orbit = (it * 100).roundToInt() / 100f))
    }
    Knob(stringResource(R.string.fx_8d_speed), fx.orbitRpm, 2f..15f, turnLabel(fx.orbitRpm)) {
        change(fx.copy(orbitRpm = (it * 2).roundToInt() / 2f))
    }
    Spacer(Modifier.height(4.dp))
    Text(stringResource(R.string.fx_8d_path), style = MaterialTheme.typography.titleMedium, color = hidara.fg0)
    Spacer(Modifier.height(8.dp))
    Tabs(fx.orbitPath, listOf(stringResource(R.string.fx_8d_round), stringResource(R.string.fx_8d_pendulum)), inset = false) {
        change(fx.copy(orbitPath = it))
    }
    Spacer(Modifier.height(8.dp))
    Knob(stringResource(R.string.fx_8d_height), fx.orbitHeight, 0f..1f, if (fx.orbitHeight == 0f) stringResource(R.string.fx_8d_level) else stringResource(R.string.fx_percent, (fx.orbitHeight * 100).roundToInt())) {
        change(fx.copy(orbitHeight = (it * 100).roundToInt() / 100f))
    }
    Knob(stringResource(R.string.fx_8d_room), fx.orbitRoom, 0f..1f, if (fx.orbitRoom == 0f) stringResource(R.string.fx_8d_dry) else stringResource(R.string.fx_percent, (fx.orbitRoom * 100).roundToInt())) {
        change(fx.copy(orbitRoom = (it * 100).roundToInt() / 100f))
    }
    Toggle(stringResource(R.string.fx_8d_bass), stringResource(R.string.fx_8d_bass_hint), fx.orbitBass) { change(fx.copy(orbitBass = it)) }
    Toggle(stringResource(R.string.fx_8d_reverse), null, fx.orbitReverse) { change(fx.copy(orbitReverse = it)) }
}

/** "10 s a turn": the same words as the desktop. */
@Composable
private fun turnLabel(rpm: Float): String {
    val seconds = 60f / rpm
    val shown = if (seconds >= 10f) seconds.roundToInt().toString() else "%.1f".format(seconds).removeSuffix(".0")
    return stringResource(R.string.fx_8d_turn, shown)
}

/**
 * Where the song is, seen from above: the head in the middle, nose up, and a
 * light going round it. It follows the real sound, so it stops when the song does.
 * Higher sounds draw the light bigger, lower ones smaller.
 */
@Composable
private fun OrbitDial(fx: FxSettings, modifier: Modifier, onTap: () -> Unit) {
    var azimuth by remember { mutableFloatStateOf(OrbitMotion.azimuth) }
    var elevation by remember { mutableFloatStateOf(OrbitMotion.elevation) }
    val on = fx.orbit > 0f
    LaunchedEffect(on) {
        while (on) {
            withFrameNanos { }
            azimuth = OrbitMotion.azimuth
            elevation = OrbitMotion.elevation
        }
    }
    val tap by rememberUpdatedState(onTap)
    val haptics = LocalHapticFeedback.current
    val ring = hidara.bg3
    val head = hidara.bg2
    val face = hidara.fg2
    val light = hidara.accent
    val off = hidara.fg3
    val described = stringResource(R.string.fx_8d_dial)
    Canvas(
        modifier
            .semantics { contentDescription = described }
            .pointerInput(Unit) {
                detectTapGestures {
                    haptics.performHapticFeedback(HapticFeedbackType.ToggleOn)
                    tap()
                }
            },
    ) {
        val c = center
        val r = size.minDimension / 2 - 18.dp.toPx()
        // The path it takes
        if (fx.orbitPath == 1) {
            drawArc(ring, 180f, 180f, false, topLeft = Offset(c.x - r, c.y - r), size = androidx.compose.ui.geometry.Size(r * 2, r * 2), style = Stroke(2.dp.toPx()))
        } else {
            drawCircle(ring, r, c, style = Stroke(2.dp.toPx()))
        }
        // The listener: a head with a nose pointing ahead, and two ears
        val hr = r * 0.26f
        drawCircle(head, hr, c)
        val nose = Path().apply {
            moveTo(c.x - hr * 0.28f, c.y - hr * 0.92f)
            lineTo(c.x, c.y - hr * 1.28f)
            lineTo(c.x + hr * 0.28f, c.y - hr * 0.92f)
            close()
        }
        drawPath(nose, head)
        drawCircle(face, hr * 0.16f, Offset(c.x - hr, c.y))
        drawCircle(face, hr * 0.16f, Offset(c.x + hr, c.y))
        // The song
        val a = azimuth.toDouble()
        val p = Offset(c.x + (sin(a) * r).toFloat(), c.y - (cos(a) * r).toFloat())
        val lift = 1f + elevation / (PI.toFloat() / 4) * 0.45f
        val dot = 11.dp.toPx() * lift
        if (on) {
            drawCircle(light.copy(alpha = 0.18f), dot * 2.1f, p)
            drawCircle(light.copy(alpha = 0.35f), dot * 1.45f, p)
            drawCircle(light, dot, p)
        } else {
            drawCircle(off, 9.dp.toPx(), Offset(c.x, c.y - r))
        }
    }
}

@Composable
private fun Tune(fx: FxSettings, widen: Int, change: (FxSettings) -> Unit, setWiden: (Int) -> Unit) {
    Knob(stringResource(R.string.fx_rate), fx.rate, 0.5f..1.5f, stringResource(R.string.fx_rate_value, "%.2f".format(fx.rate))) {
        change(fx.copy(rate = (it * 100).roundToInt() / 100f))
    }
    Knob(stringResource(R.string.fx_speed), fx.speed, 0.5f..2f, stringResource(R.string.fx_speed_value, "%.2f".format(fx.speed))) {
        change(fx.copy(speed = (it * 20).roundToInt() / 20f))
    }
    Knob(
        stringResource(R.string.fx_pitch), fx.pitch, -12f..12f,
        stringResource(R.string.fx_pitch_value, (if (fx.pitch > 0) "+" else "") + fx.pitch.roundToInt()),
    ) { change(fx.copy(pitch = it.roundToInt().toFloat())) }
    Knob(stringResource(R.string.fx_reverb), fx.reverb, 0f..1f, stringResource(R.string.fx_percent, (fx.reverb * 100).roundToInt())) {
        change(fx.copy(reverb = (it * 100).roundToInt() / 100f))
    }
    Knob(stringResource(R.string.fx_bass), fx.bass, 0f..15f, stringResource(R.string.fx_bass_value, "%.1f".format(fx.bass))) {
        change(fx.copy(bass = (it * 2).roundToInt() / 2f))
    }
    Knob(stringResource(R.string.fx_drive), fx.drive, 0f..1f, stringResource(R.string.fx_percent, (fx.drive * 100).roundToInt())) {
        change(fx.copy(drive = (it * 100).roundToInt() / 100f))
    }
    Knob(stringResource(R.string.fx_widen), widen / 100f, 0f..1f, stringResource(R.string.fx_percent, widen)) {
        setWiden((it * 100).roundToInt())
    }
}

/** Ten faders standing up, like a real equalizer: drag one, double-tap it back to 0. */
@Composable
private fun Equalizer(fx: FxSettings, change: (FxSettings) -> Unit) {
    val latest by rememberUpdatedState(fx)
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth().height(236.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        FxProcessor.BANDS.forEachIndexed { band, hz ->
            val gain = fx.eq.getOrElse(band) { 0f }
            Fader(
                gain = gain,
                label = if (hz >= 1000) stringResource(R.string.eq_khz, "%.1f".format(hz / 1000f).removeSuffix(".0")) else stringResource(R.string.eq_hz, hz),
                modifier = Modifier.weight(1f).fillMaxHeight(),
            ) { v ->
                val now = latest
                change(now.copy(eq = now.eq.toMutableList().also { it[band] = v }))
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(
        stringResource(R.string.fx_eq_hint),
        style = MaterialTheme.typography.bodySmall,
        color = hidara.fg2,
        modifier = Modifier.fillMaxWidth(),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@Composable
private fun Fader(gain: Float, label: String, modifier: Modifier, onChange: (Float) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val set by rememberUpdatedState(onChange)
    val current by rememberUpdatedState(gain)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text((if (gain > 0) "+" else "") + gain.roundToInt(), style = MaterialTheme.typography.labelSmall, color = hidara.fg2)
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .weight(1f)
                .width(36.dp)
                .pointerInput(Unit) {
                    fun pick(y: Float) {
                        val f = 1f - (y / size.height).coerceIn(0f, 1f)
                        val v = (f * 24f - 12f).roundToInt().toFloat()
                        if (v != current) {
                            if (v == 0f) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            set(v)
                        }
                    }
                    detectVerticalDragGestures(onDragStart = { pick(it.y) }) { change, _ -> pick(change.position.y) }
                }
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { set(0f) }) },
            contentAlignment = Alignment.Center,
        ) {
            val track = hidara.bg3
            val fill = hidara.accent
            val knob = hidara.fg0
            Canvas(Modifier.fillMaxHeight().width(36.dp)) {
                val w = 4.dp.toPx()
                val x = size.width / 2
                val pad = 10.dp.toPx()
                val top = pad
                val bottom = size.height - pad
                val mid = (top + bottom) / 2
                drawRoundRect(track, Offset(x - w / 2, top), androidx.compose.ui.geometry.Size(w, bottom - top), androidx.compose.ui.geometry.CornerRadius(w / 2))
                val y = mid - (current / 12f) * (bottom - top) / 2
                drawRect(fill, Offset(x - w / 2, minOf(y, mid)), androidx.compose.ui.geometry.Size(w, kotlin.math.abs(y - mid)))
                drawLine(track, Offset(x - 8.dp.toPx(), mid), Offset(x + 8.dp.toPx(), mid), 1.dp.toPx())
                drawCircle(knob, 9.dp.toPx(), Offset(x, y))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = hidara.fg2)
    }
}

@Composable
private fun Knob(label: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: String, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.titleMedium, color = hidara.fg0, modifier = Modifier.weight(1f))
            Text(shown, style = MaterialTheme.typography.bodySmall, color = hidara.fg1)
        }
        IosSlider(value = value.coerceIn(range), onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun Toggle(label: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium, color = hidara.fg0)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = hidara.fg2)
        }
        IosSwitch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Pill(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) hidara.bg0 else hidara.fg1,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) hidara.fg0 else hidara.bg2)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** A segmented control: the chosen part lifts out of a grey track. */
@Composable
private fun Tabs(selected: Int, labels: List<String>, inset: Boolean = true, onSelect: (Int) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier
            .then(if (inset) Modifier.padding(horizontal = 20.dp) else Modifier)
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(hidara.bg2)
            .padding(3.dp),
    ) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (on) hidara.bg3 else hidara.bg2)
                    .clickable {
                        if (!on) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        onSelect(i)
                    }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) hidara.fg0 else hidara.fg1, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}
