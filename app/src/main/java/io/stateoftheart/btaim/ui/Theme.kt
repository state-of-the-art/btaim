package io.stateoftheart.btaim.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import io.stateoftheart.btaim.data.Control
import io.stateoftheart.btaim.data.ControlType

private val darkScheme = darkColorScheme(
    primary = Color(0xFF4DD0C4),
    onPrimary = Color(0xFF00201D),
    primaryContainer = Color(0xFF16423E),
    onPrimaryContainer = Color(0xFFB4F1EA),
    secondary = Color(0xFFFFB74D),
    onSecondary = Color(0xFF2A1800),
    secondaryContainer = Color(0xFF1F5852),
    onSecondaryContainer = Color(0xFFD3F5F0),
    background = Color(0xFF101418),
    onBackground = Color(0xFFE3E7EA),
    surface = Color(0xFF101418),
    onSurface = Color(0xFFE3E7EA),
    surfaceVariant = Color(0xFF263038),
    onSurfaceVariant = Color(0xFFB4C0C8),
    surfaceContainer = Color(0xFF1A2026),
    surfaceContainerHigh = Color(0xFF222A31),
    surfaceContainerHighest = Color(0xFF2B343C),
    outline = Color(0xFF5C6A73),
    error = Color(0xFFFF8A80),
)

private val lightScheme = lightColorScheme(
    primary = Color(0xFF006A60),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB7EEE7),
    onPrimaryContainer = Color(0xFF00201D),
    secondary = Color(0xFFA85F00),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCBE8E4),
    onSecondaryContainer = Color(0xFF05201D),
    tertiary = Color(0xFF4A6270),
    onTertiary = Color.White,
    background = Color(0xFFF6F8F9),
    onBackground = Color(0xFF171C20),
    surface = Color(0xFFF6F8F9),
    onSurface = Color(0xFF171C20),
    surfaceVariant = Color(0xFFDCE4E9),
    onSurfaceVariant = Color(0xFF414B52),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF0F3F5),
    surfaceContainer = Color(0xFFEAEEF1),
    surfaceContainerHigh = Color(0xFFE4E9ED),
    surfaceContainerHighest = Color(0xFFDDE3E8),
    outline = Color(0xFF6F7B83),
    outlineVariant = Color(0xFFC2CBD1),
    error = Color(0xFFB3261E),
)

@Composable
fun BtaimTheme(dark: Boolean, content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (dark) darkScheme else lightScheme, content = content)

/** True for the dark theme. Controls choose their default colours by it. */
val ColorScheme.isDark: Boolean get() = background.luminance() < 0.5f

/** Colours offered for controls. 0 means "default for the control type". */
val PALETTE: List<Int> = listOf(
    0, 0xFF37474F, 0xFF1E6E8C, 0xFF2E7D6B, 0xFF558B2F, 0xFFB26A00, 0xFFC0392B, 0xFFAD1457, 0xFF8E24AA, 0xFF4A55C4,
).map { it.toInt() }

/** The fill of a control: its own colour, or the default of its type for the theme. */
fun controlColor(c: Control, dark: Boolean): Color = when {
    c.color != 0 -> Color(c.color)
    c.type == ControlType.TOUCHPAD -> if (dark) Color(0xFF18242C) else Color(0xFFE2E9EE)
    else -> if (dark) Color(0xFF2A3A45) else Color(0xFFC9D5DC)
}

/** The colour for captions and icons on a control filled with [fill]. */
fun inkOn(fill: Color): Color = if (fill.luminance() > 0.4f) Color(0xFF16222B) else Color.White

/** A handful of 24dp icons drawn from path data, so the app needs no icon library. */
object Icons {
    private fun icon(path: String): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(pathData = addPathNodes(path), fill = SolidColor(Color.White))
            .build()

    val Menu = icon("M3,18h18v-2H3v2zM3,13h18v-2H3v2zM3,6v2h18V6H3z")
    val Back = icon("M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z")
    val Add = icon("M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z")
    val Close = icon("M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z")
    val Check = icon("M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z")
    val More = icon("M12,8a2,2 0,1 0,0 -4a2,2 0,0 0,0 4zM12,10a2,2 0,1 0,0 4a2,2 0,0 0,0 -4zM12,16a2,2 0,1 0,0 4a2,2 0,0 0,0 -4z")
    val Edit = icon("M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25zM20.71,7.04a1,1 0,0 0,0 -1.41l-2.34,-2.34a1,1 0,0 0,-1.41 0l-1.83,1.83 3.75,3.75 1.83,-1.83z")
    val Delete = icon("M6,19a2,2 0,0 0,2 2h8a2,2 0,0 0,2 -2V7H6v12zM19,4h-3.5l-1,-1h-5l-1,1H5v2h14V4z")
    val Copy = icon("M16,1H4a2,2 0,0 0,-2 2v14h2V3h12V1zM19,5H8a2,2 0,0 0,-2 2v14a2,2 0,0 0,2 2h11a2,2 0,0 0,2 -2V7a2,2 0,0 0,-2 -2zM19,21H8V7h11v14z")
    val Keyboard = icon("M20,5H4a2,2 0,0 0,-2 2v10a2,2 0,0 0,2 2h16a2,2 0,0 0,2 -2V7a2,2 0,0 0,-2 -2zM11,8h2v2h-2V8zM11,11h2v2h-2v-2zM8,8h2v2H8V8zM8,11h2v2H8v-2zM7,13H5v-2h2v2zM7,10H5V8h2v2zM16,17H8v-2h8v2zM16,13h-2v-2h2v2zM16,10h-2V8h2v2zM19,13h-2v-2h2v2zM19,10h-2V8h2v2z")
    val Grid = icon("M3,3v18h18V3H3zM9,19H5v-4h4v4zM9,13H5V9h4v4zM9,7H5V5h4v2zM15,19h-4v-4h4v4zM15,13h-4V9h4v4zM15,7h-4V5h4v2zM19,19h-2v-4h2v4zM19,13h-2V9h2v4zM19,7h-2V5h2v2z")
    val UpDown = icon("M12,5.83L15.17,9l1.41,-1.41L12,3 7.41,7.59 8.83,9 12,5.83zM12,18.17L8.83,15l-1.41,1.41L12,21l4.59,-4.59L15.17,15 12,18.17z")
    val Mouse = icon("M13,1.07V9h7c0,-4.08 -3.05,-7.44 -7,-7.93zM4,15a8,8 0,0 0,16 0v-4H4v4zM11,1.07C7.05,1.56 4,4.92 4,9h7V1.07z")
    val Paste = icon("M19,2h-4.18C14.4,0.84 13.3,0 12,0c-1.3,0 -2.4,0.84 -2.82,2H5c-1.1,0 -2,0.9 -2,2v16c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2zM12,2c0.55,0 1,0.45 1,1s-0.45,1 -1,1 -1,-0.45 -1,-1 0.45,-1 1,-1zM19,20H5V4h2v3h10V4h2v16z")
    val Eye = icon("M12,4.5C7,4.5 2.73,7.61 1,12c1.73,4.39 6,7.5 11,7.5s9.27,-3.11 11,-7.5c-1.73,-4.39 -6,-7.5 -11,-7.5zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5zM12,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3 3,-1.34 3,-3 -1.34,-3 -3,-3z")
    val EyeOff = icon("M12,7c2.76,0 5,2.24 5,5 0,0.65 -0.13,1.26 -0.36,1.83l2.92,2.92c1.51,-1.26 2.7,-2.89 3.43,-4.75 -1.73,-4.39 -6,-7.5 -11,-7.5 -1.4,0 -2.74,0.25 -3.98,0.7l2.16,2.16C10.74,7.13 11.35,7 12,7zM2,4.27l2.28,2.28 0.46,0.46C3.08,8.3 1.78,10.02 1,12c1.73,4.39 6,7.5 11,7.5 1.55,0 3.03,-0.3 4.38,-0.84l0.42,0.42L19.73,22 21,20.73 3.27,3 2,4.27zM7.53,9.8l1.55,1.55c-0.05,0.21 -0.08,0.43 -0.08,0.65 0,1.66 1.34,3 3,3 0.22,0 0.44,-0.03 0.65,-0.08l1.55,1.55c-0.67,0.33 -1.41,0.53 -2.2,0.53 -2.76,0 -5,-2.24 -5,-5 0,-0.79 0.2,-1.53 0.53,-2.2zM11.84,9.02l3.15,3.15 0.02,-0.16c0,-1.66 -1.34,-3 -3,-3l-0.17,0.01z")
    val Search = icon("M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z")
    val Up = icon("M4,12l1.41,1.41L11,7.83V20h2V7.83l5.58,5.59L20,12l-8,-8 -8,8z")
}
