package com.jowi.mobileservicetool

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.mtp.MtpDevice
import android.mtp.MtpObjectInfo
import android.os.ParcelFileDescriptor
import android.os.Build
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

            report.appendLine("Directory listing (bounded, read-only):")
            val seen = HashSet<Int>()
            val listed = intArrayOf(0)
            listDirectory(client, storageId, 0, 0, "", report, seen, listed)
            totalListed += listed[0]
            report.appendLine("Objects listed in this storage: ${listed[0]}")

        }
        report.appendLine()
        report.appendLine("Object metadata listed: $totalListed")
        report.appendLine("Safety: read-only; no files copied, changed or deleted.")
        if (storageIds.isEmpty()) {
            report.appendLine("The MTP session opened, but the target exposed no storage volumes.")
        }
        return report.toString()
    }



    data class TransferableObject(val storageId: Int, val info: MtpObjectInfo)

    fun firstStorageId(): Int = (mtp?.storageIds ?: intArrayOf()).firstOrNull()
        ?: error("The phone exposed no writable MTP storage volume.")

    /** Returns selectable file objects across all exposed MTP storage volumes. */
    fun listTransferableObjects(): List<TransferableObject> {
        check(usbManager.hasPermission(usbDevice)) { "Android USB permission has not been granted." }
        check(connection == null && mtp == null) { "This MTP client has already been opened." }
        val opened = usbManager.openDevice(usbDevice) ?: error("Android could not open the USB device.")
        connection = opened
        val client = MtpDevice(usbDevice)
        mtp = client
        check(client.open(opened)) { "The device did not accept an MTP session. Unlock it and select File transfer." }
        val result = ArrayList<TransferableObject>()
        val ids = client.storageIds ?: intArrayOf()
        ids.forEach { storageId ->
            val seen = HashSet<Int>()
            collectFiles(client, storageId, 0, 0, seen, result)
        }
        return result
    }

    private fun collectFiles(client: MtpDevice, storageId: Int, parent: Int, depth: Int,
                             seen: MutableSet<Int>, result: MutableList<TransferableObject>) {
        if (depth > MAX_DEPTH || result.size >= MAX_OBJECTS) return
        val handles = client.getObjectHandles(storageId, 0, parent) ?: return
        for (handle in handles) {
            if (result.size >= MAX_OBJECTS || !seen.add(handle)) break
            val info = client.getObjectInfo(handle) ?: continue
            if (info.format == MTP_FORMAT_ASSOCIATION) {
                collectFiles(client, storageId, handle, depth + 1, seen, result)
            } else {
                result.add(TransferableObject(storageId, info))
            }
        }
    }

    /** Export one object to a caller-selected document descriptor (Android API 24+). */
    fun exportObject(objectHandle: Int, destination: ParcelFileDescriptor): String {
        check(Build.VERSION.SDK_INT >= 24) { "Descriptor-based MTP export requires Android 7.0 or newer." }
        val client = mtp ?: error("Open the MTP session before transferring.")
        val info = client.getObjectInfo(objectHandle) ?: error("MTP object handle $objectHandle was not found.")
        check(info.format != MTP_FORMAT_ASSOCIATION) { "Select a file, not a directory." }
        check(client.importFile(objectHandle, destination)) { "MTP export failed for ${info.name}." }
        return "MTP DOWNLOAD COMPLETE\\n${info.name}\\n${info.compressedSizeLong} bytes copied from the phone."
    }

    /** Upload a local file as a new MTP object in a selected target directory (Android API 24+). */
    fun uploadObject(storageId: Int, parentHandle: Int, displayName: String, format: Int, sizeBytes: Long, source: ParcelFileDescriptor): String {
        check(Build.VERSION.SDK_INT >= 24) { "MTP upload requires Android 7.0 or newer." }
        require(displayName.isNotBlank() && !displayName.contains("/") && !displayName.contains("\\")) { "A valid single file name is required." }
        require(sizeBytes >= 0L) { "File size is unavailable or invalid." }
        val client = mtp ?: error("Open the MTP session before transferring.")
        val metadata = MtpObjectInfo.Builder().setStorageId(storageId).setParent(parentHandle).setName(displayName).setFormat(format).setCompressedSize(sizeBytes).build()
        val created = client.sendObjectInfo(metadata) ?: error("The target rejected the new MTP object metadata.")
        check(client.sendObject(created.objectHandle, sizeBytes, source)) { "MTP upload data transfer failed. Inspect the target for an incomplete file before retrying." }
        return "MTP UPLOAD COMPLETE\\n$displayName\\n$sizeBytes bytes sent to storage ID $storageId."
    }

    private fun listDirectory(
        client: MtpDevice,
        storageId: Int,
        parentHandle: Int,
        depth: Int,
        path: String,
        report: StringBuilder,
        seen: MutableSet<Int>,
        listed: IntArray
    ) {
        if (depth > MAX_DEPTH || listed[0] >= MAX_OBJECTS) return
        val handles = client.getObjectHandles(storageId, 0, parentHandle) ?: return
        for (handle in handles) {
            if (listed[0] >= MAX_OBJECTS || !seen.add(handle)) break
            val info = client.getObjectInfo(handle)
            listed[0]++
            val name = info?.name ?: "(metadata unavailable)"
            val folder = info?.format == MTP_FORMAT_ASSOCIATION
            val size = info?.compressedSizeLong ?: 0L
            val displayPath = if (path.isEmpty()) name else "$path/$name"
            report.appendLine("  ".repeat(depth) + "• $displayPath • ${if (folder) "Folder" else "File"} • ${formatBytes(size)}")
            if (folder && depth < MAX_DEPTH) {
                listDirectory(client, storageId, handle, depth + 1, displayPath, report, seen, listed)
            }
        }
        if (listed[0] >= MAX_OBJECTS) report.appendLine("  Listing stopped at the safety cap of $MAX_OBJECTS objects.")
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
        private const val MAX_OBJECTS = 500
        private const val MAX_DEPTH = 4
        private const val MTP_FORMAT_ASSOCIATION = 0x3001
    }
}
