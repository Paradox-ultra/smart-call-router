package com.paradox.smartcallrouter.data.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.paradox.smartcallrouter.data.deviceintegrations.WatchControlRepository
import com.paradox.smartcallrouter.data.log.RoutingEventLogger
import com.paradox.smartcallrouter.data.preferences.UserPreferencesRepository
import com.paradox.smartcallrouter.domain.model.BtDevice
import com.paradox.smartcallrouter.domain.model.BtNames
import com.paradox.smartcallrouter.domain.model.DeviceRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Event-driven view of Bluetooth devices: no polling. Listens to the system's connection broadcasts and
 * keeps paired / connected / call-profile / media-profile as separate facts.
 */
@SuppressLint("MissingPermission")
class DeviceConnectionRepository(
    private val context: Context,
    private val prefs: UserPreferencesRepository,
    private val watch: WatchControlRepository,
    private val logger: RoutingEventLogger,
    private val scope: CoroutineScope,
) {
    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var headset: BluetoothHeadset? = null
    private var a2dp: BluetoothA2dp? = null
    private val aclConnected = mutableSetOf<String>()
    private var started = false
    private var receiverRegistered = false

    /** Every name Android may use for a device (system name and the user's rename), normalised -> address. */
    @Volatile private var nameIndex: Map<String, String> = emptyMap()

    private val _devices = MutableStateFlow<List<BtDevice>>(emptyList())
    val devices: StateFlow<List<BtDevice>> = _devices

    private val _bluetoothOn = MutableStateFlow(false)
    val bluetoothOn: StateFlow<Boolean> = _bluetoothOn

    private val _permissionGranted = MutableStateFlow(hasPermission())
    val permissionGranted: StateFlow<Boolean> = _permissionGranted

    val hasBluetooth: Boolean get() = adapter != null

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private val listener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            when (profile) {
                BluetoothProfile.HEADSET -> headset = proxy as BluetoothHeadset
                BluetoothProfile.A2DP -> a2dp = proxy as BluetoothA2dp
            }
            refresh()
        }

        override fun onServiceDisconnected(profile: Int) {
            when (profile) {
                BluetoothProfile.HEADSET -> headset = null
                BluetoothProfile.A2DP -> a2dp = null
            }
            refresh()
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val dev: BluetoothDevice? = if (android.os.Build.VERSION.SDK_INT >= 33)
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            val label = dev?.let { safeName(it) } ?: "Bluetooth"
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> dev?.let { aclConnected += it.address.uppercase() }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> dev?.let { aclConnected -= it.address.uppercase() }
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                    val s = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                    if (s == BluetoothProfile.STATE_CONNECTED) logger.log("$label connected for calls.")
                    if (s == BluetoothProfile.STATE_DISCONNECTED) logger.log("$label disconnected from calls.")
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val s = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
                    if (s == BluetoothAdapter.STATE_OFF) { aclConnected.clear(); logger.log("Bluetooth turned off.") }
                    if (s == BluetoothAdapter.STATE_ON) { logger.log("Bluetooth turned on."); connectProxies() }
                }
            }
            refresh()
        }
    }

    fun start() {
        scope.launch {
            combine(prefs.roles, watch.linked) { _, _ -> Unit }.collect { refresh() }
        }
        ensureStarted()
    }

    /** Call again after the user grants BLUETOOTH_CONNECT. */
    fun ensureStarted() {
        _permissionGranted.value = hasPermission()
        if (adapter == null || !hasPermission()) { refresh(); return }
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            }
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
        if (!started) {
            started = true
            connectProxies()
        }
        refresh()
    }

    private fun connectProxies() {
        val a = adapter ?: return
        runCatching {
            a.getProfileProxy(context, listener, BluetoothProfile.HEADSET)
            a.getProfileProxy(context, listener, BluetoothProfile.A2DP)
        }
    }

    fun refresh() {
        _permissionGranted.value = hasPermission()
        val a = adapter
        if (a == null || !hasPermission()) {
            _bluetoothOn.value = a?.let { runCatching { it.isEnabled }.getOrDefault(false) } ?: false
            _devices.value = emptyList()
            return
        }
        _bluetoothOn.value = runCatching { a.isEnabled }.getOrDefault(false)
        val hfp = runCatching { headset?.connectedDevices.orEmpty().map { it.address.uppercase() }.toSet() }.getOrDefault(emptySet())
        val media = runCatching { a2dp?.connectedDevices.orEmpty().map { it.address.uppercase() }.toSet() }.getOrDefault(emptySet())
        val roles = prefs.roles.value
        val bonded = runCatching { a.bondedDevices.orEmpty().toList() }.getOrDefault(emptyList())
        nameIndex = buildMap {
            bonded.forEach { d -> namesOf(d).forEach { n -> putIfAbsent(BtNames.normalize(n), d.address.uppercase()) } }
        }
        _devices.value = bonded.map { d ->
            val addr = d.address.uppercase()
            val name = safeName(d)
            BtDevice(
                address = addr,
                name = name,
                role = roles[addr] ?: DeviceRole.UNASSIGNED,
                suggestedRole = DeviceClassifier.suggest(name, runCatching { d.bluetoothClass }.getOrNull()),
                bonded = true,
                aclConnected = addr in aclConnected || addr in hfp || addr in media,
                callProfileConnected = addr in hfp,
                mediaProfileConnected = addr in media,
                companionLinked = watch.isLinked(addr),
            )
        }.sortedWith(compareByDescending<BtDevice> { it.aclConnected }.thenBy { it.name.lowercase() })
    }

    /**
     * Telecom (API 34+) names Bluetooth endpoints without addresses, and it may use the device's own
     * name ("Redmi Buds 5") rather than the user's rename ("Chinmay's Redmi Buds 5"). Match either.
     */
    fun addressForName(name: String): String? = BtNames.match(name, nameIndex)

    /** System name and user alias of a device (either may be what Telecom shows). */
    fun namesOf(d: BluetoothDevice): Set<String> = buildSet {
        runCatching { d.name }.getOrNull()?.let { add(it) }
        if (android.os.Build.VERSION.SDK_INT >= 30) runCatching { d.alias }.getOrNull()?.let { add(it) }
    }

    fun nameOf(device: BluetoothDevice): String = safeName(device)

    private fun safeName(d: BluetoothDevice): String = runCatching {
        (if (android.os.Build.VERSION.SDK_INT >= 30) d.alias else null) ?: d.name ?: d.address
    }.getOrDefault("Bluetooth device")
}
