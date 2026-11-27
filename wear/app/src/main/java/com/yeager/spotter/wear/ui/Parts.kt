package com.yeager.spotter.wear.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Small building blocks shared by the screens.

// A full-width pill: red for the screen's one primary action, raised for the rest.
@Composable
fun Pill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true) {
  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier
      .fillMaxWidth()
      .heightIn(min = if (primary) Primary else TapTarget)
      .clip(RoundedCornerShape(50))
      .background(if (!enabled) C.raised else if (primary) C.red else C.raised)
      .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
      .padding(horizontal = 14.dp, vertical = 8.dp),
  ) {
    Line(label, T.heading, color = if (enabled) C.ink else C.faint)
  }
}

// A row in a list: a name, a quiet second line, and an optional mark on the right.
@Composable
fun ListRow(
  title: String,
  line: String?,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  lineColor: Color = C.muted,
  active: Boolean = false,
  done: Boolean = false,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = modifier
      .fillMaxWidth()
      .heightIn(min = TapTarget + 8.dp)
      .clip(RoundedCornerShape(16.dp))
      .background(if (active) C.raised else C.surface)
      .clickable(role = Role.Button, onClick = onClick)
      .padding(horizontal = 14.dp, vertical = 8.dp),
  ) {
    Column(Modifier.weight(1f)) {
      Line(title, T.heading, align = androidx.compose.ui.text.style.TextAlign.Start)
      if (!line.isNullOrEmpty()) Line(line, T.caption, color = lineColor, align = androidx.compose.ui.text.style.TextAlign.Start)
    }
    if (done) Tick(done = true, size = 22.dp)
  }
}

// The tick: a red square with a drawn check once done, raised and faint before.
@Composable
fun Tick(done: Boolean, size: Dp) {
  Box(
    contentAlignment = Alignment.Center,
    modifier = Modifier
      .size(size)
      .clip(RoundedCornerShape(size / 4))
      .background(if (done) C.red else C.raised),
  ) {
    Check(color = if (done) C.ink else C.faint, size = size * 0.55f)
  }
}

@Composable
fun Check(color: Color, size: Dp, stroke: Dp = 2.dp) {
  Canvas(Modifier.size(size)) {
    val w = this.size.width
    val h = this.size.height
    val path = Path().apply {
      moveTo(w * 0.12f, h * 0.55f)
      lineTo(w * 0.40f, h * 0.82f)
      lineTo(w * 0.90f, h * 0.20f)
    }
    drawPath(path, color, style = Stroke(width = stroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
  }
}

// The big round ✓ that logs a set.
@Composable
fun LogButton(onClick: () -> Unit, size: Dp) {
  Box(
    contentAlignment = Alignment.Center,
    modifier = Modifier
      .size(size)
      .clip(CircleShape)
      .background(C.red)
      .clickable(role = Role.Button, onClick = onClick)
      .semantics { contentDescription = "Log set" },
  ) {
    Check(color = C.ink, size = size * 0.45f, stroke = 3.dp)
  }
}

// A small round button for secondary actions (⋯, −, +).
@Composable
fun RoundButton(label: String, description: String, onClick: () -> Unit, size: Dp = TapTarget) {
  Box(
    contentAlignment = Alignment.Center,
    modifier = Modifier
      .size(size)
      .clip(CircleShape)
      .background(C.surface)
      .clickable(role = Role.Button, onClick = onClick)
      .semantics {
        contentDescription = description
        role = Role.Button
      },
  ) {
    Line(label, T.heading, color = C.ink)
  }
}

// Three dots, drawn, for "more".
@Composable
fun Dots(color: Color = C.ink) {
  Canvas(Modifier.size(18.dp, 4.dp)) {
    val r = this.size.height / 2
    for (i in 0..2) drawCircle(color, r, Offset(r + i * (this.size.width - 2 * r) / 2, r))
  }
}

@Composable
fun Gap(h: Dp) = Box(Modifier.height(h))
