package com.lancam.tv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lancam.tv.net.Channel
import com.lancam.tv.net.DvrEvent
import com.lancam.tv.net.IsapiClient
import com.lancam.tv.net.RecordingSegment
import com.lancam.tv.net.userMessage
import com.lancam.tv.player.PlayState
import com.lancam.tv.player.PlayerSurface
import com.lancam.tv.player.rememberRtspPlayerOrNull
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** A timeline zoom level: visible span, cursor step per key press, and tick/label spacing. */
private data class Zoom(val label: String, val span: Duration, val step: Duration, val tick: Duration, val labelEvery: Duration)

private val ZOOMS = listOf(
    Zoom("24 h", Duration.ofHours(24), Duration.ofMinutes(10), Duration.ofHours(1), Duration.ofHours(3)),
    Zoom("6 h", Duration.ofHours(6), Duration.ofMinutes(2), Duration.ofMinutes(15), Duration.ofHours(1)),
    Zoom("1 h", Duration.ofHours(1), Duration.ofSeconds(20), Duration.ofMinutes(5), Duration.ofMinutes(10)),
    Zoom("10 min", Duration.ofMinutes(10), Duration.ofSeconds(5), Duration.ofMinutes(1), Duration.ofMinutes(2)),
)
private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
private val SHORT = DateTimeFormatter.ofPattern("HH:mm")
private val DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy")

@Composable
fun PlaybackScreen(client: IsapiClient, channels: List<Channel>, startIndex: Int, startAt: LocalDateTime? = null) {
    if (channels.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No cameras", color = Color.White) }
        return
    }
    val today = LocalDate.now()
    var index by remember { mutableIntStateOf(startIndex.coerceIn(0, channels.size - 1)) }
    var date by remember { mutableStateOf(startAt?.toLocalDate() ?: today) }
    var pendingStart by remember { mutableStateOf(startAt) }
    var segments by remember { mutableStateOf<List<RecordingSegment>>(emptyList()) }
    var dayEvents by remember { mutableStateOf<List<DvrEvent>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var zoomIdx by remember { mutableIntStateOf(if (startAt != null) 2 else 1) }
    var cursor by remember { mutableStateOf(today.atStartOfDay()) }
    var playFrom by remember { mutableStateOf<LocalDateTime?>(null) }
    var lastMove by remember { mutableLongStateOf(0L) }
    var controls by remember { mutableStateOf(true) }
    var activity by remember { mutableLongStateOf(0L) }
    var swallowUp by remember { mutableStateOf(false) }
    val ch = channels[index]
    val dayStart = date.atStartOfDay()
    val dayEnd = date.atTime(23, 59, 59)
    // Events for this camera: the DVR's alarm log plus any recordings the DVR itself typed as events.
    val events = remember(dayEvents, segments, ch.number) {
        (dayEvents.filter { it.channel == ch.number }.map { it.time to (it.end ?: it.time.plusSeconds(10)) } +
            segments.filter { it.isEvent }.map { it.start to it.end }).sortedBy { it.first }
    }

    fun startAt(t: LocalDateTime) {
        // Read the state now, not the value captured at composition, so it works right after a search.
        val list = segments
        val seg = list.firstOrNull { !t.isBefore(it.start) && t.isBefore(it.end) } ?: list.firstOrNull { it.start.isAfter(t) }
        if (seg == null) {
            message = "No recording after ${t.format(SHORT)}"
            return
        }
        val from = if (t.isBefore(seg.start)) seg.start else t
        message = null
        cursor = from
        lastMove = 0
        playFrom = from
    }

    LaunchedEffect(ch.number, date) {
        loading = true
        message = null
        segments = emptyList()
        playFrom = null
        try {
            val found = client.searchDay(ch.number, date)
            segments = found
            val wanted = pendingStart
            if (found.isEmpty()) {
                message = "No recordings for this camera on ${date.format(DAY)}"
            } else if (wanted != null && wanted.toLocalDate() == date) {
                pendingStart = null
                startAt(wanted)
            } else {
                val begin = if (date == today) {
                    val last = found.last()
                    maxOf(last.start, last.end.minusMinutes(5))
                } else found.first().start
                startAt(begin)
            }
        } catch (e: Exception) {
            message = e.userMessage()
        }
        loading = false
    }
    // The alarm log covers all cameras, so it is fetched once per day, not per camera.
    LaunchedEffect(date) {
        dayEvents = emptyList()
        dayEvents = runCatching { client.searchEvents(date) }.getOrDefault(emptyList())
    }

    val url = playFrom?.let { client.playbackUrl(ch.number, it, dayEnd) }
    val handle = rememberRtspPlayerOrNull(url, live = false)
    var playhead by remember { mutableStateOf<LocalDateTime?>(null) }
    LaunchedEffect(handle) {
        playhead = null
        val from = playFrom ?: return@LaunchedEffect
        while (true) {
            if (handle != null && handle.state == PlayState.READY) {
                val p = from.plusNanos(handle.positionMs * 1_000_000)
                playhead = p
                // The cursor follows playback unless the user moved it in the last 4 s.
                if (System.currentTimeMillis() - lastMove > 4000) cursor = p
            }
            delay(500)
        }
    }

    // Controls fade out after 6 s while a recording is playing; any key brings them back.
    val isPlaying = handle?.playing == true
    LaunchedEffect(activity, isPlaying) {
        controls = true
        if (isPlaying) { delay(6000); controls = false }
    }

    fun jump(seconds: Long) = startAt((playhead ?: cursor).plusSeconds(seconds).coerceIn(dayStart, dayEnd))
    fun changeCamera(d: Int) { index = (index + d + channels.size) % channels.size }

    val timelineFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { timelineFocus.requestFocus() } }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyUp && swallowUp) { swallowUp = false; return@onPreviewKeyEvent true }
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val wasHidden = !controls
                activity = System.nanoTime()
                when (ev.key) {
                    Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> { handle?.togglePause(); true }
                    Key.MediaFastForward -> { jump(30); true }
                    Key.MediaRewind -> { jump(-30); true }
                    Key.ChannelUp -> { changeCamera(-1); true }
                    Key.ChannelDown -> { changeCamera(1); true }
                    // The first key on a hidden overlay only shows it.
                    else -> if (wasHidden && ev.key != Key.Back) { swallowUp = true; true } else false
                }
            }
    ) {
        PlayerSurface(
            handle, Modifier.fillMaxSize(),
            idleText = if (loading) "Searching recordings…" else (message ?: ""),
        )

        // Top: camera, date and the time being played.
        Row(
            Modifier.fillMaxWidth().alpha(if (controls) 1f else 0f).background(TopScrim)
                .padding(start = 36.dp, end = 36.dp, top = 22.dp, bottom = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Chip("PLAYBACK", Accent)
            Text("${ch.number}. ${ch.name}", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(date.format(DAY), color = Muted, fontSize = 16.sp)
            if (events.isNotEmpty()) Chip("${events.size} events", Color(0x99E5533D))
            Spacer(Modifier.weight(1f))
            when {
                handle != null && !handle.wantPlaying -> Chip("PAUSED")
                handle?.playing == true -> Chip("▶ PLAYING", Color(0x5532A852))
                else -> {}
            }
            (playhead ?: playFrom)?.let {
                Text(it.format(TIME), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
        }

        if (message != null && handle != null) {
            Text(
                message!!, color = Color.White, fontSize = 15.sp,
                modifier = Modifier.align(Alignment.Center)
                    .background(Color(0xCC000000), RoundedCornerShape(10.dp)).padding(horizontal = 18.dp, vertical = 10.dp),
            )
        }

        // Bottom: timeline and controls.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().alpha(if (controls) 1f else 0f)
                .background(BottomScrim).padding(start = 36.dp, end = 36.dp, top = 56.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Timeline(
                segments = segments,
                events = events,
                cursor = cursor,
                playhead = playhead,
                dayStart = dayStart,
                dayEnd = dayEnd,
                zoom = ZOOMS[zoomIdx],
                modifier = Modifier.focusRequester(timelineFocus),
                onMove = { steps, fast ->
                    val step = ZOOMS[zoomIdx].step.multipliedBy(if (fast) 4L else 1L).multipliedBy(steps.toLong())
                    cursor = cursor.plus(step).coerceIn(dayStart, dayEnd)
                    lastMove = System.currentTimeMillis()
                },
                onSelect = { startAt(cursor) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TvButton("", compact = true, icon = Glyph.PrevEvent) {
                    events.lastOrNull { it.first.isBefore((playhead ?: cursor).minusSeconds(8)) }?.let { startAt(it.first.minusSeconds(5)) }
                        ?: run { message = "No earlier event on this day" }
                }
                TvButton("30 s", compact = true, icon = Glyph.Rewind) { jump(-30) }
                TvButton(
                    "", compact = true,
                    icon = if (handle?.wantPlaying == true) Glyph.Pause else Glyph.Play,
                ) { if (handle == null) startAt(cursor) else handle.togglePause() }
                TvButton("30 s", compact = true, icon = Glyph.Forward) { jump(30) }
                TvButton("", compact = true, icon = Glyph.NextEvent) {
                    events.firstOrNull { it.first.isAfter((playhead ?: cursor).plusSeconds(6)) }?.let { startAt(it.first.minusSeconds(5)) }
                        ?: run { message = "No later event on this day" }
                }
                Spacer(Modifier.width(18.dp))
                TvButton("", compact = true, icon = Glyph.Left) { changeCamera(-1) }
                Text("Camera ${ch.number}", color = Color.White, fontSize = 14.sp)
                TvButton("", compact = true, icon = Glyph.Right) { changeCamera(1) }
                Spacer(Modifier.width(18.dp))
                TvButton("", compact = true, icon = Glyph.Left) { date = date.minusDays(1) }
                Text(date.format(DateTimeFormatter.ofPattern("d MMM")), color = Color.White, fontSize = 14.sp)
                TvButton("", compact = true, icon = Glyph.Right, enabled = date.isBefore(today)) {
                    if (date.isBefore(today)) date = date.plusDays(1)
                }
                TvButton("Today", compact = true, enabled = date != today) { date = today }
                Spacer(Modifier.weight(1f))
                TvButton(ZOOMS[zoomIdx].label, compact = true) { zoomIdx = (zoomIdx + 1) % ZOOMS.size }
            }
            Text(
                "Timeline: ◀ ▶ move cursor (hold = faster)  ·  OK play from cursor  ·  ▼ buttons  ·  CH± camera",
                color = Muted, fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun Timeline(
    segments: List<RecordingSegment>,
    events: List<Pair<LocalDateTime, LocalDateTime>>,
    cursor: LocalDateTime,
    playhead: LocalDateTime?,
    dayStart: LocalDateTime,
    dayEnd: LocalDateTime,
    zoom: Zoom,
    modifier: Modifier,
    onMove: (steps: Int, fast: Boolean) -> Unit,
    onSelect: () -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = Muted, fontSize = 12.sp)
    val cursorStyle = TextStyle(color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold)

    val half = zoom.span.dividedBy(2)
    var winStart = cursor.minus(half)
    if (winStart.isBefore(dayStart)) winStart = dayStart
    var winEnd = winStart.plus(zoom.span)
    if (winEnd.isAfter(dayEnd)) { winEnd = dayEnd.plusSeconds(1); winStart = winEnd.minus(zoom.span).coerceIn(dayStart, dayEnd) }
    val spanSec = Duration.between(winStart, winEnd).seconds.toFloat().coerceAtLeast(1f)
    fun frac(t: LocalDateTime) = (Duration.between(winStart, t).seconds / spanSec).coerceIn(0f, 1f)

    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xCC0B0F16))
            .border(if (focused) 2.dp else 1.dp, if (focused) Color.White else Color(0x33FFFFFF), RoundedCornerShape(10.dp))
            .onKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) {
                    val fast = ev.nativeKeyEvent.repeatCount > 8
                    when (ev.key) {
                        Key.DirectionLeft -> { onMove(-1, fast); true }
                        Key.DirectionRight -> { onMove(1, fast); true }
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> true
                        else -> false
                    }
                } else if (ev.type == KeyEventType.KeyUp) {
                    when (ev.key) {
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { onSelect(); true }
                        else -> false
                    }
                } else false
            }
            .focusable(interactionSource = src)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Canvas(Modifier.fillMaxWidth().height(78.dp)) {
            val w = size.width
            val h = size.height
            val labelH = 18f * density
            val barTop = labelH + 6f * density
            val barH = h - barTop - 4f * density

            // Ticks and time labels.
            val tickSec = zoom.tick.seconds
            val labelSec = zoom.labelEvery.seconds
            val startSec = Duration.between(dayStart, winStart).seconds
            val endSec = Duration.between(dayStart, winEnd).seconds
            var t = (startSec / tickSec + 1) * tickSec
            while (t < endSec) {
                val x = ((t - startSec) / spanSec) * w
                val major = t % labelSec == 0L
                drawRect(
                    if (major) Color(0x99FFFFFF) else Color(0x40FFFFFF),
                    topLeft = Offset(x, barTop - (if (major) 6f else 3f) * density),
                    size = Size(1f * density, barH + (if (major) 6f else 3f) * density),
                )
                if (major) {
                    val text = dayStart.plusSeconds(t).let { if (it.toLocalDate() != dayStart.toLocalDate()) "24:00" else it.format(SHORT) }
                    val layout = measurer.measure(text, labelStyle)
                    val lx = (x - layout.size.width / 2f).coerceIn(0f, w - layout.size.width)
                    drawText(layout, topLeft = Offset(lx, 0f))
                }
                t += tickSec
            }

            // Recordings (blue band) with events (red, full height) on top.
            drawRect(Color(0x22FFFFFF), topLeft = Offset(0f, barTop), size = Size(w, barH))
            for (s in segments) {
                if (!s.end.isAfter(winStart) || !s.start.isBefore(winEnd)) continue
                val x0 = frac(s.start) * w
                val x1 = maxOf(frac(s.end) * w, x0 + 2f)
                drawRect(RecordColor, topLeft = Offset(x0, barTop + barH * 0.3f), size = Size(x1 - x0, barH * 0.4f))
            }
            for ((a, b) in events) {
                if (!b.isAfter(winStart) || !a.isBefore(winEnd)) continue
                val x0 = frac(a) * w
                val x1 = maxOf(frac(b) * w, x0 + 3f * density)
                drawRect(EventColor, topLeft = Offset(x0, barTop), size = Size(x1 - x0, barH))
            }

            // Now playing (green) and the cursor with its time.
            playhead?.let {
                val x = frac(it) * w
                drawRect(PlayheadColor, topLeft = Offset(x - 1.5f * density, barTop), size = Size(3f * density, barH))
            }
            val cx = frac(cursor) * w
            drawRect(Color.White, topLeft = Offset(cx - 1.5f * density, barTop - 4f * density), size = Size(3f * density, barH + 8f * density))
            val tl = measurer.measure(cursor.format(TIME), cursorStyle)
            val pad = 6f * density
            val bw = tl.size.width + pad * 2
            val bx = (cx - bw / 2).coerceIn(0f, w - bw)
            drawRoundRect(Color.White, topLeft = Offset(bx, 0f), size = Size(bw, labelH + 2f * density), cornerRadius = CornerRadius(4f * density))
            drawText(tl, topLeft = Offset(bx + pad, (labelH + 2f * density - tl.size.height) / 2))
        }
    }
}

private fun LocalDateTime.coerceIn(a: LocalDateTime, b: LocalDateTime): LocalDateTime =
    if (isBefore(a)) a else if (isAfter(b)) b else this
