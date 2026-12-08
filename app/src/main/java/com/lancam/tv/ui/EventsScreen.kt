package com.lancam.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lancam.tv.net.Channel
import com.lancam.tv.net.DvrEvent
import com.lancam.tv.net.IsapiClient
import com.lancam.tv.net.userMessage
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val EV_TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
private val EV_DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy")

/** One day's detection events from the DVR's alarm log, newest first. OK plays the recording. */
@Composable
fun EventsScreen(
    client: IsapiClient,
    channels: List<Channel>,
    onPlay: (channelIndex: Int, at: LocalDateTime) -> Unit,
) {
    val today = LocalDate.now()
    var date by remember { mutableStateOf(today) }
    var camFilter by remember { mutableIntStateOf(-1) } // -1 = all cameras, else index into channels
    var events by remember { mutableStateOf<List<DvrEvent>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val firstRow = remember { FocusRequester() }
    val dayButton = remember { FocusRequester() }

    LaunchedEffect(date) {
        events = null
        error = null
        try {
            events = client.searchEvents(date).sortedByDescending { it.time }
        } catch (e: Exception) {
            error = e.userMessage()
        }
    }
    // Events without a camera (e.g. an alarm input) still show under "All cameras".
    val shown = events?.filter { e -> camFilter < 0 || e.channel == channels[camFilter].number }
    LaunchedEffect(shown?.isNotEmpty()) {
        runCatching { if (shown?.isNotEmpty() == true) firstRow.requestFocus() else dayButton.requestFocus() }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 28.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Events", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.width(12.dp))
            Text(date.format(EV_DAY), color = Muted, fontSize = 16.sp)
            shown?.let { Chip("${it.size}", Color(0x99E5533D)) }
            Spacer(Modifier.weight(1f))
            Clock()
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton("", compact = true, icon = Glyph.Left, modifier = Modifier.focusRequester(dayButton)) { date = date.minusDays(1) }
            Text("Day", color = Color.White, fontSize = 14.sp)
            TvButton("", compact = true, icon = Glyph.Right, enabled = date.isBefore(today)) {
                if (date.isBefore(today)) date = date.plusDays(1)
            }
            TvButton("Today", compact = true, enabled = date != today) { date = today }
            Spacer(Modifier.width(18.dp))
            TvButton("All cameras", compact = true, selected = camFilter < 0) { camFilter = -1 }
            channels.forEachIndexed { i, c ->
                TvButton("${c.number}. ${c.name}", compact = true, selected = camFilter == i) { camFilter = i }
            }
        }
        Spacer(Modifier.height(16.dp))
        when {
            error != null -> Column {
                Text("Couldn't read the DVR's event log", color = Color.White, fontSize = 18.sp)
                Text(error!!, color = EventColor, fontSize = 15.sp)
            }
            shown == null -> Text("Reading the DVR's event log…", color = Muted, fontSize = 17.sp)
            shown.isEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("No events on ${date.format(EV_DAY)}", color = Color.White, fontSize = 18.sp)
                Text(
                    "Events come from the DVR's alarm log. If you expected some, check that motion detection " +
                        "(or line crossing / intrusion) is switched on for the cameras in the DVR's Event settings.",
                    color = Muted, fontSize = 14.sp,
                )
            }
            else -> LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 6.dp, horizontal = 4.dp),
            ) {
                itemsIndexed(shown, key = { i, e -> "${e.time}-${e.channel}-${e.type}-$i" }) { i, e ->
                    val idx = channels.indexOfFirst { it.number == e.channel }
                    EventRow(
                        client, e, channels.getOrNull(idx),
                        modifier = if (i == 0) Modifier.focusRequester(firstRow) else Modifier,
                        onClick = { if (idx >= 0) onPlay(idx, e.time.minusSeconds(5)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun EventRow(client: IsapiClient, e: DvrEvent, ch: Channel?, modifier: Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .focusRing(focused, grow = false)
            .background(if (focused) PanelLight else Panel)
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text(e.time.format(EV_TIME), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(110.dp))
        Box(Modifier.clip(RoundedCornerShape(6.dp)).background(EventColor).padding(horizontal = 10.dp, vertical = 3.dp)) {
            Text(e.label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(
            ch?.let { "${it.number}. ${it.name}" } ?: e.channel?.let { "Camera $it" } ?: "DVR",
            color = Color.White, fontSize = 17.sp, modifier = Modifier.weight(1f),
        )
        e.end?.let {
            val secs = Duration.between(e.time, it).seconds
            if (secs > 0) Text(if (secs >= 60) "${secs / 60} min ${secs % 60} s" else "$secs s", color = Muted, fontSize = 14.sp)
        }
        Text(if (focused && ch != null) "OK: play" else "", color = Muted, fontSize = 13.sp, modifier = Modifier.width(70.dp))
        // A current picture of that camera, to recognise it at a glance (the DVR keeps no event stills).
        if (focused && ch != null) {
            Box(Modifier.width(120.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp)).background(Color.Black)) {
                SnapshotImage(client, ch.number, Modifier.fillMaxSize())
            }
        }
    }
}
