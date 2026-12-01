package app.lightsmap.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

val Orange = Color(0xFFFC4C02)
val TagRed = Color(0xFFFF3B3B)
val Gold = Color(0xFFFFC233)
val Coverage = Color(0xFF4FC3F7)
val Bg = Color(0xFF0E0F12)
val CardBg = Color(0xFF1A1C21)
val CardBg2 = Color(0xFF23262D)
val Muted = Color(0xFF9AA0A6)

@Composable
fun LightsTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Orange,
            onPrimary = Color.White,
            secondary = Gold,
            background = Bg,
            surface = Bg,
            surfaceVariant = CardBg,
            surfaceContainer = CardBg,
            surfaceContainerHigh = CardBg2,
            surfaceContainerLow = CardBg,
            onSurface = Color.White,
            onSurfaceVariant = Muted,
            secondaryContainer = CardBg2,
            onSecondaryContainer = Color.White,
        ),
        content = content,
    )
}

/** Strava-style stat: big number, small caps label underneath. */
@Composable
fun Stat(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 26.sp,
    color: Color = Color.White,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = size, fontWeight = FontWeight.Bold, color = color)
        Text(label.uppercase(), fontSize = 11.sp, color = Muted, letterSpacing = 1.sp)
    }
}
