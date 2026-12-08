package com.lancam.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lancam.tv.data.DvrConfig
import com.lancam.tv.net.IsapiClient
import com.lancam.tv.net.userMessage
import kotlinx.coroutines.launch

@Composable
fun DevicesScreen(
    devices: List<DvrConfig>,
    current: Int,
    onSelect: (Int) -> Unit,
    onEdit: (Int?) -> Unit,
    onDelete: (Int) -> Unit,
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Column(Modifier.fillMaxSize().padding(48.dp)) {
        Text("DVRs", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(Modifier.height(20.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(devices) { i, d ->
                Row(
                    Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(12.dp)).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(d.name + if (i == current) "  (current)" else "", color = Color.White, fontSize = 20.sp)
                        Text("${d.host}  ·  HTTP ${d.httpPort}  ·  RTSP ${d.rtspPort}  ·  ${d.username}", color = Muted, fontSize = 14.sp)
                    }
                    TvButton("Open", Modifier.then(if (i == 0) Modifier.focusRequester(first) else Modifier)) { onSelect(i) }
                    Spacer(Modifier.width(10.dp))
                    TvButton("Edit") { onEdit(i) }
                    Spacer(Modifier.width(10.dp))
                    TvButton("Remove") { onDelete(i) }
                }
            }
            item {
                TvButton("+ Add DVR", Modifier.then(if (devices.isEmpty()) Modifier.focusRequester(first) else Modifier)) { onEdit(null) }
            }
        }
    }
}

@Composable
fun EditDeviceScreen(initial: DvrConfig?, onSave: (DvrConfig) -> Unit, onCancel: (() -> Unit)?) {
    var name by remember { mutableStateOf(initial?.name ?: "Home DVR") }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var httpPort by remember { mutableStateOf((initial?.httpPort ?: 80).toString()) }
    var rtspPort by remember { mutableStateOf((initial?.rtspPort ?: 554).toString()) }
    var user by remember { mutableStateOf(initial?.username ?: "admin") }
    var pass by remember { mutableStateOf(initial?.password ?: "") }
    var status by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

    fun build(): DvrConfig? {
        val hp = httpPort.trim().toIntOrNull()
        val rp = rtspPort.trim().toIntOrNull()
        if (host.isBlank() || hp == null || rp == null || user.isBlank()) {
            status = "Fill in the address, both ports and the username."
            failed = true
            return null
        }
        return DvrConfig(name.trim().ifEmpty { "DVR" }, host.trim(), hp, rp, user.trim(), pass)
    }

    fun testThenSave() {
        val c = build() ?: return
        busy = true
        status = "Connecting to ${c.host}…"
        scope.launch {
            try {
                val info = IsapiClient(c).deviceInfo()
                status = "Connected: ${info.name} ${info.model}"
                failed = false
                onSave(c)
            } catch (e: Exception) {
                status = e.userMessage()
                failed = true
            }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 64.dp, vertical = 32.dp).verticalScroll(rememberScrollState())) {
        Text(if (initial == null) "Add your DVR" else "Edit DVR", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text(
            "Use the DVR's local IP address and the same username and password you use in the mobile app or the DVR's web page. Everything stays on your home network.",
            color = Muted, fontSize = 15.sp,
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Field("Name", name, Modifier.weight(1f).focusRequester(first)) { name = it }
            Field("IP address (e.g. 192.168.1.64)", host, Modifier.weight(1f), KeyboardType.Uri) { host = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Field("HTTP port", httpPort, Modifier.weight(1f), KeyboardType.Number) { httpPort = it }
            Field("RTSP port", rtspPort, Modifier.weight(1f), KeyboardType.Number) { rtspPort = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Field("Username", user, Modifier.weight(1f)) { user = it }
            Field("Password", pass, Modifier.weight(1f), KeyboardType.Password, password = true) { pass = it }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TvButton(if (busy) "Connecting…" else "Connect & save", enabled = !busy) { testThenSave() }
            if (failed && status != null && !busy) TvButton("Save anyway") { build()?.let(onSave) }
            if (onCancel != null) TvButton("Cancel") { onCancel() }
        }
        status?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = if (failed) EventColor else Color(0xFF6FCF97), fontSize = 16.sp)
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    modifier: Modifier,
    type: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = type),
        modifier = modifier.padding(vertical = 6.dp),
    )
}
