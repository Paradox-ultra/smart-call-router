package com.paradox.smartcallrouter

import android.app.Application
import android.content.Context
import android.os.SystemClock
import com.paradox.smartcallrouter.data.bluetooth.DeviceConnectionRepository
import com.paradox.smartcallrouter.data.deviceintegrations.WatchControlRepository
import com.paradox.smartcallrouter.data.log.RoutingEventLogger
import com.paradox.smartcallrouter.data.preferences.UserPreferencesRepository
import com.paradox.smartcallrouter.data.telecom.CallStateRepository
import com.paradox.smartcallrouter.domain.model.DeviceRole
import com.paradox.smartcallrouter.domain.model.EndpointType
import com.paradox.smartcallrouter.domain.model.RouteEndpoint
import com.paradox.smartcallrouter.domain.model.SwitchStatus
import com.paradox.smartcallrouter.domain.routing.CallRoutingCoordinator
import com.paradox.smartcallrouter.service.notification.CallNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SmartCallRouterApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }
}

val Context.graph: AppGraph get() = (applicationContext as SmartCallRouterApp).graph

/** Hand-wired dependencies. Small app, no DI framework needed. */
class AppGraph(val context: Context) {
    val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val prefs = UserPreferencesRepository(context, mainScope)
    val logger = RoutingEventLogger(context, mainScope) { prefs.settings.value.diagnosticsLogging }
    val watch = WatchControlRepository(context)
    val devices = DeviceConnectionRepository(context, prefs, watch, logger, mainScope)
    val calls = CallStateRepository()
    val notifier = CallNotifier(context)

    /** Effective role of a call endpoint: only user-confirmed tags, plus "linked as watch" from Companion setup. */
    fun roleOf(endpoint: RouteEndpoint): DeviceRole {
        if (endpoint.type != EndpointType.BLUETOOTH) return DeviceRole.UNASSIGNED
        val address = endpoint.btAddress ?: devices.addressForName(endpoint.name) ?: return DeviceRole.UNASSIGNED
        val confirmed = prefs.roles.value[address.uppercase()]
        if (confirmed != null && confirmed != DeviceRole.UNASSIGNED) return confirmed
        if (watch.isLinked(address)) return DeviceRole.WATCH
        return DeviceRole.UNASSIGNED
    }

    val coordinator = CallRoutingCoordinator(
        scope = mainScope,
        bridge = { target, attempt, onResult ->
            val svc = calls.service
            if (svc == null) onResult(false, "Smart Call Router is not attached to this call") else svc.requestRoute(target, attempt, onResult)
        },
        roleOf = ::roleOf,
        settings = { prefs.settings.value },
        log = { logger.log(it) },
        now = { SystemClock.elapsedRealtime() },
        onSuggest = { target, reason -> notifier.showSuggestion(target, reason) },
    )

    fun shortLabel(e: RouteEndpoint): String = when (e.type) {
        EndpointType.EARPIECE -> "Phone earpiece"
        EndpointType.SPEAKER -> "Phone speaker"
        EndpointType.WIRED_HEADSET -> "Wired headset"
        else -> e.name
    }

    init {
        devices.start()
        mainScope.launch {
            var lastStatus = SwitchStatus.NONE
            coordinator.state.collect {
                notifier.update(it, prefs.settings.value, ::shortLabel)
                if (it.switchStatus == SwitchStatus.CONFIRMED && lastStatus != SwitchStatus.CONFIRMED) calls.service?.scheduleRecheck()
                lastStatus = it.switchStatus
            }
        }
    }
}
