package com.lancam.tv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.format.DateTimeFormatter

val Accent = Color(0xFF1E88E5)
val Panel = Color(0xFF161B24)
val PanelLight = Color(0xFF242B38)
val Muted = Color(0xFF9AA4B2)
val EventColor = Color(0xFFE5533D)
val RecordColor = Color(0xFF2F80ED)
val LiveRed = Color(0xFFE53935)
val PlayheadColor = Color(0xFF6FCF97)

/** Dark scrims behind overlays, so text stays readable on top of video. */
// Strong at the very top: the DVR burns its own date/time into the top-left of the picture.
val TopScrim = Brush.verticalGradient(0f to Color(0xF2000000), 0.6f to Color(0xB3000000), 1f to Color.Transparent)
val BottomScrim = Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000), Color(0xF0000000)))

@Composable
fun LanCamTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(primary = Accent, background = Color.Black, surface = Panel),
        content = content,
    )
}

/** Simple vector glyphs drawn in code (the emoji media symbols look out of place on a TV). */
enum class Glyph { Play, Pause, Rewind, Forward, PrevEvent, NextEvent, Left, Right, Grid, Ptz, Close, Camera }

@Composable
fun GlyphIcon(glyph: Glyph, color: Color, size: Dp = 18.dp) {
    Canvas(Modifier.size(size)) { drawGlyph(glyph, color) }
}

private fun DrawScope.drawGlyph(g: Glyph, c: Color) {
    val w = size.width
    val h = size.height
    fun tri(x0: Float, x1: Float) = Path().apply {
        moveTo(x0, h * 0.15f); lineTo(x1, h * 0.5f); lineTo(x0, h * 0.85f); close()
    }
    fun triLeft(x0: Float, x1: Float) = Path().apply {
        moveTo(x1, h * 0.15f); lineTo(x0, h * 0.5f); lineTo(x1, h * 0.85f); close()
    }
    when (g) {
        Glyph.Play -> drawPath(tri(w * 0.2f, w * 0.88f), c)
        Glyph.Pause -> {
            drawRect(c, Offset(w * 0.2f, h * 0.15f), Size(w * 0.2f, h * 0.7f))
            drawRect(c, Offset(w * 0.6f, h * 0.15f), Size(w * 0.2f, h * 0.7f))
        }
        Glyph.Rewind -> { drawPath(triLeft(0f, w * 0.5f), c); drawPath(triLeft(w * 0.5f, w), c) }
        Glyph.Forward -> { drawPath(tri(0f, w * 0.5f), c); drawPath(tri(w * 0.5f, w), c) }
        Glyph.PrevEvent -> { drawRect(c, Offset(w * 0.1f, h * 0.15f), Size(w * 0.14f, h * 0.7f)); drawPath(triLeft(w * 0.24f, w * 0.9f), c) }
        Glyph.NextEvent -> { drawPath(tri(w * 0.1f, w * 0.76f), c); drawRect(c, Offset(w * 0.76f, h * 0.15f), Size(w * 0.14f, h * 0.7f)) }
        Glyph.Left -> drawPath(triLeft(w * 0.25f, w * 0.75f), c)
        Glyph.Right -> drawPath(tri(w * 0.25f, w * 0.75f), c)
        Glyph.Grid -> {
            val s = w * 0.4f
            for (x in 0..1) for (y in 0..1) drawRect(c, Offset(w * 0.07f + x * w * 0.46f, h * 0.07f + y * h * 0.46f), Size(s, s))
        }
        Glyph.Ptz -> {
            val m = w / 2
            drawPath(Path().apply { moveTo(m, 0f); lineTo(m + w * 0.18f, h * 0.24f); lineTo(m - w * 0.18f, h * 0.24f); close() }, c)
            drawPath(Path().apply { moveTo(m, h); lineTo(m + w * 0.18f, h * 0.76f); lineTo(m - w * 0.18f, h * 0.76f); close() }, c)
            drawPath(Path().apply { moveTo(0f, m); lineTo(w * 0.24f, m - h * 0.18f); lineTo(w * 0.24f, m + h * 0.18f); close() }, c)
            drawPath(Path().apply { moveTo(w, m); lineTo(w * 0.76f, m - h * 0.18f); lineTo(w * 0.76f, m + h * 0.18f); close() }, c)
            drawCircle(c, radius = w * 0.12f, center = Offset(m, m))
        }
        Glyph.Close -> {
            val sw = w * 0.14f
            drawLine(c, Offset(w * 0.2f, h * 0.2f), Offset(w * 0.8f, h * 0.8f), sw)
            drawLine(c, Offset(w * 0.8f, h * 0.2f), Offset(w * 0.2f, h * 0.8f), sw)
        }
        Glyph.Camera -> {
            drawRect(c, Offset(0f, h * 0.25f), Size(w * 0.68f, h * 0.5f))
            drawPath(Path().apply { moveTo(w * 0.7f, h * 0.5f); lineTo(w, h * 0.25f); lineTo(w, h * 0.75f); close() }, c)
        }
    }
}

/** A remote-friendly button: grows and turns white when it has D-pad focus. */
@Composable
fun TvButton(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    compact: Boolean = false,
    icon: Glyph? = null,
    onClick: () -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val bg = when {
        focused -> Color.White
        selected -> Accent
        compact -> Color(0x33FFFFFF)
        else -> PanelLight
    }
    val fg = when { focused -> Color.Black; enabled -> Color.White; else -> Muted }
    Row(
        modifier
            .scale(if (focused) 1.06f else 1f)
            .clip(RoundedCornerShape(if (compact) 8.dp else 10.dp))
            .background(bg)
            .clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = if (compact) 12.dp else 18.dp, vertical = if (compact) 7.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) GlyphIcon(icon, fg, if (compact) 14.dp else 16.dp)
        if (text.isNotEmpty()) {
            Text(text, color = fg, fontSize = if (compact) 14.sp else 15.sp, fontWeight = if (selected) FontWeight.SemiBold else null)
        }
    }
}

/** Focus ring for cards and tiles. Tiles that sit edge to edge pass grow = false. */
@Composable
fun Modifier.focusRing(focused: Boolean, grow: Boolean = true): Modifier =
    this
        .scale(if (focused && grow) 1.04f else 1f)
        .border(if (focused) 3.dp else 1.dp, if (focused) Color.White else PanelLight, RoundedCornerShape(10.dp))
        .clip(RoundedCornerShape(10.dp))

/** "● LIVE" badge. */
@Composable
fun LiveBadge() {
    Box(Modifier.clip(RoundedCornerShape(4.dp)).background(LiveRed).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text("● LIVE", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

/** A small rounded label, e.g. "HD". */
@Composable
fun Chip(text: String, color: Color = Color(0x55FFFFFF)) {
    Box(Modifier.clip(RoundedCornerShape(4.dp)).background(color).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(text, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss")

@Composable
fun Clock(modifier: Modifier = Modifier) {
    val now by produceState(LocalTime.now()) {
        while (true) { value = LocalTime.now(); delay(1000) }
    }
    Text(now.format(CLOCK), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = modifier)
}
