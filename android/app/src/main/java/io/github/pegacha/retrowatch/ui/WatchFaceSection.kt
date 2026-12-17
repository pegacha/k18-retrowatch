package io.github.pegacha.retrowatch.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.pegacha.retrowatch.R
import io.github.pegacha.retrowatch.protocol.FaceCommands
import io.github.pegacha.retrowatch.protocol.FaceFile
import io.github.pegacha.retrowatch.protocol.FaceValues
import io.github.pegacha.retrowatch.settings.WatchSettings
import java.time.LocalDateTime

/** Ready-made colours for the face; the first is the stock face's cyan. */
private val PRESETS = listOf(
    FaceCommands.DEFAULT_MAIN_COLOUR, 0xFFFFFF, 0x40FF60, 0xFFD000,
    0xFF8000, 0xFF3030, 0xFF40C0, 0xA060FF, 0x3080FF,
)

/**
 * The RetroWatch face: a preview drawn from the same face file the watch has, and its colour.
 * Only shown while the watch runs RetroWatch; the stock firmware's faces can't change colour.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WatchFaceSection(settings: WatchSettings, batteryPercent: Int?, steps: Int?, onChange: (WatchSettings) -> Unit) {
    val context = LocalContext.current
    val face = remember { loadBuiltInFace(context) }

    Section(title = "Watch face", icon = R.drawable.ic_display) {
        if (face != null) {
            val preview = remember(settings.faceColour, batteryPercent, steps) {
                previewBitmap(face, settings.faceColour, batteryPercent, steps)
            }
            Image(
                bitmap = preview.asImageBitmap(),
                contentDescription = "Preview of the watch face",
                filterQuality = FilterQuality.None,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(FaceFile.WIDTH.toFloat() / FaceFile.HEIGHT)
                    .clip(RoundedCornerShape(8.dp)),
            )
        }
        Text("Colour", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (rgb in PRESETS) {
                ColourSwatch(rgb, selected = rgb == settings.faceColour) { onChange(settings.copy(faceColour = rgb)) }
            }
        }
        Text("Any hue", style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = hueOf(settings.faceColour),
            onValueChange = { onChange(settings.copy(faceColour = fullColour(it))) },
            valueRange = 0f..360f,
        )
        Text(
            "Sent when you save, and again each time the watch connects. The watch keeps it until it restarts.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun ColourSwatch(rgb: Int, selected: Boolean, onPick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(Color(0xFF000000.toInt() or rgb))
            .border(
                width = if (selected) 3.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                shape = CircleShape,
            )
            .clickable(onClick = onPick),
    )
}

private fun loadBuiltInFace(context: Context): FaceFile? = runCatching {
    FaceFile.parse(context.assets.open("faces/digital.rwf").use { it.readBytes() })
}.getOrNull()

/** The face with the time now, today's steps and the battery if the watch has said them. */
private fun previewBitmap(face: FaceFile, colour: Int, batteryPercent: Int?, steps: Int?): Bitmap {
    val now = LocalDateTime.now()
    val values = FaceValues(
        hour = now.hour,
        minute = now.minute,
        second = 0,
        month = now.monthValue,
        day = now.dayOfMonth,
        steps = steps ?: 0,
        batteryPercent = batteryPercent ?: 100,
        bluetooth = true,
        charging = false,
        weatherCode = 1,
        celsius = 21,
        fahrenheit = false,
    )
    val pixels = face.render(values, mapOf(FaceCommands.MAIN_COLOUR to colour))
    return Bitmap.createBitmap(pixels, FaceFile.WIDTH, FaceFile.HEIGHT, Bitmap.Config.ARGB_8888)
}

private fun hueOf(rgb: Int): Float {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(0xFF000000.toInt() or rgb, hsv)
    return hsv[0]
}

private fun fullColour(hue: Float): Int =
    android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f)) and 0xFFFFFF
