package com.avigyani.projectorremote

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.hardware.ConsumerIrManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat

class MainActivity : ComponentActivity() {
    private var bound = false
    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            bound = true
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            bound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AdbManager.init(this)
        // Back on the main screen sends the app to background instead of destroying it,
        // so the Bluetooth remote (and WiFi session) stay alive.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                moveTaskToBack(true)
            }
        })
        // Auto-reconnect to the last projector when the app is opened.
        if (hasBtPermissions(this) && HidService.lastAddress(this) != null) HidService.start(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    App()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // No BIND_AUTO_CREATE: attach to the service while it runs; it is started explicitly.
        try { bindService(Intent(this, HidService::class.java), conn, 0) } catch (_: Exception) {}
    }

    override fun onStop() {
        super.onStop()
        // Only drop our binding; the foreground service keeps the HID registration + connection.
        try { unbindService(conn) } catch (_: Exception) {}
        bound = false
    }
}

fun btPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) arrayOf(
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_ADVERTISE
    ) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

fun requestedPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) btPermissions() + Manifest.permission.POST_NOTIFICATIONS
    else btPermissions()

fun hasBtPermissions(ctx: Context) = btPermissions().all {
    ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
}

@Composable
fun App() {
    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Text(
            "ಪ್ರೊಜೆಕ್ಟರ್ ರಿಮೋಟ್ · Projector Remote",
            fontSize = 20.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(16.dp, 12.dp)
        )
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("ವೈಫೈ ರಿಮೋಟ್\nWiFi", textAlign = TextAlign.Center) })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("IR (ಪ್ರಯೋಗ)", textAlign = TextAlign.Center) })
            Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("ಬ್ಲೂಟೂತ್\nBluetooth", textAlign = TextAlign.Center) })
        }
        when (tab) {
            0 -> WifiTab()
            1 -> IrTab()
            else -> BluetoothTab()
        }
    }
}

data class FoundDevice(val device: BluetoothDevice, val name: String, val bonded: Boolean)

@SuppressLint("MissingPermission")
@Composable
fun BluetoothTab() {
    val ctx = LocalContext.current
    val status by HidManager.status
    val connected by HidManager.connectedName
    val devices = remember { mutableStateListOf<FoundDevice>() }
    var showDevices by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var granted by remember { mutableStateOf(hasBtPermissions(ctx)) }

    fun refreshBonded() {
        val a = HidManager.adapter(ctx) ?: return
        if (!hasBtPermissions(ctx)) return
        devices.removeAll { it.bonded }
        a.bondedDevices?.forEach { d ->
            devices.add(0, FoundDevice(d, d.name ?: d.address, true))
        }
    }

    fun startScan() {
        val a = HidManager.adapter(ctx) ?: return
        if (!hasBtPermissions(ctx)) return
        refreshBonded()
        showDevices = true
        try {
            if (a.isDiscovering) a.cancelDiscovery()
            a.startDiscovery()
        } catch (e: SecurityException) {
            Toast.makeText(ctx, "Scan permission missing", Toast.LENGTH_SHORT).show()
        }
    }

    val discoverable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        startScan()
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        granted = hasBtPermissions(ctx)
        if (granted) HidService.start(ctx)
        else Toast.makeText(ctx, "ಬ್ಲೂಟೂತ್ ಅನುಮತಿ ಬೇಕು / Bluetooth permission needed", Toast.LENGTH_LONG).show()
    }

    LaunchedEffect(Unit) {
        if (hasBtPermissions(ctx)) HidService.start(ctx) else permLauncher.launch(requestedPermissions())
    }

    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.action == BluetoothDevice.ACTION_FOUND) {
                    val d = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        ?: return
                    if (devices.none { it.device.address == d.address }) {
                        val n = try { d.name } catch (e: SecurityException) { null }
                        devices.add(FoundDevice(d, n ?: d.address, d.bondState == BluetoothDevice.BOND_BONDED))
                    }
                } else if (intent.action == BluetoothDevice.ACTION_BOND_STATE_CHANGED) {
                    refreshBonded()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(ctx, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        onDispose {
            try { ctx.unregisterReceiver(receiver) } catch (_: Exception) {}
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "⚠️ ಪ್ರೊಜೆಕ್ಟರ್ Bluetooth ಕೀಬೋರ್ಡ್ ಬೆಂಬಲಿಸಿದರೆ ಮಾತ್ರ ಇದು ಕೆಲಸ ಮಾಡುತ್ತದೆ. ಇಲ್ಲದಿದ್ದರೆ \"ವೈಫೈ ರಿಮೋಟ್\" ಬಳಸಿ.\n" +
                "Works only if the projector supports a Bluetooth keyboard. Otherwise use the WiFi tab.",
            fontSize = 12.sp, color = Color(0xFFFFCC80)
        )
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text(status, fontSize = 14.sp)
                if (connected != null) Text("✅ $connected", fontWeight = FontWeight.Bold, color = Color(0xFF7CFC8A))
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(modifier = Modifier.weight(1f), onClick = pair@{
                if (!hasBtPermissions(ctx)) {
                    permLauncher.launch(requestedPermissions()); return@pair
                }
                val a = HidManager.adapter(ctx)
                if (a == null) {
                    Toast.makeText(ctx, "No Bluetooth", Toast.LENGTH_SHORT).show(); return@pair
                }
                if (!a.isEnabled) {
                    ctx.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return@pair
                }
                HidService.start(ctx)
                discoverable.launch(
                    Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                        .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
                )
            }) { Text("ಜೋಡಿಸು / Pair") }
            OutlinedButton(modifier = Modifier.weight(1f), onClick = {
                if (showDevices) showDevices = false else { refreshBonded(); showDevices = true }
            }) { Text(if (showDevices) "ಮುಚ್ಚು / Hide" else "ಸಾಧನಗಳು / Devices") }
        }
        if (connected != null) {
            TextButton(onClick = { HidManager.disconnect() }) { Text("ಸಂಪರ್ಕ ಕಡಿತ / Disconnect") }
        }

        if (showDevices) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        "ಪ್ರೊಜೆಕ್ಟರ್ ಆಯ್ಕೆಮಾಡಿ. ಆಗದಿದ್ದರೆ ಪ್ರೊಜೆಕ್ಟರ್‌ನ Settings → Bluetooth ನಲ್ಲಿ ಈ ಫೋನ್ ಹುಡುಕಿ ಜೋಡಿಸಿ.\n" +
                            "Tap your projector. If it fails, open the projector's Settings → Bluetooth, find this phone and pair from there (the app can stay in background).",
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    if (devices.isEmpty()) Text("ಹುಡುಕುತ್ತಿದೆ… / Searching…", fontSize = 13.sp)
                    devices.forEach { fd ->
                        TextButton(onClick = { HidService.connect(ctx, fd.device); showDevices = false }) {
                            Text((if (fd.bonded) "🔗 " else "📡 ") + fd.name + "  (" + fd.device.address + ")")
                        }
                    }
                }
            }
        }

        HorizontalDivider()

        // ---- Remote ----
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RemoteButton("⌂\nHome") { HidManager.consumer(HidManager.CC_HOME) }
            RemoteButton("☰\nMenu") { HidManager.key(HidManager.KEY_MENU) }
            RemoteButton("↩\nBack") { HidManager.consumer(HidManager.CC_BACK) }
        }

        DPad()

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RemoteButton("🔉\nVol −") { HidManager.consumer(HidManager.CC_VOL_DOWN) }
            RemoteButton("🔇\nMute") { HidManager.consumer(HidManager.CC_MUTE) }
            RemoteButton("🔊\nVol +") { HidManager.consumer(HidManager.CC_VOL_UP) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            RemoteButton("⏯\nPlay/Pause") { HidManager.consumer(HidManager.CC_PLAY_PAUSE) }
        }

        HorizontalDivider()

        Text("ಟೈಪ್ ಮಾಡಿ / Type on projector (English letters only)", fontSize = 13.sp)
        OutlinedTextField(
            value = text, onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("youtube search…") }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val t = text
                Thread {
                    val skipped = HidManager.typeTextBlocking(t)
                    if (skipped > 0) {
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            Toast.makeText(ctx, "$skipped non-English characters skipped", Toast.LENGTH_SHORT).show()
                        }
                    }
                }.start()
                text = ""
            }) { Text("ಕಳುಹಿಸು / Send") }
            OutlinedButton(onClick = { HidManager.key(HidManager.KEY_BACKSPACE) }) { Text("⌫") }
            OutlinedButton(onClick = { HidManager.key(HidManager.KEY_ENTER) }) { Text("Enter") }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun RemoteButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.width(100.dp).height(64.dp)
    ) {
        Text(label, textAlign = TextAlign.Center, fontSize = 13.sp, lineHeight = 15.sp)
    }
}

@Composable
fun DPad() {
    val big = Modifier.size(76.dp)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Button(onClick = { HidManager.key(HidManager.KEY_UP) }, modifier = big, shape = CircleShape) { Text("▲", fontSize = 22.sp) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { HidManager.key(HidManager.KEY_LEFT) }, modifier = big, shape = CircleShape) { Text("◀", fontSize = 22.sp) }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { HidManager.key(HidManager.KEY_ENTER) }, modifier = Modifier.size(88.dp), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFB300), contentColor = Color.Black)
            ) { Text("OK", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(8.dp))
            Button(onClick = { HidManager.key(HidManager.KEY_RIGHT) }, modifier = big, shape = CircleShape) { Text("▶", fontSize = 22.sp) }
        }
        Button(onClick = { HidManager.key(HidManager.KEY_DOWN) }, modifier = big, shape = CircleShape) { Text("▼", fontSize = 22.sp) }
    }
}

@Composable
fun IrTab() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("ir", Context.MODE_PRIVATE) }
    val ir = remember { ctx.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager }
    val hasIr = ir?.hasIrEmitter() == true
    val codes = IrCodes.POWER
    var index by remember { mutableIntStateOf(prefs.getInt("power_index", 0).coerceIn(0, codes.size - 1)) }
    var savedIndex by remember { mutableIntStateOf(if (prefs.getBoolean("power_saved", false)) prefs.getInt("power_index", -1) else -1) }

    fun sendPower() {
        val m = ir ?: return
        try {
            val pattern = IrCodes.necPattern(codes[index])
            m.transmit(38000, pattern)
            Toast.makeText(ctx, "Sent ${index + 1}/${codes.size}: ${codes[index].label}", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(ctx, "IR error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Card(Modifier.fillMaxWidth()) {
            Text(
                "⚠️ ಪ್ರಯೋಗ: ಈ ಪ್ರೊಜೆಕ್ಟರ್‌ನ IR ಕೋಡ್ ತಿಳಿದಿಲ್ಲ. ಇವು ಸಾಮಾನ್ಯ ಚೈನೀಸ್ ಪ್ರೊಜೆಕ್ಟರ್ ಪವರ್ ಕೋಡ್‌ಗಳ ಊಹೆಗಳು. " +
                    "ಫೋನ್ ಅನ್ನು ಪ್ರೊಜೆಕ್ಟರ್ ಕಡೆ ತೋರಿಸಿ Power ಒತ್ತಿ; ಆಗದಿದ್ದರೆ 'ಮುಂದಿನ ಕೋಡ್'.\n\n" +
                    "Experimental: the IR codes for this projector are unknown. These are guesses from common generic projector remotes. " +
                    "Point the phone at the projector, press Power; if nothing happens, try the next code.",
                fontSize = 13.sp, modifier = Modifier.padding(12.dp)
            )
        }
        if (!hasIr) {
            Text("ಈ ಫೋನ್‌ನಲ್ಲಿ IR ಇಲ್ಲ / No IR blaster found on this phone", color = Color(0xFFFF8A80))
        }
        Text("ಕೋಡ್ / Code ${index + 1} / ${codes.size}", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(codes[index].label + if (savedIndex == index) "  ✅ saved" else "", fontSize = 14.sp)

        Box(contentAlignment = Alignment.Center) {
            Button(
                onClick = { sendPower() }, enabled = hasIr,
                modifier = Modifier.size(120.dp), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F), contentColor = Color.White)
            ) { Text("⏻\nPower", textAlign = TextAlign.Center, fontSize = 18.sp) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { index = (index - 1 + codes.size) % codes.size }) { Text("◀ ಹಿಂದಿನ / Prev") }
            OutlinedButton(onClick = { index = (index + 1) % codes.size }) { Text("ಮುಂದಿನ ಕೋಡ್ / Next ▶") }
        }
        Button(onClick = {
            prefs.edit().putInt("power_index", index).putBoolean("power_saved", true).apply()
            savedIndex = index
            Toast.makeText(ctx, "ಉಳಿಸಲಾಗಿದೆ / Saved code ${index + 1}", Toast.LENGTH_SHORT).show()
        }) { Text("✓ ಇದು ಕೆಲಸ ಮಾಡಿತು / This one works — save") }
        if (savedIndex >= 0) {
            TextButton(onClick = {
                prefs.edit().putBoolean("power_saved", false).apply()
                savedIndex = -1
            }) { Text("ಉಳಿಸಿದ್ದನ್ನು ತೆಗೆ / Clear saved code") }
        }
    }
}
