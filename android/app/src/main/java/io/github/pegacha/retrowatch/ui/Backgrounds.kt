package io.github.pegacha.retrowatch.ui

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.pegacha.retrowatch.appearance.BackgroundStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** What "Random" shows: picked once each time the app starts. */
private val randomStyle by lazy {
    (BackgroundStyle.entries - BackgroundStyle.RANDOM - BackgroundStyle.NONE).random()
}

/** The app's backdrop: the theme background with a faint moving pattern on it. */
@Composable
fun AppBackground(style: BackgroundStyle, parallax: Boolean, content: @Composable () -> Unit) {
    val shown = if (style == BackgroundStyle.RANDOM) randomStyle else style
    var seconds by remember { mutableFloatStateOf(0f) }
    if (shown != BackgroundStyle.NONE) {
        LaunchedEffect(Unit) {
            // Wrapped every hour so the Float keeps its precision.
            while (true) withInfiniteAnimationFrameNanos { seconds = (it / 1_000_000 % 3_600_000) / 1000f }
        }
    }
    val tilt by rememberTilt(enabled = parallax && shown != BackgroundStyle.NONE)
    val colors = MaterialTheme.colorScheme

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .drawBehind {
                val shift = tilt * TILT_DISTANCE.toPx()
                translate(shift.x, shift.y) {
                    drawPattern(shown, seconds, colors.onSurface, colors.primary, colors.tertiary)
                }
            },
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.onBackground) {
            content()
        }
    }
}

private val TILT_DISTANCE = 60.dp

/**
 * How far the phone has tipped from where it was held a moment ago, in units of gravity.
 * It settles back to zero, so any way of holding the phone counts as level.
 */
@Composable
private fun rememberTilt(enabled: Boolean): State<Offset> {
    val context = LocalContext.current
    val tilt = remember { mutableStateOf(Offset.Zero) }

    LifecycleResumeEffect(enabled) {
        val sensors = context.getSystemService(SensorManager::class.java)
        val listener = object : SensorEventListener {
            private var recent: Offset? = null
            private var resting = Offset.Zero

            override fun onSensorChanged(event: SensorEvent) {
                val gravity = Offset(event.values[0], -event.values[1]) / SensorManager.GRAVITY_EARTH
                val previous = recent ?: gravity.also { resting = it }
                val smoothed = previous + (gravity - previous) * 0.15f
                recent = smoothed
                resting += (smoothed - resting) * 0.02f
                tilt.value = smoothed - resting
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (enabled) {
            sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                sensors.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI)
            }
        }
        onPauseOrDispose {
            sensors.unregisterListener(listener)
            tilt.value = Offset.Zero
        }
    }
    return tilt
}

private fun DrawScope.drawPattern(style: BackgroundStyle, time: Float, ink: Color, accent: Color, second: Color) {
    when (style) {
        BackgroundStyle.CIRCLES -> drawCircles(time, ink)
        BackgroundStyle.RINGS -> drawRings(time, ink)
        BackgroundStyle.MESH -> drawMesh(time, accent, second)
        BackgroundStyle.SPACE -> drawSpace(time, ink)
        BackgroundStyle.SHAPES -> drawShapes(time, ink)
        BackgroundStyle.SNOW -> drawSnow(time, ink)
        BackgroundStyle.GRID -> drawGrid(time, ink)
        BackgroundStyle.PARTICLES -> drawParticles(time, accent)
        BackgroundStyle.LAVA -> drawLava(time, accent, second)
        BackgroundStyle.MATRIX -> drawMatrix(time, accent)
        BackgroundStyle.FIREWORKS -> drawFireworks(time, accent, second)
        BackgroundStyle.RANDOM, BackgroundStyle.NONE -> Unit
    }
}

/** A repeatable "random" number from 0 to 1 for item [index]; [salt] picks which property. */
private fun noise(index: Int, salt: Int): Float {
    val value = sin(index * 12.9898f + salt * 78.233f) * 43758.547f
    return value - floor(value)
}

/** Goes from 0 to 1 and back, taking [period] seconds each way. */
private fun pingPong(time: Float, period: Float): Float {
    val phase = (time / period) % 2f
    return if (phase < 1f) phase else 2f - phase
}

/** [value] brought into 0 until [size], so things leaving one edge come back at the other. */
private fun wrap(value: Float, size: Float): Float = ((value % size) + size) % size

/** A large shape of the circle-based patterns, in fractions of the screen. */
private class Blob(val x: Float, val y: Float, val radius: Float, val driftX: Float, val driftY: Float)

private val Blobs = listOf(
    Blob(x = 0.1f, y = 0.12f, radius = 0.45f, driftX = 0.08f, driftY = 0.04f),
    Blob(x = 0.85f, y = 0.35f, radius = 0.38f, driftX = -0.06f, driftY = 0.05f),
    Blob(x = 0.2f, y = 0.72f, radius = 0.3f, driftX = 0.05f, driftY = -0.06f),
    Blob(x = 0.8f, y = 0.85f, radius = 0.5f, driftX = -0.04f, driftY = -0.03f),
)

private fun DrawScope.center(blob: Blob, time: Float): Offset {
    val drift = pingPong(time, 40f)
    return Offset(size.width * (blob.x + blob.driftX * drift), size.height * (blob.y + blob.driftY * drift))
}

private fun DrawScope.drawCircles(time: Float, ink: Color) = Blobs.forEach { blob ->
    drawCircle(ink.copy(alpha = 0.035f), radius = size.minDimension * blob.radius, center = center(blob, time))
}

private fun DrawScope.drawRings(time: Float, ink: Color) = Blobs.forEach { blob ->
    for (scale in listOf(1f, 0.7f, 0.4f)) {
        drawCircle(
            color = ink.copy(alpha = 0.07f),
            radius = size.minDimension * blob.radius * scale,
            center = center(blob, time),
            style = Stroke(2.dp.toPx()),
        )
    }
}

private fun DrawScope.glow(color: Color, center: Offset, radius: Float) =
    drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), center, radius), radius, center)

private fun DrawScope.drawMesh(time: Float, accent: Color, second: Color) = Blobs.forEachIndexed { index, blob ->
    val color = if (index % 2 == 0) accent else second
    glow(color.copy(alpha = 0.18f), center(blob, time * 2), size.minDimension * blob.radius * 2)
}

private fun DrawScope.drawSpace(time: Float, ink: Color) {
    for (i in 0 until 120) {
        val y = wrap(noise(i, 2) * size.height + time * (2f + noise(i, 3) * 6f).dp.toPx(), size.height)
        drawCircle(
            color = ink.copy(alpha = 0.1f + 0.4f * pingPong(time + noise(i, 5) * 10f, 2f)),
            radius = (0.6f + noise(i, 4) * 1.3f).dp.toPx(),
            center = Offset(noise(i, 1) * size.width, y),
        )
    }
}

private fun DrawScope.drawShapes(time: Float, ink: Color) {
    for (i in 0 until 14) {
        val side = (16f + noise(i, 4) * 32f).dp.toPx()
        val speed = (6f + noise(i, 3) * 14f).dp.toPx()
        val position = Offset(
            noise(i, 1) * size.width,
            wrap(noise(i, 2) * size.height - time * speed, size.height + side) - side / 2,
        )
        rotate(degrees = time * (noise(i, 5) - 0.5f) * 60f, pivot = position) {
            val color = ink.copy(alpha = 0.1f)
            val stroke = Stroke(2.dp.toPx())
            val corner = position - Offset(side / 2, side / 2)
            if (i % 2 == 0) {
                drawRect(color, topLeft = corner, size = Size(side, side), style = stroke)
            } else {
                val triangle = Path().apply {
                    moveTo(position.x, corner.y)
                    lineTo(corner.x + side, corner.y + side)
                    lineTo(corner.x, corner.y + side)
                    close()
                }
                drawPath(triangle, color, style = stroke)
            }
        }
    }
}

private fun DrawScope.drawSnow(time: Float, ink: Color) {
    for (i in 0 until 90) {
        val fall = (18f + noise(i, 3) * 40f).dp.toPx()
        val sway = sin(time + noise(i, 5) * 6f) * 12.dp.toPx()
        drawCircle(
            color = ink.copy(alpha = 0.28f),
            radius = (1.2f + noise(i, 4) * 2.2f).dp.toPx(),
            center = Offset(noise(i, 1) * size.width + sway, wrap(noise(i, 2) * size.height + time * fall, size.height)),
        )
    }
}

private fun DrawScope.drawGrid(time: Float, ink: Color) {
    val spacing = 48.dp.toPx()
    val offset = (time * 8.dp.toPx()) % spacing
    val color = ink.copy(alpha = 0.07f)
    var x = offset - spacing * 2
    while (x < size.width + spacing * 2) {
        drawLine(color, Offset(x, -spacing), Offset(x, size.height + spacing), strokeWidth = 1.dp.toPx())
        x += spacing
    }
    var y = offset - spacing * 2
    while (y < size.height + spacing * 2) {
        drawLine(color, Offset(-spacing, y), Offset(size.width + spacing, y), strokeWidth = 1.dp.toPx())
        y += spacing
    }
}

private fun DrawScope.drawParticles(time: Float, accent: Color) {
    val points = List(36) { i ->
        val velocity = Offset(noise(i, 3) - 0.5f, noise(i, 4) - 0.5f) * 30.dp.toPx()
        Offset(
            wrap(noise(i, 1) * size.width + time * velocity.x, size.width),
            wrap(noise(i, 2) * size.height + time * velocity.y, size.height),
        )
    }
    val reach = 110.dp.toPx()
    for (i in points.indices) {
        drawCircle(accent.copy(alpha = 0.35f), radius = 2.5.dp.toPx(), center = points[i])
        for (j in i + 1 until points.size) {
            val distance = (points[i] - points[j]).getDistance()
            if (distance < reach) {
                drawLine(accent.copy(alpha = 0.2f * (1 - distance / reach)), points[i], points[j], strokeWidth = 1.dp.toPx())
            }
        }
    }
}

private fun DrawScope.drawLava(time: Float, accent: Color, second: Color) {
    for (i in 0 until 6) {
        val height = pingPong(time + noise(i, 2) * 40f, 16f + noise(i, 3) * 16f)
        val center = Offset(noise(i, 1) * size.width, size.height * (height * 1.2f - 0.1f))
        val color = if (i % 2 == 0) accent else second
        glow(color.copy(alpha = 0.24f), center, size.minDimension * (0.25f + noise(i, 4) * 0.25f))
    }
}

/** Falling columns of LCD segments. */
private fun DrawScope.drawMatrix(time: Float, accent: Color) {
    val column = 18.dp.toPx()
    val step = 16.dp.toPx()
    val trail = 14
    val segment = Size(6.dp.toPx(), 11.dp.toPx())
    for (i in 0..(size.width / column).toInt()) {
        val speed = (60f + noise(i, 1) * 110f).dp.toPx()
        val head = wrap(time * speed + noise(i, 2) * size.height * 2, size.height + trail * step)
        for (k in 0 until trail) {
            drawRect(
                color = accent.copy(alpha = 0.3f * (1 - k / trail.toFloat())),
                topLeft = Offset(i * column, head - k * step),
                size = segment,
            )
        }
    }
}

private fun DrawScope.drawFireworks(time: Float, accent: Color, second: Color) {
    val period = 3f
    for (i in 0 until 4) {
        val local = time + i * period / 4
        val burst = floor(local / period).toInt() * 4 + i
        val progress = (local % period) / period
        val center = Offset(noise(burst, 1) * size.width, (0.1f + noise(burst, 2) * 0.6f) * size.height)
        val spread = size.minDimension * 0.28f * (1 - (1 - progress) * (1 - progress) * (1 - progress))
        val drop = Offset(0f, progress * progress * 30.dp.toPx())
        val color = (if (burst % 2 == 0) accent else second).copy(alpha = 0.6f * (1 - progress))
        for (spark in 0 until 28) {
            val angle = 2 * PI.toFloat() * spark / 28
            val reach = spread * (0.6f + 0.4f * noise(spark, burst))
            drawCircle(color, radius = 2.dp.toPx(), center = center + Offset(cos(angle), sin(angle)) * reach + drop)
        }
    }
}
