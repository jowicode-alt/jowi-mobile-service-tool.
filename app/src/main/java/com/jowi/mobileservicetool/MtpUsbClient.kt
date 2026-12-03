package com.jowi.mobileservicetool

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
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
    private var connection: UsbDeviceConnection? = null

    fun inspect(): String {
        check(usbManager.hasPermission(usbDevice)) {
            "Android USB permission has not been granted."
        }
        check(connection == null && mtp == null) {
            "This MTP client has already been opened."
        }

        val openedConnection = usbManager.openDevice(usbDevice)
            ?: error("Android could not open the USB device. Reconnect it and grant USB access.")
        connection = openedConnection
        val client = MtpDevice(usbDevice)
        mtp = client

        check(client.open(openedConnection)) {
            "The device did not accept an MTP/PTP session. Unlock the target and select File transfer (MTP) or PTP."
        }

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
        if (storageIds.isEmpty()) {
            report.appendLine("The MTP session opened, but the target exposed no storage volumes.")
        }
        return report.toString()
    }

    override fun close() {
        try {
            mtp?.close()
        } finally {
            mtp = null
            connection?.close()
            connection = null
        }
    }
}
