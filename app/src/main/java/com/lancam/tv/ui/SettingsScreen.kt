package com.lancam.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lancam.tv.net.DeviceInfo
import com.lancam.tv.net.Hdd
import com.lancam.tv.net.IsapiClient
import com.lancam.tv.net.userMessage

@Composable
fun SettingsScreen(
    client: IsapiClient,
    info: DeviceInfo?,
    alertsOn: Boolean,
    onToggleAlerts: () -> Unit,
    onEdit: () -> Unit,
    onDevices: () -> Unit,
) {
    var hdds by remember { mutableStateOf<List<Hdd>?>(null) }
    var hddError by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { first.requestFocus() }
        try { hdds = client.storage() } catch (e: Exception) { hddError = e.userMessage() }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(48.dp)) {
        Text("Settings", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton("Edit connection", Modifier.focusRequester(first)) { onEdit() }
            TvButton("Manage DVRs") { onDevices() }
            TvButton(if (alertsOn) "Motion pop-ups: On" else "Motion pop-ups: Off", selected = alertsOn) { onToggleAlerts() }
        }
        Text(
            "Motion pop-ups appear while LanCam TV is open, when the DVR reports motion, line crossing or intrusion.",
            color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp),
        )
        Spacer(Modifier.height(24.dp))
        Section("Device") {
            Line("Name", info?.name ?: "—")
            Line("Model", info?.model ?: "—")
            Line("Serial number", info?.serial ?: "—")
            Line("Firmware", info?.firmware ?: "—")
            Line("MAC address", info?.mac ?: "—")
            Line("Address", "${client.cfg.host}  (HTTP ${client.cfg.httpPort}, RTSP ${client.cfg.rtspPort})")
            Line("User", client.cfg.username)
        }
        Spacer(Modifier.height(16.dp))
        Section("Storage") {
            when {
                hddError != null -> Text(hddError!!, color = EventColor, fontSize = 15.sp)
                hdds == null -> Text("Loading…", color = Muted, fontSize = 15.sp)
                hdds!!.isEmpty() -> Text("No hard disks reported", color = Muted, fontSize = 15.sp)
                else -> hdds!!.forEach { d ->
                    val usedPct = if (d.capacityMb > 0) 100 * (d.capacityMb - d.freeMb) / d.capacityMb else 0
                    Line(
                        "${d.name} #${d.id}",
                        "${d.status} · ${"%.2f".format(d.capacityMb / 1_048_576.0)} TB · $usedPct% used · ${"%.0f".format(d.freeMb / 1024.0)} GB free",
                    )
                }
            }
        }
    }
}

/** Sections take D-pad focus so ▲▼ can reach (and scroll to) everything on the page. */
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    Column(
        Modifier
            .fillMaxWidth()
            .focusable(interactionSource = src)
            .border(if (focused) 2.dp else 0.dp, if (focused) Color.White else Color.Transparent, RoundedCornerShape(12.dp))
            .background(Panel, RoundedCornerShape(12.dp))
            .padding(18.dp)
    ) {
        Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.padding(vertical = 3.dp)) {
        Text(label, color = Muted, fontSize = 15.sp, modifier = Modifier.width(200.dp))
        Text(value, color = Color.White, fontSize = 15.sp)
    }
}
