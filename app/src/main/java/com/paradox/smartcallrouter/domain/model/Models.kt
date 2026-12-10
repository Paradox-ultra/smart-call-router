package com.paradox.smartcallrouter.domain.model

/** What the user (not a guess) says a Bluetooth device is. Only CONFIRMED roles drive routing. */
enum class DeviceRole { EARBUDS, WATCH, IGNORED, UNASSIGNED }

/** A Bluetooth device as Android reports it. Paired, connected and call-capable are separate facts. */
data class BtDevice(
    val address: String,
    val name: String,
    val role: DeviceRole,
    val suggestedRole: DeviceRole,
    val bonded: Boolean,
    /** ACL link is up (any profile). */
    val aclConnected: Boolean,
    /** Hands-free (HFP) profile connected: the device can carry call audio / send call commands. */
    val callProfileConnected: Boolean,
    /** A2DP connected: media audio only. Never implies call audio. */
    val mediaProfileConnected: Boolean,
    /** Linked to this app through Android's Companion Device Manager. */
    val companionLinked: Boolean = false,
)

/** Kinds of call-audio endpoint Telecom can expose. */
enum class EndpointType { EARPIECE, SPEAKER, WIRED_HEADSET, BLUETOOTH, STREAMING, UNKNOWN }

/**
 * One call-audio endpoint as Telecom exposes it during a call.
 * [btAddress] is set for Bluetooth endpoints when Android tells us the device; [name] always.
 */
data class RouteEndpoint(
    val type: EndpointType,
    val name: String,
    val btAddress: String? = null,
) {
    val isPhoneSide: Boolean get() = type == EndpointType.EARPIECE || type == EndpointType.SPEAKER || type == EndpointType.WIRED_HEADSET
    fun sameAs(other: RouteEndpoint?): Boolean {
        if (other == null || other.type != type) return false
        if (type != EndpointType.BLUETOOTH) return true
        return if (btAddress != null && other.btAddress != null) btAddress.equals(other.btAddress, true)
        else name == other.name
    }
}

enum class CallPhase { NONE, RINGING, DIALING, ACTIVE, HOLDING, ENDED }

enum class PhoneFallback { EARPIECE, SPEAKER }

data class RoutingSettings(
    val earbudsFirst: Boolean = true,
    /** Locked on. Kept as a field so the UI can show it and tests can prove it cannot be bypassed. */
    val neverWatchAudio: Boolean = true,
    val allowPhoneFallback: Boolean = true,
    val phoneFallback: PhoneFallback = PhoneFallback.EARPIECE,
    val autoSwitchOnEarbudsReconnect: Boolean = true,
    /** When true, a reconnect asks via notification instead of switching silently. */
    val askBeforeReconnectSwitch: Boolean = false,
    val showCallNotification: Boolean = true,
    val strictMode: Boolean = false,
    val diagnosticsLogging: Boolean = false,
)

/** What happened that made us re-evaluate the route. */
enum class Trigger {
    CALL_STARTED, CALL_ANSWERED, ROUTE_CHANGED, ENDPOINTS_CHANGED,
    EARBUDS_APPEARED, EARBUDS_LOST, WATCH_CHANGED, SETTINGS_CHANGED, USER_REQUEST,
}

/** A snapshot of one call as the routing engine sees it. */
data class CallSnapshot(
    val phase: CallPhase,
    val isEmergency: Boolean,
    val current: RouteEndpoint?,
    val available: List<RouteEndpoint>,
)

/** Confirmation state of a route change we asked Android for. */
enum class SwitchStatus { NONE, REQUESTED, CONFIRMED, FAILED }

/** Everything the dashboard needs about the live call. */
data class LiveCallState(
    val phase: CallPhase = CallPhase.NONE,
    val isEmergency: Boolean = false,
    val current: RouteEndpoint? = null,
    val available: List<RouteEndpoint> = emptyList(),
    val lastDecision: String = "",
    val switchStatus: SwitchStatus = SwitchStatus.NONE,
    val switchTarget: RouteEndpoint? = null,
    val manualOverride: RouteEndpoint? = null,
    val controlAvailable: Boolean = false,
)
