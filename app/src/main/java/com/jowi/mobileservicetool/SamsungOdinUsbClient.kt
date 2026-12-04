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
 * Samsung Download Mode Odin/LOKE protocol client.
 * Implements the initial handshake, session negotiation and read-only device type query.
 * Firmware writes are deliberately not exposed until PIT/model/firmware validation exists.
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

    fun identify(): String {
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
            } ?: error("No bulk IN/OUT interface found; this may not be a Samsung Odin interface.")
            check(conn.claimInterface(candidate, true)) { "Could not claim Samsung Download Mode interface." }
            intf = candidate
            for (n in 0 until candidate.endpointCount) {
                val ep = candidate.getEndpoint(n)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) input = ep
                    if (ep.direction == UsbConstants.USB_DIR_OUT) output = ep
                }
            }
            val sent = conn.bulkTransfer(output, byteArrayOf(0x4f, 0x44, 0x49, 0x4e), 4, 3000)
            check(sent == 4) { "Odin handshake write failed (bytes=$sent)." }
            val reply = ByteArray(4)
            val received = conn.bulkTransfer(input, reply, reply.size, 5000)
            check(received == 4 && String(reply, Charsets.US_ASCII) == "LOKE") {
                "Samsung bootloader did not return the expected LOKE handshake (received=$received, data=${reply.toHex()})."
            }

            val begin = request(0x64, 0x00, 0x7fffffff)
            check(begin.first == 0x64) { "Odin session negotiation failed: id=0x${begin.first.toUInt().toString(16)} ack=${begin.second}." }
            sessionOpen = true
            val version = (begin.second ushr 16) and 0x7fff
            val compressed = (begin.second and 0x8000) != 0
            val model = runCatching { request(0x64, 0x01).second }.getOrNull()
            return buildString {
                appendLine("SAMSUNG ODIN/LOKE SESSION ESTABLISHED")
                appendLine("USB handshake: ODIN → LOKE (verified)")
                appendLine("Protocol version: $version")
                appendLine("Compressed transfer support: ${if (compressed) "reported" else "not reported"}")
                appendLine("Bootloader model code: ${model?.let { "SM-$it" } ?: "not returned"}")
                appendLine("USB VID:PID: %04X:%04X".format(device.vendorId, device.productId))
                appendLine("Interface: ${candidate.id}")
                append("Session is open. No firmware or partition was written.")
            }
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    private fun request(command: Int, subcommand: Int, argument: Int? = null): Pair<Int, Int> {
        val out = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(command).putInt(subcommand)
        if (argument != null) out.putInt(argument)
        val written = connection!!.bulkTransfer(output, out.array(), out.capacity(), 5000)
        check(written == 1024) { "Odin command write failed (bytes=$written)." }
        val response = ByteArray(8)
        val read = connection!!.bulkTransfer(input, response, response.size, 10000)
        check(read == 8) { "Odin response timeout/short read (bytes=$read)." }
        val b = ByteBuffer.wrap(response).order(ByteOrder.LITTLE_ENDIAN)
        val id = b.int
        val ack = b.int
        check(id != -1 && ack != Int.MIN_VALUE) { "Odin bootloader rejected command: id=0x${id.toUInt().toString(16)}, ack=$ack." }
        return id to ack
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
