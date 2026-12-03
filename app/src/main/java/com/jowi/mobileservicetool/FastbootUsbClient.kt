package com.jowi.mobileservicetool

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.Closeable
import java.nio.charset.Charset

/**
 * Minimal USB Fastboot host transport.
 * Implements read-only getvar queries, standard reboot commands, and a guarded userdata erase.
 * It deliberately does not implement flash, format, unlock or lock.
 */
class FastbootUsbClient(
    private val manager: UsbManager,
    private val device: UsbDevice
) : Closeable {
    private var connection: UsbDeviceConnection? = null
    private var claimedInterface: UsbInterface? = null
    private var bulkOut: UsbEndpoint? = null
    private var bulkIn: UsbEndpoint? = null

    fun connect(): String {
        check(manager.hasPermission(device)) { "USB permission has not been granted for this device." }
        val candidate = (0 until device.interfaceCount)
            .map { device.getInterface(it) }
            .firstOrNull { intf ->
                // Android Fastboot USB interface signature: vendor-specific class,
                // subclass 0x42, protocol 0x03, plus bulk IN and OUT endpoints.
                if (intf.interfaceClass != UsbConstants.USB_CLASS_VENDOR_SPEC ||
                    intf.interfaceSubclass != 0x42 || intf.interfaceProtocol != 0x03) {
                    false
                } else {
                    var input = false
                    var output = false
                    for (i in 0 until intf.endpointCount) {
                        val ep = intf.getEndpoint(i)
                        if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                            if (ep.direction == UsbConstants.USB_DIR_IN) input = true
                            if (ep.direction == UsbConstants.USB_DIR_OUT) output = true
                        }
                    }
                    input && output
                }
            } ?: error("No standards-matching Fastboot interface found (class FF, subclass 42, protocol 03 with bulk IN/OUT). This device may be in another USB mode.")

        val conn = manager.openDevice(device) ?: error("Android could not open this USB device.")
        if (!conn.claimInterface(candidate, true)) {
            conn.close()
            error("Could not claim the USB interface. Another app or system service may be using it.")
        }
        var input: UsbEndpoint? = null
        var output: UsbEndpoint? = null
        for (i in 0 until candidate.endpointCount) {
            val ep = candidate.getEndpoint(i)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (ep.direction == UsbConstants.USB_DIR_IN) input = ep
                if (ep.direction == UsbConstants.USB_DIR_OUT) output = ep
            }
        }
        connection = conn
        claimedInterface = candidate
        bulkIn = input
        bulkOut = output
        return "Fastboot interface claimed (FF/42/03). USB bulk transport is ready; the next command response will confirm whether the target speaks Fastboot."
    }

    @Synchronized
    fun getVariable(name: String): String = exchange("getvar:$name")

    @Synchronized
    fun eraseUserdata(): String = exchange("erase:userdata")

    @Synchronized
    fun reboot(): String = exchange("reboot")

    @Synchronized
    fun rebootBootloader(): String = exchange("reboot-bootloader")

    private fun exchange(command: String): String {
        val conn = connection ?: error("Connect to the Fastboot USB interface first.")
        val out = bulkOut ?: error("Fastboot bulk OUT endpoint is unavailable.")
        val input = bulkIn ?: error("Fastboot bulk IN endpoint is unavailable.")
        require(command.toByteArray(Charset.forName("US-ASCII")).size <= 64) { "Fastboot command is too long." }

        val bytes = command.toByteArray(Charset.forName("US-ASCII"))
        val sent = conn.bulkTransfer(out, bytes, bytes.size, 3000)
        check(sent == bytes.size) { "Fastboot command write failed (sent $sent of ${bytes.size} bytes)." }

        val messages = StringBuilder()
        val buffer = ByteArray(4096)
        var terminalSeen = false
        var attempts = 0
        while (!terminalSeen && attempts++ < 12) {
            val count = conn.bulkTransfer(input, buffer, buffer.size, 2500)
            if (count < 0) {
                if (messages.isEmpty()) error("No Fastboot response. Confirm the target is in Fastboot mode and the selected USB interface is correct.")
                break
            }
            if (count < 4) {
                messages.append(String(buffer, 0, count, Charsets.US_ASCII))
                continue
            }
            val status = String(buffer, 0, 4, Charsets.US_ASCII)
            val payload = String(buffer, 4, count - 4, Charsets.UTF_8).trim('\u0000', '\r', '\n', ' ')
            if (payload.isNotEmpty()) {
                if (messages.isNotEmpty()) messages.append('\n')
                messages.append(payload)
            }
            when (status) {
                "OKAY" -> {
                    terminalSeen = true
                    if (messages.isEmpty()) messages.append("OK")
                }
                "FAIL" -> {
                    terminalSeen = true
                    error("Fastboot rejected '$command': ${if (messages.isEmpty()) payload else messages}")
                }
                "INFO" -> Unit
                "DATA" -> error("Fastboot requested a data transfer. This safe command set does not send image data.")
                else -> {
                    if (messages.isEmpty()) messages.append("Unrecognised Fastboot response: ").append(status)
                    terminalSeen = true
                }
            }
        }
        check(terminalSeen) { "Fastboot response did not complete." }
        return messages.toString()
    }

    override fun close() {
        val conn = connection ?: return
        try {
            claimedInterface?.let { conn.releaseInterface(it) }
        } finally {
            conn.close()
            connection = null
            claimedInterface = null
            bulkIn = null
            bulkOut = null
        }
    }
}
