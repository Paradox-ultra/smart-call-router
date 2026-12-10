package com.paradox.smartcallrouter.presentation.devices

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.paradox.smartcallrouter.domain.model.BtDevice
import com.paradox.smartcallrouter.domain.model.DeviceRole
import com.paradox.smartcallrouter.presentation.MainViewModel
import com.paradox.smartcallrouter.presentation.components.PillRow
import com.paradox.smartcallrouter.presentation.components.SectionCard
import com.paradox.smartcallrouter.presentation.components.StatusPill
import com.paradox.smartcallrouter.presentation.theme.StatusColors

@Composable
fun DevicesScreen(vm: MainViewModel, modifier: Modifier, onGrantPermissions: () -> Unit) {
    val devices by vm.devices.collectAsState()
    val perm by vm.btPermission.collectAsState()
    val control by vm.callControl.collectAsState()
    val ctx = LocalContext.current

    LazyColumn(
        modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Tell the app which paired device is which. Only your tags drive routing: Bluetooth-calling watches " +
                        "often look like headsets to Android, so the app never guesses.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Your watch may appear twice (an app/BLE entry and a calling entry). Tag the one that shows \"Calls\" when connected.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!perm) Button(onClick = onGrantPermissions) { Text("Allow Nearby devices") }
                    OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) {
                        Text("Bluetooth settings")
                    }
                }
            }
        }
        if (perm && devices.isEmpty()) item { Text("No paired devices. Pair your earbuds and watch in Bluetooth settings first.") }
        items(devices, key = { it.address }) { d -> DeviceRow(d, control, vm) }
        item {
            if (control) {
                TextButton(onClick = { vm.unlinkWatch() }) { Text("Unlink watch (turns call routing off)") }
            }
        }
    }
}

@Composable
private fun DeviceRow(d: BtDevice, control: Boolean, vm: MainViewModel) {
    SectionCard(d.name) {
        PillRow {
            StatusPill("Paired", StatusColors.neutral)
            if (d.aclConnected) StatusPill("Connected", StatusColors.ok) else StatusPill("Not connected", StatusColors.neutral)
            if (d.callProfileConnected) StatusPill("Calls", StatusColors.ok)
            if (d.mediaProfileConnected) StatusPill("Media", StatusColors.neutral)
            if (d.companionLinked) StatusPill("Linked", StatusColors.ok)
        }
        Text("Use as:", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RoleChip("Earbuds", d.role == DeviceRole.EARBUDS) { vm.setRole(d.address, DeviceRole.EARBUDS) }
            RoleChip("Watch", d.role == DeviceRole.WATCH) { vm.setRole(d.address, DeviceRole.WATCH) }
            RoleChip("Ignore", d.role == DeviceRole.IGNORED) { vm.setRole(d.address, DeviceRole.IGNORED) }
        }
        if (d.role == DeviceRole.UNASSIGNED && d.suggestedRole != DeviceRole.UNASSIGNED) {
            Text(
                "Looks like ${if (d.suggestedRole == DeviceRole.WATCH) "a watch" else "earbuds"} — tap to confirm.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (d.role == DeviceRole.WATCH && !d.companionLinked) {
            Button(onClick = { vm.linkWatch(d.address) }, modifier = Modifier.semantics { contentDescription = "Link ${d.name} as companion watch" }) {
                Text("Link watch to enable call routing")
            }
            Text(
                "Android shows its own confirmation. Keep the watch on and nearby. If the watch is not found, turn its Bluetooth calling on and try again.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (d.companionLinked && !control) {
            Text("Linked, but Android hasn't granted call access. See Diagnostics.", color = StatusColors.warn, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun RoleChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}
