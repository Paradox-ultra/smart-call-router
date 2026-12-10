package com.paradox.smartcallrouter.presentation.diagnostics

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.paradox.smartcallrouter.domain.model.DeviceRole
import com.paradox.smartcallrouter.domain.routing.CallRoutingPolicy
import com.paradox.smartcallrouter.presentation.MainViewModel
import com.paradox.smartcallrouter.presentation.components.KeyValue
import com.paradox.smartcallrouter.presentation.components.SectionCard
import com.paradox.smartcallrouter.presentation.components.SwitchRow
import com.paradox.smartcallrouter.presentation.theme.StatusColors

@Composable
fun DiagnosticsScreen(vm: MainViewModel, modifier: Modifier) {
    val ctx = LocalContext.current
    val devices by vm.devices.collectAsState()
    val call by vm.call.collectAsState()
    val log by vm.log.collectAsState()
    val control by vm.callControl.collectAsState()
    val btPerm by vm.btPermission.collectAsState()
    val bound by vm.serviceBound.collectAsState()
    val everBound by vm.everBound.collectAsState()
    val linked by vm.linked.collectAsState()
    val settings by vm.settings.collectAsState()
    val phone = vm.phoneInfo()

    val report = buildString {
        appendLine("Smart Call Router diagnostics")
        appendLine("Device: ${phone.model}, ${phone.android}")
        appendLine("Bluetooth permission: $btPerm")
        appendLine("Call access (MANAGE_ONGOING_CALLS via watch companion): $control")
        appendLine("Linked companion devices: ${linked.size}")
        appendLine("InCallService bound now: $bound; bound at least once since app start: $everBound")
        appendLine("Endpoint API: ${if (Build.VERSION.SDK_INT >= 34) "CallEndpoint (API 34+)" else "CallAudioState (API 31-33)"}")
        appendLine()
        appendLine("Paired devices:")
        devices.forEach {
            appendLine("- ${it.name} [${it.role}${if (it.role == DeviceRole.UNASSIGNED) ", looks like ${it.suggestedRole}" else ""}] " +
                "acl=${it.aclConnected} calls=${it.callProfileConnected} media=${it.mediaProfileConnected} linked=${it.companionLinked}")
        }
        appendLine()
        appendLine("Call: ${call.phase}, emergency=${call.isEmergency}")
        appendLine("Available call endpoints: ${call.available.joinToString { "${it.type}:${it.name}" }.ifBlank { "none (no call)" }}")
        appendLine("Current endpoint: ${call.current?.let { "${it.type}:${it.name}" } ?: "none"}")
        appendLine("Last decision: ${call.lastDecision.ifBlank { "none" }}")
        appendLine("Last switch: ${call.switchStatus} → ${call.switchTarget?.let { CallRoutingPolicy.label(it) } ?: "-"}")
        appendLine("Settings: $settings")
        appendLine()
        appendLine("Events:")
        log.forEach { appendLine("${it.clock} ${it.message}") }
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionCard("Capabilities") {
            KeyValue("Phone", "${phone.model} · ${phone.android}")
            KeyValue("Nearby devices permission", if (btPerm) "Granted" else "Missing", if (btPerm) StatusColors.ok else StatusColors.warn)
            KeyValue("Call access (watch companion)", if (control) "Granted" else "Not granted", if (control) StatusColors.ok else StatusColors.warn)
            KeyValue("Attached to a call this session", if (everBound) "Yes" else "Not yet — make or receive a call", if (everBound) StatusColors.ok else StatusColors.neutral)
            KeyValue("Default dialer role", "Not needed (Samsung's phone app stays)")
            KeyValue("Earbud battery level", "Not available to third-party apps")
            if (!control) Text(
                "Without call access Android doesn't let any normal app change call audio. Link the watch in Devices. " +
                    "If linking succeeds but access stays off, your phone's build may block the watch-companion role; " +
                    "the manual workaround is to turn off \"Phone calls\" for the watch in Bluetooth settings (the watch then can't answer).",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        SectionCard("Live call") {
            KeyValue("State", call.phase.name)
            KeyValue("Current endpoint", call.current?.let { CallRoutingPolicy.label(it) } ?: "—")
            KeyValue("Available endpoints", call.available.joinToString { CallRoutingPolicy.label(it) }.ifBlank { "—" })
            KeyValue("Last decision", call.lastDecision.ifBlank { "—" })
            KeyValue("Requested / confirmed", "${call.switchStatus}")
        }

        SectionCard("Event log") {
            SwitchRow("Diagnostics logging", "Also keep events in a private file across restarts.", settings.diagnosticsLogging) { v ->
                vm.updateSettings { it.copy(diagnosticsLogging = v) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Smart Call Router diagnostics", report))
                }) { Text("Copy report") }
                OutlinedButton(onClick = { vm.clearLog() }) { Text("Clear log") }
            }
            if (log.isEmpty()) Text("No events.", style = MaterialTheme.typography.bodySmall)
            log.reversed().forEach {
                Row {
                    Text(it.clock, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(64.dp))
                    Text(it.message, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
