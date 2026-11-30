package com.avigyani.projectorremote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.mutableStateOf
import dadb.AdbKeyPair
import dadb.Dadb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Talks ADB directly to the projector over WiFi (no PC needed), using the dadb library.
 * One persistent connection; every command runs on a single background thread so they stay in order.
 */
object AdbManager {

    // Android KeyEvent codes
    const val KEY_UP = 19
    const val KEY_DOWN = 20
    const val KEY_LEFT = 21
    const val KEY_RIGHT = 22
    const val KEY_OK = 23
    const val KEY_BACK = 4
    const val KEY_HOME = 3
    const val KEY_MENU = 82
    const val KEY_VOL_UP = 24
    const val KEY_VOL_DOWN = 25
    const val KEY_MUTE = 164
    const val KEY_PLAY_PAUSE = 85
    const val KEY_POWER = 26
    const val KEY_SETTINGS = 176
    const val KEY_ENTER = 66
    const val KEY_DEL = 67

    const val DEFAULT_PORT = 5555

    val status = mutableStateOf("ಸಂಪರ್ಕವಿಲ್ಲ / Not connected")
    val connected = mutableStateOf(false)
    val busy = mutableStateOf(false)

    private val adbThread = Executors.newSingleThreadExecutor { r -> Thread(r, "adb").apply { isDaemon = true } }
    private val adbDispatcher = adbThread.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + adbDispatcher)

    private var dadb: Dadb? = null
    private var host: String = ""
    private var port: Int = DEFAULT_PORT
    private var keyPair: AdbKeyPair? = null
    private lateinit var appCtx: Context

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
    }

    private fun loadKeyPair(): AdbKeyPair {
        keyPair?.let { return it }
        val priv = File(appCtx.filesDir, "adbkey")
        val pub = File(appCtx.filesDir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) {
            AdbKeyPair.generate(priv, pub)
        }
        val kp = try {
            AdbKeyPair.read(priv, pub)
        } catch (e: Exception) {
            priv.delete(); pub.delete()
            AdbKeyPair.generate(priv, pub)
            AdbKeyPair.read(priv, pub)
        }
        keyPair = kp
        return kp
    }

    private fun closeQuietly() {
        try { dadb?.close() } catch (_: Exception) {}
        dadb = null
        connected.value = false
    }

    /** Opens (or re-opens) the connection and verifies it with a tiny shell command. Runs on the adb thread. */
    private fun openBlocking(): Dadb {
        closeQuietly()
        status.value = "ಸಂಪರ್ಕಿಸುತ್ತಿದೆ… ಪ್ರೊಜೆಕ್ಟರ್ ಪರದೆಯಲ್ಲಿ \"Allow\" ಒತ್ತಿ (30 ಸೆಕೆಂಡ್ ಒಳಗೆ)\n" +
            "Connecting $host:$port… If the projector asks, tick \"Always allow from this computer\" and tap Allow (within 30 s)."
        val d = Dadb.create(host, port, loadKeyPair(), 4000, 30000, true)
        val r = d.shell("echo ok")
        if (!r.output.contains("ok")) throw IllegalStateException("unexpected reply: ${r.allOutput.take(80)}")
        dadb = d
        connected.value = true
        status.value = "✅ ಸಂಪರ್ಕವಾಗಿದೆ / Connected to $host:$port"
        return d
    }

    fun connect(h: String, p: Int) {
        scope.launch {
            host = h.trim(); port = p
            busy.value = true
            try {
                openBlocking()
            } catch (e: Throwable) {
                closeQuietly()
                status.value = "❌ ಸಂಪರ್ಕ ವಿಫಲ / Connect failed: ${e.javaClass.simpleName} ${e.message ?: ""}\n" +
                    "IP ಸರಿಯೇ? USB/Network debugging ON ಇದೆಯೇ? ಎರಡೂ ಒಂದೇ WiFi ನಲ್ಲಿವೆಯೇ?\n" +
                    "Check the IP, that USB/Network (ADB) debugging is ON, and both are on the same WiFi."
            } finally {
                busy.value = false
            }
        }
    }

    fun disconnect() {
        scope.launch {
            closeQuietly()
            status.value = "ಸಂಪರ್ಕ ಕಡಿತ / Disconnected"
        }
    }

    /** Runs a shell command; on failure reconnects once and retries. */
    private fun runShell(cmd: String): String? {
        if (host.isEmpty()) {
            status.value = "ಮೊದಲು IP ಹಾಕಿ Connect ಒತ್ತಿ / Enter the IP and tap Connect first"
            return null
        }
        for (attempt in 0..1) {
            try {
                val d = dadb ?: openBlocking()
                return d.shell(cmd).allOutput
            } catch (e: Throwable) {
                closeQuietly()
                if (attempt == 1) {
                    status.value = "❌ ಆದೇಶ ವಿಫಲ / Command failed: ${e.javaClass.simpleName} ${e.message ?: ""}"
                } else {
                    status.value = "ಮರುಸಂಪರ್ಕ… / Reconnecting…"
                }
            }
        }
        return null
    }

    fun shell(cmd: String) {
        scope.launch { runShell(cmd) }
    }

    fun key(code: Int) = shell("input keyevent $code")

    /** Types English text on the projector. Returns how many characters were skipped. */
    fun typeText(text: String): Int {
        val ok = text.filter { it.code in 0x20..0x7E }
        val skipped = text.length - ok.length
        if (ok.isEmpty()) return skipped
        // input text: spaces must be %s; wrap in single quotes for the shell.
        val arg = ok.replace(" ", "%s").replace("'", "'\\''")
        shell("input text '$arg'")
        return skipped
    }

    /** Launches the first installed package from the list (phone or TV build of the app). */
    fun launchApp(packages: List<String>, onResult: (Boolean) -> Unit) {
        scope.launch {
            var launched = false
            loop@ for (pkg in packages) {
                for (cat in listOf("android.intent.category.LAUNCHER", "android.intent.category.LEANBACK_LAUNCHER")) {
                    val out = runShell("monkey -p $pkg -c $cat 1") ?: break@loop
                    if (out.contains("Events injected")) { launched = true; break@loop }
                }
            }
            withContext(Dispatchers.Main) { onResult(launched) }
        }
    }

    // ---------------- Network scan ----------------

    /** The phone's own IPv4 address on WiFi, e.g. 192.168.1.23, or null. */
    fun phoneIp(ctx: Context): String? {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val nets = cm.allNetworks.filter {
            val caps = cm.getNetworkCapabilities(it)
            caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        }
        for (n in nets) {
            val lp = cm.getLinkProperties(n) ?: continue
            lp.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                ?.let { return it.hostAddress }
        }
        return null
    }

    /** Scans x.y.z.1-254 for an open TCP port. */
    suspend fun scanSubnet(ctx: Context, scanPort: Int): List<String> = withContext(Dispatchers.IO) {
        val ip = phoneIp(ctx) ?: return@withContext emptyList()
        val prefix = ip.substringBeforeLast('.')
        val pool = Executors.newFixedThreadPool(48)
        val disp = pool.asCoroutineDispatcher()
        try {
            (1..254).map { i ->
                async(disp) {
                    val target = "$prefix.$i"
                    if (target == ip) null else try {
                        Socket().use { s -> s.connect(InetSocketAddress(target, scanPort), 400) }
                        target
                    } catch (_: Exception) { null }
                }
            }.awaitAll().filterNotNull()
        } finally {
            pool.shutdown()
        }
    }
}
