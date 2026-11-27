package com.yeager.spotter.wear.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.Typography
import com.yeager.spotter.wear.R

// Spotter's tokens (design/tokens.json) for the watch. Dark only; red is rare: the active
// set, done ticks, the primary action and new bests.
object C {
  val ground = Color(0xFF0B0B0B)
  val surface = Color(0xFF161616)
  val raised = Color(0xFF222222)
  val ink = Color(0xFFFFFFFF)
  val muted = Color(0xFF9A9A9A)
  val faint = Color(0xFF5C5C5C)
  val red = Color(0xFFE70B16)
  val redText = Color(0xFFFF4450) // red text under 24 sp
}

val Michroma = FontFamily(Font(R.font.michroma))
val Manrope = FontFamily(
  Font(R.font.manrope_medium, FontWeight.Medium),
  Font(R.font.manrope_bold, FontWeight.Bold),
  Font(R.font.manrope_extrabold, FontWeight.ExtraBold),
)

// Sizes follow the watch: tuned for a 200 dp screen, scaled for smaller and larger ones,
// so the big numbers never wrap or clip.
@Composable
fun scale(): Float = (LocalConfiguration.current.screenWidthDp / 200f).coerceIn(0.85f, 1.2f)

@Composable
fun Dp.s(): Dp = this * scale()

@Composable
fun TextUnit.s(): TextUnit = (value * scale()).sp

object T {
  val label: TextStyle @Composable get() = TextStyle(fontFamily = Michroma, fontSize = 9.sp.s(), letterSpacing = 0.6.sp, color = C.muted)
  val title: TextStyle @Composable get() = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp.s(), color = C.ink)
  val heading: TextStyle @Composable get() = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Bold, fontSize = 14.sp.s(), color = C.ink)
  val body: TextStyle @Composable get() = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Medium, fontSize = 13.sp.s(), color = C.ink)
  val caption: TextStyle @Composable get() = TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Medium, fontSize = 12.sp.s(), color = C.muted)
  val numeral: TextStyle @Composable get() = TextStyle(fontFamily = Michroma, fontSize = 30.sp.s(), color = C.ink)
  val numeralS: TextStyle @Composable get() = TextStyle(fontFamily = Michroma, fontSize = 16.sp.s(), color = C.ink)
}

@Composable
fun SpotterTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colors = Colors(
      primary = C.red,
      primaryVariant = C.red,
      secondary = C.raised,
      secondaryVariant = C.raised,
      background = C.ground,
      surface = C.surface,
      error = C.redText,
      onPrimary = C.ink,
      onSecondary = C.ink,
      onBackground = C.ink,
      onSurface = C.ink,
      onSurfaceVariant = C.muted,
      onError = C.ink,
    ),
    typography = Typography(defaultFontFamily = Manrope),
    content = content,
  )
}

// Text in one style, kept to `lines` lines.
@Composable
fun Line(
  text: String,
  style: TextStyle,
  modifier: Modifier = Modifier,
  color: Color = style.color,
  lines: Int = 1,
  align: TextAlign = TextAlign.Center,
) {
  Text(
    text = text,
    style = style,
    color = color,
    maxLines = lines,
    overflow = TextOverflow.Ellipsis,
    textAlign = align,
    modifier = modifier,
  )
}

// A big number that shrinks to fit its space instead of wrapping.
@Composable
fun Numeral(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = style.color) {
  BasicText(
    text = text,
    style = style.copy(color = color, textAlign = TextAlign.Center),
    maxLines = 1,
    autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = style.fontSize),
    modifier = modifier,
  )
}

val TapTarget = 44.dp
val Primary = 52.dp
