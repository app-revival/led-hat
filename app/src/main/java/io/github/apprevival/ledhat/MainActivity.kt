package io.github.apprevival.ledhat

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.apprevival.ledhat.ble.HatConnection
import io.github.apprevival.ledhat.protocol.Glyphs
import io.github.apprevival.ledhat.protocol.Packets
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var hat: HatConnection

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hat = HatConnection(applicationContext)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { HatScreen(hat) }
            }
        }
    }

    override fun onDestroy() {
        hat.stopScan()
        hat.disconnect()
        super.onDestroy()
    }
}

/** Colors the hat shows well. Mixed tints like orange flip to red or green on its LEDs. */
private val SAFE_COLORS = listOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFFFF)

private fun neededPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

@Composable
private fun HatScreen(hat: HatConnection) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Not connected") }
    var device by remember { mutableStateOf<BluetoothDevice?>(null) }
    var connected by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("HELLO") }
    var color by remember { mutableIntStateOf(SAFE_COLORS[0]) }
    var speed by remember { mutableFloatStateOf(30f) }
    var brightness by remember { mutableFloatStateOf(100f) }

    hat.onDisconnected = { connected = false; status = "Disconnected" }

    fun scan() {
        status = "Looking for the hat..."
        hat.startScan { d, name ->
            hat.stopScan()
            device = d
            status = "Found $name, connecting..."
            scope.launch {
                try {
                    hat.connect(d)
                    connected = true
                    status = "Connected to $name"
                } catch (e: Exception) {
                    status = "Connection failed: ${e.message}"
                }
            }
        }
    }

    val askPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) scan() else status = "Bluetooth permission is needed to find the hat"
    }

    fun send() {
        val t = text.trim().ifEmpty { return }
        scope.launch {
            try {
                status = "Sending..."
                // Brightness only applies to the next content, so it goes first.
                hat.sendObject(Packets.brightness(brightness.toInt()))
                hat.sendObject(Glyphs.wordStockFor(t))
                hat.sendObject(Packets.text(t, List(t.length) { color }, speed.toInt(), Packets.EFFECT_SCROLL_LEFT))
                status = "Sent"
            } catch (e: Exception) {
                status = "Send failed: ${e.message}"
            }
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("LED Hat", style = MaterialTheme.typography.headlineMedium)
        Text(status)

        Button(onClick = {
            val missing = neededPermissions().filter {
                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isEmpty()) scan() else askPermissions.launch(missing.toTypedArray())
        }, enabled = !connected) { Text(if (device == null) "Find the hat" else "Reconnect") }

        OutlinedTextField(
            value = text,
            onValueChange = { text = it.take(160) },
            label = { Text("Text") },
            modifier = Modifier.fillMaxWidth(),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SAFE_COLORS.forEach { c ->
                val selected = c == color
                Spacer(
                    Modifier
                        .size(40.dp)
                        .background(Color(0xFF000000.toInt() or c), CircleShape)
                        .border(if (selected) 3.dp else 1.dp, if (selected) Color.White else Color.Gray, CircleShape)
                        .clickable { color = c }
                )
            }
        }

        Text("Scroll speed (lower is faster): ${speed.toInt()} ms")
        Slider(value = speed, onValueChange = { speed = it }, valueRange = 10f..200f)

        Text("Brightness: ${brightness.toInt()}")
        Slider(value = brightness, onValueChange = { brightness = it }, valueRange = 0f..100f)

        Spacer(Modifier.height(8.dp))
        Button(onClick = { send() }, enabled = connected, modifier = Modifier.fillMaxWidth()) { Text("Send to the hat") }
    }
}
