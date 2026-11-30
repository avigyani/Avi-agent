package com.avigyani.projectorremote

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf

/**
 * Turns the phone into a Bluetooth HID keyboard + consumer-control (media keys) device.
 * Kept as a process-wide singleton so the connection survives screen rotation / recomposition.
 */
@SuppressLint("MissingPermission")
object HidManager {

    const val REPORT_KEYBOARD = 1
    const val REPORT_CONSUMER = 2

    // HID usage IDs (Keyboard page 0x07)
    const val KEY_RIGHT = 0x4F
    const val KEY_LEFT = 0x50
    const val KEY_DOWN = 0x51
    const val KEY_UP = 0x52
    const val KEY_ENTER = 0x28
    const val KEY_ESC = 0x29
    const val KEY_BACKSPACE = 0x2A
    const val KEY_MENU = 0x65 // "Application" key -> KEYCODE_MENU on Android

    // Consumer page 0x0C
    const val CC_VOL_UP = 0x00E9
    const val CC_VOL_DOWN = 0x00EA
    const val CC_MUTE = 0x00E2
    const val CC_PLAY_PAUSE = 0x00CD
    const val CC_HOME = 0x0223
    const val CC_BACK = 0x0224
    const val CC_MENU = 0x0040

    private val DESCRIPTOR = byteArrayOf(
        // ---- Keyboard, report ID 1 ----
        0x05, 0x01,       // Usage Page (Generic Desktop)
        0x09, 0x06,       // Usage (Keyboard)
        0xA1.toByte(), 0x01, // Collection (Application)
        0x85.toByte(), 0x01, //   Report ID (1)
        0x05, 0x07,       //   Usage Page (Key Codes)
        0x19, 0xE0.toByte(), //   Usage Minimum (224)
        0x29, 0xE7.toByte(), //   Usage Maximum (231)
        0x15, 0x00,       //   Logical Minimum (0)
        0x25, 0x01,       //   Logical Maximum (1)
        0x75, 0x01,       //   Report Size (1)
        0x95.toByte(), 0x08, //   Report Count (8)
        0x81.toByte(), 0x02, //   Input (Data, Var, Abs) modifiers
        0x95.toByte(), 0x01, //   Report Count (1)
        0x75, 0x08,       //   Report Size (8)
        0x81.toByte(), 0x01, //   Input (Const) reserved
        0x95.toByte(), 0x06, //   Report Count (6)
        0x75, 0x08,       //   Report Size (8)
        0x15, 0x00,       //   Logical Minimum (0)
        0x25, 0x65,       //   Logical Maximum (101)
        0x05, 0x07,       //   Usage Page (Key Codes)
        0x19, 0x00,       //   Usage Minimum (0)
        0x29, 0x65,       //   Usage Maximum (101)
        0x81.toByte(), 0x00, //   Input (Data, Array)
        0xC0.toByte(),    // End Collection
        // ---- Consumer control, report ID 2 ----
        0x05, 0x0C,       // Usage Page (Consumer)
        0x09, 0x01,       // Usage (Consumer Control)
        0xA1.toByte(), 0x01, // Collection (Application)
        0x85.toByte(), 0x02, //   Report ID (2)
        0x15, 0x00,       //   Logical Minimum (0)
        0x26, 0xFF.toByte(), 0x03, // Logical Maximum (1023)
        0x19, 0x00,       //   Usage Minimum (0)
        0x2A, 0xFF.toByte(), 0x03, // Usage Maximum (1023)
        0x75, 0x10,       //   Report Size (16)
        0x95.toByte(), 0x01, //   Report Count (1)
        0x81.toByte(), 0x00, //   Input (Data, Array)
        0xC0.toByte()     // End Collection
    )

    val status = mutableStateOf("ಆರಂಭವಾಗುತ್ತಿದೆ… / Starting…")
    val registered = mutableStateOf(false)
    val connectedName = mutableStateOf<String?>(null)

    private var hid: BluetoothHidDevice? = null
    private var host: BluetoothDevice? = null
    private var pending: BluetoothDevice? = null
    private var appContext: Context? = null
    private val main = Handler(Looper.getMainLooper())

    fun adapter(ctx: Context): BluetoothAdapter? =
        ctx.getSystemService(BluetoothManager::class.java)?.adapter

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            this@HidManager.registered.value = registered
            if (registered) {
                status.value = "ಸಿದ್ಧ — ಪ್ರೊಜೆಕ್ಟರ್ ಆಯ್ಕೆಮಾಡಿ / Ready — pick projector"
                val target = pending ?: pluggedDevice
                if (target != null) {
                    pending = null
                    hid?.connect(target)
                }
            } else {
                status.value = "HID ನೋಂದಣಿ ಇಲ್ಲ / HID not registered"
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    connectedName.value = device.name ?: device.address
                    status.value = "ಸಂಪರ್ಕಿತ / Connected: ${connectedName.value}"
                }
                BluetoothProfile.STATE_CONNECTING ->
                    status.value = "ಸಂಪರ್ಕಿಸುತ್ತಿದೆ… / Connecting to ${device.name ?: device.address}"
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (host == null || host?.address == device.address) {
                        host = null
                        connectedName.value = null
                        status.value = "ಸಂಪರ್ಕ ಕಡಿತ / Disconnected"
                    }
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            val size = if (id.toInt() == REPORT_CONSUMER) 2 else 8
            hid?.replyReport(device, type, id, ByteArray(size))
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }
    }

    fun init(ctx: Context) {
        appContext = ctx.applicationContext
        if (hid != null) {
            if (!registered.value) register()
            return
        }
        val a = adapter(ctx)
        if (a == null) {
            status.value = "ಬ್ಲೂಟೂತ್ ಇಲ್ಲ / No Bluetooth"
            return
        }
        if (!a.isEnabled) {
            status.value = "ಬ್ಲೂಟೂತ್ ಆನ್ ಮಾಡಿ / Turn Bluetooth on"
        }
        val ok = a.getProfileProxy(ctx.applicationContext, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                hid = proxy as BluetoothHidDevice
                register()
            }

            override fun onServiceDisconnected(profile: Int) {
                hid = null
                registered.value = false
                connectedName.value = null
                status.value = "HID ಸೇವೆ ನಿಂತಿದೆ / HID service stopped"
            }
        }, BluetoothProfile.HID_DEVICE)
        if (!ok) status.value = "HID ಬೆಂಬಲ ಇಲ್ಲ / HID device profile not supported"
    }

    private fun register() {
        val h = hid ?: return
        val ctx = appContext ?: return
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "Projector Remote",
            "Phone remote (keyboard + media keys)",
            "Avigyani",
            BluetoothHidDevice.SUBCLASS1_COMBO,
            DESCRIPTOR
        )
        val ok = h.registerApp(sdp, null, null, ctx.mainExecutor, callback)
        if (!ok) status.value = "HID ನೋಂದಣಿ ವಿಫಲ / HID register failed"
    }

    fun connect(device: BluetoothDevice) {
        val h = hid
        if (h == null || !registered.value) {
            pending = device
            appContext?.let { init(it) }
            status.value = "ಕಾಯುತ್ತಿದೆ… / Waiting for HID service…"
            return
        }
        host?.let { if (it.address != device.address) h.disconnect(it) }
        if (device.bondState == BluetoothDevice.BOND_NONE) device.createBond()
        status.value = "ಸಂಪರ್ಕಿಸುತ್ತಿದೆ… / Connecting to ${device.name ?: device.address}"
        if (!h.connect(device)) {
            status.value = "ಸಂಪರ್ಕ ವಿಫಲ — ಪ್ರೊಜೆಕ್ಟರ್‌ನ Bluetooth ಸೆಟ್ಟಿಂಗ್‌ನಿಂದ ಜೋಡಿಸಿ / Connect failed — pair from projector's Bluetooth settings"
        }
    }

    fun disconnect() {
        host?.let { hid?.disconnect(it) }
    }

    fun isConnected() = host != null

    private fun send(id: Int, data: ByteArray): Boolean {
        val h = hid ?: return false
        val d = host ?: run {
            status.value = "ಮೊದಲು ಸಂಪರ್ಕಿಸಿ / Connect first"
            return false
        }
        return h.sendReport(d, id, data)
    }

    /** Press + release a keyboard key. */
    fun key(code: Int, modifier: Int = 0) {
        if (send(REPORT_KEYBOARD, byteArrayOf(modifier.toByte(), 0, code.toByte(), 0, 0, 0, 0, 0))) {
            main.postDelayed({ send(REPORT_KEYBOARD, ByteArray(8)) }, 40)
        }
    }

    /** Press + release a consumer-control (media) usage. */
    fun consumer(usage: Int) {
        val lo = (usage and 0xFF).toByte()
        val hi = ((usage shr 8) and 0xFF).toByte()
        if (send(REPORT_CONSUMER, byteArrayOf(lo, hi))) {
            main.postDelayed({ send(REPORT_CONSUMER, ByteArray(2)) }, 40)
        }
    }

    /** Blocking: call from a background thread. Types ASCII text; returns count of unsupported chars. */
    fun typeTextBlocking(text: String): Int {
        var skipped = 0
        for (c in text) {
            val m = asciiToHid(c)
            if (m == null) {
                skipped++
                continue
            }
            send(REPORT_KEYBOARD, byteArrayOf(m.second.toByte(), 0, m.first.toByte(), 0, 0, 0, 0, 0))
            Thread.sleep(25)
            send(REPORT_KEYBOARD, ByteArray(8))
            Thread.sleep(25)
        }
        return skipped
    }

    private const val SHIFT = 0x02

    /** Returns (keycode, modifier) for a US-layout ASCII char. */
    private fun asciiToHid(c: Char): Pair<Int, Int>? {
        return when (c) {
            in 'a'..'z' -> Pair(0x04 + (c - 'a'), 0)
            in 'A'..'Z' -> Pair(0x04 + (c - 'A'), SHIFT)
            in '1'..'9' -> Pair(0x1E + (c - '1'), 0)
            '0' -> Pair(0x27, 0)
            ' ' -> Pair(0x2C, 0)
            '\n' -> Pair(KEY_ENTER, 0)
            '\t' -> Pair(0x2B, 0)
            '-' -> Pair(0x2D, 0)
            '_' -> Pair(0x2D, SHIFT)
            '=' -> Pair(0x2E, 0)
            '+' -> Pair(0x2E, SHIFT)
            '[' -> Pair(0x2F, 0)
            '{' -> Pair(0x2F, SHIFT)
            ']' -> Pair(0x30, 0)
            '}' -> Pair(0x30, SHIFT)
            '\\' -> Pair(0x31, 0)
            '|' -> Pair(0x31, SHIFT)
            ';' -> Pair(0x33, 0)
            ':' -> Pair(0x33, SHIFT)
            '\'' -> Pair(0x34, 0)
            '"' -> Pair(0x34, SHIFT)
            '`' -> Pair(0x35, 0)
            '~' -> Pair(0x35, SHIFT)
            ',' -> Pair(0x36, 0)
            '<' -> Pair(0x36, SHIFT)
            '.' -> Pair(0x37, 0)
            '>' -> Pair(0x37, SHIFT)
            '/' -> Pair(0x38, 0)
            '?' -> Pair(0x38, SHIFT)
            '!' -> Pair(0x1E, SHIFT)
            '@' -> Pair(0x1F, SHIFT)
            '#' -> Pair(0x20, SHIFT)
            '$' -> Pair(0x21, SHIFT)
            '%' -> Pair(0x22, SHIFT)
            '^' -> Pair(0x23, SHIFT)
            '&' -> Pair(0x24, SHIFT)
            '*' -> Pair(0x25, SHIFT)
            '(' -> Pair(0x26, SHIFT)
            ')' -> Pair(0x27, SHIFT)
            else -> null
        }
    }
}
