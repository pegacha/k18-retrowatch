package io.github.pegacha.retrowatch.appearance

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}

enum class ColorStyle(val label: String) {
    RETROWATCH("RetroWatch"),
    MATERIAL_YOU("Material You"),
    MONOCHROME("Monochrome"),
}

enum class BackgroundStyle(val label: String) {
    CIRCLES("Circles"),
    RINGS("Rings"),
    MESH("Mesh"),
    SPACE("Space"),
    SHAPES("Shapes"),
    SNOW("Snow"),
    GRID("Grid"),
    PARTICLES("Particles"),
    LAVA("Lava"),
    MATRIX("Matrix"),
    FIREWORKS("Fireworks"),
    RANDOM("Random"),
    NONE("None"),
}

/** How the app looks. The options follow the Morphe app's appearance settings. */
data class Appearance(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val colorStyle: ColorStyle = ColorStyle.RETROWATCH,
    /** ARGB accent for the RetroWatch colours, or null for its own blue. */
    val accent: Int? = null,
    val pureBlack: Boolean = false,
    val outlines: Boolean = true,
    val background: BackgroundStyle = BackgroundStyle.CIRCLES,
    /** The background shifts as the phone tilts. */
    val parallax: Boolean = true,
)
