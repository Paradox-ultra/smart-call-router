package com.paradox.smartcallrouter.data.deviceintegrations

import android.annotation.SuppressLint
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telecom.TelecomManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Watch integration through Android's public Companion Device Manager (CDM).
 *
 * Linking the watch with DEVICE_PROFILE_WATCH (Android 12+) asks the user to grant this app the
 * "watch companion" role, which includes MANAGE_ONGOING_CALLS. With it, Telecom binds our
 * InCallService for every call, so we can observe and request call-audio routes while Samsung's
 * own phone app stays the dialer and call screen.
 *
 * Answering from the watch itself is the watch's own Bluetooth hands-free (HFP) feature; no SDK is
 * involved, and no app can change how the watch sends "answer".
 */
class WatchControlRepository(private val context: Context) {

    sealed interface LinkEvent {
        data class NeedsUserConfirmation(val intentSender: IntentSender) : LinkEvent
        data class Linked(val address: String?) : LinkEvent
        data class Failed(val message: String) : LinkEvent
    }

    private val cdm: CompanionDeviceManager? =
        if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP))
            context.getSystemService(CompanionDeviceManager::class.java) else null

    private val _linked = MutableStateFlow(readLinked())
    /** Bluetooth addresses (upper case) linked as a watch. */
    val linked: StateFlow<Set<String>> = _linked

    val companionSupported: Boolean get() = cdm != null

    fun refresh() { _linked.value = readLinked() }

    fun isLinked(address: String): Boolean = _linked.value.contains(address.uppercase())

    /** True when Telecom will bind our InCallService: the watch-companion role granted MANAGE_ONGOING_CALLS. */
    fun hasCallControl(): Boolean = runCatching {
        context.getSystemService(TelecomManager::class.java).hasManageOngoingCallsPermission()
    }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    private fun readLinked(): Set<String> {
        val m = cdm ?: return emptySet()
        return runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                m.myAssociations.mapNotNull { it.deviceMacAddress?.toString()?.uppercase() }.toSet()
            } else {
                @Suppress("DEPRECATION")
                m.associations.map { it.uppercase() }.toSet()
            }
        }.getOrDefault(emptySet())
    }

    /** Start linking the watch with the given classic Bluetooth address (picked from paired devices). */
    fun link(address: String, onEvent: (LinkEvent) -> Unit) {
        val m = cdm ?: return onEvent(LinkEvent.Failed("This phone does not support companion device setup."))
        val filter = BluetoothDeviceFilter.Builder()
            .setAddress(address.uppercase())
            .build()
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .setSingleDevice(true)
            .setDeviceProfile(AssociationRequest.DEVICE_PROFILE_WATCH)
            .build()

        val callback = object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) {
                onEvent(LinkEvent.NeedsUserConfirmation(intentSender))
            }

            @Deprecated("Deprecated in API 33")
            override fun onDeviceFound(intentSender: IntentSender) {
                onEvent(LinkEvent.NeedsUserConfirmation(intentSender))
            }

            override fun onAssociationCreated(associationInfo: AssociationInfo) {
                refresh()
                onEvent(LinkEvent.Linked(associationInfo.deviceMacAddress?.toString()))
            }

            override fun onFailure(error: CharSequence?) {
                onEvent(LinkEvent.Failed(error?.toString() ?: "Linking failed."))
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                m.associate(request, context.mainExecutor, callback)
            } else {
                @Suppress("DEPRECATION")
                m.associate(request, callback, Handler(Looper.getMainLooper()))
            }
        }.onFailure { onEvent(LinkEvent.Failed(it.message ?: "Linking failed.")) }
    }

    fun unlinkAll() {
        val m = cdm ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                m.myAssociations.forEach { m.disassociate(it.id) }
            } else {
                @Suppress("DEPRECATION")
                m.associations.forEach { m.disassociate(it) }
            }
        }
        refresh()
    }
}
