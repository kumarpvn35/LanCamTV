package com.lancam.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lancam.tv.data.ConfigStore
import com.lancam.tv.data.DvrConfig
import com.lancam.tv.net.Channel
import com.lancam.tv.net.DeviceInfo
import com.lancam.tv.net.DvrEvent
import com.lancam.tv.net.IsapiClient
import com.lancam.tv.net.userMessage
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

sealed interface Screen {
    data object Devices : Screen
    data class EditDevice(val index: Int?) : Screen
    data object Home : Screen
    data class Live(val index: Int) : Screen
    data class Multi(val layout: Int) : Screen
    data class Playback(val index: Int, val at: LocalDateTime? = null) : Screen
    data object Events : Screen
    data object Settings : Screen
}

private val ALERT_TIME = DateTimeFormatter.ofPattern("HH:mm:ss")

@Composable
fun AppRoot(store: ConfigStore) {
    var devices by remember { mutableStateOf(store.load()) }
    var current by remember { mutableIntStateOf(store.currentIndex().coerceIn(0, maxOf(0, devices.size - 1))) }
    val cfg: DvrConfig? = devices.getOrNull(current)
    // The app opens on the 4-camera view; Back from there goes to the home screen.
    var screen by remember { mutableStateOf<Screen>(if (cfg == null) Screen.EditDevice(null) else Screen.Multi(4)) }
    var backStack by remember { mutableStateOf(if (cfg == null) emptyList() else listOf<Screen>(Screen.Home)) }

    /** Open [next]; Back returns here. Going to a screen already on the stack unwinds to it (no loops). */
    fun go(next: Screen) {
        val at = backStack.indexOf(next)
        if (at >= 0) backStack = backStack.take(at) else backStack = backStack + screen
        screen = next
    }
    /** Start over at [next], e.g. after picking or saving a DVR. */
    fun reset(next: Screen) {
        backStack = if (next == Screen.Home || next is Screen.EditDevice) emptyList() else listOf(Screen.Home)
        screen = next
    }

    val client = remember(cfg) { cfg?.let { IsapiClient(it) } }
    var info by remember(cfg) { mutableStateOf<DeviceInfo?>(null) }
    var channels by remember(cfg) { mutableStateOf<List<Channel>>(emptyList()) }
    var loadError by remember(cfg) { mutableStateOf<String?>(null) }
    var loading by remember(cfg) { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var alertsOn by remember { mutableStateOf(store.alertsEnabled()) }
    var alert by remember { mutableStateOf<DvrEvent?>(null) }
    var alertTick by remember { mutableIntStateOf(0) }
    var liveCamera by remember { mutableStateOf<Int?>(null) } // camera number shown full screen
    var swallowUp by remember { mutableStateOf(false) }

    LaunchedEffect(client, reload) {
        if (client == null) return@LaunchedEffect
        loading = true
        loadError = null
        try {
            info = client.deviceInfo()
            channels = client.channels()
        } catch (e: Exception) {
            loadError = e.userMessage()
        }
        loading = false
    }

    // Live alerts from the DVR while the app is open; the same camera + type is shown at most every 30 s.
    LaunchedEffect(client, alertsOn, loadError) {
        if (client == null || !alertsOn || loadError != null) return@LaunchedEffect
        val lastShown = HashMap<String, Long>()
        client.alerts().collect { e ->
            val k = "${e.channel}-${e.label}"
            val now = System.currentTimeMillis()
            if (now - (lastShown[k] ?: 0L) < 30_000) return@collect
            lastShown[k] = now
            if (e.channel != null && e.channel == liveCamera && screen is Screen.Live) return@collect
            alert = e
            alertTick++
        }
    }
    LaunchedEffect(alertTick) { if (alert != null) { delay(10_000); alert = null } }

    fun saveDevices(list: List<DvrConfig>, select: Int) {
        devices = list
        current = select.coerceIn(0, maxOf(0, list.size - 1))
        store.save(list)
        store.setCurrent(current)
    }

    val canGoBack = when (val s = screen) {
        Screen.Home -> false
        is Screen.EditDevice -> cfg != null || s.index != null
        else -> true
    }
    BackHandler(enabled = canGoBack) {
        val prev = backStack.lastOrNull()
        if (prev != null) {
            backStack = backStack.dropLast(1)
            screen = prev
        } else {
            screen = when (screen) {
                is Screen.EditDevice -> if (devices.isEmpty()) Screen.EditDevice(null) else Screen.Devices
                else -> Screen.Home
            }
        }
    }

    val alertIndex = alert?.channel?.let { n -> channels.indexOfFirst { it.number == n } }?.takeIf { it >= 0 }
    // OK opens the alerting camera from screens where that doesn't interrupt typing or a recording.
    val alertActionable = alertIndex != null && (screen is Screen.Home || screen is Screen.Multi || screen is Screen.Live)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyUp && swallowUp) { swallowUp = false; return@onPreviewKeyEvent true }
                val ok = ev.key == Key.DirectionCenter || ev.key == Key.Enter || ev.key == Key.NumPadEnter
                if (ok && ev.type == KeyEventType.KeyDown && alertActionable) {
                    go(Screen.Live(alertIndex!!))
                    alert = null
                    swallowUp = true
                    true
                } else false
            }
    ) {
        when (val s = screen) {
            Screen.Devices -> DevicesScreen(
                devices = devices,
                current = current,
                onSelect = { saveDevices(devices, it); reset(Screen.Multi(4)) },
                onEdit = { go(Screen.EditDevice(it)) },
                onDelete = { i ->
                    val list = devices.toMutableList().also { it.removeAt(i) }
                    saveDevices(list, 0)
                    if (list.isEmpty()) reset(Screen.EditDevice(null))
                },
            )
            is Screen.EditDevice -> EditDeviceScreen(
                initial = s.index?.let { devices.getOrNull(it) },
                onSave = { newCfg ->
                    val list = devices.toMutableList()
                    val idx = if (s.index != null && s.index < list.size) {
                        list[s.index] = newCfg; s.index
                    } else {
                        list += newCfg; list.size - 1
                    }
                    saveDevices(list, idx)
                    reload++
                    reset(Screen.Multi(4))
                },
                onCancel = if (devices.isNotEmpty()) ({ go(Screen.Devices) }) else null,
            )
            Screen.Home -> HomeScreen(
                client = client!!,
                info = info,
                channels = channels,
                loading = loading,
                error = loadError,
                onRetry = { reload++ },
                onLive = { go(Screen.Live(it)) },
                onMulti = { go(Screen.Multi(it)) },
                onPlayback = { go(Screen.Playback(it)) },
                onEvents = { go(Screen.Events) },
                onSettings = { go(Screen.Settings) },
                onDevices = { go(Screen.Devices) },
            )
            // Keyed so that an alert for another camera opens a fresh live screen on that camera.
            is Screen.Live -> key(s) {
                LiveScreen(
                    client = client!!,
                    channels = channels,
                    startIndex = s.index,
                    onPlayback = { go(Screen.Playback(it)) },
                    onMulti = { go(Screen.Multi(4)) },
                    onCameraChange = { liveCamera = it },
                )
            }
            is Screen.Multi -> MultiViewScreen(
                client = client!!,
                channels = channels,
                initialLayout = s.layout,
                onOpen = { go(Screen.Live(it)) },
            )
            is Screen.Playback -> key(s) {
                PlaybackScreen(client = client!!, channels = channels, startIndex = s.index, startAt = s.at)
            }
            Screen.Events -> EventsScreen(
                client = client!!,
                channels = channels,
                onPlay = { idx, at -> go(Screen.Playback(idx, at)) },
            )
            Screen.Settings -> SettingsScreen(
                client = client!!,
                info = info,
                alertsOn = alertsOn,
                onToggleAlerts = { alertsOn = !alertsOn; store.setAlertsEnabled(alertsOn) },
                onEdit = { go(Screen.EditDevice(current)) },
                onDevices = { go(Screen.Devices) },
            )
        }

        alert?.let { a ->
            val cam = alertIndex?.let { channels[it] }
            Row(
                Modifier.align(Alignment.TopEnd).padding(top = 90.dp, end = 32.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Color(0xF0161B24)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (cam != null) {
                    Box(Modifier.width(160.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
                        SnapshotImage(client!!, cam.number, Modifier.fillMaxSize())
                    }
                }
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.clip(RoundedCornerShape(5.dp)).background(EventColor).padding(horizontal = 8.dp, vertical = 2.dp)) {
                            Text(a.label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(a.time.format(ALERT_TIME), color = Muted, fontSize = 14.sp)
                    }
                    Text(
                        cam?.let { "${it.number}. ${it.name}" } ?: a.channel?.let { "Camera $it" } ?: "DVR",
                        color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                    )
                    Text(if (alertActionable) "OK: watch now" else "Shown for 10 s", color = Muted, fontSize = 13.sp)
                }
            }
        }
    }
}
