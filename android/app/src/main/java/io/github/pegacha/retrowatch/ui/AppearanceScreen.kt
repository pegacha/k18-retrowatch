package io.github.pegacha.retrowatch.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.pegacha.retrowatch.R
import io.github.pegacha.retrowatch.appearance.Appearance
import io.github.pegacha.retrowatch.appearance.BackgroundStyle
import io.github.pegacha.retrowatch.appearance.ColorStyle
import io.github.pegacha.retrowatch.appearance.ThemeMode
import io.github.pegacha.retrowatch.ui.theme.AccentColors

/** The app's look. Changes apply straight away, with this screen as the preview. */
@Composable
fun AppearanceScreen(appearance: Appearance, onChange: (Appearance) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            ScreenHeader("Appearance") {
                TextButton(onClick = onBack) { Text("Back") }
            }
        },
    ) { padding ->
        TabContent(Modifier.padding(padding)) {
            ThemeSection(appearance, onChange)
            BackgroundSection(appearance, onChange)
        }
    }
}

@Composable
private fun ThemeSection(appearance: Appearance, onChange: (Appearance) -> Unit) {
    Section(title = "Theme", icon = R.drawable.ic_display) {
        Choices(ThemeMode.entries, appearance.themeMode, { it.label }) { onChange(appearance.copy(themeMode = it)) }

        Text("Colours")
        val styles = ColorStyle.entries.filter {
            it != ColorStyle.MATERIAL_YOU || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        }
        Choices(styles, appearance.colorStyle, { it.label }) { onChange(appearance.copy(colorStyle = it)) }

        if (appearance.colorStyle == ColorStyle.RETROWATCH) {
            AccentPicker(appearance.accent) { onChange(appearance.copy(accent = it)) }
        }
        SwitchRow("Pure black in the dark theme", appearance.pureBlack) { onChange(appearance.copy(pureBlack = it)) }
        SwitchRow("Outlines around cards", appearance.outlines) { onChange(appearance.copy(outlines = it)) }
    }
}

@Composable
private fun BackgroundSection(appearance: Appearance, onChange: (Appearance) -> Unit) {
    Section(title = "Background", icon = R.drawable.ic_weather) {
        Choices(BackgroundStyle.entries, appearance.background, { it.label }) { onChange(appearance.copy(background = it)) }
        if (appearance.background != BackgroundStyle.NONE) {
            SwitchRow("Move as the phone tilts", appearance.parallax) { onChange(appearance.copy(parallax = it)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            FilterChip(selected = option == selected, onClick = { onPick(option) }, label = { Text(label(option)) })
        }
    }
}

/** A swatch for each preset, and a slider for any other hue. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccentPicker(accent: Int?, onPick: (Int?) -> Unit) {
    Text("Accent colour")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Swatch(Color(0xFF2B5EA7), "Blue", selected = accent == null) { onPick(null) }
        AccentColors.forEachIndexed { index, color ->
            Swatch(color, "Accent ${index + 2}", selected = accent == color.toArgb()) { onPick(color.toArgb()) }
        }
    }

    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(accent ?: 0xFF2B5EA7.toInt(), hsv)
    Slider(
        value = hsv[0],
        onValueChange = { hue -> onPick(Color.hsv(hue, 0.7f, 0.85f).toArgb()) },
        valueRange = 0f..359f,
        modifier = Modifier.semantics { contentDescription = "Accent hue" },
    )
}

@Composable
private fun Swatch(color: Color, name: String, selected: Boolean, onClick: () -> Unit) {
    val ring = if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .border(2.dp, ring, CircleShape)
            .padding(4.dp)
            .clip(CircleShape)
            .background(color)
            .clickable(onClick = onClick)
            .semantics { contentDescription = name },
    )
}
