package com.paradox.smartcallrouter.presentation

import android.app.Application
import android.content.IntentSender
import android.os.Build
import android.telephony.TelephonyManager
import androidx.lifecycle.AndroidViewModel
import com.paradox.smartcallrouter.data.deviceintegrations.WatchControlRepository
import com.paradox.smartcallrouter.domain.model.BtDevice
import com.paradox.smartcallrouter.domain.model.DeviceRole
import com.paradox.smartcallrouter.domain.model.RoutingSettings
import com.paradox.smartcallrouter.graph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class PhoneInfo(val model: String, val android: String, val sim: String, val network: String)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val g = app.graph

    val devices: StateFlow<List<BtDevice>> = g.devices.devices
    val bluetoothOn = g.devices.bluetoothOn
    val btPermission = g.devices.permissionGranted
    val settings = g.prefs.settings
    val call = g.coordinator.state
    val log = g.logger.entries
    val linked = g.watch.linked
    val serviceBound = g.calls.bound
    val everBound = g.calls.everBound

    private val _callControl = MutableStateFlow(g.watch.hasCallControl())
    /** Android has granted MANAGE_ONGOING_CALLS through the watch-companion role. */
    val callControl: StateFlow<Boolean> = _callControl

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    /** Emitted when Android wants to show its "link this watch" confirmation sheet. */
    private val _pendingLink = MutableStateFlow<IntentSender?>(null)
    val pendingLink: StateFlow<IntentSender?> = _pendingLink

    fun onResume() {
        g.devices.ensureStarted()
        g.watch.refresh()
        _callControl.value = g.watch.hasCallControl()
    }

    fun setRole(address: String, role: DeviceRole) = g.prefs.setRole(address, role)

    fun updateSettings(t: (RoutingSettings) -> RoutingSettings) {
        g.prefs.update(t)
        g.coordinator.onSettingsChanged()
    }

    fun linkWatch(address: String) {
        if (g.prefs.roles.value[address.uppercase()] != DeviceRole.WATCH) g.prefs.setRole(address, DeviceRole.WATCH)
        g.watch.link(address) { ev ->
            when (ev) {
                is WatchControlRepository.LinkEvent.NeedsUserConfirmation -> _pendingLink.value = ev.intentSender
                is WatchControlRepository.LinkEvent.Linked -> {
                    onResume()
                    g.logger.log("Watch linked as companion device.")
                    _message.value = if (_callControl.value) "Watch linked. Call routing is enabled."
                    else "Watch linked, but Android hasn't granted call access yet. See Diagnostics."
                }
                is WatchControlRepository.LinkEvent.Failed -> {
                    g.logger.log("Watch linking failed: ${ev.message}")
                    _message.value = "Linking failed: ${ev.message}. Make sure the watch is on, nearby and connected."
                }
            }
        }
    }

    fun linkSheetShown() { _pendingLink.value = null }

    fun linkResult(ok: Boolean) {
        onResume()
        if (ok) {
            g.logger.log("Watch link confirmed.")
            _message.value = if (_callControl.value) "Watch linked. Call routing is enabled." else "Watch linked. Waiting for Android to grant call access."
        } else _message.value = "Linking was cancelled."
    }

    fun unlinkWatch() {
        g.watch.unlinkAll()
        onResume()
        g.logger.log("Watch unlinked; call routing disabled.")
    }

    fun clearLog() = g.logger.clear()
    fun consumeMessage() { _message.value = null }

    fun phoneInfo(): PhoneInfo {
        val tm = getApplication<Application>().getSystemService(TelephonyManager::class.java)
        val sim = when (runCatching { tm.simState }.getOrDefault(TelephonyManager.SIM_STATE_UNKNOWN)) {
            TelephonyManager.SIM_STATE_READY -> "SIM ready"
            TelephonyManager.SIM_STATE_ABSENT -> "No SIM"
            TelephonyManager.SIM_STATE_PIN_REQUIRED, TelephonyManager.SIM_STATE_PUK_REQUIRED -> "SIM locked"
            else -> "SIM status unknown"
        }
        val net = runCatching { tm.networkOperatorName }.getOrNull().orEmpty().ifBlank { "No network name" }
        return PhoneInfo(
            model = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
            android = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            sim = sim, network = net,
        )
    }
}
