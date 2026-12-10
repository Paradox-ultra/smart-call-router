package com.paradox.smartcallrouter

import com.paradox.smartcallrouter.domain.model.CallPhase
import com.paradox.smartcallrouter.domain.model.CallSnapshot
import com.paradox.smartcallrouter.domain.model.DeviceRole
import com.paradox.smartcallrouter.domain.model.EndpointType
import com.paradox.smartcallrouter.domain.model.PhoneFallback
import com.paradox.smartcallrouter.domain.model.RouteEndpoint
import com.paradox.smartcallrouter.domain.model.RoutingSettings
import com.paradox.smartcallrouter.domain.model.Trigger
import com.paradox.smartcallrouter.domain.routing.CallRoutingPolicy
import com.paradox.smartcallrouter.domain.routing.PolicyInput
import com.paradox.smartcallrouter.domain.routing.RoutingDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CallRoutingPolicyTest {

    companion object {
        val EARPIECE = RouteEndpoint(EndpointType.EARPIECE, "Phone")
        val SPEAKER = RouteEndpoint(EndpointType.SPEAKER, "Speaker")
        val BUDS = RouteEndpoint(EndpointType.BLUETOOTH, "Airdopes 141", "AA:AA:AA:AA:AA:01")
        val WATCH = RouteEndpoint(EndpointType.BLUETOOTH, "Lunar Discovery Neo", "BB:BB:BB:BB:BB:02")
        val CAR = RouteEndpoint(EndpointType.BLUETOOTH, "Car Kit", "CC:CC:CC:CC:CC:03")

        val roles: (RouteEndpoint) -> DeviceRole = {
            when (it.btAddress) {
                BUDS.btAddress -> DeviceRole.EARBUDS
                WATCH.btAddress -> DeviceRole.WATCH
                else -> DeviceRole.UNASSIGNED
            }
        }
    }

    private fun decide(
        current: RouteEndpoint?,
        available: List<RouteEndpoint>,
        trigger: Trigger = Trigger.CALL_ANSWERED,
        settings: RoutingSettings = RoutingSettings(),
        manual: RouteEndpoint? = null,
        emergency: Boolean = false,
        phase: CallPhase = CallPhase.ACTIVE,
        roleOf: (RouteEndpoint) -> DeviceRole = roles,
    ) = CallRoutingPolicy.decide(
        PolicyInput(CallSnapshot(phase, emergency, current, available), settings, trigger, manual, roleOf)
    )

    private fun assertSwitchTo(expected: RouteEndpoint, d: RoutingDecision) {
        assertTrue("expected Switch but was $d", d is RoutingDecision.Switch)
        assertTrue("expected ${expected.name} but was ${(d as RoutingDecision.Switch).target}", d.target.sameAs(expected))
    }

    private fun assertNeverWatch(d: RoutingDecision) {
        if (d is RoutingDecision.Switch) assertTrue("watch must never be chosen", !d.target.sameAs(WATCH))
        if (d is RoutingDecision.Suggest) assertTrue("watch must never be suggested", !d.target.sameAs(WATCH))
    }

    // 1. E available + S connected -> E (even when Android put audio on the watch after a watch answer)
    @Test fun earbudsAndWatch_answerOnWatch_goesToEarbuds() {
        val d = decide(current = WATCH, available = listOf(EARPIECE, SPEAKER, BUDS, WATCH))
        assertSwitchTo(BUDS, d)
    }

    @Test fun earbudsAndWatch_onEarpiece_goesToEarbuds() =
        assertSwitchTo(BUDS, decide(current = EARPIECE, available = listOf(EARPIECE, SPEAKER, BUDS, WATCH)))

    // 2. E unavailable + S connected -> P
    @Test fun watchOnly_answerOnWatch_goesToPhoneEarpiece() =
        assertSwitchTo(EARPIECE, decide(current = WATCH, available = listOf(EARPIECE, SPEAKER, WATCH)))

    @Test fun watchOnly_speakerPreference_goesToSpeaker() = assertSwitchTo(
        SPEAKER,
        decide(WATCH, listOf(EARPIECE, SPEAKER, WATCH), settings = RoutingSettings(phoneFallback = PhoneFallback.SPEAKER)),
    )

    // 3. E available + S disconnected -> E
    @Test fun earbudsOnly_goesToEarbuds() = assertSwitchTo(BUDS, decide(EARPIECE, listOf(EARPIECE, SPEAKER, BUDS)))

    @Test fun earbudsOnly_alreadyOnEarbuds_keeps() =
        assertTrue(decide(BUDS, listOf(EARPIECE, SPEAKER, BUDS)) is RoutingDecision.Keep)

    // 4. E unavailable + S disconnected -> P
    @Test fun phoneOnly_keepsPhone() = assertTrue(decide(EARPIECE, listOf(EARPIECE, SPEAKER)) is RoutingDecision.Keep)

    // 5./6. S connects or disconnects during a call -> route unchanged
    @Test fun watchConnectsDuringCall_routeUnchanged() {
        val d = decide(BUDS, listOf(EARPIECE, SPEAKER, BUDS, WATCH), trigger = Trigger.ENDPOINTS_CHANGED)
        assertTrue(d is RoutingDecision.Keep)
    }

    @Test fun watchDisconnectsDuringCall_routeUnchanged() {
        val d = decide(EARPIECE, listOf(EARPIECE, SPEAKER), trigger = Trigger.ENDPOINTS_CHANGED)
        assertTrue(d is RoutingDecision.Keep)
    }

    // 7. E disconnects during a call -> P (Android may fall back to the watch; we move off it)
    @Test fun earbudsDrop_androidFallsBackToWatch_goesToPhone() {
        val d = decide(WATCH, listOf(EARPIECE, SPEAKER, WATCH), trigger = Trigger.EARBUDS_LOST)
        assertSwitchTo(EARPIECE, d)
    }

    // 8. E reconnects during a call
    @Test fun earbudsReconnect_autoSwitchOn_goesToEarbuds() =
        assertSwitchTo(BUDS, decide(EARPIECE, listOf(EARPIECE, SPEAKER, BUDS), trigger = Trigger.EARBUDS_APPEARED))

    @Test fun earbudsReconnect_autoSwitchOff_keeps() {
        val d = decide(EARPIECE, listOf(EARPIECE, BUDS), Trigger.EARBUDS_APPEARED, RoutingSettings(autoSwitchOnEarbudsReconnect = false))
        assertTrue(d is RoutingDecision.Keep)
    }

    @Test fun earbudsReconnect_askFirst_suggests() {
        val d = decide(EARPIECE, listOf(EARPIECE, BUDS), Trigger.EARBUDS_APPEARED, RoutingSettings(askBeforeReconnectSwitch = true))
        assertTrue(d is RoutingDecision.Suggest)
    }

    // 9. paired-but-disconnected E is not available: it simply isn't in Telecom's endpoint list
    @Test fun pairedButDisconnectedEarbuds_notAvailable() =
        assertTrue(decide(EARPIECE, listOf(EARPIECE, SPEAKER), Trigger.CALL_ANSWERED) is RoutingDecision.Keep)

    // 10. E connected for media only (no call profile) is not a call endpoint: same as 9, plus an
    // untagged Bluetooth endpoint is never treated as earbuds.
    @Test fun untaggedBluetoothDevice_isNotTreatedAsEarbuds() {
        val d = decide(EARPIECE, listOf(EARPIECE, CAR))
        assertTrue(d is RoutingDecision.Keep)
    }

    // 12. Emergency calls are never touched, even if audio is on the watch
    @Test fun emergency_isNeverOverridden() {
        val d = decide(WATCH, listOf(EARPIECE, BUDS, WATCH), emergency = true)
        assertTrue(d is RoutingDecision.Keep)
    }

    // Manual choice respected, unless strict mode
    @Test fun manualPhoneChoice_respected() {
        val d = decide(SPEAKER, listOf(EARPIECE, SPEAKER, BUDS), Trigger.ROUTE_CHANGED, manual = SPEAKER)
        assertTrue(d is RoutingDecision.Keep)
    }

    @Test fun manualPhoneChoice_strictMode_backToEarbuds() =
        assertSwitchTo(BUDS, decide(SPEAKER, listOf(EARPIECE, SPEAKER, BUDS), Trigger.ROUTE_CHANGED, RoutingSettings(strictMode = true), manual = SPEAKER))

    @Test fun manualWatchChoice_isNeverRespected() =
        assertSwitchTo(BUDS, decide(WATCH, listOf(EARPIECE, BUDS, WATCH), Trigger.ROUTE_CHANGED, manual = WATCH))

    @Test fun ringing_doesNothing() =
        assertTrue(decide(WATCH, listOf(EARPIECE, WATCH), phase = CallPhase.RINGING) is RoutingDecision.Keep)

    @Test fun watchOnlyRouteLeft_reportsUnavailable() =
        assertTrue(decide(WATCH, listOf(WATCH)) is RoutingDecision.Unavailable)

    @Test fun watchIsNeverChosen_exhaustive() {
        val all = listOf(EARPIECE, SPEAKER, BUDS, WATCH, CAR)
        val currents = listOf(null) + all
        for (cur in currents) for (t in Trigger.values()) for (strict in listOf(true, false)) for (eFirst in listOf(true, false)) {
            val subsets = listOf(all, all - BUDS, all - EARPIECE, listOf(WATCH, SPEAKER), listOf(WATCH, BUDS))
            for (av in subsets) {
                val d = decide(cur, av, t, RoutingSettings(strictMode = strict, earbudsFirst = eFirst))
                assertNeverWatch(d)
            }
        }
    }

    @Test fun earbudsFirstOff_staysOnPhone() =
        assertTrue(decide(EARPIECE, listOf(EARPIECE, BUDS), settings = RoutingSettings(earbudsFirst = false)) is RoutingDecision.Keep)

    @Test fun phoneEndpoint_prefersWiredForEarpiecePreference() {
        val wired = RouteEndpoint(EndpointType.WIRED_HEADSET, "Wired")
        assertEquals(wired, CallRoutingPolicy.phoneEndpoint(listOf(wired, SPEAKER), PhoneFallback.EARPIECE))
    }
}
