package com.ddm.digitaldelaymax.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

data class AudioRouteDevice(
    val id: Int,
    val label: String,
    val badge: String,
    val isLowLatencyFriendly: Boolean
)

object AudioDeviceHelper {

    fun getInputDevices(context: Context): List<AudioRouteDevice> {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return listOf(defaultInputDevice())

        val result = mutableListOf(defaultInputDevice())
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)

        for (device in devices) {
            val mapped = mapInputDevice(device) ?: continue
            if (result.none { it.id == mapped.id }) {
                result.add(mapped)
            }
        }
        return result
    }

    fun getOutputDevices(context: Context): List<AudioRouteDevice> {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return listOf(defaultOutputDevice())

        val result = mutableListOf(defaultOutputDevice())
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

        for (device in devices) {
            val mapped = mapOutputDevice(device) ?: continue
            if (result.none { it.id == mapped.id }) {
                result.add(mapped)
            }
        }
        return result
    }

    private fun defaultInputDevice() = AudioRouteDevice(
        id = 0,
        label = "Auto Input (Default Mic)",
        badge = "AUTO",
        isLowLatencyFriendly = true
    )

    private fun defaultOutputDevice() = AudioRouteDevice(
        id = 0,
        label = "Auto Output (Wired / USB)",
        badge = "AUTO",
        isLowLatencyFriendly = true
    )

    private fun mapInputDevice(device: AudioDeviceInfo): AudioRouteDevice? {
        val product = device.productName?.toString()?.trim().orEmpty()
        return when (device.type) {
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET -> AudioRouteDevice(
                id = device.id,
                label = if (product.isNotEmpty()) product else "USB Audio Interface / Mic",
                badge = "USB",
                isLowLatencyFriendly = true
            )

            AudioDeviceInfo.TYPE_WIRED_HEADSET -> AudioRouteDevice(
                id = device.id,
                label = if (product.isNotEmpty()) "Wired Headset ($product)" else "Wired Headset Mic",
                badge = "WIRED",
                isLowLatencyFriendly = true
            )

            AudioDeviceInfo.TYPE_BUILTIN_MIC -> AudioRouteDevice(
                id = device.id,
                label = "Phone Built-in Mic",
                badge = "MIC",
                isLowLatencyFriendly = true
            )

            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> AudioRouteDevice(
                id = device.id,
                label = if (product.isNotEmpty()) "BT Mic ($product)" else "Bluetooth Mic",
                badge = "BT",
                isLowLatencyFriendly = false
            )

            else -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    device.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                ) {
                    AudioRouteDevice(
                        id = device.id,
                        label = if (product.isNotEmpty()) "BLE Mic ($product)" else "BLE Headset Mic",
                        badge = "BLE",
                        isLowLatencyFriendly = false
                    )
                } else {
                    null
                }
            }
        }
    }

    private fun mapOutputDevice(device: AudioDeviceInfo): AudioRouteDevice? {
        val product = device.productName?.toString()?.trim().orEmpty()
        return when (device.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> AudioRouteDevice(
                id = device.id,
                label = if (product.isNotEmpty()) "Wired Headphones ($product)" else "Wired Headphones / Aux",
                badge = "WIRED",
                isLowLatencyFriendly = true
            )

            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_ACCESSORY -> AudioRouteDevice(
                id = device.id,
                label = if (product.isNotEmpty()) product else "USB DAC / Audio Interface",
                badge = "USB",
                isLowLatencyFriendly = true
            )

            AudioDeviceInfo.TYPE_AUX_LINE -> AudioRouteDevice(
                id = device.id,
                label = "Line Out / PA Amplifier",
                badge = "LINE",
                isLowLatencyFriendly = true
            )

            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> AudioRouteDevice(
                id = device.id,
                label = "Phone Speaker (Feedback Risk)",
                badge = "SPK",
                isLowLatencyFriendly = false
            )

            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> AudioRouteDevice(
                id = device.id,
                label = if (product.isNotEmpty()) "BT Audio ($product)" else "Bluetooth Audio",
                badge = "BT",
                isLowLatencyFriendly = false
            )

            else -> null
        }
    }
}
