package miso.bluetooth

import android.os.ParcelUuid
import java.util.UUID

/**
 * BLE GATT and advertisement constants for MISO.
 *
 * Advertisements carry ONLY the service UUID and an 8-byte rotating random
 * discovery identifier (never permanent identity keys, nicknames, or message data).
 */
object BleProtocol {
    val SERVICE_UUID: UUID = UUID.fromString("7d2e4a10-6c5f-4b93-9e21-3a0b8c7d6e5f")
    val SERVICE_PARCEL_UUID: ParcelUuid = ParcelUuid(SERVICE_UUID)

    /** Client -> Server writes (encrypted frame chunks). */
    val RX_CHAR_UUID: UUID = UUID.fromString("7d2e4a11-6c5f-4b93-9e21-3a0b8c7d6e5f")

    /** Server -> Client notifications (encrypted frame chunks). */
    val TX_CHAR_UUID: UUID = UUID.fromString("7d2e4a12-6c5f-4b93-9e21-3a0b8c7d6e5f")

    /** Standard Bluetooth Client Characteristic Configuration Descriptor. */
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    /**
     * Private experimental manufacturer ID (0xFFFF is reserved for testing/internal use
     * in Bluetooth SIG assignments) paired with an explicit 2-byte MISO marker ("MS")
     * followed by the 8-byte rotating discovery identifier in the scan response.
     * Fits within the 31-byte legacy BLE scan response packet on all Android hardware.
     */
    const val MANUFACTURER_ID: Int = 0xFFFF
    val DISCOVERY_PREFIX: ByteArray = byteArrayOf(0x4D, 0x53) // "MS"
    const val DISCOVERY_ID_LEN: Int = 8

    fun encodeDiscoveryPayload(discoveryId: ByteArray): ByteArray {
        require(discoveryId.size == DISCOVERY_ID_LEN)
        return DISCOVERY_PREFIX + discoveryId
    }

    fun parseDiscoveryPayload(data: ByteArray?): ByteArray? {
        if (data == null || data.size != DISCOVERY_PREFIX.size + DISCOVERY_ID_LEN) return null
        if (data[0] != DISCOVERY_PREFIX[0] || data[1] != DISCOVERY_PREFIX[1]) return null
        return data.copyOfRange(DISCOVERY_PREFIX.size, data.size)
    }

    fun toHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) {
            append(String.format("%02x", b))
        }
    }
}
