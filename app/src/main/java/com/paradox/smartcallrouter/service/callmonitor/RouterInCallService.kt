package com.paradox.smartcallrouter.service.callmonitor

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.os.Build
import android.os.OutcomeReceiver
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.CallEndpointException
import android.telecom.InCallService
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import com.paradox.smartcallrouter.domain.model.CallPhase
import com.paradox.smartcallrouter.domain.model.EndpointType
import com.paradox.smartcallrouter.domain.model.RouteEndpoint
import com.paradox.smartcallrouter.domain.model.BtNames
import com.paradox.smartcallrouter.graph

/**
 * Bound by Telecom during calls because the app holds the watch-companion role (MANAGE_ONGOING_CALLS).
 * It is NOT the dialer and shows no call screen: Samsung's phone app keeps doing that.
 * It only (1) reports call state + audio endpoints to the coordinator and (2) carries out route requests.
 */
@SuppressLint("MissingPermission")
class RouterInCallService : InCallService() {

    private val g get() = applicationContext.graph
    private val callbacks = mutableMapOf<Call, Call.Callback>()
    private var lastAudioState: CallAudioState? = null
    private var endpoints: List<Any> = emptyList()   // List<CallEndpoint> on API 34+
    private var currentEndpoint: Any? = null         // CallEndpoint on API 34+

    override fun onCreate() {
        super.onCreate()
        g.calls.attach(this)
        g.logger.log("Attached to the phone call (call access is working).")
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        g.calls.detach(this)
        g.coordinator.onCallPhase(CallPhase.ENDED, false)
        g.notifier.clear()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ calls

    override fun onCallAdded(call: Call) {
        val cb = object : Call.Callback() {
            override fun onStateChanged(call: Call, state: Int) = pushPhase()
            override fun onDetailsChanged(call: Call, details: Call.Details) = pushPhase()
        }
        callbacks[call] = cb
        call.registerCallback(cb)
        pushPhase()
    }

    override fun onCallRemoved(call: Call) {
        callbacks.remove(call)?.let { call.unregisterCallback(it) }
        pushPhase()
    }

    private fun stateOf(call: Call): Int =
        if (Build.VERSION.SDK_INT >= 31) call.details.state else @Suppress("DEPRECATION") call.state

    private fun primaryCall(): Call? {
        val list = calls
        return list.firstOrNull { stateOf(it) == Call.STATE_ACTIVE }
            ?: list.firstOrNull { stateOf(it) in setOf(Call.STATE_RINGING, Call.STATE_SIMULATED_RINGING) }
            ?: list.firstOrNull { stateOf(it) in setOf(Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_PULLING_CALL) }
            ?: list.firstOrNull { stateOf(it) == Call.STATE_HOLDING }
            ?: list.firstOrNull()
    }

    private fun pushPhase() {
        val call = primaryCall()
        if (call == null) {
            g.coordinator.onCallPhase(CallPhase.ENDED, false)
            g.notifier.clear()
            return
        }
        val phase = when (stateOf(call)) {
            Call.STATE_RINGING, Call.STATE_SIMULATED_RINGING, Call.STATE_AUDIO_PROCESSING, Call.STATE_NEW -> CallPhase.RINGING
            Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_PULLING_CALL, Call.STATE_SELECT_PHONE_ACCOUNT -> CallPhase.DIALING
            Call.STATE_ACTIVE -> CallPhase.ACTIVE
            Call.STATE_HOLDING -> CallPhase.HOLDING
            else -> CallPhase.ENDED
        }
        val emergency = calls.any { isEmergency(it) }
        g.coordinator.onCallPhase(phase, emergency)
    }

    private fun isEmergency(call: Call): Boolean {
        val d = call.details
        if (d.hasProperty(Call.Details.PROPERTY_EMERGENCY_CALLBACK_MODE)) return true
        if (d.hasProperty(Call.Details.PROPERTY_NETWORK_IDENTIFIED_EMERGENCY_CALL)) return true
        val number = d.handle?.schemeSpecificPart ?: return false
        return runCatching { getSystemService(TelephonyManager::class.java).isEmergencyNumber(number) }.getOrDefault(false)
    }

    // ------------------------------------------------------------------ audio endpoints

    private enum class Source { AUDIO_STATE, ENDPOINT }
    private var lastSource = Source.AUDIO_STATE
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastRaw = ""

    @Deprecated("Deprecated in API 34; still delivered, and on some builds the only report of a route change")
    override fun onCallAudioStateChanged(audioState: CallAudioState) {
        lastAudioState = audioState
        lastSource = Source.AUDIO_STATE
        raw("audio state: ${routeName(audioState.route)}" + (audioState.activeBluetoothDevice?.let { " (${g.devices.nameOf(it)})" } ?: ""))
        pushRoute()
    }

    @RequiresApi(34)
    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) {
        endpoints = availableEndpoints
        raw("endpoints: " + availableEndpoints.joinToString { it.endpointName.toString() })
        pushRoute()
    }

    @RequiresApi(34)
    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
        currentEndpoint = callEndpoint
        lastSource = Source.ENDPOINT
        raw("endpoint: ${callEndpoint.endpointName}")
        pushRoute()
    }

    /**
     * Both callbacks describe the same Telecom state, but they can arrive in either order and some
     * builds only send one of them for a change. The available list comes from CallEndpoints (API 34+);
     * the current route comes from whichever callback arrived last.
     */
    private fun pushRoute() {
        val useEndpoints = Build.VERSION.SDK_INT >= 34 && endpoints.isNotEmpty()
        val (epCurrent, available) = if (useEndpoints) fromEndpoints() else fromAudioState()
        val current = if (useEndpoints && lastSource == Source.AUDIO_STATE) {
            val (audioCurrent, _) = fromAudioState()
            audioCurrent?.let { a -> available.firstOrNull { it.sameAs(a) } ?: a } ?: epCurrent
        } else epCurrent
        g.coordinator.onRoute(current, available)
    }

    /** Re-read the route from Telecom a little after a switch, in case the watch quietly took audio back. */
    fun scheduleRecheck() {
        handler.removeCallbacksAndMessages(RECHECK)
        for (delay in longArrayOf(1_500, 4_000, 8_000)) {
            handler.postAtTime({
                @Suppress("DEPRECATION")
                val st = callAudioState
                if (st != null && calls.isNotEmpty()) {
                    lastAudioState = st
                    lastSource = Source.AUDIO_STATE
                    pushRoute()
                }
            }, RECHECK, android.os.SystemClock.uptimeMillis() + delay)
        }
    }

    private fun raw(line: String) {
        if (line != lastRaw) { lastRaw = line; g.logger.log("[Android] $line") }
    }

    private fun routeName(r: Int): String = when (r) {
        CallAudioState.ROUTE_EARPIECE -> "earpiece"
        CallAudioState.ROUTE_SPEAKER -> "speaker"
        CallAudioState.ROUTE_BLUETOOTH -> "bluetooth"
        CallAudioState.ROUTE_WIRED_HEADSET -> "wired"
        else -> "route $r"
    }

    private companion object { val RECHECK = Any() }

    @RequiresApi(34)
    private fun fromEndpoints(): Pair<RouteEndpoint?, List<RouteEndpoint>> {
        val list = endpoints.filterIsInstance<CallEndpoint>().map { toRoute(it) }
        val cur = (currentEndpoint as? CallEndpoint)?.let { toRoute(it) }
        return cur to list
    }

    @RequiresApi(34)
    private fun toRoute(e: CallEndpoint): RouteEndpoint {
        val type = when (e.endpointType) {
            CallEndpoint.TYPE_EARPIECE -> EndpointType.EARPIECE
            CallEndpoint.TYPE_SPEAKER -> EndpointType.SPEAKER
            CallEndpoint.TYPE_WIRED_HEADSET -> EndpointType.WIRED_HEADSET
            CallEndpoint.TYPE_BLUETOOTH -> EndpointType.BLUETOOTH
            CallEndpoint.TYPE_STREAMING -> EndpointType.STREAMING
            else -> EndpointType.UNKNOWN
        }
        val name = e.endpointName.toString()
        val address = if (type == EndpointType.BLUETOOTH) addressFor(name) else null
        return RouteEndpoint(type, name, address)
    }

    /** Resolve a Bluetooth endpoint name to an address via the CallAudioState device list, then paired devices. */
    private fun addressFor(name: String): String? {
        val fromAudio = lastAudioState?.supportedBluetoothDevices
            ?.firstOrNull { d -> g.devices.namesOf(d).any { BtNames.normalize(it) == BtNames.normalize(name) } }?.address
        return (fromAudio ?: g.devices.addressForName(name))?.uppercase()
    }

    @Suppress("DEPRECATION")
    private fun fromAudioState(): Pair<RouteEndpoint?, List<RouteEndpoint>> {
        val s = lastAudioState ?: return null to emptyList()
        val list = mutableListOf<RouteEndpoint>()
        val mask = s.supportedRouteMask
        if (mask and CallAudioState.ROUTE_EARPIECE != 0) list += RouteEndpoint(EndpointType.EARPIECE, "Earpiece")
        if (mask and CallAudioState.ROUTE_WIRED_HEADSET != 0) list += RouteEndpoint(EndpointType.WIRED_HEADSET, "Wired headset")
        if (mask and CallAudioState.ROUTE_SPEAKER != 0) list += RouteEndpoint(EndpointType.SPEAKER, "Speaker")
        s.supportedBluetoothDevices.forEach { d ->
            list += RouteEndpoint(EndpointType.BLUETOOTH, g.devices.nameOf(d), d.address.uppercase())
        }
        val current = when (s.route) {
            CallAudioState.ROUTE_EARPIECE -> list.firstOrNull { it.type == EndpointType.EARPIECE }
            CallAudioState.ROUTE_SPEAKER -> list.firstOrNull { it.type == EndpointType.SPEAKER }
            CallAudioState.ROUTE_WIRED_HEADSET -> list.firstOrNull { it.type == EndpointType.WIRED_HEADSET }
            CallAudioState.ROUTE_BLUETOOTH -> s.activeBluetoothDevice?.let { d ->
                RouteEndpoint(EndpointType.BLUETOOTH, g.devices.nameOf(d), d.address.uppercase())
            } ?: RouteEndpoint(EndpointType.BLUETOOTH, "Bluetooth")
            else -> null
        }
        return current to list
    }

    // ------------------------------------------------------------------ requests

    /** Ask Telecom to move call audio. [onResult] = accepted or not; the coordinator confirms by observation. */
    fun requestRoute(target: RouteEndpoint, attempt: Int, onResult: (Boolean, String?) -> Unit) {
        runCatching {
            // Alternate methods on retries: the newer CallEndpoint request on odd attempts, the older
            // setAudioRoute/requestBluetoothAudio path on even ones (some builds handle them differently).
            val useEndpointApi = attempt % 2 == 1
            if (useEndpointApi && Build.VERSION.SDK_INT >= 34 && endpoints.isNotEmpty()) {
                val ep = matchEndpoint(target)
                if (ep != null) {
                    requestCallEndpointChange(ep, mainExecutor, object : OutcomeReceiver<Void, CallEndpointException> {
                        override fun onResult(result: Void?) = onResult(true, null)
                        override fun onError(error: CallEndpointException) = onResult(false, error.message ?: "code ${error.code}")
                    })
                    return
                }
            }
            legacyRequest(target, onResult)
        }.onFailure { onResult(false, it.message) }
    }

    @RequiresApi(34)
    private fun matchEndpoint(target: RouteEndpoint): CallEndpoint? =
        endpoints.filterIsInstance<CallEndpoint>().firstOrNull { toRoute(it).sameAs(target) }

    @Suppress("DEPRECATION")
    private fun legacyRequest(target: RouteEndpoint, onResult: (Boolean, String?) -> Unit) {
        when (target.type) {
            EndpointType.EARPIECE -> setAudioRoute(CallAudioState.ROUTE_EARPIECE)
            EndpointType.SPEAKER -> setAudioRoute(CallAudioState.ROUTE_SPEAKER)
            EndpointType.WIRED_HEADSET -> setAudioRoute(CallAudioState.ROUTE_WIRED_HEADSET)
            EndpointType.BLUETOOTH -> {
                val address = target.btAddress ?: return onResult(false, "Unknown Bluetooth device")
                val device: BluetoothDevice = lastAudioState?.supportedBluetoothDevices
                    ?.firstOrNull { it.address.equals(address, true) }
                    ?: getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(address)
                requestBluetoothAudio(device)
            }
            else -> return onResult(false, "Unsupported route")
        }
        onResult(true, null)
    }
}
