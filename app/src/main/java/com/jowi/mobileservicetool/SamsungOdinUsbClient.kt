package com.jowi.mobileservicetool

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager

/**
 * Minimal Samsung Download Mode handshake probe.
 *
 * This deliberately stops after the ODIN/LOKE handshake. The Brokkr archive
 * supplied for reference contains GPL-3.0 source as well as separately
 * restricted evaluation material; no Brokkr code is copied or linked here.
 * Odin RPC framing and PIT transfer are not enabled until independently
 * implemented and validated against hardware.
 */
class SamsungOdinUsbClient(
    private val manager: UsbManager,
    private val device: UsbDevice
) {
    fun identify(): String {
        check(manager.hasPermission(device)) { "USB permission is required." }
        val connection = manager.openDevice(device)
            ?: error("Android could not open the Samsung Download Mode USB device.")
        try {
            val conn = connection
            val intf = (0 until device.interfaceCount)
                .map { device.getInterface(it) }
                .firstOrNull { candidate ->
                    var hasIn = false
                    var hasOut = false
                    for (i in 0 until candidate.endpointCount) {
                        val endpoint = candidate.getEndpoint(i)
                        if (endpoint.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                            if (endpoint.direction == UsbConstants.USB_DIR_IN) hasIn = true
                            if (endpoint.direction == UsbConstants.USB_DIR_OUT) hasOut = true
                        }
                    }
                    hasIn && hasOut
                } ?: error("No bulk IN/OUT interface found on this USB device.")

            check(conn.claimInterface(intf, true)) {
                "Could not claim the Samsung Download Mode USB interface."
            }
            try {
                val input = (0 until intf.endpointCount)
                    .map { intf.getEndpoint(it) }
                    .first { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_IN }
                val output = (0 until intf.endpointCount)
                    .map { intf.getEndpoint(it) }
                    .first { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT }

                // Samsung USB Download Mode handshake ping is ODIN followed by NUL.
                val ping = byteArrayOf(0x4f, 0x44, 0x49, 0x4e, 0x00)
                val sent = conn.bulkTransfer(output, ping, ping.size, 3000)
                check(sent == ping.size) { "ODIN handshake ping failed (bytes sent: $sent)." }

                val reply = ByteArray(4)
                var received = 0
                while (received < reply.size) {
                    val chunk = ByteArray(reply.size - received)
                    val count = conn.bulkTransfer(input, chunk, chunk.size, 5000)
                    check(count > 0) {
                        "Timed out waiting for LOKE handshake response ($received/4 bytes received)."
                    }
                    System.arraycopy(chunk, 0, reply, received, count)
                    received += count
                }
                val response = String(reply, Charsets.US_ASCII)
                check(response == "LOKE") {
                    "Unexpected Download Mode handshake response: $response."
                }
                return buildString {
                    appendLine("SAMSUNG DOWNLOAD MODE HANDSHAKE ACCEPTED")
                    appendLine("ODIN\\0 → LOKE response received.")
                    appendLine("USB VID:PID: %04X:%04X".format(device.vendorId, device.productId))
                    appendLine("Interface: ${intf.id}")
                    append("Handshake only. Odin RPC negotiation, PIT retrieval and firmware operations are not enabled.")
                }
            } finally {
                runCatching { conn.releaseInterface(intf) }
            }
        } finally {
            connection.close()
        }
    }

    fun close() = Unit
}
