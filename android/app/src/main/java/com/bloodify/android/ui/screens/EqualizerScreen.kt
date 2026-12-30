package com.bloodify.android.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bloodify.android.core.EQ_BAND_HZ
import com.bloodify.android.core.EQ_BAND_NAMES
import com.bloodify.android.core.EQ_PRESET_NAMES
import com.bloodify.android.ui.BloodifyUiState
import com.bloodify.android.ui.BloodifyViewModel
import com.bloodify.android.ui.theme.BloodifyColors
import com.bloodify.android.ui.theme.Geist
import com.bloodify.android.ui.theme.InstrumentSerif
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EqualizerScreen(
    state: BloodifyUiState,
    vm: BloodifyViewModel
) {
    val eq = state.eq
    var activeBand by remember { mutableIntStateOf(-1) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "Equalizer",
                    fontFamily = InstrumentSerif,
                    fontSize = 40.sp,
                    color = Color.White
                )
                Text(
                    text = if (!eq.enabled) "Off • Pure Blood 10-band RBJ + Limiter"
                    else if (eq.presetIndex in EQ_PRESET_NAMES.indices) EQ_PRESET_NAMES[eq.presetIndex]
                    else "Custom curve",
                    fontFamily = Geist,
                    fontSize = 13.5.sp,
                    color = BloodifyColors.Dim
                )
            }
            Switch(
                checked = eq.enabled,
                onCheckedChange = { vm.setEqEnabled(it) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = BloodifyColors.Blood,
                    uncheckedThumbColor = BloodifyColors.Dim,
                    uncheckedTrackColor = BloodifyColors.Raised
                )
            )
        }

        // Interactive Bloodify glowing crimson frequency-response curve (drag any band directly!)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(230.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(BloodifyColors.Raised)
                .border(1.dp, BloodifyColors.Border, RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp, vertical = 14.dp)
        ) {
            fun eqX(hz: Double, w: Float): Float = (ln(hz / 20.0) / ln(1000.0)).toFloat() * w
            fun eqY(db: Float, h: Float): Float = (0.5f - db.coerceIn(-13f, 13f) / 26f) * h

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(eq) {
                        detectTapGestures(
                            onDoubleTap = { offset ->
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val nearest = EQ_BAND_HZ.indices.minByOrNull { abs(eqX(EQ_BAND_HZ[it], w) - offset.x) } ?: return@detectTapGestures
                                vm.setEqBand(nearest, 0f)
                            },
                            onPress = { offset ->
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                val nearest = EQ_BAND_HZ.indices.minByOrNull { abs(eqX(EQ_BAND_HZ[it], w) - offset.x) } ?: return@detectTapGestures
                                val db = ((0.5f - offset.y / h) * 26f).coerceIn(-12f, 12f)
                                vm.setEqBand(nearest, db)
                            }
                        )
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                activeBand = EQ_BAND_HZ.indices.minByOrNull { abs(eqX(EQ_BAND_HZ[it], w) - offset.x) } ?: -1
                            },
                            onDragEnd = { activeBand = -1 },
                            onDragCancel = { activeBand = -1 },
                            onDrag = { change, _ ->
                                change.consume()
                                val b = activeBand
                                if (b in 0..9) {
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    val db = ((0.5f - change.position.y / h) * 26f).coerceIn(-12f, 12f)
                                    vm.setEqBand(b, db)
                                }
                            }
                        )
                    }
            ) {
                val w = size.width
                val h = size.height
                val midY = eqY(0f, h)

                // Horizontal dB grid lines (-12, -6, 0, +6, +12)
                for (db in listOf(-12f, -6f, 0f, 6f, 12f)) {
                    val y = eqY(db, h)
                    drawLine(
                        color = Color.White.copy(alpha = if (db == 0f) 0.16f else 0.05f),
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                // Exact Blood `Curve.response_db(hz)` logarithmic curve
                val samples = 64
                val linePath = Path()
                val fillPath = Path()
                for (i in 0..samples) {
                    val frac = i.toFloat() / samples.toFloat()
                    val hz = 20.0 * exp(frac.toDouble() * ln(1000.0))
                    val x = frac * w
                    val y = eqY(vm.eqCurveResponseDb(hz), h)
                    if (i == 0) {
                        linePath.moveTo(x, y)
                        fillPath.moveTo(x, midY)
                        fillPath.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                }
                fillPath.lineTo(w, midY)
                fillPath.close()

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            BloodifyColors.Blood.copy(alpha = if (eq.enabled) 0.42f else 0.12f),
                            BloodifyColors.Blood.copy(alpha = 0.03f)
                        )
                    )
                )
                drawPath(
                    path = linePath,
                    color = if (eq.enabled) BloodifyColors.Bright else BloodifyColors.Faint,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                )

                // 10 draggable control nodes
                for (i in 0 until 10) {
                    val x = eqX(EQ_BAND_HZ[i], w)
                    val y = eqY(eq.bands[i], h)
                    val isDragging = activeBand == i
                    if (isDragging) {
                        drawCircle(
                            color = BloodifyColors.Bright.copy(alpha = 0.35f),
                            radius = 16.dp.toPx(),
                            center = Offset(x, y)
                        )
                    }
                    drawCircle(
                        color = if (eq.enabled) Color.White else BloodifyColors.Faint,
                        radius = (if (isDragging) 8.dp else 6.5.dp).toPx(),
                        center = Offset(x, y)
                    )
                }
            }
        }

        // Band frequency labels + current dB readouts
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            for (i in 0 until 10) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = EQ_BAND_NAMES[i],
                        fontFamily = Geist,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        color = if (activeBand == i) BloodifyColors.Bright else BloodifyColors.Faint,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "%+.0f".format(eq.bands[i]),
                        fontFamily = Geist,
                        fontSize = 10.sp,
                        color = BloodifyColors.Dim
                    )
                }
            }
        }

        // Preamp slider
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(BloodifyColors.Raised)
                .border(1.dp, BloodifyColors.Border, RoundedCornerShape(14.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Preamp", fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = BloodifyColors.Text)
                Text("%+.1f dB".format(eq.preamp), fontFamily = Geist, fontSize = 13.sp, color = BloodifyColors.Dim)
            }
            Slider(
                value = eq.preamp,
                onValueChange = { vm.setEqPreamp(it) },
                valueRange = -12f..12f,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = BloodifyColors.Bright,
                    inactiveTrackColor = BloodifyColors.WhiteGlassStrong
                )
            )
        }

        // 12 Official Bloodify EQ Presets
        Text("Presets", fontFamily = Geist, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = BloodifyColors.Text)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            EQ_PRESET_NAMES.forEachIndexed { idx, name ->
                val selected = eq.enabled && eq.presetIndex == idx
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) BloodifyColors.Blood else BloodifyColors.WhiteGlass)
                        .clickable { vm.setEqPreset(idx) }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = name,
                        fontFamily = Geist,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = if (selected) Color.White else BloodifyColors.Text
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(140.dp))
    }
}
