package com.avigyani.projectorremote

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun WifiTab() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("wifi", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val status by AdbManager.status
    val connected by AdbManager.connected
    val busy by AdbManager.busy

    var ip by remember { mutableStateOf(prefs.getString("ip", "") ?: "") }
    var portText by remember { mutableStateOf(prefs.getInt("port", AdbManager.DEFAULT_PORT).toString()) }
    var scanning by remember { mutableStateOf(false) }
    var scanned by remember { mutableStateOf(false) }
    val hits = remember { mutableStateListOf<String>() }
    var showHelp by remember { mutableStateOf(prefs.getString("ip", "").isNullOrEmpty()) }
    var text by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { AdbManager.init(ctx) }

    fun port(): Int = portText.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: AdbManager.DEFAULT_PORT

    fun doConnect(target: String) {
        val h = target.trim()
        if (h.isEmpty()) {
            Toast.makeText(ctx, "ಪ್ರೊಜೆಕ್ಟರ್ IP ಹಾಕಿ / Enter the projector IP", Toast.LENGTH_SHORT).show(); return
        }
        prefs.edit().putString("ip", h).putInt("port", port()).apply()
        AdbManager.connect(h, port())
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---- Help card ----
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("ℹ️ ಮೊದಲ ಬಾರಿ ಹೀಗೆ ಮಾಡಿ / First-time setup", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showHelp = !showHelp }) { Text(if (showHelp) "ಮುಚ್ಚು" else "ತೋರಿಸು") }
                }
                if (showHelp) {
                    Text(
                        "ಪ್ರೊಜೆಕ್ಟರ್‌ನಲ್ಲಿ (ಅದರ ಸ್ವಂತ ರಿಮೋಟ್‌ನಿಂದ, ಒಂದೇ ಬಾರಿ):\n" +
                            "1. Settings → About (ಕುರಿತು) ತೆರೆಯಿರಿ.\n" +
                            "2. Build number ಮೇಲೆ 7 ಬಾರಿ ಒತ್ತಿ → \"You are now a developer\".\n" +
                            "3. Settings → Developer options ತೆರೆಯಿರಿ.\n" +
                            "4. USB debugging ON ಮಾಡಿ. \"Network debugging\" / \"ADB debugging\" / \"ADB over network\" ಕಂಡರೆ ಅದನ್ನೂ ON ಮಾಡಿ.\n" +
                            "5. Settings → Network (WiFi) ನಲ್ಲಿ ಪ್ರೊಜೆಕ್ಟರ್‌ನ IP ನೋಡಿ (ಉದಾ: 192.168.1.45).\n" +
                            "6. ಫೋನ್ ಮತ್ತು ಪ್ರೊಜೆಕ್ಟರ್ ಒಂದೇ WiFi ನಲ್ಲಿರಲಿ. ಆ IP ಇಲ್ಲಿ ಹಾಕಿ (ಅಥವಾ \"ಹುಡುಕು\" ಒತ್ತಿ) → Connect.\n" +
                            "7. ಪ್ರೊಜೆಕ್ಟರ್ ಪರದೆಯಲ್ಲಿ \"Allow USB debugging?\" ಬಂದಾಗ \"Always allow from this computer\" ಟಿಕ್ ಮಾಡಿ → Allow.\n\n" +
                            "On the projector (once): Settings → About → tap Build number 7 times → Developer options → " +
                            "USB debugging ON (and Network/ADB debugging if shown) → note the IP from Settings → Network → " +
                            "enter it here → tap Allow on the projector.",
                        fontSize = 13.sp, lineHeight = 18.sp
                    )
                }
            }
        }

        // ---- Connection ----
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = ip, onValueChange = { ip = it.trim() },
                        label = { Text("ಪ್ರೊಜೆಕ್ಟರ್ IP / Projector IP") },
                        placeholder = { Text("192.168.1.45") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = portText, onValueChange = { portText = it.filter { c -> c.isDigit() }.take(5) },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(96.dp)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(modifier = Modifier.weight(1f), enabled = !busy, onClick = { doConnect(ip) }) {
                        Text(if (busy) "…" else "ಸಂಪರ್ಕಿಸು / Connect")
                    }
                    OutlinedButton(modifier = Modifier.weight(1f), enabled = !scanning, onClick = {
                        if (AdbManager.phoneIp(ctx) == null) {
                            Toast.makeText(ctx, "ಫೋನ್ WiFi ಗೆ ಸಂಪರ್ಕಿಸಿ / Connect the phone to WiFi first", Toast.LENGTH_LONG).show()
                            return@OutlinedButton
                        }
                        scanning = true; scanned = false; hits.clear()
                        scope.launch {
                            val found = AdbManager.scanSubnet(ctx, port())
                            hits.clear(); hits.addAll(found)
                            scanning = false; scanned = true
                        }
                    }) { Text(if (scanning) "ಹುಡುಕುತ್ತಿದೆ…" else "ಹುಡುಕು / Scan") }
                }
                if (scanning) Text("ಈ WiFi ನಲ್ಲಿ port ${port()} ತೆರೆದಿರುವ ಸಾಧನ ಹುಡುಕುತ್ತಿದೆ… / Scanning this WiFi…", fontSize = 12.sp)
                if (scanned && hits.isEmpty()) {
                    Text(
                        "ಏನೂ ಸಿಗಲಿಲ್ಲ. ಪ್ರೊಜೆಕ್ಟರ್‌ನಲ್ಲಿ Network/ADB debugging ON ಇದೆಯೇ ನೋಡಿ, ಅಥವಾ IP ಕೈಯಾರೆ ಹಾಕಿ.\n" +
                            "Nothing found on port ${port()}. Check Network/ADB debugging on the projector, or type the IP.",
                        fontSize = 12.sp, color = Color(0xFFFFCC80)
                    )
                }
                hits.forEach { h ->
                    TextButton(onClick = { ip = h; doConnect(h) }) { Text("📽 $h  → Connect") }
                }
                Text(status, fontSize = 13.sp, color = if (connected) Color(0xFF7CFC8A) else Color.Unspecified)
                if (connected) {
                    TextButton(onClick = { AdbManager.disconnect() }) { Text("ಸಂಪರ್ಕ ಕಡಿತ / Disconnect") }
                }
            }
        }

        HorizontalDivider()

        // ---- Remote ----
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            WifiButton("⏻\nPower", Color(0xFFD32F2F)) { AdbManager.key(AdbManager.KEY_POWER) }
            WifiButton("⚙\nSettings") { AdbManager.key(AdbManager.KEY_SETTINGS) }
            WifiButton("☰\nMenu") { AdbManager.key(AdbManager.KEY_MENU) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            WifiButton("⌂\nHome") { AdbManager.key(AdbManager.KEY_HOME) }
            WifiButton("↩\nBack") { AdbManager.key(AdbManager.KEY_BACK) }
            WifiButton("⏯\nPlay/Pause") { AdbManager.key(AdbManager.KEY_PLAY_PAUSE) }
        }

        WifiDPad()

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            WifiButton("🔉\nVol −") { AdbManager.key(AdbManager.KEY_VOL_DOWN) }
            WifiButton("🔇\nMute") { AdbManager.key(AdbManager.KEY_MUTE) }
            WifiButton("🔊\nVol +") { AdbManager.key(AdbManager.KEY_VOL_UP) }
        }

        HorizontalDivider()

        Text("ಆ್ಯಪ್ ತೆರೆಯಿರಿ / Open app", fontSize = 13.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            val notFound: (Boolean) -> Unit = { ok ->
                if (!ok) Toast.makeText(ctx, "ಪ್ರೊಜೆಕ್ಟರ್‌ನಲ್ಲಿ ಈ ಆ್ಯಪ್ ಸಿಗಲಿಲ್ಲ / App not found on projector", Toast.LENGTH_SHORT).show()
            }
            WifiButton("▶\nYouTube", Color(0xFFC62828)) {
                AdbManager.launchApp(listOf("com.google.android.youtube", "com.google.android.youtube.tv"), notFound)
            }
            WifiButton("N\nNetflix", Color(0xFF8E0000)) {
                AdbManager.launchApp(listOf("com.netflix.mediaclient", "com.netflix.ninja"), notFound)
            }
            WifiButton("prime\nVideo", Color(0xFF0D47A1)) {
                AdbManager.launchApp(listOf("com.amazon.avod.thirdpartyclient", "com.amazon.amazonvideo.livingroom"), notFound)
            }
        }

        HorizontalDivider()

        Text("ಟೈಪ್ ಮಾಡಿ / Type on projector (English only)", fontSize = 13.sp)
        OutlinedTextField(
            value = text, onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("youtube search…") }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val skipped = AdbManager.typeText(text)
                if (skipped > 0) Toast.makeText(ctx, "$skipped non-English characters skipped", Toast.LENGTH_SHORT).show()
                text = ""
            }) { Text("ಕಳುಹಿಸು / Send") }
            OutlinedButton(onClick = { AdbManager.key(AdbManager.KEY_DEL) }) { Text("⌫") }
            OutlinedButton(onClick = { AdbManager.key(AdbManager.KEY_ENTER) }) { Text("Enter ↵") }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun WifiButton(label: String, color: Color? = null, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        colors = if (color != null) ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White)
        else ButtonDefaults.buttonColors(),
        modifier = Modifier.width(100.dp).height(64.dp)
    ) {
        Text(label, textAlign = TextAlign.Center, fontSize = 13.sp, lineHeight = 15.sp)
    }
}

@Composable
private fun WifiDPad() {
    val big = Modifier.size(76.dp)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Button(onClick = { AdbManager.key(AdbManager.KEY_UP) }, modifier = big, shape = CircleShape) { Text("▲", fontSize = 22.sp) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { AdbManager.key(AdbManager.KEY_LEFT) }, modifier = big, shape = CircleShape) { Text("◀", fontSize = 22.sp) }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { AdbManager.key(AdbManager.KEY_OK) }, modifier = Modifier.size(88.dp), shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFB300), contentColor = Color.Black)
            ) { Text("OK", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(8.dp))
            Button(onClick = { AdbManager.key(AdbManager.KEY_RIGHT) }, modifier = big, shape = CircleShape) { Text("▶", fontSize = 22.sp) }
        }
        Button(onClick = { AdbManager.key(AdbManager.KEY_DOWN) }, modifier = big, shape = CircleShape) { Text("▼", fontSize = 22.sp) }
    }
}
