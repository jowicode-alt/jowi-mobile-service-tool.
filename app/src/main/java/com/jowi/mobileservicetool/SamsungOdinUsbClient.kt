package com.jowi.mobileservicetool

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Samsung Download Mode ODIN client.
 * Independent Kotlin implementation of the documented 1024-byte request,
 * 8-byte response, INIT negotiation and 500-byte PIT read sequence from
 * the supplied reference. No reference source files are bundled.
 * Firmware writes remain disabled pending full state-machine and hardware tests.
 */
class SamsungOdinUsbClient(
    private val manager: UsbManager,
    private val device: UsbDevice
) {
    private var connection: UsbDeviceConnection? = null
    private var claimedInterface: UsbInterface? = null
    private var bulkIn: UsbEndpoint? = null
    private var bulkOut: UsbEndpoint? = null
    private var connected = false
    private var protocolVersion = 0
    private var compressedDownload = false

    private fun connect() {
        if (connected) return
        check(manager.hasPermission(device)) { "USB permission is required." }
        val conn = manager.openDevice(device)
            ?: error("Android could not open the Samsung Download Mode USB device.")
        connection = conn
        try {
            val intf = (0 until device.interfaceCount)
                .map { device.getInterface(it) }
                .firstOrNull { candidate ->
                    var hasIn = false
                    var hasOut = false
                    for (i in 0 until candidate.endpointCount) {
                        val ep = candidate.getEndpoint(i)
                        if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                            if (ep.direction == UsbConstants.USB_DIR_IN) hasIn = true
                            if (ep.direction == UsbConstants.USB_DIR_OUT) hasOut = true
                        }
                    }
                    hasIn && hasOut
                } ?: error("No bulk IN/OUT interface found on this Samsung USB device.")
            check(conn.claimInterface(intf, true)) { "Could not claim Samsung Download Mode interface." }
            claimedInterface = intf
            bulkIn = (0 until intf.endpointCount).map { intf.getEndpoint(it) }
                .first { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_IN }
            bulkOut = (0 until intf.endpointCount).map { intf.getEndpoint(it) }
                .first { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT }
            connected = true
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    private fun sendExact(bytes: ByteArray, timeoutMs: Int = 10000) {
        val conn = checkNotNull(connection)
        val ep = checkNotNull(bulkOut)
        var offset = 0
        while (offset < bytes.size) {
            val part = if (offset == 0) bytes else bytes.copyOfRange(offset, bytes.size)
            val sent = conn.bulkTransfer(ep, part, part.size, timeoutMs)
            check(sent > 0) { "Samsung USB write failed at byte $offset/${bytes.size} (result $sent)." }
            offset += sent
        }
    }

    private fun receiveExact(length: Int, timeoutMs: Int = 10000): ByteArray {
        require(length >= 0)
        val conn = checkNotNull(connection)
        val ep = checkNotNull(bulkIn)
        val output = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val chunk = ByteArray(length - offset)
            val got = conn.bulkTransfer(ep, chunk, chunk.size, timeoutMs)
            check(got > 0) { "Samsung USB read timed out at byte $offset/$length (result $got)." }
            System.arraycopy(chunk, 0, output, offset, got)
            offset += got
        }
        return output
    }

    private fun request(type: Int, param: Int, int0: Int? = null, allowNegativeAck: Boolean = false): Int {
        val packet = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN)
        packet.putInt(type)
        packet.putInt(param)
        if (int0 != null) packet.putInt(int0)
        sendExact(packet.array())
        val response = ByteBuffer.wrap(receiveExact(8)).order(ByteOrder.LITTLE_ENDIAN)
        val responseId = response.int
        val ack = response.int
        if (responseId == -1) error("Samsung bootloader rejected request (ack=$ack).")
        check(responseId == type) {
            "Unexpected Odin response ID $responseId (expected $type, ack=$ack)."
        }
        if (!allowNegativeAck && ack < 0) error("Odin operation failed (ack=$ack).")
        return ack
    }

    private fun handshake() {
        sendExact(byteArrayOf(0x4f, 0x44, 0x49, 0x4e, 0x00), 5000)
        val reply = receiveExact(4, 10000)
        val signature = String(reply, Charsets.US_ASCII)
        check(signature == "LOKE") { "Odin handshake failed; expected LOKE, received $signature." }
    }

    private fun negotiate() {
        val ackWord = request(100, 0, 5, allowNegativeAck = true)
        protocolVersion = (ackWord ushr 16) and 0xffff
        if (protocolVersion == 0) protocolVersion = 1
        compressedDownload = protocolVersion > 2 && (ackWord and 0x8000) != 0
    }

    fun identify(): String {
        connect()
        handshake()
        negotiate()
        return buildString {
            appendLine("SAMSUNG ODIN SESSION NEGOTIATED")
            appendLine("ODIN\\0 → LOKE handshake: accepted")
            appendLine("Odin protocol: v$protocolVersion")
            appendLine("Compressed download supported: $compressedDownload")
            appendLine("USB VID:PID: %04X:%04X".format(device.vendorId, device.productId))
            append("Firmware writes are not enabled in this build.")
        }
    }

    fun readPit(): ByteArray {
        connect()
        handshake()
        negotiate()
        val size = request(101, 1, allowNegativeAck = true)
        check(size in 1..1_048_576) { "Device returned an invalid PIT size: $size." }
        val pit = ByteArray(size)
        val parts = (size + PIT_TRANSFER_UNIT - 1) / PIT_TRANSFER_UNIT
        for (index in 0 until parts) {
            val packet = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(101).putInt(2).putInt(index).array()
            sendExact(packet)
            val offset = index * PIT_TRANSFER_UNIT
            val count = minOf(PIT_TRANSFER_UNIT, size - offset)
            val chunk = receiveExact(count)
            System.arraycopy(chunk, 0, pit, offset, count)
        }
        runCatching { checkNotNull(connection).bulkTransfer(checkNotNull(bulkIn), ByteArray(0), 0, 250) }
        request(101, 3)
        validatePitEnvelope(pit)
        return pit
    }

    private fun validatePitEnvelope(pit: ByteArray) {
        check(pit.size >= 8) { "PIT response is too short to be a valid partition table." }
        val header = ByteBuffer.wrap(pit).order(ByteOrder.LITTLE_ENDIAN).int
        check(header == PIT_MAGIC) {
            "PIT bytes were received, but the expected PIT header was not present (0x%08X).".format(header)
        }
    }

    fun close() {
        val conn = connection
        val intf = claimedInterface
        if (conn != null && intf != null) runCatching { conn.releaseInterface(intf) }
        runCatching { conn?.close() }
        connection = null
        claimedInterface = null
        bulkIn = null
        bulkOut = null
        connected = false
    }

    companion object {
        private const val PIT_TRANSFER_UNIT = 500
        private const val PIT_MAGIC = 0x12349876
    }
}
