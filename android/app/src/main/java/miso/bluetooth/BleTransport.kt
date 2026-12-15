package miso.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicLong
import miso.permissions.PermissionHelper

data class DiscoveredDevice(
    val address: String,
    val discoveryIdHex: String,
    val rssi: Int,
    val lastSeenMs: Long,
    val connecting: Boolean,
    val connectedLinkId: Long?
)

/**
 * Native Android Bluetooth Low Energy transport implementing both:
 * - Peripheral role (GATT Server + BLE Advertising with rotating discovery ID)
 * - Central role (BLE Scanning + GATT Client connections)
 *
 * All cryptographic framing, Noise handshakes, Olm encryption, and mesh routing
 * happen inside the Rust core; this class strictly moves raw byte chunks across
 * BLE GATT characteristics without inspecting payload contents.
 */
@SuppressLint("MissingPermission")
class BleTransport(
    private val context: Context,
    private val listener: Listener
) {
    interface Listener {
        fun localDiscoveryId(): ByteArray
        fun onLinkConnected(linkId: Long, initiator: Boolean, mtuPayload: Int)
        fun onLinkMtuChanged(linkId: Long, mtuPayload: Int)
        fun onLinkDisconnected(linkId: Long)
        fun onLinkBytes(linkId: Long, data: ByteArray)
        fun onTransportStateChanged()
    }

    companion object {
        private const val TAG = "MisoBle"
        private const val DEFAULT_MTU_PAYLOAD = 20
        private const val REQUESTED_MTU = 247
        private const val MAX_CONCURRENT_LINKS = 6
        private const val PEER_STALE_MS = 35_000L
        private const val RECONNECT_BASE_MS = 4_000L
        private const val RECONNECT_MAX_MS = 60_000L
    }

    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter?
        get() = bluetoothManager.adapter

    private val thread = HandlerThread("miso-ble").apply { start() }
    private val handler = Handler(thread.looper)
    private val nextLinkId = AtomicLong(1L)

    @Volatile
    var isRunning: Boolean = false
        private set

    @Volatile
    var isAdvertising: Boolean = false
        private set

    @Volatile
    var isScanning: Boolean = false
        private set

    @Volatile
    var lastError: String? = null
        private set

    private var gattServer: BluetoothGattServer? = null
    private var txChar: BluetoothGattCharacteristic? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null
    private var currentAdvertisedId: ByteArray? = null

    private sealed class Link {
        abstract val linkId: Long
        abstract val address: String
        val writeQueue: ArrayDeque<ByteArray> = ArrayDeque()
        var writeInFlight: Boolean = false
        var mtuPayload: Int = DEFAULT_MTU_PAYLOAD
        var readyNotified: Boolean = false

        class Client(
            override val linkId: Long,
            override val address: String,
            val gatt: BluetoothGatt,
            var rxChar: BluetoothGattCharacteristic? = null,
            var servicesDiscoveryStarted: Boolean = false
        ) : Link()

        class Server(
            override val linkId: Long,
            override val address: String,
            val device: BluetoothDevice
        ) : Link()
    }

    private data class SeenEntry(
        val device: BluetoothDevice,
        var discoveryId: ByteArray,
        var discoveryIdHex: String,
        var rssi: Int,
        var firstSeenMs: Long,
        var lastSeenMs: Long,
        var failCount: Int = 0,
        var nextRetryMs: Long = 0L
    )

    private val linksById = LinkedHashMap<Long, Link>()
    private val linksByAddress = LinkedHashMap<String, Link>()
    private val seenByAddress = LinkedHashMap<String, SeenEntry>()

    fun isBluetoothEnabled(): Boolean = adapter?.isEnabled == true

    fun snapshotDiscovered(): List<DiscoveredDevice> {
        val out = ArrayList<DiscoveredDevice>()
        synchronized(seenByAddress) {
            val now = System.currentTimeMillis()
            for ((addr, entry) in seenByAddress) {
                val activeLink = linksByAddress[addr]
                if (activeLink == null && now - entry.lastSeenMs > PEER_STALE_MS) continue
                out += DiscoveredDevice(
                    address = addr,
                    discoveryIdHex = entry.discoveryIdHex,
                    rssi = entry.rssi,
                    lastSeenMs = entry.lastSeenMs,
                    connecting = activeLink != null && !activeLink.readyNotified,
                    connectedLinkId = activeLink?.takeIf { it.readyNotified }?.linkId
                )
            }
        }
        return out.sortedByDescending { it.rssi }
    }

    fun start() {
        handler.post { startInternal() }
    }

    fun stop() {
        handler.post { stopInternal() }
    }

    fun refreshAdvertisementIfNeeded() {
        handler.post {
            if (!isRunning) return@post
            val latest = listener.localDiscoveryId()
            if (currentAdvertisedId == null || !currentAdvertisedId.contentEquals(latest)) {
                restartAdvertising(latest)
            }
            pruneStaleDevices()
        }
    }

    fun sendChunks(linkId: Long, chunks: List<ByteArray>) {
        if (chunks.isEmpty()) return
        handler.post {
            val link = linksById[linkId] ?: return@post
            for (chunk in chunks) {
                link.writeQueue.addLast(chunk)
            }
            drainWriteQueue(link)
        }
    }

    fun disconnectLink(linkId: Long) {
        handler.post {
            val link = linksById[linkId] ?: return@post
            closeLink(link)
        }
    }

    fun connectToDevice(address: String) {
        handler.post {
            if (!isRunning || !PermissionHelper.hasBluetoothPermissions(context)) return@post
            if (linksByAddress.containsKey(address)) return@post
            val entry = synchronized(seenByAddress) { seenByAddress[address] } ?: return@post
            entry.failCount = 0
            entry.nextRetryMs = 0L
            initiateClientConnection(entry.device)
        }
    }

    fun shutdown() {
        handler.post {
            stopInternal()
            thread.quitSafely()
        }
    }

    private fun startInternal() {
        if (isRunning) return
        if (!PermissionHelper.hasBluetoothPermissions(context)) {
            lastError = "Bluetooth permissions are required for nearby discovery."
            listener.onTransportStateChanged()
            return
        }
        val bt = adapter
        if (bt == null || !bt.isEnabled) {
            lastError = "Bluetooth is turned off."
            listener.onTransportStateChanged()
            return
        }

        lastError = null
        isRunning = true

        setupGattServer()
        startAdvertising(listener.localDiscoveryId())
        startScanning()
        listener.onTransportStateChanged()
    }

    private fun stopInternal() {
        if (!isRunning && gattServer == null) return
        isRunning = false

        runCatching { scanner?.stopScan(scanCallback) }
        scanner = null
        isScanning = false

        runCatching { advertiser?.stopAdvertising(advertiseCallback) }
        advertiser = null
        isAdvertising = false
        currentAdvertisedId = null

        val open = linksById.values.toList()
        for (link in open) {
            closeLink(link)
        }
        linksById.clear()
        linksByAddress.clear()
        synchronized(seenByAddress) { seenByAddress.clear() }

        runCatching { gattServer?.close() }
        gattServer = null
        txChar = null

        listener.onTransportStateChanged()
    }

    // ---- GATT Server (Peripheral role) ----

    private fun setupGattServer() {
        val server = bluetoothManager.openGattServer(context, gattServerCallback)
        if (server == null) {
            Log.w(TAG, "Unable to open BLE GATT server")
            return
        }

        val service = BluetoothGattService(
            BleProtocol.SERVICE_UUID,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )

        val rx = BluetoothGattCharacteristic(
            BleProtocol.RX_CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        val tx = BluetoothGattCharacteristic(
            BleProtocol.TX_CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        )
        val cccd = BluetoothGattDescriptor(
            BleProtocol.CCCD_UUID,
            BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
        )
        tx.addDescriptor(cccd)

        service.addCharacteristic(rx)
        service.addCharacteristic(tx)

        server.addService(service)
        gattServer = server
        txChar = tx
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            handler.post {
                val addr = device.address
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    if (!isRunning) {
                        gattServer?.cancelConnection(device)
                        return@post
                    }
                    if (linksByAddress.containsKey(addr)) {
                        return@post
                    }
                    val linkId = nextLinkId.getAndIncrement()
                    val link = Link.Server(linkId, addr, device)
                    linksById[linkId] = link
                    linksByAddress[addr] = link
                    listener.onTransportStateChanged()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    val existing = linksByAddress[addr]
                    if (existing is Link.Server) {
                        cleanupDisconnectedLink(existing)
                    }
                }
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            handler.post {
                val link = linksByAddress[device.address] as? Link.Server ?: return@post
                link.mtuPayload = (mtu - 3).coerceAtLeast(DEFAULT_MTU_PAYLOAD)
                if (link.readyNotified) {
                    listener.onLinkMtuChanged(link.linkId, link.mtuPayload)
                }
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            handler.post {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                }
                if (descriptor.uuid == BleProtocol.CCCD_UUID) {
                    val enabled = value != null &&
                        value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    val link = linksByAddress[device.address] as? Link.Server ?: return@post
                    if (enabled && !link.readyNotified) {
                        link.readyNotified = true
                        listener.onLinkConnected(link.linkId, initiator = false, mtuPayload = link.mtuPayload)
                        listener.onTransportStateChanged()
                    }
                }
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            handler.post {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                }
                if (characteristic.uuid != BleProtocol.RX_CHAR_UUID || value == null || value.isEmpty()) {
                    return@post
                }
                val link = linksByAddress[device.address] as? Link.Server ?: return@post
                if (!link.readyNotified) {
                    link.readyNotified = true
                    listener.onLinkConnected(link.linkId, initiator = false, mtuPayload = link.mtuPayload)
                }
                listener.onLinkBytes(link.linkId, value.copyOf())
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            handler.post {
                val link = linksByAddress[device.address] as? Link.Server ?: return@post
                link.writeInFlight = false
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    Log.w(TAG, "Server notify failed with status=$status")
                }
                drainWriteQueue(link)
            }
        }
    }

    // ---- BLE Advertising ----

    private fun startAdvertising(discoveryId: ByteArray) {
        val adv = adapter?.bluetoothLeAdvertiser
        if (adv == null) {
            isAdvertising = false
            lastError = "This device does not support BLE peripheral advertising; scanning remains active."
            listener.onTransportStateChanged()
            return
        }
        advertiser = adv
        currentAdvertisedId = discoveryId.copyOf()

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .build()

        val advData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(BleProtocol.SERVICE_PARCEL_UUID)
            .build()

        val scanResp = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addManufacturerData(
                BleProtocol.MANUFACTURER_ID,
                BleProtocol.encodeDiscoveryPayload(discoveryId)
            )
            .build()

        runCatching {
            adv.startAdvertising(settings, advData, scanResp, advertiseCallback)
        }.onFailure {
            isAdvertising = false
            Log.w(TAG, "startAdvertising failed: ${it.message}")
            listener.onTransportStateChanged()
        }
    }

    private fun restartAdvertising(newDiscoveryId: ByteArray) {
        runCatching { advertiser?.stopAdvertising(advertiseCallback) }
        isAdvertising = false
        startAdvertising(newDiscoveryId)
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            isAdvertising = true
            listener.onTransportStateChanged()
        }

        override fun onStartFailure(errorCode: Int) {
            isAdvertising = false
            Log.w(TAG, "BLE advertising failed with code $errorCode")
            listener.onTransportStateChanged()
        }
    }

    // ---- BLE Scanning & GATT Client (Central role) ----

    private fun startScanning() {
        val leScanner = adapter?.bluetoothLeScanner
        if (leScanner == null) {
            isScanning = false
            lastError = "BLE scanner unavailable."
            listener.onTransportStateChanged()
            return
        }
        scanner = leScanner

        val filter = ScanFilter.Builder()
            .setServiceUuid(BleProtocol.SERVICE_PARCEL_UUID)
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .setReportDelay(0L)
            .build()

        runCatching {
            leScanner.startScan(listOf(filter), settings, scanCallback)
            isScanning = true
        }.onFailure {
            isScanning = false
            lastError = "Unable to start BLE scan."
            Log.w(TAG, "startScan failed: ${it.message}")
        }
        listener.onTransportStateChanged()
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handler.post { handleScanResult(result) }
        }

        override fun onBatchScanResults(results: List<ScanResult>) {
            handler.post { results.forEach { handleScanResult(it) } }
        }

        override fun onScanFailed(errorCode: Int) {
            isScanning = false
            lastError = "BLE scan error ($errorCode)."
            listener.onTransportStateChanged()
        }
    }

    private fun handleScanResult(result: ScanResult) {
        if (!isRunning) return
        val record = result.scanRecord ?: return
        val hasService = record.serviceUuids?.contains(BleProtocol.SERVICE_PARCEL_UUID) == true
        val mfg = record.getManufacturerSpecificData(BleProtocol.MANUFACTURER_ID)
        val parsedId = BleProtocol.parseDiscoveryPayload(mfg)
        if (parsedId == null && !hasService) return

        val device = result.device
        val addr = device.address
        val remoteId = parsedId ?: fallbackDiscoveryIdFromAddress(addr)
        val localId = listener.localDiscoveryId()
        if (parsedId != null && remoteId.contentEquals(localId)) return

        val now = System.currentTimeMillis()
        val hex = BleProtocol.toHex(remoteId)

        val entry = synchronized(seenByAddress) {
            val existing = seenByAddress[addr]
            if (existing != null) {
                if (parsedId != null) {
                    existing.discoveryId = remoteId
                    existing.discoveryIdHex = hex
                }
                existing.rssi = result.rssi
                existing.lastSeenMs = now
                existing
            } else {
                SeenEntry(device, remoteId, hex, result.rssi, now, now).also {
                    seenByAddress[addr] = it
                }
            }
        }

        // Auto-connect using deterministic tie-breaker to avoid duplicate links.
        // Also initiate if this device cannot advertise peripherally, or if the peer
        // has been visible for >6s without initiating (handles asymmetric chipsets).
        val shouldInitiate = !isAdvertising ||
            compareUnsigned(localId, entry.discoveryId) > 0 ||
            (now - entry.firstSeenMs >= 6_000L)

        if (!linksByAddress.containsKey(addr) &&
            linksById.size < MAX_CONCURRENT_LINKS &&
            now >= entry.nextRetryMs &&
            shouldInitiate
        ) {
            initiateClientConnection(device)
        }

        listener.onTransportStateChanged()
    }

    private fun fallbackDiscoveryIdFromAddress(address: String): ByteArray {
        val bytes = address.replace(":", "").toByteArray()
        val out = ByteArray(BleProtocol.DISCOVERY_ID_LEN)
        for (i in out.indices) {
            out[i] = if (i < bytes.size) bytes[i] else 0x5A
        }
        return out
    }

    private fun initiateClientConnection(device: BluetoothDevice) {
        val addr = device.address
        if (linksByAddress.containsKey(addr)) return
        val linkId = nextLinkId.getAndIncrement()
        val gatt = device.connectGatt(
            context,
            false,
            createClientCallback(linkId, addr),
            BluetoothDevice.TRANSPORT_LE
        ) ?: return

        val link = Link.Client(linkId, addr, gatt)
        linksById[linkId] = link
        linksByAddress[addr] = link
        listener.onTransportStateChanged()
    }

    private fun createClientCallback(linkId: Long, address: String) =
        object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                handler.post {
                    val link = linksById[linkId] as? Link.Client ?: return@post
                    if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                        synchronized(seenByAddress) {
                            seenByAddress[address]?.failCount = 0
                        }
                        if (!gatt.requestMtu(REQUESTED_MTU)) {
                            startServicesDiscoveryOnce(link)
                        } else {
                            // Guard against chipsets where requestMtu never invokes onMtuChanged.
                            handler.postDelayed({
                                val current = linksById[linkId] as? Link.Client ?: return@postDelayed
                                if (!current.servicesDiscoveryStarted) {
                                    startServicesDiscoveryOnce(current)
                                }
                            }, 2_500L)
                        }
                    } else {
                        scheduleReconnectBackoff(address)
                        cleanupDisconnectedLink(link)
                        runCatching { gatt.close() }
                    }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                handler.post {
                    val link = linksById[linkId] as? Link.Client ?: return@post
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        link.mtuPayload = (mtu - 3).coerceAtLeast(DEFAULT_MTU_PAYLOAD)
                    }
                    if (!link.servicesDiscoveryStarted) {
                        startServicesDiscoveryOnce(link)
                    } else if (link.readyNotified) {
                        listener.onLinkMtuChanged(linkId, link.mtuPayload)
                    }
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                handler.post {
                    val link = linksById[linkId] as? Link.Client ?: return@post
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        closeLink(link)
                        return@post
                    }
                    val service = gatt.getService(BleProtocol.SERVICE_UUID)
                    val rx = service?.getCharacteristic(BleProtocol.RX_CHAR_UUID)
                    val tx = service?.getCharacteristic(BleProtocol.TX_CHAR_UUID)
                    if (rx == null || tx == null) {
                        closeLink(link)
                        return@post
                    }
                    link.rxChar = rx
                    gatt.setCharacteristicNotification(tx, true)
                    val cccd = tx.getDescriptor(BleProtocol.CCCD_UUID)
                    if (cccd != null) {
                        writeDescriptorCompat(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        markClientReady(link)
                    }
                }
            }

            override fun onDescriptorWrite(
                gatt: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int
            ) {
                handler.post {
                    val link = linksById[linkId] as? Link.Client ?: return@post
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        markClientReady(link)
                    } else {
                        closeLink(link)
                    }
                }
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                handler.post {
                    val link = linksById[linkId] as? Link.Client ?: return@post
                    link.writeInFlight = false
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        Log.w(TAG, "Client write failed with status=$status")
                    }
                    drainWriteQueue(link)
                }
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                handler.post {
                    if (characteristic.uuid == BleProtocol.TX_CHAR_UUID && value.isNotEmpty()) {
                        listener.onLinkBytes(linkId, value.copyOf())
                    }
                }
            }

            @Deprecated("Used on Android 12 and below")
            @Suppress("DEPRECATION")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic
            ) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    val bytes = characteristic.value?.copyOf() ?: return
                    handler.post {
                        if (characteristic.uuid == BleProtocol.TX_CHAR_UUID && bytes.isNotEmpty()) {
                            listener.onLinkBytes(linkId, bytes)
                        }
                    }
                }
            }
        }

    private fun startServicesDiscoveryOnce(link: Link.Client) {
        if (link.servicesDiscoveryStarted) return
        link.servicesDiscoveryStarted = true
        if (!link.gatt.discoverServices()) {
            closeLink(link)
        }
    }

    private fun markClientReady(link: Link.Client) {
        if (link.readyNotified) return
        link.readyNotified = true
        listener.onLinkConnected(link.linkId, initiator = true, mtuPayload = link.mtuPayload)
        listener.onTransportStateChanged()
    }

    // ---- Serialized outbound write/notify queue ----

    private fun drainWriteQueue(link: Link) {
        if (link.writeInFlight) return
        val next = link.writeQueue.pollFirst() ?: return
        link.writeInFlight = true

        val initiated = when (link) {
            is Link.Client -> {
                val rx = link.rxChar
                if (rx == null) {
                    false
                } else {
                    writeCharacteristicCompat(
                        link.gatt,
                        rx,
                        next,
                        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    )
                }
            }
            is Link.Server -> {
                val server = gattServer
                val tx = txChar
                if (server == null || tx == null) {
                    false
                } else {
                    notifyCharacteristicCompat(server, link.device, tx, next)
                }
            }
        }

        if (!initiated) {
            link.writeInFlight = false
            closeLink(link)
        }
    }

    private fun closeLink(link: Link) {
        when (link) {
            is Link.Client -> {
                runCatching { link.gatt.disconnect() }
                runCatching { link.gatt.close() }
            }
            is Link.Server -> {
                runCatching { gattServer?.cancelConnection(link.device) }
            }
        }
        cleanupDisconnectedLink(link)
    }

    private fun cleanupDisconnectedLink(link: Link) {
        val removed = linksById.remove(link.linkId) != null
        if (linksByAddress[link.address]?.linkId == link.linkId) {
            linksByAddress.remove(link.address)
        }
        link.writeQueue.clear()
        if (removed && link.readyNotified) {
            listener.onLinkDisconnected(link.linkId)
        }
        if (removed) {
            listener.onTransportStateChanged()
        }
    }

    private fun scheduleReconnectBackoff(address: String) {
        synchronized(seenByAddress) {
            val entry = seenByAddress[address] ?: return
            entry.failCount = (entry.failCount + 1).coerceAtMost(6)
            val delay = (RECONNECT_BASE_MS shl (entry.failCount - 1)).coerceAtMost(RECONNECT_MAX_MS)
            entry.nextRetryMs = System.currentTimeMillis() + delay
        }
    }

    private fun pruneStaleDevices() {
        val now = System.currentTimeMillis()
        var changed = false
        synchronized(seenByAddress) {
            val it = seenByAddress.entries.iterator()
            while (it.hasNext()) {
                val (addr, entry) = it.next()
                if (!linksByAddress.containsKey(addr) && now - entry.lastSeenMs > PEER_STALE_MS) {
                    it.remove()
                    changed = true
                }
            }
        }
        if (changed) listener.onTransportStateChanged()
    }

    @Suppress("DEPRECATION")
    private fun writeCharacteristicCompat(
        gatt: BluetoothGatt,
        char: BluetoothGattCharacteristic,
        value: ByteArray,
        writeType: Int
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(char, value, writeType) ==
                android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            char.writeType = writeType
            char.value = value
            gatt.writeCharacteristic(char)
        }
    }

    @Suppress("DEPRECATION")
    private fun writeDescriptorCompat(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value)
        } else {
            descriptor.value = value
            gatt.writeDescriptor(descriptor)
        }
    }

    @Suppress("DEPRECATION")
    private fun notifyCharacteristicCompat(
        server: BluetoothGattServer,
        device: BluetoothDevice,
        char: BluetoothGattCharacteristic,
        value: ByteArray
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            server.notifyCharacteristicChanged(device, char, false, value) ==
                android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            char.value = value
            server.notifyCharacteristicChanged(device, char, false)
        }
    }

    private fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
        val len = minOf(a.size, b.size)
        for (i in 0 until len) {
            val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (d != 0) return d
        }
        return a.size - b.size
    }
}
