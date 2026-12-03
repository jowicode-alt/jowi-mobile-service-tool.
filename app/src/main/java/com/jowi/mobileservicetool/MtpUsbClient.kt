package com.jowi.mobileservicetool

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.mtp.MtpDevice

/**
 * Read-only MTP/PTP inventory over Android's native MTP stack.
 * Does not delete, import, export, or modify files.
 */
class MtpUsbClient(
    private val usbManager: UsbManager,
    private val usbDevice: UsbDevice
) : AutoCloseable {
    private var mtp: MtpDevice? = null

    fun inspect(): String {
        check(usbManager.hasPermission(usbDevice)) { "Android USB permission has not been granted." }
        val connection = usbManager.openDevice(usbDevice)
            ?: error("Android could not open the USB device. Reconnect it and grant USB access.")
        val client = MtpDevice(usbDevice)
        try {
            check(client.open(connection)) {
                "The device did not accept an MTP/PTP session. Unlock the target and select File transfer (MTP) or PTP."
            }
            mtp = client
            val storageIds = client.storageIds ?: intArrayOf()
            val report = StringBuilder()
            report.appendLine("MTP/PTP SESSION OPEN")
            report.appendLine("Device: ${usbDevice.manufacturerName ?: "Unknown"} ${usbDevice.productName ?: ""}".trim())
            report.appendLine("Storage volumes: ${storageIds.size}")
            storageIds.forEachIndexed { index, storageId ->
                val info = client.getStorageInfo(storageId)
                report.appendLine()
                report.appendLine("Storage ${index + 1} (ID $storageId)")
                if (info != null) {
                    report.appendLine("Description: ${info.getStorageDescription()}")
                    report.appendLine("Volume: ${info.getVolumeIdentifier()}")
                    report.appendLine("Capacity: ${info.getMaxCapacity()} bytes")
                    report.appendLine("Free: ${info.getFreeSpace()} bytes")
                }
                val handles = client.getObjectHandles(storageId, 0, 0)
                report.appendLine("Root objects: ${handles?.size ?: 0}")
            }
            if (storageIds.isEmpty()) report.appendLine("The MTP session opened, but the target exposed no storage volumes.")
            return report.toString()
        } catch (e: Exception) {
            client.close()
            connection.close()
            throw e
        }
    }

    override fun close() {
        mtp?.close()
        mtp = null
    }
}
