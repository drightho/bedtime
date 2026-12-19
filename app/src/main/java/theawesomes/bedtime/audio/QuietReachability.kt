package theawesomes.bedtime.audio

import android.media.AudioDeviceInfo

/** Connected output types a session-0 effect may not reach: Bluetooth, USB, HDMI, IP/cast and bus outputs. */
private val UNREACHABLE_TYPES = setOf(
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 23 /* HEARING_AID */,
    26 /* BLE_HEADSET */, 27 /* BLE_SPEAKER */, 30 /* BLE_BROADCAST */,
    AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY, 22 /* USB_HEADSET */,
    AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, 29 /* HDMI_EARC */,
    AudioDeviceInfo.TYPE_IP, AudioDeviceInfo.TYPE_BUS,
)

/**
 * Story #128: false when any connected output type is one the effect may not reach (a denylist,
 * because emulator images list extra routes). Empty or unknown types count as reachable.
 */
fun quietReachable(outputTypes: Set<Int>): Boolean = outputTypes.none { it in UNREACHABLE_TYPES }
