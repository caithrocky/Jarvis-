package com.example.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.assistant.QrMatrix
import com.example.assistant.QuantSimulationResult
import com.example.ui.theme.AlertCrimson
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SoftTurquoise
import com.example.ui.theme.SoftViolet
import com.example.ui.theme.WarningAmber
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun QrMatrixCanvas(
    matrix: QrMatrix,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(210.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(2.dp, ArcCyan.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val n = matrix.size.coerceAtLeast(1)
            val cell = minOf(size.width, size.height) / n.toFloat()
            for (y in 0 until n) {
                for (x in 0 until n) {
                    if (matrix.get(x, y)) {
                        drawRect(
                            color = Color(0xFF061022),
                            topLeft = Offset(x * cell, y * cell),
                            size = Size(cell + 0.5f, cell + 0.5f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun BinauralWaveformCanvas(
    samples: List<Float>,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "binaural_wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart),
        label = "phase"
    )
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(68.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x33071329))
    ) {
        val midY = size.height * 0.5f
        drawLine(ArcCyan.copy(alpha = 0.18f), Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1.dp.toPx())
        val path = Path()
        val steps = 48
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val x = t * size.width
            val sampleAmp = if (samples.isNotEmpty()) {
                samples[(t * (samples.size - 1)).toInt().coerceIn(0, samples.size - 1)]
            } else 0f
            val amp = if (isPlaying) {
                (sin(t * 14f + phase) * 0.35f + sampleAmp * 0.75f) * (size.height * 0.42f)
            } else {
                sin(t * 8f) * (size.height * 0.08f)
            }
            val y = midY + amp
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            brush = Brush.horizontalGradient(listOf(ArcCyan, SoftViolet, SoftTurquoise)),
            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

@Composable
fun AcousticSpectrumCanvas(
    bars: List<Float>,
    dbfs: Float,
    isRunning: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(74.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x38050E20))
    ) {
        val count = bars.size.coerceAtLeast(1)
        val gap = 4.dp.toPx()
        val barW = ((size.width - gap * (count + 1)) / count).coerceAtLeast(3f)
        bars.forEachIndexed { idx, level ->
            val h = (size.height * 0.85f) * (if (isRunning) level else 0.08f)
            val x = gap + idx * (barW + gap)
            val y = size.height - h - 4.dp.toPx()
            val barColor = when {
                !isRunning -> ArcCyan.copy(alpha = 0.25f)
                dbfs > -18f && idx > count * 0.7 -> AlertCrimson
                level > 0.65f -> WarningAmber
                else -> ElectricBlue
            }
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, y),
                size = Size(barW, h),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            )
        }
    }
}

@Composable
fun CompassHorizonDialCanvas(
    azimuthDeg: Int?,
    pitchDeg: Float,
    rollDeg: Float,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .size(116.dp)
            .clip(RoundedCornerShape(58.dp))
            .background(Color(0x4506142B))
    ) {
        val c = Offset(size.width * 0.5f, size.height * 0.5f)
        val r = minOf(size.width, size.height) * 0.44f
        drawCircle(ArcCyan.copy(alpha = 0.35f), radius = r, center = c, style = Stroke(2.dp.toPx()))
        drawCircle(SoftViolet.copy(alpha = 0.25f), radius = r * 0.6f, center = c, style = Stroke(1.dp.toPx()))

        // Crosshair tilt indicator
        val tiltX = (rollDeg.coerceIn(-45f, 45f) / 45f) * (r * 0.45f)
        val tiltY = (pitchDeg.coerceIn(-45f, 45f) / 45f) * (r * 0.45f)
        drawCircle(SoftTurquoise, radius = 5.dp.toPx(), center = Offset(c.x + tiltX, c.y + tiltY))

        // Compass needle pointing north relative to device heading
        val rad = Math.toRadians(((azimuthDeg ?: 0) - 90).toDouble())
        val tip = Offset(c.x + (cos(rad) * r * 0.82f).toFloat(), c.y + (sin(rad) * r * 0.82f).toFloat())
        drawLine(AlertCrimson, c, tip, strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(ElectricBlue, radius = 4.dp.toPx(), center = c)
    }
}

@Composable
fun MonteCarloEquityCanvas(
    sim: QuantSimulationResult,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(145.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x40050E20))
    ) {
        val allVals = sim.p90Curve + sim.p10Curve
        val minV = (allVals.minOrNull() ?: sim.startingEquity * 0.5).coerceAtLeast(1.0)
        val maxV = (allVals.maxOrNull() ?: sim.startingEquity * 2.0).coerceAtLeast(minV + 1.0)
        val steps = (sim.p50Curve.size - 1).coerceAtLeast(1)

        fun mapPoint(idx: Int, value: Double): Offset {
            val x = 10.dp.toPx() + (idx / steps.toFloat()) * (size.width - 20.dp.toPx())
            val normY = ((value - minV) / (maxV - minV)).toFloat().coerceIn(0f, 1f)
            val y = size.height - 10.dp.toPx() - normY * (size.height - 20.dp.toPx())
            return Offset(x, y)
        }

        fun drawCurve(curve: List<Double>, color: Color, strokeDp: Float) {
            if (curve.size < 2) return
            val path = Path()
            curve.forEachIndexed { idx, v ->
                val pt = mapPoint(idx, v)
                if (idx == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
            }
            drawPath(path, color = color, style = Stroke(width = strokeDp.dp.toPx(), cap = StrokeCap.Round))
        }

        // Baseline equity guide
        val startPt = mapPoint(0, sim.startingEquity)
        drawLine(
            color = Color.White.copy(alpha = 0.16f),
            start = Offset(0f, startPt.y),
            end = Offset(size.width, startPt.y),
            strokeWidth = 1.dp.toPx()
        )
        sim.sampleCurves.forEach { sample ->
            drawCurve(sample, SoftViolet.copy(alpha = 0.22f), 1.1f)
        }
        drawCurve(sim.p10Curve, AlertCrimson.copy(alpha = 0.85f), 2f)
        drawCurve(sim.p50Curve, ArcCyan, 2.8f)
        drawCurve(sim.p90Curve, ProfitEmerald, 2.2f)
    }
}
