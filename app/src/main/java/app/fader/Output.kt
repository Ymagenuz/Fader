package app.fader

import android.annotation.SuppressLint
import android.content.res.Resources
import android.media.AudioDeviceInfo
import androidx.annotation.StringRes

enum class OutputKind { SPEAKER, WIRED, BLUETOOTH, USB, HDMI, OTHER }

/**
 * Where media is playing.
 *
 * @param name the device's own name, where it has a meaningful one (Bluetooth, USB, HDMI).
 * @param key identifies the output across connections, so its settings can be remembered.
 *   The phone's speaker and its headphone jack are one output each; the jack cannot tell one
 *   pair of headphones from another.
 */
data class Output(val kind: OutputKind, val name: String?, val key: String) {

    /** What this kind of output is called, for when it has no name of its own. */
    @get:StringRes
    val kindLabel: Int
        get() = when (kind) {
            OutputKind.SPEAKER -> R.string.output_speaker
            OutputKind.WIRED -> R.string.output_wired
            OutputKind.BLUETOOTH -> R.string.output_bluetooth
            OutputKind.USB -> R.string.output_usb
            OutputKind.HDMI -> R.string.output_hdmi
            OutputKind.OTHER -> R.string.output_other
        }

    /** What to call this output on screen. */
    fun label(res: Resources): String = name ?: res.getString(kindLabel)

    @SuppressLint("InlinedApi") // Plain constants; newer ones simply never turn up on older versions.
    companion object {
        val SPEAKER = Output(OutputKind.SPEAKER, null, "speaker")
        private val WIRED = Output(OutputKind.WIRED, null, "wired")

        fun of(device: AudioDeviceInfo): Output {
            val name = device.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            return when (kindOf(device.type)) {
                OutputKind.SPEAKER -> SPEAKER
                // A headphone jack reports the phone's own model as the product name.
                OutputKind.WIRED -> WIRED
                // Bluetooth devices go by their name, which is what the user recognises them
                // by and stays the same across LE Audio and classic connections.
                OutputKind.BLUETOOTH ->
                    Output(OutputKind.BLUETOOTH, name, "bt:" + (name ?: device.address.orEmpty()))
                OutputKind.USB -> Output(OutputKind.USB, name, "usb:" + name.orEmpty())
                OutputKind.HDMI -> Output(OutputKind.HDMI, name, "hdmi:" + name.orEmpty())
                OutputKind.OTHER -> Output(OutputKind.OTHER, name, "other:${device.type}:" + name.orEmpty())
            }
        }

        /**
         * The output among [devices] that media plays on. Where several are listed, the one
         * Android itself prefers for media: Bluetooth, then wired, USB, HDMI and the speaker.
         *
         * @param mediaOnly skip devices that never carry media, for when [devices] are simply
         *   everything connected rather than where media is actually going.
         */
        fun pick(devices: Collection<AudioDeviceInfo>, mediaOnly: Boolean = false): Output? =
            devices
                .filter { !mediaOnly || it.type in MEDIA_TYPES }
                .minByOrNull { PREFERENCE.indexOf(kindOf(it.type)) }
                ?.let(::of)

        private val PREFERENCE = listOf(
            OutputKind.BLUETOOTH, OutputKind.WIRED, OutputKind.USB, OutputKind.HDMI, OutputKind.OTHER, OutputKind.SPEAKER,
        )

        fun kindOf(type: Int): OutputKind = when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> OutputKind.SPEAKER

            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_LINE_DIGITAL,
            AudioDeviceInfo.TYPE_AUX_LINE -> OutputKind.WIRED

            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST -> OutputKind.BLUETOOTH

            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_DOCK,
            AudioDeviceInfo.TYPE_DOCK_ANALOG -> OutputKind.USB

            AudioDeviceInfo.TYPE_HDMI,
            AudioDeviceInfo.TYPE_HDMI_ARC,
            AudioDeviceInfo.TYPE_HDMI_EARC -> OutputKind.HDMI

            else -> OutputKind.OTHER
        }

        /** Outputs that play media when connected. Bluetooth SCO is the call channel and left out. */
        private val MEDIA_TYPES = setOf(
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_LINE_DIGITAL,
            AudioDeviceInfo.TYPE_AUX_LINE,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_DOCK,
            AudioDeviceInfo.TYPE_DOCK_ANALOG,
            AudioDeviceInfo.TYPE_HDMI,
            AudioDeviceInfo.TYPE_HDMI_ARC,
            AudioDeviceInfo.TYPE_HDMI_EARC,
        )
    }
}
