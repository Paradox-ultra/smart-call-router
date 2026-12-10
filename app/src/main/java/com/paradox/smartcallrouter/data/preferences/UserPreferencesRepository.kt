package com.paradox.smartcallrouter.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.paradox.smartcallrouter.domain.model.DeviceRole
import com.paradox.smartcallrouter.domain.model.PhoneFallback
import com.paradox.smartcallrouter.domain.model.RoutingSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

private val Context.dataStore by preferencesDataStore(name = "settings")

/** Settings and device tags, stored locally with DataStore. Nothing leaves the phone. */
class UserPreferencesRepository(private val context: Context, private val scope: CoroutineScope) {

    private object Keys {
        val earbudsFirst = booleanPreferencesKey("earbuds_first")
        val allowPhoneFallback = booleanPreferencesKey("allow_phone_fallback")
        val phoneFallback = stringPreferencesKey("phone_fallback")
        val autoSwitch = booleanPreferencesKey("auto_switch_reconnect")
        val askBefore = booleanPreferencesKey("ask_before_reconnect")
        val showNotification = booleanPreferencesKey("show_call_notification")
        val strict = booleanPreferencesKey("strict_mode")
        val diagnostics = booleanPreferencesKey("diagnostics_logging")
        val roles = stringSetPreferencesKey("device_roles")
    }

    private val _settings = MutableStateFlow(RoutingSettings())
    val settings: StateFlow<RoutingSettings> = _settings

    /** address (upper case) -> confirmed role */
    private val _roles = MutableStateFlow<Map<String, DeviceRole>>(emptyMap())
    val roles: StateFlow<Map<String, DeviceRole>> = _roles

    init {
        // Telecom can start the process for a call; routing needs the user's tags before the first decision.
        runBlocking(Dispatchers.IO) { apply(context.dataStore.data.first()) }
        scope.launch { context.dataStore.data.collect { apply(it) } }
    }

    private fun apply(p: Preferences) {
        val d = RoutingSettings()
        _settings.value = RoutingSettings(
            earbudsFirst = p[Keys.earbudsFirst] ?: d.earbudsFirst,
            neverWatchAudio = true,
            allowPhoneFallback = p[Keys.allowPhoneFallback] ?: d.allowPhoneFallback,
            phoneFallback = p[Keys.phoneFallback]?.let { runCatching { PhoneFallback.valueOf(it) }.getOrNull() } ?: d.phoneFallback,
            autoSwitchOnEarbudsReconnect = p[Keys.autoSwitch] ?: d.autoSwitchOnEarbudsReconnect,
            askBeforeReconnectSwitch = p[Keys.askBefore] ?: d.askBeforeReconnectSwitch,
            showCallNotification = p[Keys.showNotification] ?: d.showCallNotification,
            strictMode = p[Keys.strict] ?: d.strictMode,
            diagnosticsLogging = p[Keys.diagnostics] ?: d.diagnosticsLogging,
        )
        _roles.value = (p[Keys.roles] ?: emptySet()).mapNotNull { entry ->
            val parts = entry.split('|')
            if (parts.size != 2) null
            else runCatching { parts[0].uppercase() to DeviceRole.valueOf(parts[1]) }.getOrNull()
        }.toMap()
    }

    fun update(transform: (RoutingSettings) -> RoutingSettings) {
        val n = transform(_settings.value).copy(neverWatchAudio = true)
        _settings.value = n
        scope.launch {
            context.dataStore.edit { p ->
                p[Keys.earbudsFirst] = n.earbudsFirst
                p[Keys.allowPhoneFallback] = n.allowPhoneFallback
                p[Keys.phoneFallback] = n.phoneFallback.name
                p[Keys.autoSwitch] = n.autoSwitchOnEarbudsReconnect
                p[Keys.askBefore] = n.askBeforeReconnectSwitch
                p[Keys.showNotification] = n.showCallNotification
                p[Keys.strict] = n.strictMode
                p[Keys.diagnostics] = n.diagnosticsLogging
            }
        }
    }

    fun setRole(address: String, role: DeviceRole) {
        val key = address.uppercase()
        val next = _roles.value.toMutableMap()
        if (role == DeviceRole.UNASSIGNED) next.remove(key) else next[key] = role
        // Several devices may be tagged as earbuds; whichever is connected for calls is used.
        _roles.value = next
        scope.launch {
            context.dataStore.edit { p -> p[Keys.roles] = next.map { "${it.key}|${it.value.name}" }.toSet() }
        }
    }
}
