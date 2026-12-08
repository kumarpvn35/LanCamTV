package com.lancam.tv.ui

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lancam.tv.net.Channel
import com.lancam.tv.net.IsapiClient
import com.lancam.tv.player.PlayerSurface
import com.lancam.tv.player.rememberRtspPlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil

private enum class PtzDir { None, Up, Down, Left, Right, ZoomIn, ZoomOut }

@Composable
fun LiveScreen(
    client: IsapiClient,
    channels: List<Channel>,
    startIndex: Int,
    onPlayback: (Int) -> Unit,
    onMulti: () -> Unit,
    onCameraChange: (Int?) -> Unit = {},
) {
    if (channels.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No cameras", color = Color.White) }
        return
    }
    val n = channels.size
    var index by remember { mutableIntStateOf(startIndex.coerceIn(0, n - 1)) }
    // Lets the app skip alert pop-ups for the camera already on screen.
    androidx.compose.runtime.DisposableEffect(index) {
        onCameraChange(channels[index].number)
        onDispose { onCameraChange(null) }
    }
    var sub by remember { mutableStateOf(false) }
    var ptz by remember { mutableStateOf(false) }
    var ptzDir by remember { mutableStateOf(PtzDir.None) }
    var bar by remember { mutableStateOf(false) }
    var activity by remember { mutableLongStateOf(0L) }
    var infoTick by remember { mutableLongStateOf(0L) }
    var info by remember { mutableStateOf(true) }
    val ch = channels[index]
    val handle = rememberRtspPlayer(client.liveUrl(ch.number, sub), live = true)
    val scope = rememberCoroutineScope()
    val rootFocus = remember { FocusRequester() }
    val barFocus = remember { FocusRequester() }

    LaunchedEffect(bar) { runCatching { if (bar) barFocus.requestFocus() else rootFocus.requestFocus() } }
    // The control bar hides itself after 8 s without a key press.
    LaunchedEffect(bar, activity) { if (bar) { delay(8000); bar = false } }
    LaunchedEffect(infoTick, index, sub, ptz) { info = true; delay(5000); info = false }
    BackHandler(enabled = bar) { bar = false }
    BackHandler(enabled = ptz && !bar) { ptz = false; ptzDir = PtzDir.None; scope.launch { runCatching { client.ptz(ch.number, 0, 0, 0) } } }

    fun move(p: Int, t: Int, z: Int) {
        scope.launch { runCatching { client.ptz(ch.number, p, t, z) } }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { activity = System.nanoTime(); false }
            .focusRequester(rootFocus)
            .focusable()
            .onKeyEvent { ev ->
                // While the bar is open, the buttons get the keys and the D-pad moves between them.
                if (bar) return@onKeyEvent false
                val down = ev.type == KeyEventType.KeyDown
                val up = ev.type == KeyEventType.KeyUp
                val first = ev.nativeKeyEvent.repeatCount == 0
                val code = ev.nativeKeyEvent.keyCode
                if (code in AndroidKeyEvent.KEYCODE_1..AndroidKeyEvent.KEYCODE_9) {
                    if (down) {
                        val target = channels.indexOfFirst { it.number == code - AndroidKeyEvent.KEYCODE_0 }
                        if (target >= 0) index = target
                    }
                    return@onKeyEvent true
                }
                if (ptz) {
                    fun hold(dir: PtzDir, p: Int, t: Int, z: Int): Boolean {
                        if (down && first) { ptzDir = dir; move(p, t, z) } else if (up) { ptzDir = PtzDir.None; move(0, 0, 0) }
                        return true
                    }
                    when (ev.key) {
                        Key.DirectionUp -> hold(PtzDir.Up, 0, 60, 0)
                        Key.DirectionDown -> hold(PtzDir.Down, 0, -60, 0)
                        Key.DirectionLeft -> hold(PtzDir.Left, -60, 0, 0)
                        Key.DirectionRight -> hold(PtzDir.Right, 60, 0, 0)
                        Key.ChannelUp, Key.PageUp, Key.MediaFastForward -> hold(PtzDir.ZoomIn, 0, 0, 60)
                        Key.ChannelDown, Key.PageDown, Key.MediaRewind -> hold(PtzDir.ZoomOut, 0, 0, -60)
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Menu -> { if (up) bar = true; true }
                        else -> false
                    }
                } else when (ev.key) {
                    Key.DirectionUp, Key.ChannelUp, Key.PageUp -> { if (down) index = (index - 1 + n) % n; true }
                    Key.DirectionDown, Key.ChannelDown, Key.PageDown -> { if (down) index = (index + 1) % n; true }
                    Key.DirectionLeft, Key.DirectionRight -> { if (down) infoTick = System.nanoTime(); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Menu -> { if (up) bar = true; true }
                    else -> false
                }
            }
    ) {
        PlayerSurface(handle, Modifier.fillMaxSize())

        // Top info strip: camera, stream, live badge and clock.
        if (info || bar || ptz) {
            Row(
                Modifier.fillMaxWidth().background(TopScrim).padding(start = 36.dp, end = 36.dp, top = 22.dp, bottom = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LiveBadge()
                Text("${ch.number}. ${ch.name}", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Chip(if (sub) "SD" else "HD")
                if (ptz) Chip("PTZ", Accent)
                Text("${index + 1} / $n", color = Muted, fontSize = 16.sp)
                Spacer(Modifier.weight(1f))
                Clock()
            }
        }

        if (ptz && !bar) PtzOverlay(ptzDir, Modifier.align(Alignment.CenterEnd).padding(end = 48.dp))

        if (!bar && info && !ptz) {
            Text(
                "▲▼ camera   ·   OK menu   ·   1–9 jump",
                color = Color(0xCCFFFFFF), fontSize = 14.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
                    .clip(RoundedCornerShape(20.dp)).background(Color(0x88000000)).padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }

        if (bar) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(BottomScrim)
                    .padding(start = 36.dp, end = 36.dp, top = 60.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Cameras
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Cameras", color = Muted, fontSize = 14.sp, modifier = Modifier.width(90.dp))
                    channels.forEachIndexed { i, c ->
                        TvButton(
                            "${c.number}. ${c.name}", compact = true, selected = i == index,
                            modifier = if (i == index) Modifier.focusRequester(barFocus) else Modifier,
                        ) { index = i }
                    }
                }
                // Actions
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Options", color = Muted, fontSize = 14.sp, modifier = Modifier.width(90.dp))
                    TvButton(if (sub) "Stream: SD (fast)" else "Stream: HD", compact = true, icon = Glyph.Camera) { sub = !sub }
                    TvButton(if (ptz) "Exit PTZ" else "PTZ control", compact = true, icon = Glyph.Ptz, selected = ptz) {
                        if (ptz) move(0, 0, 0)
                        ptz = !ptz; bar = false
                    }
                    TvButton("Playback", compact = true, icon = Glyph.Rewind) { onPlayback(index) }
                    TvButton("Multi-view", compact = true, icon = Glyph.Grid) { onMulti() }
                    Spacer(Modifier.weight(1f))
                    TvButton("Close", compact = true, icon = Glyph.Close) { bar = false }
                }
            }
        }
    }
}

/** On-screen D-pad shown in PTZ mode; the pressed direction lights up. */
@Composable
private fun PtzOverlay(dir: PtzDir, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xAA000000)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("PTZ", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Box(Modifier.size(150.dp).clip(CircleShape).background(Color(0x33FFFFFF))) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val m = w / 2
                val a = w * 0.11f
                fun arrow(active: Boolean, p: Path) = drawPath(p, if (active) Accent else Color.White)
                arrow(dir == PtzDir.Up, Path().apply { moveTo(m, w * 0.08f); lineTo(m + a, w * 0.08f + a * 1.3f); lineTo(m - a, w * 0.08f + a * 1.3f); close() })
                arrow(dir == PtzDir.Down, Path().apply { moveTo(m, w * 0.92f); lineTo(m + a, w * 0.92f - a * 1.3f); lineTo(m - a, w * 0.92f - a * 1.3f); close() })
                arrow(dir == PtzDir.Left, Path().apply { moveTo(w * 0.08f, m); lineTo(w * 0.08f + a * 1.3f, m - a); lineTo(w * 0.08f + a * 1.3f, m + a); close() })
                arrow(dir == PtzDir.Right, Path().apply { moveTo(w * 0.92f, m); lineTo(w * 0.92f - a * 1.3f, m - a); lineTo(w * 0.92f - a * 1.3f, m + a); close() })
                drawCircle(if (dir == PtzDir.ZoomIn || dir == PtzDir.ZoomOut) Accent else Color(0x66FFFFFF), radius = w * 0.14f, center = Offset(m, m))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Arrows: move", color = Muted, fontSize = 13.sp)
        Text(
            when (dir) { PtzDir.ZoomIn -> "Zooming in"; PtzDir.ZoomOut -> "Zooming out"; else -> "CH+ / CH−: zoom" },
            color = if (dir == PtzDir.ZoomIn || dir == PtzDir.ZoomOut) Accent else Muted, fontSize = 13.sp,
        )
        Text("OK: menu  ·  Back: exit", color = Muted, fontSize = 13.sp)
    }
}

@Composable
fun MultiViewScreen(
    client: IsapiClient,
    channels: List<Channel>,
    initialLayout: Int,
    onOpen: (Int) -> Unit,
) {
    var layout by remember { mutableIntStateOf(initialLayout) }
    var page by remember { mutableIntStateOf(0) }
    // HD main streams by default; SD (sub streams) is lighter if the TV can't decode several HD streams.
    var hd by remember { mutableStateOf(true) }
    val cols = if (layout == 9) 3 else 2
    val pages = maxOf(1, ceil(channels.size / layout.toDouble()).toInt())
    if (page >= pages) page = pages - 1
    val firstCell = remember { FocusRequester() }
    LaunchedEffect(page, layout) { runCatching { firstCell.requestFocus() } }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown || pages <= 1) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.ChannelUp, Key.PageUp -> { page = (page - 1 + pages) % pages; true }
                    Key.ChannelDown, Key.PageDown -> { page = (page + 1) % pages; true }
                    else -> false
                }
            }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LiveBadge()
            Text("Multi-view", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("OK: full screen", color = Muted, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            if (pages > 1) {
                TvButton("", compact = true, icon = Glyph.Left) { page = (page - 1 + pages) % pages }
                Text("Page ${page + 1} / $pages", color = Muted, fontSize = 14.sp)
                TvButton("", compact = true, icon = Glyph.Right) { page = (page + 1) % pages }
            }
            TvButton(if (hd) "HD" else "SD", compact = true, selected = hd, icon = Glyph.Camera) { hd = !hd }
            TvButton("4", compact = true, selected = layout == 4) { layout = 4; page = 0 }
            TvButton("9", compact = true, selected = layout == 9) { layout = 9; page = 0 }
            Clock()
        }
        Column(Modifier.weight(1f).padding(horizontal = 4.dp, vertical = 2.dp)) {
            for (r in 0 until cols) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    for (c in 0 until cols) {
                        val global = page * layout + r * cols + c
                        val ch = channels.getOrNull(global)
                        Tile(
                            client, ch, hd,
                            modifier = Modifier.weight(1f).fillMaxHeight().padding(2.dp)
                                .then(if (r == 0 && c == 0) Modifier.focusRequester(firstCell) else Modifier),
                            onClick = { if (ch != null) onOpen(global) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(client: IsapiClient, ch: Channel?, hd: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    Box(
        modifier
            .focusRing(focused, grow = false)
            .background(Color(0xFF07090D))
            .clickable(interactionSource = src, indication = null, enabled = ch != null, onClick = onClick)
    ) {
        if (ch != null) {
            key(ch.number) {
                val h = rememberRtspPlayer(client.liveUrl(ch.number, subStream = !hd), live = true, muted = true)
                PlayerSurface(h, Modifier.fillMaxSize())
            }
            Text(
                "${ch.number}. ${ch.name}",
                color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                // Bottom-left: the DVR burns its date into the top-left and the camera name bottom-right.
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                    .background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
            )
        } else {
            Text("No camera", color = Color(0xFF3A4150), fontSize = 14.sp, modifier = Modifier.align(Alignment.Center))
        }
    }
}
