package com.paradox.smartcallrouter.presentation.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.paradox.smartcallrouter.domain.model.DeviceRole
import com.paradox.smartcallrouter.domain.model.PhoneFallback
import com.paradox.smartcallrouter.presentation.MainViewModel
import com.paradox.smartcallrouter.presentation.components.KeyValue
import com.paradox.smartcallrouter.presentation.components.SectionCard
import com.paradox.smartcallrouter.presentation.components.SwitchRow

@Composable
fun SettingsScreen(vm: MainViewModel, modifier: Modifier) {
    val s by vm.settings.collectAsState()
    val devices by vm.devices.collectAsState()
    val control by vm.callControl.collectAsState()
    val watchCalls = devices.any { (it.role == DeviceRole.WATCH || it.companionLinked) && it.callProfileConnected }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionCard("Call audio") {
            SwitchRow("Earbuds-first call audio", "Use tagged earbuds for mic and speaker whenever Android offers them for calls.", s.earbudsFirst) { v ->
                vm.updateSettings { it.copy(earbudsFirst = v) }
            }
            SwitchRow("Never use smartwatch for call audio", "Locked on. If Android puts audio on the watch, the app moves it.", true, enabled = false) {}
            SwitchRow("Allow phone audio fallback", "Use the phone when earbuds aren't available. Always used when the only other option is the watch.", s.allowPhoneFallback) { v ->
                vm.updateSettings { it.copy(allowPhoneFallback = v) }
            }
            Text("Phone fallback uses", style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = s.phoneFallback == PhoneFallback.EARPIECE, onClick = { vm.updateSettings { it.copy(phoneFallback = PhoneFallback.EARPIECE) } }, label = { Text("Earpiece") })
                FilterChip(selected = s.phoneFallback == PhoneFallback.SPEAKER, onClick = { vm.updateSettings { it.copy(phoneFallback = PhoneFallback.SPEAKER) } }, label = { Text("Loudspeaker") })
            }
        }

        SectionCard("During calls") {
            SwitchRow("Switch to earbuds when they reconnect", "If earbuds come back mid-call, move the call to them.", s.autoSwitchOnEarbudsReconnect) { v ->
                vm.updateSettings { it.copy(autoSwitchOnEarbudsReconnect = v) }
            }
            SwitchRow("Ask before switching back", "Show a one-tap notification instead of switching automatically.", s.askBeforeReconnectSwitch, enabled = s.autoSwitchOnEarbudsReconnect) { v ->
                vm.updateSettings { it.copy(askBeforeReconnectSwitch = v) }
            }
            SwitchRow("Show routing status notification", "A quiet notification with the live route and quick switch buttons. Never shows caller details.", s.showCallNotification) { v ->
                vm.updateSettings { it.copy(showCallNotification = v) }
            }
            SwitchRow(
                "Strict routing mode",
                "Keep earbuds as the route whenever available, even if you pick the phone in the call screen. Trade-off: you can't temporarily use the phone while earbuds are connected.",
                s.strictMode,
            ) { v -> vm.updateSettings { it.copy(strictMode = v) } }
        }

        SectionCard("Watch answer controls") {
            KeyValue("Provided by", "The watch's own Bluetooth calling")
            KeyValue("Status", if (watchCalls) "Available now" else "Watch calling not connected")
            KeyValue("Call access for this app", if (control) "Granted" else "Not granted — link the watch")
            Text(
                "Tapping Answer on the watch is handled by the watch and Android. The app then moves the audio to your earbuds or phone, usually within a second.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionCard("Privacy & troubleshooting") {
            SwitchRow("Diagnostics logging", "Keep routing events in a private file on this phone to help troubleshoot. No numbers or names are logged.", s.diagnosticsLogging) { v ->
                vm.updateSettings { it.copy(diagnosticsLogging = v) }
            }
            Text("No account, no internet access, no call recording. Everything stays on this phone.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
