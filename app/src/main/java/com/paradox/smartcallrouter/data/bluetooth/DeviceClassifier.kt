package com.paradox.smartcallrouter.data.bluetooth

import android.bluetooth.BluetoothClass
import com.paradox.smartcallrouter.domain.model.DeviceRole

/**
 * A *suggestion* only. Bluetooth-calling watches (boAt, Noise, Fire-Boltt, Amazfit...) often present
 * their calling side as an ordinary hands-free headset, so class bits alone can't tell a watch from
 * earbuds. Routing therefore uses only roles the user has confirmed.
 */
object DeviceClassifier {
    private val watchWords = listOf("watch", "lunar", "ldiscovery", "wave", "xtend", "storm", "blaze", "ultima",
        "enigma", "primia", "fit", "band", "amazfit", "gts", "gtr", "noise", "colorfit", "fire-boltt", "boltt", "_call", " call")
    private val budsWords = listOf("buds", "airdopes", "pods", "earbud", "ear", "tws", "headset", "headphone", "rockerz",
        "nirvana", "immortal", "jbl", "sony wf", "wf-", "wh-", "soundcore", "oneplus buds", "nord buds", "galaxy buds", "realme buds", "redmi buds")

    fun suggest(name: String?, btClass: BluetoothClass?): DeviceRole {
        val n = (name ?: "").lowercase()
        // Earbud words like "buds" are more specific than generic watch words like "fit"; check strong watch words first.
        if (n.contains("watch") || n.contains("lunar") || n.contains("ldiscovery")) return DeviceRole.WATCH
        if (btClass?.majorDeviceClass == BluetoothClass.Device.Major.WEARABLE) return DeviceRole.WATCH
        if (budsWords.any { n.contains(it) }) return DeviceRole.EARBUDS
        if (watchWords.any { n.contains(it) }) return DeviceRole.WATCH
        return when (btClass?.deviceClass) {
            BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET,
            BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES,
            BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE -> DeviceRole.EARBUDS
            else -> DeviceRole.UNASSIGNED
        }
    }
}
