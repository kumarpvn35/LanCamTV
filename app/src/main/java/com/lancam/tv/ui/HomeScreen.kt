package com.lancam.tv.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lancam.tv.net.Channel
import com.lancam.tv.net.DeviceInfo
import com.lancam.tv.net.IsapiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(
    client: IsapiClient,
    info: DeviceInfo?,
    channels: List<Channel>,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onLive: (Int) -> Unit,
    onMulti: (Int) -> Unit,
    onPlayback: (Int) -> Unit,
    onEvents: () -> Unit,
    onSettings: () -> Unit,
    onDevices: () -> Unit,
) {
    val firstCard = remember { FocusRequester() }
    val firstButton = remember { FocusRequester() }
    LaunchedEffect(channels.isEmpty()) {
        runCatching { if (channels.isNotEmpty()) firstCard.requestFocus() else firstButton.requestFocus() }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(info?.name ?: client.cfg.name, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(
                    listOfNotNull(info?.model?.takeIf { it.isNotEmpty() }, client.cfg.host, "${channels.size} cameras").joinToString("  ·  "),
                    color = Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Clock()
        }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TvButton("Multi-view", Modifier.focusRequester(firstButton), icon = Glyph.Grid) { onMulti(4) }
            TvButton("Playback", icon = Glyph.Rewind) { onPlayback(0) }
            TvButton("Events", icon = Glyph.NextEvent) { onEvents() }
            TvButton("Settings") { onSettings() }
            TvButton("DVRs") { onDevices() }
        }
        Spacer(Modifier.height(16.dp))
        when {
            error != null -> Column {
                Text(error, color = EventColor, fontSize = 18.sp)
                Spacer(Modifier.height(12.dp))
                TvButton("Try again") { onRetry() }
            }
            loading && channels.isEmpty() -> Text("Loading cameras…", color = Muted, fontSize = 18.sp)
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(6.dp),
            ) {
                itemsIndexed(channels, key = { _, c -> c.number }) { i, ch ->
                    CameraCard(
                        client, ch,
                        modifier = if (i == 0) Modifier.focusRequester(firstCard) else Modifier,
                        onClick = { onLive(i) },
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun CameraCard(client: IsapiClient, ch: Channel, modifier: Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    Column(
        modifier
            .focusRing(focused)
            .background(Panel)
            .clickable(interactionSource = src, indication = null, onClick = onClick)
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
            SnapshotImage(client, ch.number, Modifier.fillMaxSize())
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${ch.number}. ${ch.name}",
                color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Text(if (focused) "OK: live" else "", color = Muted, fontSize = 13.sp)
        }
    }
}

/** Still picture from the DVR, refreshed every 20 seconds while on screen. */
@Composable
fun SnapshotImage(client: IsapiClient, channel: Int, modifier: Modifier) {
    val bmp by produceState<ImageBitmap?>(null, client, channel) {
        while (true) {
            val next = runCatching {
                val bytes = client.snapshot(channel)
                withContext(Dispatchers.Default) { decodeScaled(bytes, 480)?.asImageBitmap() }
            }.getOrNull()
            if (next != null) value = next
            delay(20_000)
        }
    }
    val b = bmp
    if (b != null) {
        Image(b, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    } else {
        Box(modifier, contentAlignment = Alignment.Center) { Text("No preview", color = Muted, fontSize = 13.sp) }
    }
}

private fun decodeScaled(bytes: ByteArray, targetWidth: Int): android.graphics.Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}
