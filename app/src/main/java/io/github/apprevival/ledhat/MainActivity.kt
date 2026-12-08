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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.Canvas
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.material3.HorizontalDivider
import io.github.apprevival.ledhat.protocol.HatImage
import io.github.apprevival.ledhat.protocol.ImageFrames
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.collectAsState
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
import io.github.apprevival.ledhat.ble.HatHolder
import io.github.apprevival.ledhat.ble.LockService
import io.github.apprevival.ledhat.protocol.Glyphs
import io.github.apprevival.ledhat.protocol.Packets
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var hat: HatConnection

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hat = HatHolder.get(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { HatScreen(hat) }
            }
        }
    }

    override fun onDestroy() {
        hat.stopScan()
        // With the lock on, the connection outlives the screen on purpose.
        if (!LockService.locked.value) hat.disconnect()
        super.onDestroy()
    }
}

/** Colors the hat shows well. Mixed tints like orange flip to red or green on its LEDs. */
private val SAFE_COLORS = listOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFFFF)

private fun neededPermissions(): Array<String> {
    val list = mutableListOf<String>()
    if (Build.VERSION.SDK_INT >= 31) {
        list += Manifest.permission.BLUETOOTH_SCAN
        list += Manifest.permission.BLUETOOTH_CONNECT
    } else {
        list += Manifest.permission.ACCESS_FINE_LOCATION
    }
    if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
    return list.toTypedArray()
}

@Composable
private fun HatScreen(hat: HatConnection) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var status by remember { mutableStateOf("Not connected") }
    var device by remember { mutableStateOf<BluetoothDevice?>(hat.lastDevice) }
    val state by hat.state.collectAsState()
    val connected = state == HatConnection.State.CONNECTED
    val locked by LockService.locked.collectAsState()
    var text by remember { mutableStateOf("HELLO") }
    var color by remember { mutableIntStateOf(SAFE_COLORS[0]) }
    var speed by remember { mutableFloatStateOf(30f) }
    var brightness by remember { mutableFloatStateOf(100f) }

    fun scan() {
        status = "Looking for the hat..."
        hat.startScan { d, name ->
            hat.stopScan()
            device = d
            status = "Found $name, connecting..."
            scope.launch {
                try {
                    hat.connect(d)
                    status = "Connected to $name"
                } catch (e: Exception) {
                    status = "Connection failed: ${e.message}"
                }
            }
        }
    }

    val askPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val bluetoothOk = result.filterKeys { it != Manifest.permission.POST_NOTIFICATIONS }.values.all { it }
        if (bluetoothOk) scan() else status = "Bluetooth permission is needed to find the hat"
    }

    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // The lock works either way; without the permission the notification is just hidden.
        LockService.start(context)
    }

    var image by remember { mutableStateOf<HatImage?>(null) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            try {
                image = ImageFrames.load(context, uri)
                val n = image!!.frames.size
                status = if (n == 1) "Image ready" else "Animation ready: $n frames"
            } catch (e: Exception) {
                status = "Could not read the image: ${e.message}"
            }
        }
    }

    fun sendImage() {
        val img = image ?: return
        scope.launch {
            try {
                status = "Sending image..."
                hat.sendObject(Packets.brightness(brightness.toInt()))
                hat.sendObject(img.toPayload())
                status = "Image sent"
            } catch (e: Exception) {
                status = "Send failed: ${e.message}"
            }
        }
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

    val stateText = when {
        locked && connected -> "Locked: connected, nobody else can change the hat"
        locked -> "Locked: reconnecting..."
        connected -> "Connected"
        state == HatConnection.State.CONNECTING -> "Connecting..."
        else -> "Not connected"
    }
    Column(
        Modifier
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("LED Hat", style = MaterialTheme.typography.headlineMedium)
        Text(stateText)
        if (status.isNotEmpty() && !status.startsWith("Connected") && status != "Not connected") {
            Text(status, style = MaterialTheme.typography.bodySmall)
        }

        Button(onClick = {
            val missing = neededPermissions().filter {
                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isEmpty()) scan() else askPermissions.launch(missing.toTypedArray())
        }, enabled = !connected && !locked) { Text(if (device == null) "Find the hat" else "Reconnect") }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Lock the hat")
                Text(
                    "Stay connected, even with the app closed",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(
                checked = locked,
                enabled = device != null,
                onCheckedChange = { on ->
                    when {
                        !on -> LockService.stop(context)
                        Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                            context, Manifest.permission.POST_NOTIFICATIONS,
                        ) != PackageManager.PERMISSION_GRANTED ->
                            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else -> LockService.start(context)
                    }
                },
            )
        }

        if (connected && !locked) {
            OutlinedButton(onClick = { hat.disconnect() }) { Text("Disconnect") }
        }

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

        HorizontalDivider()
        Text("Image or GIF", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = {
            pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }) { Text(if (image == null) "Pick an image" else "Pick another image") }
        image?.let { img ->
            MatrixPreview(img)
            Button(onClick = { sendImage() }, enabled = connected, modifier = Modifier.fillMaxWidth()) {
                Text("Send image to the hat")
            }
        }
    }
}


/** What the hat will show: 32x16 dots, animated when there are several frames. */
@Composable
private fun MatrixPreview(img: HatImage) {
    var index by remember(img) { mutableIntStateOf(0) }
    LaunchedEffect(img) {
        while (img.frames.size > 1) {
            delay(img.frameMs.toLong())
            index = (index + 1) % img.frames.size
        }
    }
    val frame = img.frames[index.coerceAtMost(img.frames.size - 1)]
    Canvas(
        Modifier
            .fillMaxWidth()
            .aspectRatio(2f)
            .background(Color.Black),
    ) {
        val cell = size.width / HatImage.WIDTH
        val dot = cell * 0.8f
        for (y in 0 until HatImage.HEIGHT) for (x in 0 until HatImage.WIDTH) {
            val c = frame[y * HatImage.WIDTH + x]
            if (c == 0) continue
            drawRect(
                Color(0xFF000000.toInt() or c),
                topLeft = Offset(x * cell + (cell - dot) / 2, y * cell + (cell - dot) / 2),
                size = Size(dot, dot),
            )
        }
    }
}
