package io.github.apprevival.ledhat.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import io.github.apprevival.ledhat.protocol.Packets
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Talks to one hat. Permissions are checked by the caller before any method is used.
 */
@SuppressLint("MissingPermission")
class HatConnection(private val context: Context) {

    companion object {
        private fun uuid16(v: Int) = UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", v))
        val HID_SERVICE: UUID = uuid16(0x1812)
        val CMD_SERVICE: UUID = uuid16(0xFF20)
        val CMD_CHAR: UUID = uuid16(0xFF21)
        val DATA_CHAR: UUID = uuid16(0xFF22)
        val CCCD: UUID = uuid16(0x2902)

        /** The hat drops data written in 20-byte pieces: a large MTU is required. */
        const val WANTED_MTU = 512
        const val CHUNK = 182
        private const val TAG = "LedHat"
        private fun hex(b: ByteArray) = b.take(24).joinToString(" ") { "%02X".format(it) }
    }

    class HatException(message: String) : Exception(message)

    private val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private var gatt: BluetoothGatt? = null
    /** Every client we opened: closing only the last one left stray links open. */
    private val opened = mutableSetOf<BluetoothGatt>()
    private var cmdChar: BluetoothGattCharacteristic? = null
    private var dataChar: BluetoothGattCharacteristic? = null

    private var ready: CompletableDeferred<Unit>? = null
    private var writeDone: CompletableDeferred<Unit>? = null
    private val notifications = Channel<ByteArray>(Channel.UNLIMITED)
    private val sendLock = Mutex()

    private var serial = 0
    private var sn = 0
    private var mtu = 23
    var receiveBytes = 0
        private set

    /** Matrix size and limits, asked to the device on connect. Defaults match the 32x16 hat. */
    var columns = 32
        private set
    var rows = 16
        private set
    var maxFrames = 20
        private set
    var maxChars = 80
        private set

    enum class State { DISCONNECTED, CONNECTING, CONNECTED }

    private val _state = MutableStateFlow(State.DISCONNECTED)
    val state: StateFlow<State> = _state

    /**
     * When the phone's Bluetooth goes off, Android kills the link without telling the GATT
     * callback (seen on a real phone: the next write hit a dead object). So we listen ourselves.
     */
    private val adapterReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val st = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            if (st == BluetoothAdapter.STATE_TURNING_OFF || st == BluetoothAdapter.STATE_OFF) disconnect()
        }
    }

    init {
        ContextCompat.registerReceiver(
            context, adapterReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** The last hat we connected to, used to reconnect without scanning. */
    var lastDevice: BluetoothDevice? = null
        private set

    // Scan

    private var scanCallback: ScanCallback? = null

    fun startScan(onFound: (BluetoothDevice, String) -> Unit) {
        val scanner = adapter?.bluetoothLeScanner ?: throw HatException("Bluetooth is off")
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: result.device.name ?: return
                if (name.startsWith("SpotLED", ignoreCase = true)) onFound(result.device, name)
            }
        }
        scanCallback = cb
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(HID_SERVICE)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(listOf(filter), settings, cb)
    }

    fun stopScan() {
        scanCallback?.let { adapter?.bluetoothLeScanner?.stopScan(it) }
        scanCallback = null
    }

    // Connection

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                ready?.completeExceptionally(HatException("Disconnected (status $status)"))
                g.close()
                opened.remove(g)
                if (gatt == g) {
                    gatt = null
                    _state.value = State.DISCONNECTED
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val service = g.getService(CMD_SERVICE)
            cmdChar = service?.getCharacteristic(CMD_CHAR)
            dataChar = service?.getCharacteristic(DATA_CHAR)
            if (cmdChar == null || dataChar == null) {
                ready?.completeExceptionally(HatException("This device is not a compatible hat"))
                return
            }
            g.requestMtu(WANTED_MTU)
        }

        override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
            mtu = newMtu
            if (mtu - 3 < CHUNK) {
                ready?.completeExceptionally(HatException("The phone refused a large MTU ($mtu)"))
                return
            }
            val c = cmdChar!!
            g.setCharacteristicNotification(c, true)
            val d = c.getDescriptor(CCCD)
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                @Suppress("DEPRECATION")
                d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                g.writeDescriptor(d)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) ready?.complete(Unit)
            else ready?.completeExceptionally(HatException("Could not enable notifications"))
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            writeDone?.complete(Unit)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            Log.d(TAG, "<- " + hex(value))
            notifications.trySend(value)
        }

        @Deprecated("Used before Android 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 33) {
                Log.d(TAG, "<- " + hex(c.value))
                notifications.trySend(c.value.copyOf())
            }
        }
    }

    suspend fun connect(device: BluetoothDevice) {
        disconnect()
        lastDevice = device
        _state.value = State.CONNECTING
        val r = CompletableDeferred<Unit>()
        ready = r
        try {
            if (adapter?.isEnabled != true) throw HatException("Bluetooth is off")
            val g = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                ?: throw HatException("Could not start the connection")
            gatt = g
            opened.add(g)
            withTimeout(15_000) { r.await() }
            val block = ask(Packets.SHORT_RECEIVE_BLOCK)
            receiveBytes = readU32(block, 5)
            val screen = ask(Packets.SHORT_SCREEN)
            if (screen.size > 10 && screen[4].toInt() == 0) {
                columns = readU16(screen, 5)
                rows = readU16(screen, 7)
            }
            val caps = ask(Packets.SHORT_CAPABILITIES)
            if (caps.size > 8 && caps[4].toInt() == 0) {
                maxFrames = readU16(caps, 5).coerceAtLeast(1)
                maxChars = readU16(caps, 7).coerceAtLeast(1)
            }
            Log.i(TAG, "device ${columns}x$rows, $maxFrames frames, $maxChars chars, block $receiveBytes")
            _state.value = State.CONNECTED
        } catch (e: Exception) {
            disconnect()
            throw e
        }
    }

    fun disconnect() {
        gatt = null
        opened.toList().forEach {
            it.disconnect()
            it.close()
        }
        opened.clear()
        _state.value = State.DISCONNECTED
    }

    // Writing

    private suspend fun write(c: BluetoothGattCharacteristic, value: ByteArray) {
        val g = gatt ?: throw HatException("Not connected")
        val done = CompletableDeferred<Unit>()
        writeDone = done
        val type = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        val ok = if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(c, value, type) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            c.writeType = type
            @Suppress("DEPRECATION")
            c.value = value
            @Suppress("DEPRECATION")
            g.writeCharacteristic(c)
        }
        if (!ok) throw HatException("Write refused by the phone")
        withTimeout(2_000) { done.await() }
    }

    private suspend fun waitFor(id: Int, timeoutMs: Long = 6_000): ByteArray = withTimeout(timeoutMs) {
        while (true) {
            val n = notifications.receive()
            if (n.size > 1 && (n[1].toInt() and 0xFF) == id) return@withTimeout n
            checkAbort(n)
        }
        @Suppress("UNREACHABLE_CODE")
        ByteArray(0)
    }

    /** 0xFE with a non-zero byte [7] means the hat gave up on the data. */
    private fun checkAbort(n: ByteArray) {
        if (n.size > 7 && (n[1].toInt() and 0xFF) == 0xFE && n[7].toInt() != 0) {
            throw HatException("The hat rejected the data (code ${n[7]})")
        }
    }

    private fun readU16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
    private fun readU32(b: ByteArray, i: Int) = (readU16(b, i) shl 16) or readU16(b, i + 2)

    /** Short question on FF21; the answer id is the question id + 1. */
    /** Any failure while talking means the link can't be trusted: drop it so the lock reconnects. */
    private inline fun <T> orDrop(block: () -> T): T = try {
        block()
    } catch (e: HatException) {
        if (e.message?.startsWith("The hat") != true) disconnect()
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "link dropped", e)
        disconnect()
        throw HatException("Connection lost")
    }

    suspend fun ask(id: Int): ByteArray = sendLock.withLock { orDrop {
        while (notifications.tryReceive().isSuccess) { /* drop stale notifications */ }
        serial = (serial + 1) and 0xFFFF
        write(cmdChar ?: throw HatException("Not connected"), Packets.shortCmd(id, serial = serial))
        waitFor(id + 1)
    } }

    /** Sends one object (text, glyphs, frames, brightness) with the Start / data / End sequence. */
    suspend fun sendObject(payload: ByteArray) = sendLock.withLock { orDrop {
        if (gatt == null) throw HatException("Not connected")
        while (notifications.tryReceive().isSuccess) { /* drop stale notifications */ }
        sn = (sn + 1) and 0xFF
        val packet = Packets.setDataObject(payload, sn)
        Log.i(TAG, "send object 0x%02X%02X, %d bytes".format(payload[4], payload[5], packet.size))
        serial = (serial + 1) and 0xFFFF

        write(cmdChar!!, Packets.startSending(serial, Packets.CMD_SET_DATA_OBJECT, packet.size))
        val start = waitFor(0x02)
        if (start[4].toInt() != 0) throw HatException("The hat refused to start (code ${start[4]})")
        val transaction = readU16(start, 2)
        Log.i(TAG, "start ok, transaction $transaction")

        var offset = 0
        var sinceWait = 0
        while (offset < packet.size) {
            val end = minOf(offset + CHUNK, packet.size)
            write(dataChar!!, packet.copyOfRange(offset, end))
            sinceWait += end - offset
            offset = end
            delay(5)
            while (true) {
                val n = notifications.tryReceive().getOrNull() ?: break
                checkAbort(n)
            }
            // Flow control: after receiveBytes bytes the hat says where to resume (0xFF).
            if (receiveBytes > 0 && sinceWait >= receiveBytes && offset < packet.size) {
                // Seen on a real hat: 29 KB went through without any 0xFF, so a missing
                // signal is not an error, we just go on.
                val cont = withTimeoutOrNull(1_500) { waitFor(0xFF, 1_500) }
                if (cont != null && cont.size >= 10) offset = readU32(cont, 6)
                sinceWait = 0
            }
        }

        Log.i(TAG, "data written, $offset bytes")
        write(cmdChar!!, Packets.endSending(transaction, Packets.CMD_SET_DATA_OBJECT, packet.size))
        val done = waitFor(0x04)
        Log.i(TAG, "end result ${done[4]}")
        if (done[4].toInt() != 0) throw HatException("The hat did not accept the data (code ${done[4]})")
    } }
}
