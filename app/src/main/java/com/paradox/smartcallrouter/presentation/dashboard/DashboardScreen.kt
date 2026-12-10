package com.paradox.smartcallrouter.presentation.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.paradox.smartcallrouter.domain.model.BtDevice
import com.paradox.smartcallrouter.domain.model.CallPhase
import com.paradox.smartcallrouter.domain.model.DeviceRole
import com.paradox.smartcallrouter.domain.model.EndpointType
import com.paradox.smartcallrouter.domain.model.LiveCallState
import com.paradox.smartcallrouter.domain.model.SwitchStatus
import com.paradox.smartcallrouter.presentation.MainViewModel
import com.paradox.smartcallrouter.presentation.Tab
import com.paradox.smartcallrouter.presentation.components.KeyValue
import com.paradox.smartcallrouter.presentation.components.PillRow
import com.paradox.smartcallrouter.presentation.components.SectionCard
import com.paradox.smartcallrouter.presentation.components.StatusPill
import com.paradox.smartcallrouter.presentation.theme.StatusColors

private data class Banner(val title: String, val detail: String, val color: Color)

@Composable
fun DashboardScreen(vm: MainViewModel, modifier: Modifier, onGrantPermissions: () -> Unit, onOpen: (Tab) -> Unit) {
    val devices by vm.devices.collectAsState()
    val btOn by vm.bluetoothOn.collectAsState()
    val btPerm by vm.btPermission.collectAsState()
    val call by vm.call.collectAsState()
    val control by vm.callControl.collectAsState()
    val log by vm.log.collectAsState()
    val phone = remember { vm.phoneInfo() }

    val earbuds = devices.filter { it.role == DeviceRole.EARBUDS }
    val watches = devices.filter { it.role == DeviceRole.WATCH || it.companionLinked }
    val earbudsReady = earbuds.any { it.callProfileConnected }
    val watchConnected = watches.any { it.callProfileConnected || it.aclConnected }
    val onWatch = call.current?.let { it.type == EndpointType.BLUETOOTH && vm.g.roleOf(it) == DeviceRole.WATCH } == true
    val earbudsNeedTag = earbuds.isEmpty() && devices.isNotEmpty()
    val watchNeedsTag = watches.isEmpty() && devices.isNotEmpty()

    val banner = when {
        !btPerm -> Banner("Bluetooth access needed", "Allow Nearby devices so the app can see your earbuds and watch.", StatusColors.warn)
        !btOn -> Banner("Bluetooth is off", "Turn Bluetooth on to use earbuds and the watch.", StatusColors.warn)
        !control -> Banner("Setup needed", "Link your watch below so Android lets the app manage call audio.", StatusColors.warn)
        call.phase == CallPhase.ACTIVE || call.phase == CallPhase.DIALING -> when {
            call.isEmergency -> Banner("Emergency call", "Routing is hands-off.", StatusColors.neutral)
            onWatch -> Banner("Audio is on the watch", "Moving it to your earbuds or phone…", StatusColors.bad)
            call.switchStatus == SwitchStatus.REQUESTED -> Banner("Switching…", "Waiting for Android to confirm the new route.", StatusColors.warn)
            call.switchStatus == SwitchStatus.FAILED -> Banner("Route not confirmed", call.lastDecision, StatusColors.bad)
            call.current != null -> Banner("On a call: ${routeName(vm, call)}", call.lastDecision, StatusColors.ok)
            else -> Banner("On a call", "Waiting for Android to report the audio route.", StatusColors.neutral)
        }
        call.phase == CallPhase.RINGING -> Banner("Incoming call", "Answer on watch or phone. Audio → ${if (earbudsReady) "earbuds" else "phone"}.", StatusColors.neutral)
        earbudsReady -> Banner("Ready — Earbuds preferred", if (watchConnected) "Watch connected — answer controls available." else "Calls will use your earbuds.", StatusColors.ok)
        watchConnected -> Banner("Earbuds disconnected — Phone audio fallback", "Watch connected — answer controls available.", StatusColors.ok)
        else -> Banner("Ready — Phone audio", "Connect earbuds to use them for calls.", StatusColors.ok)
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = banner.color.copy(alpha = 0.12f)),
            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Column(Modifier.padding(18.dp)) {
                Text(banner.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = banner.color,
                    modifier = Modifier.semantics { heading() })
                Spacer(Modifier.size(4.dp))
                Text(banner.detail, style = MaterialTheme.typography.bodyMedium)
            }
        }

        if (!btPerm || !control || earbudsNeedTag || watchNeedsTag) {
            SectionCard("Finish setup", icon = Icons.Outlined.Tune) {
                SetupStep(1, "Allow Nearby devices", btPerm, "Grant", onGrantPermissions)
                SetupStep(2, "Tag your earbuds", earbuds.isNotEmpty(), "Open Devices") { onOpen(Tab.DEVICES) }
                SetupStep(3, "Tag and link your watch", control, "Open Devices") { onOpen(Tab.DEVICES) }
                Text(
                    "Linking uses Android's companion-device screen. It gives the app call access without replacing your phone app.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SectionCard("Priority") {
            PriorityRow(Icons.Outlined.Headphones, "Earbuds", "Call audio priority", StatusColors.ok)
            PriorityRow(Icons.Outlined.PhoneAndroid, "Phone", "Fallback call audio", StatusColors.neutral)
            PriorityRow(Icons.Outlined.Watch, "Watch", "Answer / control only", StatusColors.warn)
        }

        SectionCard("Phone", icon = Icons.Outlined.PhoneAndroid) {
            KeyValue("Model", phone.model)
            KeyValue("System", phone.android)
            KeyValue("Cellular", "${phone.sim} · ${phone.network}")
            KeyValue("Call state", phaseLabel(call.phase))
            KeyValue("Call audio now", if (call.phase == CallPhase.NONE) "—" else routeName(vm, call))
        }

        DeviceCard("Smartwatch", Icons.Outlined.Watch, watches, emptyText = "No watch tagged yet.") { d ->
            KeyValue("Answer control", if (d.callProfileConnected) "Available (watch's Bluetooth calling)" else "Not available — calls profile off")
            KeyValue("Linked for call access", if (d.companionLinked) "Yes" else "No")
            KeyValue("Exposed as call audio", if (d.callProfileConnected) "Yes by Android — app keeps audio off it" else "No")
            if (onWatch) Text("Warning: Android has put call audio on the watch. Moving it now.", color = StatusColors.bad, style = MaterialTheme.typography.bodySmall)
        }

        DeviceCard("Earbuds", Icons.Outlined.Headphones, earbuds, emptyText = "No earbuds tagged yet.") { d ->
            KeyValue("Call audio profile", if (d.callProfileConnected) "Available (mic + speaker)" else if (d.mediaProfileConnected) "Media only — not usable for calls" else "Not connected")
            KeyValue("Battery", "Not exposed to apps by Android")
            val active = call.current?.let { it.type == EndpointType.BLUETOOTH && it.btAddress.equals(d.address, true) } == true
            KeyValue("Mic + speaker in call", if (call.phase == CallPhase.NONE) "—" else if (active && call.switchStatus != SwitchStatus.REQUESTED) "Yes (confirmed by Android)" else "No")
        }

        SectionCard("Current call routing", icon = Icons.Outlined.Bluetooth) {
            val idle = call.phase == CallPhase.NONE
            KeyValue("Answer control", "Watch · Earbuds · Phone (native system UI)")
            KeyValue("Microphone", if (idle) "Idle — next call: ${if (earbudsReady) "Earbuds" else "Phone"}" else micSpeaker(vm, call))
            KeyValue("Speaker", if (idle) "Idle — next call: ${if (earbudsReady) "Earbuds" else "Phone"}" else micSpeaker(vm, call))
            KeyValue("Watch audio", "Never preferred", StatusColors.warn)
            if (!idle && call.lastDecision.isNotBlank()) Text(call.lastDecision, style = MaterialTheme.typography.bodySmall)
        }

        SectionCard("Recent events", icon = Icons.Outlined.History) {
            if (log.isEmpty()) Text("Nothing yet.", style = MaterialTheme.typography.bodySmall)
            log.takeLast(8).reversed().forEach {
                Row {
                    Text(it.clock, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(64.dp))
                    Text(it.message, style = MaterialTheme.typography.bodySmall)
                }
            }
            TextButton(onClick = { onOpen(Tab.DIAGNOSTICS) }) { Text("Open diagnostics") }
        }
    }
}

private fun routeName(vm: MainViewModel, call: LiveCallState): String {
    val c = call.current ?: return "Unknown"
    return when (c.type) {
        EndpointType.EARPIECE -> "Phone earpiece"
        EndpointType.SPEAKER -> "Phone loudspeaker"
        EndpointType.WIRED_HEADSET -> "Wired headset"
        EndpointType.BLUETOOTH -> when (vm.g.roleOf(c)) {
            DeviceRole.EARBUDS -> "Earbuds (${c.name})"
            DeviceRole.WATCH -> "Watch (${c.name})"
            else -> c.name
        }
        else -> c.name
    }
}

private fun micSpeaker(vm: MainViewModel, call: LiveCallState): String {
    val name = routeName(vm, call)
    return when (call.switchStatus) {
        SwitchStatus.REQUESTED -> "$name (switching…)"
        SwitchStatus.FAILED -> "$name (not confirmed)"
        else -> name
    }
}

private fun phaseLabel(p: CallPhase) = when (p) {
    CallPhase.NONE, CallPhase.ENDED -> "No call"
    CallPhase.RINGING -> "Ringing"
    CallPhase.DIALING -> "Dialing"
    CallPhase.ACTIVE -> "In call"
    CallPhase.HOLDING -> "On hold"
}

@Composable
private fun SetupStep(n: Int, title: String, done: Boolean, action: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        StatusPill(if (done) "Done" else "Step $n", if (done) StatusColors.ok else StatusColors.warn)
        Spacer(Modifier.width(10.dp))
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (!done) OutlinedButton(onClick = onClick) { Text(action) }
    }
}

@Composable
private fun PriorityRow(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, role: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, contentDescription = null, tint = color)
        Spacer(Modifier.width(10.dp))
        Text(name, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(80.dp))
        Text(role, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DeviceCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    list: List<BtDevice>,
    emptyText: String,
    extra: @Composable (BtDevice) -> Unit,
) {
    SectionCard(title, icon = icon) {
        if (list.isEmpty()) Text(emptyText, style = MaterialTheme.typography.bodyMedium)
        list.forEach { d ->
            Text(d.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            PillRow {
                StatusPill("Paired", StatusColors.neutral)
                if (d.aclConnected) StatusPill("Connected", StatusColors.ok) else StatusPill("Disconnected", StatusColors.neutral)
                if (d.callProfileConnected) StatusPill("Calls", StatusColors.ok)
                if (d.mediaProfileConnected) StatusPill("Media", StatusColors.neutral)
            }
            extra(d)
        }
    }
}
