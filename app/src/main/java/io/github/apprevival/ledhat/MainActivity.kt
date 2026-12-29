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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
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
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.channels.Channel

class MainActivity : ComponentActivity() {
    private lateinit var hat: HatConnection

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hat = HatHolder.get(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF3DDC84),
                onPrimary = Color(0xFF00210E),
                secondary = Color(0xFF3DDC84),
                background = Color(0xFF0E0E10),
                surface = Color(0xFF0E0E10),
            )) {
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

/** Colors the LEDs show well. Mixed tints like orange flip to red or green on them. */
private val SAFE_COLORS = listOf(0xFF0000, 0x00FF00, 0x0000FF, 0x00FFFF, 0xFF00FF, 0xFFFFFF)

/** Content on the display, with the settings it was sent with. */
private sealed interface Shown {
    val brightness: Int

    data class Message(val text: String, val color: Int, val speed: Int, override val brightness: Int) : Shown
    data class Picture(val image: HatImage, override val brightness: Int) : Shown
}

/** Example images bundled with the app, drawn for this project. */
private val EXAMPLES = listOf("Heart" to "examples/heart.png", "Bouncing ball" to "examples/ball.gif")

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
        status = "Looking for the display..."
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
        if (bluetoothOk) scan() else status = "Bluetooth permission is needed to find the display"
    }

    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // The lock works either way; without the permission the notification is just hidden.
        LockService.start(context)
    }

    var image by remember { mutableStateOf<HatImage?>(null) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            try {
                image = ImageFrames.convert(ImageFrames.readUri(context, uri), hat.columns, hat.rows, hat.maxFrames)
                val n = image!!.frames.size
                status = if (n == 1) "Image ready" else "Animation ready: $n frames"
            } catch (e: Exception) {
                status = "Could not read the image: ${e.message}"
            }
        }
    }

    // What this session last put on the display, so a color, speed or brightness change can resend it.
    var shown by remember { mutableStateOf<Shown?>(null) }
    // One content at a time: a text is three objects and they must not mix with another send.
    val contentLock = remember { Mutex() }
    // Conflated: many quick changes become one resend, with the latest values.
    val refresh = remember { Channel<Unit>(Channel.CONFLATED) }

    /** Brightness only applies to the next content, so it always goes first. */
    suspend fun put(next: Shown) {
        hat.sendObject(Packets.brightness(next.brightness))
        when (next) {
            is Shown.Message -> {
                val t = next.text
                hat.sendObject(Glyphs.wordStockFor(t, minOf(hat.columns, hat.rows)))
                hat.sendObject(Packets.text(t, List(t.length) { next.color }, next.speed, Packets.EFFECT_SCROLL_LEFT))
            }
            is Shown.Picture -> hat.sendObject(next.image.toPayload())
        }
        shown = next
    }

    fun sendImage() {
        val current = image ?: return
        scope.launch {
            contentLock.withLock {
                try {
                    status = "Sending image..."
                    // Picked before connecting, or for another size: convert again for this device.
                    val img = if (current.width == hat.columns && current.height == hat.rows) current
                    else ImageFrames.convert(current.source, hat.columns, hat.rows, hat.maxFrames).also { image = it }
                    put(Shown.Picture(img, brightness.toInt()))
                    status = "Image sent"
                } catch (e: Exception) {
                    status = "Send failed: ${e.message}"
                }
            }
        }
    }

    fun send() {
        val t = text.trim().ifEmpty { return }
        scope.launch {
            contentLock.withLock {
                try {
                    status = "Sending..."
                    put(Shown.Message(t, color, speed.toInt(), brightness.toInt()))
                    status = "Sent"
                } catch (e: Exception) {
                    status = "Send failed: ${e.message}"
                }
            }
        }
    }

    // Resends what is on the display, never the text being typed.
    // A running send is never cancelled: that would drop the connection.
    LaunchedEffect(Unit) {
        for (request in refresh) contentLock.withLock {
            if (hat.state.value != HatConnection.State.CONNECTED) return@withLock
            val old = shown
            if (old == null) {
                status = "Applies to the next text or image you send"
                return@withLock
            }
            val next = when (old) {
                is Shown.Message -> old.copy(color = color, speed = speed.toInt(), brightness = brightness.toInt())
                is Shown.Picture -> old.copy(brightness = brightness.toInt())
            }
            if (next == old) return@withLock
            try {
                status = "Updating..."
                put(next)
                status = "Updated"
            } catch (e: Exception) {
                status = "Update failed: ${e.message}"
            }
        }
    }

    val stateText = when {
        locked && connected -> "Locked: connected, nobody else can change it"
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
        var menuOpen by remember { mutableStateOf(false) }
        var aboutOpen by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("LED Matrix", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            Box {
                TextButton(onClick = { menuOpen = true }) {
                    Text("\u22EE", style = MaterialTheme.typography.headlineSmall)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("About") }, onClick = { menuOpen = false; aboutOpen = true })
                }
            }
        }
        if (aboutOpen) AboutDialog { aboutOpen = false }
        Text(stateText)
        if (status.isNotEmpty() && !status.startsWith("Connected") && status != "Not connected") {
            Text(status, style = MaterialTheme.typography.bodySmall)
        }

        Button(onClick = {
            val missing = neededPermissions().filter {
                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isEmpty()) scan() else askPermissions.launch(missing.toTypedArray())
        }, enabled = !connected && !locked) { Text(if (device == null) "Find the display" else "Reconnect") }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Lock the display")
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
            onValueChange = { text = it.take(hat.maxChars) },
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
                        .clickable { color = c; refresh.trySend(Unit) }
                )
            }
        }

        Text("Scroll speed (lower is faster): ${speed.toInt()} ms")
        Slider(
            value = speed,
            onValueChange = { speed = it },
            onValueChangeFinished = { refresh.trySend(Unit) },
            valueRange = 10f..200f,
        )

        Text("Brightness: ${brightness.toInt()}")
        Slider(
            value = brightness,
            onValueChange = { brightness = it },
            onValueChangeFinished = { refresh.trySend(Unit) },
            valueRange = 0f..100f,
        )

        Spacer(Modifier.height(8.dp))
        Button(onClick = { send() }, enabled = connected, modifier = Modifier.fillMaxWidth()) { Text("Send text") }

        HorizontalDivider()
        Text("Image or GIF", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = {
            pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }) { Text(if (image == null) "Pick an image" else "Pick another image") }
        Text("Or try an example:", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            EXAMPLES.forEach { (label, path) ->
                OutlinedButton(onClick = {
                    image = ImageFrames.convert(ImageFrames.readAsset(context, path), hat.columns, hat.rows, hat.maxFrames)
                    status = ""
                }) { Text(label) }
            }
        }
        image?.let { img ->
            MatrixPreview(img)
            Button(onClick = { sendImage() }, enabled = connected, modifier = Modifier.fillMaxWidth()) {
                Text("Send image")
            }
        }
    }
}


private const val SOURCE_URL = "https://github.com/app-revival/led-hat"
private const val RELEASES_URL = "$SOURCE_URL/releases"
private const val REVIVAL_URL = "https://github.com/app-revival"
private const val REQUEST_URL = "https://github.com/app-revival/.github/issues/new?template=request-an-app.yml"

@Composable
private fun AboutDialog(onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
    }
    fun open(url: String) {
        // A phone without a browser must not crash the app.
        runCatching {
            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("LED Matrix $version") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Send text, images and GIFs to Bluetooth LED matrix displays, such as LED hats and badges.")
                Text("Made as a free replacement for the SPOTLED app, which is no longer available on the Play Store and does not install on recent phones. It works with the displays made for that app.")
                Text("Tested on a 32x16 display. Other sizes are read from the device and should work.")
                Text("No account, no ads, no internet access: everything stays between your phone and the display.")
                Text(
                    "Check for updates (opens the browser)",
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { open(RELEASES_URL) },
                )
                Text("Free software under the GNU GPL v3.")
                Text(
                    "Source code: $SOURCE_URL",
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { open(SOURCE_URL) },
                )
                Text(
                    "An independent project written from scratch, not affiliated with SPOTLED or the makers of the displays. The name SPOTLED is only used to describe compatibility.",
                    style = MaterialTheme.typography.bodySmall,
                )
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().clickable { open(REVIVAL_URL) },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.foundation.Image(
                        androidx.compose.ui.res.painterResource(R.drawable.app_revival_logo),
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text("Part of App Revival", color = MaterialTheme.colorScheme.primary)
                        Text("Apps rebuilt for devices their makers left behind.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(
                    "Need an app revived? Request it here",
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { open(REQUEST_URL) },
                )
            }
        },
    )
}

/** What the display will show, dot by dot, animated when there are several frames. */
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
            .aspectRatio(img.width.toFloat() / img.height)
            .background(Color.Black),
    ) {
        val cell = size.width / img.width
        val dot = cell * 0.8f
        for (y in 0 until img.height) for (x in 0 until img.width) {
            val c = frame[y * img.width + x]
            if (c == 0) continue
            drawRect(
                Color(0xFF000000.toInt() or c),
                topLeft = Offset(x * cell + (cell - dot) / 2, y * cell + (cell - dot) / 2),
                size = Size(dot, dot),
            )
        }
    }
}
