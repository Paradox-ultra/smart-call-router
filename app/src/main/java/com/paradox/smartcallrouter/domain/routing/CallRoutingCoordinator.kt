package com.paradox.smartcallrouter.domain.routing

import com.paradox.smartcallrouter.domain.model.CallPhase
import com.paradox.smartcallrouter.domain.model.CallSnapshot
import com.paradox.smartcallrouter.domain.model.DeviceRole
import com.paradox.smartcallrouter.domain.model.EndpointType
import com.paradox.smartcallrouter.domain.model.LiveCallState
import com.paradox.smartcallrouter.domain.model.RouteEndpoint
import com.paradox.smartcallrouter.domain.model.RoutingSettings
import com.paradox.smartcallrouter.domain.model.SwitchStatus
import com.paradox.smartcallrouter.domain.model.Trigger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The only thing the coordinator needs from Android: "please move call audio here". */
fun interface RouteBridge {
    /** [onResult] reports whether Android *accepted the request*. Success is only claimed once the route is observed. */
    /** [attempt] lets Android-side code vary the method on retries (1-based). */
    fun request(target: RouteEndpoint, attempt: Int, onResult: (accepted: Boolean, error: String?) -> Unit)
}

/**
 * Turns noisy Telecom/Bluetooth events into at most one route request at a time, verifies each
 * request against the route Android actually reports, and refuses to loop.
 *
 * Plain Kotlin + coroutines: it runs on the main thread in the app and on virtual time in tests.
 */
class CallRoutingCoordinator(
    private val scope: CoroutineScope,
    private val bridge: RouteBridge,
    private val roleOf: (RouteEndpoint) -> DeviceRole,
    private val settings: () -> RoutingSettings,
    private val log: (String) -> Unit,
    private val now: () -> Long,
    private val onSuggest: (RouteEndpoint, String) -> Unit = { _, _ -> },
) {
    companion object {
        const val DEBOUNCE_MS = 300L
        const val CONFIRM_TIMEOUT_MS = 3_000L
        const val RETRY_DELAY_MS = 800L
        const val GRACE_AFTER_CONNECT_MS = 2_500L
        const val MAX_SWITCHES_PER_CALL = 8
        /** A Bluetooth headset can be slow to release audio; Android then times out the request. */
        const val MAX_ATTEMPTS = 4
    }

    private data class Pending(val target: RouteEndpoint, val attempt: Int)

    private val _state = MutableStateFlow(LiveCallState(controlAvailable = true))
    val state: StateFlow<LiveCallState> = _state

    private var pending: Pending? = null
    private var switches = 0
    private var graceUntil = 0L
    private var evalJob: Job? = null
    private var timeoutJob: Job? = null
    private var retryJob: Job? = null
    private var queuedTrigger: Trigger? = null
    private var gaveUp = false
    private var lastLoggedReason = ""

    // ---------------------------------------------------------------- inputs

    fun onCallPhase(phase: CallPhase, emergency: Boolean) {
        val prev = _state.value.phase
        if (phase == CallPhase.ENDED || phase == CallPhase.NONE) {
            if (prev != CallPhase.NONE) log("Call ended; temporary routing state cleared.")
            reset()
            return
        }
        _state.update { it.copy(phase = phase, isEmergency = emergency) }
        if (emergency && prev != phase) log("Emergency call detected; routing is hands-off.")
        when {
            prev == CallPhase.RINGING && phase == CallPhase.ACTIVE -> {
                graceUntil = now() + GRACE_AFTER_CONNECT_MS
                log("Call answered.")
                schedule(Trigger.CALL_ANSWERED)
            }
            prev == CallPhase.NONE && (phase == CallPhase.ACTIVE || phase == CallPhase.DIALING) -> {
                graceUntil = now() + GRACE_AFTER_CONNECT_MS
                schedule(Trigger.CALL_STARTED)
            }
            prev == CallPhase.NONE && phase == CallPhase.RINGING -> log("Incoming call ringing.")
            prev == CallPhase.DIALING && phase == CallPhase.ACTIVE -> schedule(Trigger.CALL_ANSWERED)
            prev == CallPhase.HOLDING && phase == CallPhase.ACTIVE -> schedule(Trigger.ROUTE_CHANGED)
        }
    }

    fun onRoute(current: RouteEndpoint?, available: List<RouteEndpoint>) {
        val old = _state.value
        val oldEarbuds = earbudsIn(old.available)
        val newEarbuds = earbudsIn(available)
        val p = pending
        _state.update { it.copy(current = current, available = available) }

        if (p != null && p.target.sameAs(current)) {
            pending = null
            timeoutJob?.cancel()
            _state.update { it.copy(switchStatus = SwitchStatus.CONFIRMED) }
            log("Confirmed: call audio is now on ${CallRoutingPolicy.label(current)}.")
        }

        var trigger = Trigger.ROUTE_CHANGED
        val inCall = old.phase != CallPhase.NONE
        if (inCall && old.available.isNotEmpty() && newEarbuds != null && oldEarbuds == null) {
            trigger = Trigger.EARBUDS_APPEARED
            _state.update { it.copy(manualOverride = null) }
            log("Earbuds became available for call audio.")
        } else if (inCall && newEarbuds == null && oldEarbuds != null) {
            trigger = Trigger.EARBUDS_LOST
            log("Earbuds are no longer available for call audio.")
        } else if (looksManual(old, current, available, p)) {
            _state.update { it.copy(manualOverride = current) }
            log("You switched to ${CallRoutingPolicy.label(current)}; respecting that for this call.")
        }
        if (current != null && current.type == EndpointType.BLUETOOTH && roleOf(current) == DeviceRole.WATCH) {
            log("Android put call audio on the watch (${current.name}).")
            trigger = Trigger.WATCH_CHANGED
        }
        schedule(trigger)
    }

    fun onSettingsChanged() = schedule(Trigger.SETTINGS_CHANGED)

    /** The user tapped a route in our notification/UI. The watch is refused. */
    fun userSelect(target: RouteEndpoint) {
        if (target.type == EndpointType.BLUETOOTH && roleOf(target) == DeviceRole.WATCH) {
            log("Refused: the watch is never used for call audio.")
            return
        }
        _state.update { it.copy(manualOverride = target) }
        log("You chose ${CallRoutingPolicy.label(target)}.")
        if (!target.sameAs(_state.value.current)) request(target, attempt = 1)
    }

    fun reset() {
        evalJob?.cancel(); timeoutJob?.cancel(); retryJob?.cancel()
        pending = null; switches = 0; gaveUp = false; queuedTrigger = null; lastLoggedReason = ""
        _state.value = LiveCallState(controlAvailable = true)
    }

    // ---------------------------------------------------------------- engine

    private fun looksManual(old: LiveCallState, current: RouteEndpoint?, available: List<RouteEndpoint>, p: Pending?): Boolean {
        if (p != null || current == null || old.current == null) return false
        if (old.phase != CallPhase.ACTIVE) return false
        if (current.sameAs(old.current)) return false
        if (now() < graceUntil) return false
        // The old route vanished (device disconnected): that's the system, not the user.
        if (available.none { it.sameAs(old.current) }) return false
        if (current.type == EndpointType.BLUETOOTH && roleOf(current) == DeviceRole.WATCH) return false
        return true
    }

    private fun priority(t: Trigger): Int = when (t) {
        Trigger.WATCH_CHANGED -> 5
        Trigger.EARBUDS_APPEARED -> 4
        Trigger.CALL_ANSWERED, Trigger.CALL_STARTED -> 3
        Trigger.EARBUDS_LOST -> 2
        else -> 1
    }

    private fun schedule(trigger: Trigger) {
        val q = queuedTrigger
        queuedTrigger = if (q == null || priority(trigger) > priority(q)) trigger else q
        evalJob?.cancel()
        evalJob = scope.launch {
            delay(DEBOUNCE_MS)
            val t = queuedTrigger ?: trigger
            queuedTrigger = null
            evaluate(t)
        }
    }

    private fun evaluate(trigger: Trigger) {
        val st = _state.value
        if (st.phase != CallPhase.ACTIVE && st.phase != CallPhase.DIALING) return
        if (pending != null) return // wait for the outstanding request to confirm or time out
        val decision = CallRoutingPolicy.decide(
            PolicyInput(
                call = CallSnapshot(st.phase, st.isEmergency, st.current, st.available),
                settings = settings(),
                trigger = trigger,
                manualOverride = st.manualOverride,
                roleOf = roleOf,
            )
        )
        _state.update { it.copy(lastDecision = decision.reason) }
        when (decision) {
            is RoutingDecision.Keep, is RoutingDecision.Unavailable -> logOnce(decision.reason)
            is RoutingDecision.Suggest -> { logOnce(decision.reason); onSuggest(decision.target, decision.reason) }
            is RoutingDecision.Switch -> {
                if (gaveUp) return
                if (switches >= MAX_SWITCHES_PER_CALL) {
                    gaveUp = true
                    val msg = "Android keeps moving the audio, so automatic switching stopped for this call to avoid a loop. " +
                        "Pick the route in the call screen."
                    _state.update { it.copy(lastDecision = msg, switchStatus = SwitchStatus.FAILED) }
                    log(msg)
                    return
                }
                logOnce(decision.reason)
                request(decision.target, attempt = 1)
            }
        }
    }

    private fun request(target: RouteEndpoint, attempt: Int) {
        switches++
        val p = Pending(target, attempt)
        pending = p
        _state.update { it.copy(switchStatus = SwitchStatus.REQUESTED, switchTarget = target) }
        log("Requested ${CallRoutingPolicy.label(target)} (attempt $attempt).")
        bridge.request(target, attempt) { accepted, error ->
            if (!accepted && pending == p) {
                pending = null
                timeoutJob?.cancel()
                log("Android rejected the switch to ${CallRoutingPolicy.label(target)}${error?.let { ": $it" } ?: ""}.")
                retryOrFail(target, attempt)
            }
        }
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(CONFIRM_TIMEOUT_MS)
            if (pending != p) return@launch
            pending = null
            log("Not confirmed: Android did not move audio to ${CallRoutingPolicy.label(target)}.")
            retryOrFail(target, attempt)
        }
    }

    private fun retryOrFail(target: RouteEndpoint, attempt: Int) {
        if (attempt >= MAX_ATTEMPTS || switches >= MAX_SWITCHES_PER_CALL) {
            val msg = if (target.isPhoneSide)
                "Android couldn't take the audio back from the Bluetooth device after $attempt tries. " +
                    "Use the call screen's audio button, or turn off \"Phone calls\" for the watch in Bluetooth settings."
            else "Android couldn't move the call to ${CallRoutingPolicy.label(target)} after $attempt tries."
            _state.update { it.copy(switchStatus = SwitchStatus.FAILED, lastDecision = msg) }
            log(msg)
            return
        }
        _state.update { it.copy(switchStatus = SwitchStatus.REQUESTED, switchTarget = target) }
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(RETRY_DELAY_MS * attempt)
            val st = _state.value
            if (st.phase != CallPhase.ACTIVE && st.phase != CallPhase.DIALING) return@launch
            if (pending != null) return@launch
            val stillWanted = st.available.any { it.sameAs(target) } && !target.sameAs(st.current)
            if (stillWanted) request(target, attempt + 1)
            else _state.update { it.copy(switchStatus = if (target.sameAs(st.current)) SwitchStatus.CONFIRMED else SwitchStatus.NONE) }
        }
    }

    private fun earbudsIn(list: List<RouteEndpoint>): RouteEndpoint? =
        list.firstOrNull { it.type == EndpointType.BLUETOOTH && roleOf(it) == DeviceRole.EARBUDS }

    private fun logOnce(reason: String) {
        if (reason != lastLoggedReason) {
            lastLoggedReason = reason
            log(reason)
        }
    }
}
