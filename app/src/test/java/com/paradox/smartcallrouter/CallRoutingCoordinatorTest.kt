package com.paradox.smartcallrouter

import com.paradox.smartcallrouter.CallRoutingPolicyTest.Companion.BUDS
import com.paradox.smartcallrouter.CallRoutingPolicyTest.Companion.EARPIECE
import com.paradox.smartcallrouter.CallRoutingPolicyTest.Companion.SPEAKER
import com.paradox.smartcallrouter.CallRoutingPolicyTest.Companion.WATCH
import com.paradox.smartcallrouter.CallRoutingPolicyTest.Companion.roles
import com.paradox.smartcallrouter.domain.model.CallPhase
import com.paradox.smartcallrouter.domain.model.RouteEndpoint
import com.paradox.smartcallrouter.domain.model.RoutingSettings
import com.paradox.smartcallrouter.domain.model.SwitchStatus
import com.paradox.smartcallrouter.domain.routing.CallRoutingCoordinator
import com.paradox.smartcallrouter.domain.routing.RouteBridge
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CallRoutingCoordinatorTest {

    /** Fake Android: records requests; optionally "obeys" them by reporting the new route. */
    private class FakeTelecom(var obey: Boolean = true, var accept: Boolean = true, var rejectFirst: Int = 0) : RouteBridge {
        val requests = mutableListOf<RouteEndpoint>()
        val attempts = mutableListOf<Int>()
        var coordinator: CallRoutingCoordinator? = null
        var available: List<RouteEndpoint> = emptyList()
        override fun request(target: RouteEndpoint, attempt: Int, onResult: (Boolean, String?) -> Unit) {
            requests += target
            attempts += attempt
            if (rejectFirst > 0) { rejectFirst--; onResult(false, "timed out"); return }
            onResult(accept, if (accept) null else "rejected")
            if (accept && obey) coordinator?.onRoute(target, available)
        }
    }

    private fun TestScope.setup(
        telecom: FakeTelecom,
        settings: RoutingSettings = RoutingSettings(),
    ): CallRoutingCoordinator {
        val c = CallRoutingCoordinator(
            scope = this, bridge = telecom, roleOf = roles, settings = { settings },
            log = {}, now = { currentTime },
        )
        telecom.coordinator = c
        return c
    }

    @Test fun watchAnswer_movesToEarbuds_andConfirms() = runTest {
        val t = FakeTelecom(); val c = setup(t)
        t.available = listOf(EARPIECE, SPEAKER, BUDS, WATCH)
        c.onCallPhase(CallPhase.RINGING, false)
        c.onCallPhase(CallPhase.ACTIVE, false)
        c.onRoute(WATCH, t.available) // HFP answer from the watch pulled audio there
        advanceTimeBy(CallRoutingCoordinator.DEBOUNCE_MS + 10)
        assertEquals(listOf(BUDS), t.requests)
        assertEquals(SwitchStatus.CONFIRMED, c.state.value.switchStatus)
        assertTrue(c.state.value.current!!.sameAs(BUDS))
    }

    @Test fun watchAnswer_noEarbuds_movesToPhone() = runTest {
        val t = FakeTelecom(); val c = setup(t)
        t.available = listOf(EARPIECE, SPEAKER, WATCH)
        c.onCallPhase(CallPhase.RINGING, false); c.onCallPhase(CallPhase.ACTIVE, false)
        c.onRoute(WATCH, t.available)
        advanceTimeBy(400)
        assertEquals(listOf(EARPIECE), t.requests)
    }

    // 11. A failed switch never reports success
    @Test fun ignoredRequest_reportsFailed_notSuccess() = runTest {
        val t = FakeTelecom(obey = false); val c = setup(t)
        t.available = listOf(EARPIECE, BUDS, WATCH)
        c.onCallPhase(CallPhase.RINGING, false); c.onCallPhase(CallPhase.ACTIVE, false)
        c.onRoute(WATCH, t.available)
        advanceTimeBy(CallRoutingCoordinator.DEBOUNCE_MS + 10)
        assertEquals(SwitchStatus.REQUESTED, c.state.value.switchStatus)
        advanceTimeBy(CallRoutingCoordinator.CONFIRM_TIMEOUT_MS)
        assertTrue(c.state.value.switchStatus != SwitchStatus.CONFIRMED) // retrying, never "success"
        advanceTimeBy(30_000)
        assertEquals(SwitchStatus.FAILED, c.state.value.switchStatus)
        assertEquals(CallRoutingCoordinator.MAX_ATTEMPTS, t.requests.size)
    }

    @Test fun rejectedRequest_retriesThenReportsFailed() = runTest {
        val t = FakeTelecom(accept = false); val c = setup(t)
        t.available = listOf(EARPIECE, BUDS)
        c.onCallPhase(CallPhase.RINGING, false); c.onCallPhase(CallPhase.ACTIVE, false)
        c.onRoute(EARPIECE, t.available)
        advanceTimeBy(400)
        assertEquals(SwitchStatus.REQUESTED, c.state.value.switchStatus) // retrying, not yet a failure
        advanceTimeBy(20_000)
        assertEquals(CallRoutingCoordinator.MAX_ATTEMPTS, t.requests.size)
        assertEquals(SwitchStatus.FAILED, c.state.value.switchStatus)
    }

    // Field case (boAt watch on Galaxy F55): Android times out releasing the watch's audio, then succeeds.
    @Test fun watchSlowToRelease_succeedsOnRetry_alternatingMethods() = runTest {
        val t = FakeTelecom(rejectFirst = 2); val c = setup(t)
        t.available = listOf(EARPIECE, SPEAKER, WATCH)
        c.onCallPhase(CallPhase.RINGING, false); c.onCallPhase(CallPhase.ACTIVE, false)
        c.onRoute(WATCH, t.available)
        advanceTimeBy(20_000)
        assertEquals(listOf(1, 2, 3), t.attempts)
        assertEquals(SwitchStatus.CONFIRMED, c.state.value.switchStatus)
        assertTrue(c.state.value.current!!.sameAs(EARPIECE))
    }

    @Test fun noisyEvents_areDebounced_intoOneRequest() = runTest {
        val t = FakeTelecom(); val c = setup(t)
        t.available = listOf(EARPIECE, BUDS, WATCH)
        c.onCallPhase(CallPhase.RINGING, false); c.onCallPhase(CallPhase.ACTIVE, false)
        repeat(10) { c.onRoute(if (it % 2 == 0) WATCH else EARPIECE, t.available); advanceTimeBy(50) }
        advanceTimeBy(500)
        assertEquals(1, t.requests.size)
    }

    @Test fun androidFightingBack_stopsAfterLimit() = runTest {
        val t = FakeTelecom(obey = true); val c = setup(t)
        t.available = listOf(EARPIECE, BUDS, WATCH)
        c.onCallPhase(CallPhase.RINGING, false); c.onCallPhase(CallPhase.ACTIVE, false)
        repeat(30) {
            c.onRoute(WATCH, t.available) // Android keeps yanking audio back to the watch
            advanceTimeBy(500)
        }
        assertTrue(t.requests.size <= CallRoutingCoordinator.MAX_SWITCHES_PER_CALL)
        assertEquals(SwitchStatus.FAILED, c.state.value.switchStatus)
    }

    @Test fun earbudsDropMidCall_thenReconnect() = runTest {
        val t = FakeTelecom(); val c = setup(t)
        t.available = listOf(EARPIECE, BUDS, WATCH)
        c.onCallPhase(CallPhase.RINGING, false); c.onCallPhase(CallPhase.ACTIVE, false)
        c.onRoute(BUDS, t.available)
        advanceTimeBy(3_000)
        assertTrue(t.requests.isEmpty())
        // Earbuds die; Android falls back to the other HFP device, the watch.
        t.available = listOf(EARPIECE, SPEAKER, WATCH)
        c.onRoute(WATCH, t.available)
        advanceTimeBy(400)
        assertEquals(EARPIECE, t.requests.last())
        // Earbuds come back.
        t.available = listOf(EARPIECE, SPEAKER, BUDS, WATCH)
        c.onRoute(EARPIECE, t.available)
        advanceTimeBy(400)
        assertEquals(BUDS, t.requests.last())
    }

    @Test fun manualSpeaker_isRespected() = runTest {
        val t = FakeTelecom(); val c = setup(t)
        t.available = listOf(EARPIECE, SPEAKER, BUDS)
        c.onCallPhase(CallPhase.RINGING, false); c.onCallPhase(CallPhase.ACTIVE, false)
        c.onRoute(BUDS, t.available)
        advanceTimeBy(5_000)
        c.onRoute(SPEAKER, t.available) // user tapped Speaker in Samsung's call screen
        advanceTimeBy(1_000)
        assertTrue(t.requests.isEmpty())
        assertTrue(c.state.value.manualOverride!!.sameAs(SPEAKER))
    }

    @Test fun watchConnectsMidCall_routeUntouched() = runTest {
        val t = FakeTelecom(); val c = setup(t)
        t.available = listOf(EARPIECE, BUDS)
        c.onCallPhase(CallPhase.RINGING, false); c.onCallPhase(CallPhase.ACTIVE, false)
        c.onRoute(BUDS, t.available)
        advanceTimeBy(3_000)
        c.onRoute(BUDS, listOf(EARPIECE, BUDS, WATCH))
        advanceTimeBy(1_000)
        assertTrue(t.requests.isEmpty())
    }

    @Test fun userCannotSelectWatch() = runTest {
        val t = FakeTelecom(); val c = setup(t)
        t.available = listOf(EARPIECE, BUDS, WATCH)
        c.onCallPhase(CallPhase.RINGING, false); c.onCallPhase(CallPhase.ACTIVE, false)
        c.onRoute(BUDS, t.available); advanceTimeBy(1_000)
        c.userSelect(WATCH); runCurrent()
        assertTrue(t.requests.none { it.sameAs(WATCH) })
    }

    @Test fun emergencyCall_neverRouted() = runTest {
        val t = FakeTelecom(); val c = setup(t)
        t.available = listOf(EARPIECE, BUDS, WATCH)
        c.onCallPhase(CallPhase.DIALING, true)
        c.onRoute(WATCH, t.available)
        advanceTimeBy(5_000)
        assertTrue(t.requests.isEmpty())
    }

    @Test fun callEnd_clearsState() = runTest {
        val t = FakeTelecom(); val c = setup(t)
        t.available = listOf(EARPIECE, BUDS)
        c.onCallPhase(CallPhase.RINGING, false); c.onCallPhase(CallPhase.ACTIVE, false)
        c.onRoute(EARPIECE, t.available); advanceTimeBy(1_000)
        c.onCallPhase(CallPhase.ENDED, false)
        assertEquals(CallPhase.NONE, c.state.value.phase)
        assertEquals(null, c.state.value.current)
    }
}
