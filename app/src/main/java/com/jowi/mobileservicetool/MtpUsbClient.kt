package com.jowi.mobileservicetool

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.mtp.MtpDevice
import android.mtp.MtpObjectInfo
import java.util.Locale

/**
 * Native MTP/PTP inventory and object browser metadata.
 * This client does not alter or delete objects and does not perform device reset.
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
        var totalListed = 0

        storageIds.forEachIndexed { index, storageId ->
            val info = client.getStorageInfo(storageId)
            report.appendLine()
            report.appendLine("Storage ${index + 1} (ID $storageId)")
            if (info != null) {
                report.appendLine("Description: ${info.description}")
                report.appendLine("Volume: ${info.volumeIdentifier}")
                report.appendLine("Capacity: ${info.maxCapacity} bytes")
                report.appendLine("Free: ${info.freeSpace} bytes")
            }

            val handles = client.getObjectHandles(storageId, 0, 0) ?: intArrayOf()
            report.appendLine("Root objects: ${handles.size}")
            if (handles.isNotEmpty()) {
                report.appendLine("Root object listing (name • type • size):")
                handles.take(MAX_ROOT_OBJECTS).forEach { handle ->
                    val objectInfo = client.getObjectInfo(handle)
                    val name = objectInfo?.name ?: runCatching { client.getObjectName(handle) }.getOrNull() ?: "(name unavailable)"
                    val kind = if (objectInfo?.format == MtpObjectInfo.FORMAT_ASSOCIATION) "Folder" else "File"
                    val size = objectInfo?.compressedSizeLong ?: 0L
                    report.appendLine(" • $name • $kind • ${formatBytes(size)}")
                    totalListed++
                }
                if (handles.size > MAX_ROOT_OBJECTS) {
                    report.appendLine(" • ... ${handles.size - MAX_ROOT_OBJECTS} more root objects (listing capped)")
                }
            }
        }
        report.appendLine()
        report.appendLine("Object metadata listed: $totalListed")
        report.appendLine("Safety: read-only; no files copied, changed or deleted.")
        if (storageIds.isEmpty()) {
            report.appendLine("The MTP session opened, but the target exposed no storage volumes.")
        }
        return report.toString()
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KiB", "MiB", "GiB", "TiB")
        var value = bytes.toDouble()
        var unit = -1
        do {
            value /= 1024.0
            unit++
        } while (value >= 1024.0 && unit < units.lastIndex)
        return String.format(Locale.US, "%.1f %s", value, units[unit])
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

    companion object {
        private const val MAX_ROOT_OBJECTS = 120
    }
}
