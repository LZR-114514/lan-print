package com.lanprint.manager.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

private const val SHAPE_SAMPLES = 96

private enum class ExpressiveMorphShape {
    SOFT_BURST,
    COOKIE_9,
    PENTAGON,
    PILL,
    SUNNY,
    COOKIE_4,
    OVAL,
}

private val MORPH_SEQUENCE = listOf(
    ExpressiveMorphShape.SOFT_BURST,
    ExpressiveMorphShape.COOKIE_9,
    ExpressiveMorphShape.PENTAGON,
    ExpressiveMorphShape.PILL,
    ExpressiveMorphShape.SUNNY,
    ExpressiveMorphShape.COOKIE_4,
    ExpressiveMorphShape.OVAL,
)

private val PRECOMPUTED_SHAPES: List<FloatArray> by lazy {
    MORPH_SEQUENCE.map { shape -> sampleShape(shape) }
}

private fun sampleShape(shape: ExpressiveMorphShape): FloatArray {
    val pts = FloatArray(SHAPE_SAMPLES * 2)
    for (i in 0 until SHAPE_SAMPLES) {
        val theta = (2.0 * PI * i) / SHAPE_SAMPLES
        val c = cos(theta)
        val s = sin(theta)
        var x = c
        var y = s
        when (shape) {
            ExpressiveMorphShape.SOFT_BURST -> {
                val r = 0.80 + 0.20 * cos(8.0 * theta)
                x = r * c
                y = r * s
            }
            ExpressiveMorphShape.COOKIE_9 -> {
                val r = 0.86 + 0.14 * cos(9.0 * theta)
                x = r * c
                y = r * s
            }
            ExpressiveMorphShape.PENTAGON -> {
                val n = 5.0
                val sector = 2.0 * PI / n
                val local = ((theta + PI / 2.0) % sector + sector) % sector - sector / 2.0
                val raw = cos(PI / n) / cos(local)
                val rounded = 0.72 * raw.coerceAtMost(1.0) + 0.28 * (0.88 + 0.08 * cos(n * theta))
                x = rounded * c
                y = rounded * s
            }
            ExpressiveMorphShape.PILL -> {
                val rx = 0.98
                val ry = 0.62
                val p = 4.0
                val denom = (abs(c / rx).pow(p) + abs(s / ry).pow(p)).pow(1.0 / p)
                val r = 1.0 / denom
                x = r * c
                y = r * s
            }
            ExpressiveMorphShape.SUNNY -> {
                val r = 0.82 + 0.16 * cos(12.0 * theta)
                x = r * c
                y = r * s
            }
            ExpressiveMorphShape.COOKIE_4 -> {
                val r = 0.78 + 0.22 * cos(4.0 * theta)
                x = r * c
                y = r * s
            }
            ExpressiveMorphShape.OVAL -> {
                x = 0.96 * c
                y = 0.72 * s
            }
        }
        pts[i * 2] = x.toFloat()
        pts[i * 2 + 1] = y.toFloat()
    }
    return pts
}

@Composable
fun ExpressiveLoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    var morphIdx by remember { mutableIntStateOf(0) }
    val morphProgress = remember { Animatable(0f) }

    val infinite = rememberInfiniteTransition(label = "expressive_rot")
    val continuousAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "expressive_angle",
    )

    LaunchedEffect(Unit) {
        while (true) {
            morphProgress.snapTo(0f)
            morphProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.62f,
                    stiffness = 260f,
                ),
            )
            delay(140L)
            morphIdx = (morphIdx + 1) % PRECOMPUTED_SHAPES.size
        }
    }

    val path = remember { Path() }
    val fromPts = PRECOMPUTED_SHAPES[morphIdx]
    val toPts = PRECOMPUTED_SHAPES[(morphIdx + 1) % PRECOMPUTED_SHAPES.size]
    val t = morphProgress.value.coerceIn(0f, 1.15f)
    val stepAngle = morphIdx * 45f + t * 45f

    Canvas(modifier = modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val radius = minOf(cx, cy) * 0.92f

        path.reset()
        for (i in 0 until SHAPE_SAMPLES) {
            val fx = fromPts[i * 2]
            val fy = fromPts[i * 2 + 1]
            val tx = toPts[i * 2]
            val ty = toPts[i * 2 + 1]
            val x = cx + (fx + (tx - fx) * t) * radius
            val y = cy + (fy + (ty - fy) * t) * radius
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()

        rotate(degrees = (continuousAngle + stepAngle) % 360f, pivot = Offset(cx, cy)) {
            drawPath(path = path, color = color)
        }
    }
}

@Composable
fun ContainedExpressiveLoadingIndicator(
    modifier: Modifier = Modifier,
    containerSize: Dp = 48.dp,
    indicatorSize: Dp = 32.dp,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    indicatorColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
) {
    Box(
        modifier = modifier
            .size(containerSize)
            .clip(CircleShape)
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        ExpressiveLoadingIndicator(
            size = indicatorSize,
            color = indicatorColor,
        )
    }
}

@Composable
fun WavyLinearProgressIndicator(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    val infinite = rememberInfiniteTransition(label = "wavy_phase")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wavy_shift",
    )
    val clamped = progress.coerceIn(0f, 1f)
    val wavePath = remember { Path() }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(14.dp),
    ) {
        val midY = size.height / 2f
        val strokePx = 4.dp.toPx()
        val amp = 3.2.dp.toPx()
        val wavelength = 24.dp.toPx()
        val activeEnd = size.width * clamped

        if (activeEnd < size.width) {
            val startX = (activeEnd + strokePx * 1.4f).coerceAtMost(size.width)
            if (startX < size.width) {
                drawLine(
                    color = trackColor,
                    start = Offset(startX, midY),
                    end = Offset(size.width, midY),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round,
                )
            }
        }

        if (activeEnd > 2f) {
            wavePath.reset()
            val step = 3f
            var x = 0f
            var first = true
            while (x <= activeEnd) {
                val y = midY + sin((x / wavelength) * (2.0 * PI) - phase).toFloat() * amp
                if (first) {
                    wavePath.moveTo(x, y)
                    first = false
                } else {
                    wavePath.lineTo(x, y)
                }
                x += step
            }
            val endY = midY + sin((activeEnd / wavelength) * (2.0 * PI) - phase).toFloat() * amp
            wavePath.lineTo(activeEnd, endY)
            drawPath(
                path = wavePath,
                color = color,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
        }
    }
}
