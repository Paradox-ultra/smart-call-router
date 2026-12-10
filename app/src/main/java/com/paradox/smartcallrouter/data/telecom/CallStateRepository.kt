package com.paradox.smartcallrouter.data.telecom

import com.paradox.smartcallrouter.service.callmonitor.RouterInCallService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Holds the link to the InCallService while Telecom has it bound (only during calls).
 * [everBound] proves to the user that Android really is giving this app call access.
 */
class CallStateRepository {
    @Volatile var service: RouterInCallService? = null
        private set

    private val _bound = MutableStateFlow(false)
    val bound: StateFlow<Boolean> = _bound

    private val _everBound = MutableStateFlow(false)
    val everBound: StateFlow<Boolean> = _everBound

    fun attach(s: RouterInCallService) {
        service = s
        _bound.value = true
        _everBound.value = true
    }

    fun detach(s: RouterInCallService) {
        if (service === s) service = null
        _bound.value = false
    }
}
