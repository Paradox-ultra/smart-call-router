package com.paradox.smartcallrouter.domain.routing

import com.paradox.smartcallrouter.domain.model.CallPhase
import com.paradox.smartcallrouter.domain.model.CallSnapshot
import com.paradox.smartcallrouter.domain.model.DeviceRole
import com.paradox.smartcallrouter.domain.model.EndpointType
import com.paradox.smartcallrouter.domain.model.PhoneFallback
import com.paradox.smartcallrouter.domain.model.RouteEndpoint
import com.paradox.smartcallrouter.domain.model.RoutingSettings
import com.paradox.smartcallrouter.domain.model.Trigger

sealed interface RoutingDecision {
    val reason: String

    /** Leave the route as it is. */
    data class Keep(override val reason: String) : RoutingDecision

    /** Ask Android to move call audio to [target]. */
    data class Switch(val target: RouteEndpoint, override val reason: String) : RoutingDecision

    /** Offer the user a one-tap switch instead of doing it. */
    data class Suggest(val target: RouteEndpoint, override val reason: String) : RoutingDecision

    /** The policy wants a change Android cannot provide; tell the user what to do. */
    data class Unavailable(override val reason: String) : RoutingDecision
}

data class PolicyInput(
    val call: CallSnapshot,
    val settings: RoutingSettings,
    val trigger: Trigger,
    /** A non-watch route the user picked themselves during this call, if any. */
    val manualOverride: RouteEndpoint? = null,
    /** Role of a Bluetooth endpoint, from the user's confirmed device tags. */
    val roleOf: (RouteEndpoint) -> DeviceRole,
)

/**
 * The whole routing rule set, as a pure function, so every case is unit-testable.
 *
 *   Earbuds (E) first -> Phone (P) fallback -> Smartwatch (S) never.
 *
 * The watch rule cannot be turned off: if audio is ever found on the watch, it is moved away.
 */
object CallRoutingPolicy {

    fun decide(input: PolicyInput): RoutingDecision {
        val call = input.call
        val s = input.settings

        if (call.isEmergency) {
            return RoutingDecision.Keep("Emergency call: Smart Call Router never touches emergency calls.")
        }
        if (call.phase != CallPhase.ACTIVE && call.phase != CallPhase.DIALING) {
            return RoutingDecision.Keep("Waiting for the call to connect before routing.")
        }

        val earbuds = earbudsEndpoint(call, input.roleOf)
        val phone = phoneEndpoint(call.available, s.phoneFallback)
        val current = call.current

        // Rule 1 (locked): the watch is never the call-audio route.
        if (current != null && current.type == EndpointType.BLUETOOTH && input.roleOf(current) == DeviceRole.WATCH) {
            val target = (if (s.earbudsFirst) earbuds else null) ?: phone ?: earbuds
            return if (target == null) {
                RoutingDecision.Unavailable(
                    "Audio is on the watch and Android offers no other route. " +
                        "Turn off \"Phone calls\" for the watch in Bluetooth settings, or connect earbuds."
                )
            } else {
                RoutingDecision.Switch(target, "Audio landed on the watch; moving it to ${label(target)}. The watch is only a remote control.")
            }
        }

        // Rule 2: earbuds first, whenever Android exposes them as a call endpoint.
        if (earbuds != null && s.earbudsFirst) {
            if (earbuds.sameAs(current)) return RoutingDecision.Keep("Earbuds are carrying the call.")

            if (input.trigger == Trigger.EARBUDS_APPEARED && !s.strictMode) {
                if (!s.autoSwitchOnEarbudsReconnect) {
                    return RoutingDecision.Keep("Earbuds reconnected. Auto-switch is off, so audio stays on ${label(current)}.")
                }
                if (s.askBeforeReconnectSwitch) {
                    return RoutingDecision.Suggest(earbuds, "Earbuds reconnected. Tap to move the call to them.")
                }
                return RoutingDecision.Switch(earbuds, "Earbuds reconnected; moving the call back to them.")
            }

            val manual = input.manualOverride
            if (manual != null && manual.sameAs(current) && !s.strictMode) {
                return RoutingDecision.Keep("Respecting your manual choice (${label(current)}) for this call.")
            }
            return RoutingDecision.Switch(
                earbuds,
                if (s.strictMode && manual != null) "Strict mode: earbuds are available, so the call goes back to them."
                else "Earbuds are connected and available for calls.",
            )
        }

        // Rule 3: no usable earbuds. Phone is the fallback; never the watch.
        if (current == null) {
            return if (phone != null && s.allowPhoneFallback) RoutingDecision.Switch(phone, "No earbuds; using the phone.")
            else RoutingDecision.Keep("No route reported yet.")
        }
        if (current.isPhoneSide) {
            return RoutingDecision.Keep(
                if (earbuds == null) "Earbuds not available for calls; the phone is the fallback." else "Earbuds-first is off; staying on the phone."
            )
        }
        return RoutingDecision.Keep("Audio is on ${current.name}, a device you haven't tagged. Leaving it alone.")
    }

    /** Earbuds = a Bluetooth call endpoint the user tagged as earbuds. Prefer the one already active. */
    fun earbudsEndpoint(call: CallSnapshot, roleOf: (RouteEndpoint) -> DeviceRole): RouteEndpoint? {
        val all = call.available.filter { it.type == EndpointType.BLUETOOTH && roleOf(it) == DeviceRole.EARBUDS }
        return all.firstOrNull { it.sameAs(call.current) } ?: all.firstOrNull()
    }

    fun phoneEndpoint(available: List<RouteEndpoint>, pref: PhoneFallback): RouteEndpoint? {
        val speaker = available.firstOrNull { it.type == EndpointType.SPEAKER }
        val wired = available.firstOrNull { it.type == EndpointType.WIRED_HEADSET }
        val earpiece = available.firstOrNull { it.type == EndpointType.EARPIECE }
        return when (pref) {
            PhoneFallback.SPEAKER -> speaker ?: wired ?: earpiece
            PhoneFallback.EARPIECE -> wired ?: earpiece ?: speaker
        }
    }

    fun label(e: RouteEndpoint?): String = when (e?.type) {
        null -> "the current route"
        EndpointType.EARPIECE -> "the phone earpiece"
        EndpointType.SPEAKER -> "the phone loudspeaker"
        EndpointType.WIRED_HEADSET -> "the wired headset"
        EndpointType.BLUETOOTH -> e.name
        EndpointType.STREAMING -> "a streaming device"
        EndpointType.UNKNOWN -> "an unknown route"
    }
}
