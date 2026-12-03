package com.voiceclaude.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Routes microphone input and speech output through a connected Bluetooth headset (SCO / BLE
 * headset) using communication mode. When no headset is connected nothing is changed, so audio
 * keeps using the phone's own mic and speaker.
 */
class BluetoothRouter(private val context: Context) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /** True while a Bluetooth headset is carrying call-quality audio. */
    @Volatile
    var routed: Boolean = false
        private set

    /** Applies the best available route and returns a human-readable description. */
    fun enable(): String {
        release()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) enableModern() else enableLegacy()
    }

    fun release() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audio.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            run {
                audio.stopBluetoothSco()
                audio.isBluetoothScoOn = false
            }
        }
        audio.mode = AudioManager.MODE_NORMAL
        routed = false
    }

    private fun enableModern(): String {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return "Bluetooth permission not granted: using the phone mic and speaker."
        val device = audio.availableCommunicationDevices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        } ?: return "No Bluetooth headset connected: using the phone mic and speaker."
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        return if (audio.setCommunicationDevice(device)) {
            routed = true
            "Audio routed through Bluetooth headset: ${device.productName}."
        } else {
            audio.mode = AudioManager.MODE_NORMAL
            "Could not use Bluetooth headset ${device.productName}: using the phone mic and speaker."
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun enableLegacy(): String {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        val connected = try {
            adapter?.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothProfile.STATE_CONNECTED
        } catch (e: SecurityException) {
            false
        }
        if (!connected || !audio.isBluetoothScoAvailableOffCall) {
            return "No Bluetooth headset connected: using the phone mic and speaker."
        }
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        audio.startBluetoothSco()
        audio.isBluetoothScoOn = true
        routed = true
        return "Audio routed through Bluetooth headset (SCO)."
    }
}
