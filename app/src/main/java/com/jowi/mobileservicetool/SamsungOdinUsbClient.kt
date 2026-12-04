package com.jowi.mobileservicetool

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Samsung Download Mode Odin/LOKE client.
 *
 * The handshake and read-only PIT transfer sequence are implemented from the
 * Brokkr 2.4.8 protocol reference. No firmware-write, PIT-write, erase, unlock,
 * KG/MDM, or identity-changing operation is exposed here.
 */
class SamsungOdinUsbClient(
    private val manager: UsbManager,
    private val device: UsbDevice
) : AutoCloseable {
    private var connection: UsbDeviceConnection? = null
    private var intf: UsbInterface? = null
    private var input: UsbEndpoint? = null
    private var output: UsbEndpoint? = null
    private var sessionOpen = false
    private var protocolVersion = 0
    private var compressedDownload = false

    fun identify(): String {
        connectAndNegotiate()
        return buildString {
            appendLine("SAMSUNG ODIN/LOKE SESSION ESTABLISHED")
            appendLine("USB handshake: ODIN\\0 → LOKE (verified)")
            appendLine("Protocol version: $protocolVersion")
            appendLine("Compressed transfer support: ${if (compressedDownload) "reported" else "not reported"}")
            appendLine("USB VID:PID: %04X:%04X".format(device.vendorId, device.productId))
            appendLine("Interface: ${intf?.id}")
            append("Read-only session ready. No firmware or partition was written.")
        }
    }

    /**
     * Downloads the device's PIT table only. The returned bytes are not modified
     * or uploaded back to the device.
     */
    fun readPit(): ByteArray {
        if (connection == null) connectAndNegotiate()
        check(sessionOpen) { "Odin session is not open." }

        val size = request(0x65, 0x01).second
        check(size in 1..1_048_576) { "Device reported an unsafe/invalid PIT size: $size bytes." }

        val pit = ByteArray(size)
        var offset = 0
        var index = 0
        while (offset < size) {
            sendRequest(0x65, 0x02, index)
            val count = minOf(500, size - offset)
            readFully(pit, offset, count, 10000)
            offset += count
            index++
        }

        // Complete the read transaction and validate the bootloader response.
        request(0x65, 0x03)
        return pit
    }

    private fun connectAndNegotiate() {
        check(manager.hasPermission(device)) { "USB permission is required." }
        check(connection == null) { "Odin client is already connected." }
        val conn = manager.openDevice(device) ?: error("Android could not open Samsung Download Mode USB device.")
        connection = conn
        try {
            val candidate = (0 until device.interfaceCount).map { device.getInterface(it) }.firstOrNull { i ->
                var ins = false
                var outs = false
                for (n in 0 until i.endpointCount) {
                    val ep = i.getEndpoint(n)
                    if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                        if (ep.direction == UsbConstants.USB_DIR_IN) ins = true
                        if (ep.direction == UsbConstants.USB_DIR_OUT) outs = true
                    }
                }
                ins && outs
            } ?: error("No bulk IN/OUT interface found; this is not a usable Odin interface.")
            check(conn.claimInterface(candidate, true)) { "Could not claim Samsung Download Mode interface." }
            intf = candidate
            for (n in 0 until candidate.endpointCount) {
                val ep = candidate.getEndpoint(n)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) input = ep
                    if (ep.direction == UsbConstants.USB_DIR_OUT) output = ep
                }
            }

            // USB Download Mode expects the five-byte ping, including NUL.
            val ping = byteArrayOf(0x4f, 0x44, 0x49, 0x4e, 0x00)
            val sent = conn.bulkTransfer(output, ping, ping.size, 3000)
            check(sent == ping.size) { "Odin handshake write failed (bytes=$sent)." }
            val reply = ByteArray(4)
            readFully(reply, 0, reply.size, 5000)
            check(String(reply, Charsets.US_ASCII) == "LOKE") {
                "Samsung bootloader did not return LOKE (data=${reply.toHex()})."
            }

            // RQT_INIT / RQT_INIT_TARGET, requesting protocol version 5.
            val init = request(0x64, 0x00, 5)
            val ackWord = init.second
            protocolVersion = (ackWord ushr 16) and 0xffff
            compressedDownload = (ackWord and 0x8000) != 0
            check(protocolVersion in 1..5) {
                "Odin returned an unsupported protocol version: $protocolVersion (ack=0x${ackWord.toUInt().toString(16)})."
            }
            sessionOpen = true
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    private fun sendRequest(command: Int, subcommand: Int, argument: Int? = null) {
        val out = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(command).putInt(subcommand)
        if (argument != null) out.putInt(argument)
        val written = connection!!.bulkTransfer(output, out.array(), out.capacity(), 5000)
        check(written == 1024) { "Odin command write failed (bytes=$written)." }
    }

    private fun request(command: Int, subcommand: Int, argument: Int? = null): Pair<Int, Int> {
        sendRequest(command, subcommand, argument)
        val response = ByteArray(8)
        readFully(response, 0, response.size, 10000)
        val b = ByteBuffer.wrap(response).order(ByteOrder.LITTLE_ENDIAN)
        val id = b.int
        val ack = b.int
        check(id == command) {
            "Unexpected Odin response: expected id=$command, received id=0x${id.toUInt().toString(16)}, ack=$ack."
        }
        check(ack >= 0) { "Odin bootloader rejected command $command/$subcommand (ack=$ack)." }
        return id to ack
    }

    private fun readFully(target: ByteArray, offset: Int, length: Int, timeoutMs: Int) {
        var done = 0
        while (done < length) {
            val buffer = if (offset == 0 && done == 0 && length == target.size) target else ByteArray(length - done)
            val read = connection!!.bulkTransfer(input, buffer, buffer.size, timeoutMs)
            check(read > 0) { "Odin USB read timed out or disconnected after $done of $length bytes." }
            if (buffer === target) done += read
            else {
                System.arraycopy(buffer, 0, target, offset + done, read)
                done += read
            }
        }
    }

    override fun close() {
        val conn = connection
        val claimed = intf
        if (conn != null && sessionOpen) runCatching { request(0x67, 0x00) }
        sessionOpen = false
        if (conn != null && claimed != null) runCatching { conn.releaseInterface(claimed) }
        runCatching { conn?.close() }
        connection = null
        intf = null
        input = null
        output = null
    }

    private fun ByteArray.toHex() = joinToString("") { "%02X".format(it) }
}
