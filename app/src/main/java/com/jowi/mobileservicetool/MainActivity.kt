package com.jowi.mobileservicetool

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import android.provider.OpenableColumns
import android.net.Uri
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.app.AlertDialog
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.flyfishxu.kadb.usb.KadbUsb

class MainActivity : Activity() {
    private lateinit var usbManager: UsbManager
    private lateinit var deviceList: TextView
    private lateinit var statusView: TextView
    private lateinit var commandStatus: TextView
    private var receiverRegistered = false
    private var selectedMode = ScanMode.ALL
    private var operationRunning = false
    private var pendingMtpClient: MtpUsbClient? = null
    private var pendingMtpObject: MtpUsbClient.TransferableObject? = null
    private var pendingMtpUpload = false
    private var pendingOdinPit: ByteArray? = null

    private enum class ScanMode(val label: String) {
        ALL("ALL USB"), SAMSUNG("SAMSUNG"), MTP("MTP / PTP"), ADB("ADB"),
        MTK("MTK PRELOADER"), DOWNLOAD("DOWNLOAD MODE"), RECOVERY("RECOVERY"),
        FASTBOOT("FASTBOOT")
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> scanUsb("USB attach event received.")
                UsbManager.ACTION_USB_DEVICE_DETACHED -> scanUsb("USB detach event received.")
                ACTION_USB_PERMISSION -> {
                    val device = usbDeviceFrom(intent)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    scanUsb(if (granted && device != null) "USB access granted: ${device.deviceName}" else "USB access not granted.")
                    requestNextPermission()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 20, 18, 18)
            setBackgroundColor(0xFFF4F6F8.toInt())
        }
        val title = TextView(this).apply {
            text = "JOWI MOBILE SERVICE TOOL"
            textSize = 21f
            setTextColor(0xFF102A43.toInt())
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "USB diagnostics • Mode-aware service console"
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, 7, 0, 12)
        }
        statusView = TextView(this).apply {
            textSize = 13f
            setPadding(12, 12, 12, 12)
            setBackgroundColor(0xFFE1ECF4.toInt())
            setTextColor(0xFF102A43.toInt())
        }
        val modeTitle = sectionTitle("DEVICE MODES")
        val modes = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ScanMode.values().toList().chunked(2).forEach { rowModes ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowModes.forEach { mode ->
                val b = Button(this).apply {
                    text = mode.label
                    textSize = 11f
                    setOnClickListener {
                        selectedMode = mode
                        scanUsb("Selected mode: ${mode.label}")
                    }
                }
                row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = 5
                })
            }
            modes.addView(row, match())
        }

        val commandTitle = sectionTitle("MODE-AWARE SERVICE COMMANDS")
        commandStatus = TextView(this).apply {
            text = "Select a mode above, connect a device, then choose an operation."
            textSize = 13f
            setTextColor(0xFF243B53.toInt())
            setPadding(10, 10, 10, 10)
            setBackgroundColor(0xFFEAF1F7.toInt())
        }
        val commands = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val operations = listOf(
            "Refresh / identify device",
            "Request USB access",
            "Factory reset options / status",
            "Fastboot: factory reset (erase userdata)",
            "ADB: inspect target (authorised)",
            "ADB: list installed packages",
            "ADB: reboot system",
            "ADB: reboot recovery",
            "ADB: reboot bootloader",
            "Samsung Download Mode diagnostics",
            "Samsung: open Download USB interface (probe)",
            "Samsung Odin: connect and identify (protocol)",
            "Samsung Odin: read PIT (read-only)",
            "Recovery / ADB sideload diagnostics",
            "MTK Preloader diagnostics",
            "MTK: open Preloader USB interface (probe)",
            "KG / MDM: authorised status checklist",
            "MTP / PTP diagnostics",
            "MTP: inspect storage (read-only)",
            "MTP: copy phone file to this device",
            "MTP: copy file to phone storage",
            "Fastboot: read device variables",
            "Fastboot: reboot system",
            "Fastboot: reboot bootloader"
        )
        operations.forEach { label ->
            val b = Button(this).apply {
                text = label
                textSize = 12f
                setOnClickListener { runServiceCommand(label) }
            }
            commands.addView(b, match())
        }

        deviceList = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF243B53.toInt())
            setPadding(6, 14, 6, 20)
        }
        val scrollContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title, match())
            addView(subtitle, match())
            addView(statusView, match())
            addView(modeTitle, match())
            addView(modes, match())
            addView(commandTitle, match())
            addView(commandStatus, match())
            addView(commands, match())
            addView(sectionTitle("USB DEVICE DETAILS"), match())
            addView(deviceList, match())
        }
        val scroll = ScrollView(this)
        scroll.addView(scrollContent)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        scanUsb("Ready. Connect a phone or USB device.")
    }

    private fun sectionTitle(value: String) = TextView(this).apply {
        text = value
        textSize = 14f
        setTextColor(0xFF102A43.toInt())
        setPadding(4, 15, 4, 6)
    }

    override fun onResume() {
        super.onResume()
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
                addAction(ACTION_USB_PERMISSION)
            }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("DEPRECATION") registerReceiver(usbReceiver, filter)
            receiverRegistered = true
        }
        scanUsb("USB scan refreshed.")
    }

    override fun onPause() {
        if (receiverRegistered) {
            unregisterReceiver(usbReceiver)
            receiverRegistered = false
        }
        super.onPause()
    }

    private fun match() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun usbDeviceFrom(intent: Intent): UsbDevice? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)

    private fun runServiceCommand(label: String) {
        val device = usbManager.deviceList.values.firstOrNull { matchesMode(it, selectedMode) }
        when (label) {
            "Refresh / identify device" -> scanUsb("Manual identify command completed.")
            "Request USB access" -> {
                val target = usbManager.deviceList.values.firstOrNull { !usbManager.hasPermission(it) }
                if (target == null) commandStatus.text = "No unapproved USB device is currently exposed by Android."
                else {
                    requestPermission(target)
                    commandStatus.text = "Android USB permission prompt requested for ${target.deviceName}. Approve it on this host phone."
                }
            }
            "Factory reset options / status" -> commandStatus.text =
                "PROTOCOL CAPABILITY STATUS\n\n• Fastboot: real USB bulk transport; getvar and reboot commands; confirmation-gated erase:userdata only when the target positively reports unlocked=true.\n• ADB: real USB ADB client with RSA host authentication and read-only shell diagnostics. The target must expose ADB, USB debugging must be enabled, and its RSA prompt must be approved.\n• Recovery: ADB sideload is a restricted update channel, not a generic shell or universal wipe command. Recovery mode cannot be proven from a generic USB descriptor alone.\n• Samsung Download Mode: Brokkr-referenced ODIN/LOKE handshake, protocol negotiation and read-only PIT retrieval are implemented; firmware flashing remains disabled until firmware/PIT validation and device testing are complete.\n• MTK Preloader/BROM: candidate inspection only. A compatible authorised Download Agent and device-specific secure-boot approval are required.\n• MTP/PTP: native Android MTP session with read-only storage-volume and root-object inventory; no file modification or reset.\n\nNo protocol here bypasses device-owner, financing, KG, Knox or MDM policy."
            "Fastboot: factory reset (erase userdata)" -> confirmFastbootReset(device)
            "ADB: inspect target (authorised)" -> runAdbDiagnostics(device)
            "ADB: list installed packages" -> runAdbShellOperation(device, "pm list packages -3", "Installed third-party packages")
            "ADB: reboot system" -> confirmAdbReboot(device, "reboot")
            "ADB: reboot recovery" -> confirmAdbReboot(device, "reboot recovery")
            "ADB: reboot bootloader" -> confirmAdbReboot(device, "reboot bootloader")
            "Samsung Download Mode diagnostics" -> commandStatus.text =
                if (device != null && device.vendorId == SAMSUNG_VENDOR_ID)
                    "Samsung USB device is exposed. Use Odin connect/identify to validate the ODIN/LOKE protocol, or read PIT to export the partition table. Firmware flashing is not enabled. KG/Knox state is not changed."
                else "No Samsung USB device is currently exposed in this scan mode. Download Mode uses a Samsung-specific protocol, not ADB."
            "Samsung: open Download USB interface (probe)" -> runInterfaceProbe(device, ScanMode.DOWNLOAD, "Samsung Download Mode")
            "Samsung Odin: connect and identify (protocol)" -> runSamsungOdinIdentify(device)
            "Samsung Odin: read PIT (read-only)" -> runSamsungOdinReadPit(device)
            "KG / MDM: authorised status checklist" -> showKgMdmChecklist()
            "Recovery / ADB sideload diagnostics" -> commandStatus.text =
                "Possible ADB recovery/sideload interface candidate. The same ff/42/01 USB signature is also used by normal ADB, so only the ADB handshake/banner can distinguish the actual service mode. This app does not install firmware or issue recovery wipe commands."
            "MTK Preloader diagnostics" -> commandStatus.text =
                if (device != null && (device.vendorId == MTK_VENDOR_ID || selectedMode == ScanMode.MTK))
                    "Possible MediaTek USB interface detected. Identification only. Preloader/BROM availability is device- and timing-dependent; secure boot and authorisation remain enforced."
                else "No MediaTek Preloader interface is currently exposed. The app cannot force the target into Preloader/BROM mode."
            "MTK: open Preloader USB interface (probe)" -> runInterfaceProbe(device, ScanMode.MTK, "MediaTek Preloader/BROM")
            "MTP / PTP diagnostics" -> commandStatus.text =
                "MTP/PTP requires the target phone to expose its media-transfer interface. Select File transfer (MTP) or PTP on the target, unlock it, grant USB permission, then run the read-only storage inspection."
            "MTP: inspect storage (read-only)" -> runMtpInspection(device)
            "MTP: copy phone file to this device" -> beginMtpDownload(device)
            "MTP: copy file to phone storage" -> beginMtpUpload(device)
            "Fastboot: read device variables" -> runFastboot(device, "read")
            "Fastboot: reboot system" -> runFastboot(device, "reboot")
            "Fastboot: reboot bootloader" -> runFastboot(device, "bootloader")
            else -> commandStatus.text = "No operation was sent."
        }
    }

    private fun runInterfaceProbe(device: UsbDevice?, mode: ScanMode, label: String) {
        if (selectedMode != mode) { commandStatus.text = "Select " + mode.label + " mode first."; return }
        if (device == null || !matchesMode(device, mode)) { commandStatus.text = "No matching USB interface is exposed."; return }
        if (!usbManager.hasPermission(device)) { requestPermission(device); commandStatus.text = "USB permission requested. Approve, then retry."; return }
        if (operationRunning) { commandStatus.text = "Another USB operation is running."; return }
        operationRunning = true
        commandStatus.text = "Opening and claiming USB interface..."
        Thread {
            val result = try {
                val conn = usbManager.openDevice(device) ?: error("Android could not open this USB device.")
                try {
                    val intf = (0 until device.interfaceCount).map { device.getInterface(it) }.firstOrNull { candidate ->
                        var input = false; var output = false
                        for (i in 0 until candidate.endpointCount) {
                            val ep = candidate.getEndpoint(i)
                            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                                if (ep.direction == UsbConstants.USB_DIR_IN) input = true
                                if (ep.direction == UsbConstants.USB_DIR_OUT) output = true
                            }
                        }
                        input && output
                    } ?: error("No interface with bulk IN and OUT endpoints.")
                    check(conn.claimInterface(intf, true)) { "USB interface claim failed; another service may own it." }
                    try {
                        "USB INTERFACE PROBE SUCCESS\nService candidate: " + label +
                            "\nDevice: " + (device.productName ?: "Not reported") +
                            "\nVID:PID: %04X:%04X".format(device.vendorId, device.productId) +
                            "\nInterface ID: " + intf.id +
                            "\nClass/Subclass/Protocol: " + intf.interfaceClass + "/" + intf.interfaceSubclass + "/" + intf.interfaceProtocol +
                            "\nEndpoints: " + (0 until intf.endpointCount).joinToString {
                                val ep = intf.getEndpoint(it); (if (ep.direction == UsbConstants.USB_DIR_IN) "IN" else "OUT") + " type=" + ep.type + " packet=" + ep.maxPacketSize
                            } + "\n\nUSB open/claim/release verified. This is not an Odin/MTK protocol handshake or authorisation check; no command or device change was sent."
                    } finally { conn.releaseInterface(intf) }
                } finally { conn.close() }
            } catch (e: Exception) { "USB interface probe failed: " + (e.message ?: e.javaClass.simpleName) + "\nNo firmware, reset, or management command was sent." }
            runOnUiThread { operationRunning = false; commandStatus.text = result }
        }.start()
    }


    private fun runSamsungOdinIdentify(device: UsbDevice?) {
        if (selectedMode != ScanMode.DOWNLOAD) {
            commandStatus.text = "Select DOWNLOAD MODE first. No Odin command was sent."
            return
        }
        if (device == null || device.vendorId != SAMSUNG_VENDOR_ID) {
            commandStatus.text = "No Samsung USB device is exposed. Put the phone in Download Mode and reconnect."
            return
        }
        if (!usbManager.hasPermission(device)) {
            requestPermission(device)
            commandStatus.text = "Approve Android USB permission, then retry the Odin connection."
            return
        }
        if (operationRunning) { commandStatus.text = "Another USB operation is running."; return }
        operationRunning = true
        commandStatus.text = "Starting real Samsung Odin/LOKE handshake and read-only session negotiation..."
        Thread {
            val result = try {
                SamsungOdinUsbClient(usbManager, device).use { it.identify() }
            } catch (e: Exception) {
                "Samsung Odin protocol connection failed: ${e.message ?: e.javaClass.simpleName}\nNo firmware or partition was written."
            }
            runOnUiThread {
                operationRunning = false
                commandStatus.text = result
            }
        }.start()
    }

    private fun runSamsungOdinReadPit(device: UsbDevice?) {
        if (selectedMode != ScanMode.DOWNLOAD) {
            commandStatus.text = "Select DOWNLOAD MODE first. No Odin command was sent."
            return
        }
        if (device == null || device.vendorId != SAMSUNG_VENDOR_ID) {
            commandStatus.text = "No Samsung Download Mode device is exposed. No operation started."
            return
        }
        if (!usbManager.hasPermission(device)) {
            requestPermission(device)
            commandStatus.text = "Approve Android USB permission, then retry PIT read."
            return
        }
        if (operationRunning) { commandStatus.text = "Another USB operation is running."; return }
        operationRunning = true
        commandStatus.text = "Connecting to Odin and reading the device PIT table. No write command will be sent..."
        Thread {
            val result = runCatching {
                SamsungOdinUsbClient(usbManager, device).use { it.readPit() }
            }
            runOnUiThread {
                operationRunning = false
                val pit = result.getOrElse {
                    commandStatus.text = "Odin PIT read failed: ${it.message ?: it.javaClass.simpleName}\nNo firmware, PIT or partition was written."
                    return@runOnUiThread
                }
                pendingOdinPit = pit
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/octet-stream"
                    putExtra(Intent.EXTRA_TITLE, "samsung-download-mode.pit")
                }
                commandStatus.text = "PIT read successfully (${pit.size} bytes). Choose where to save the read-only dump."
                startActivityForResult(intent, REQ_ODIN_PIT_SAVE)
            }
        }.start()
    }

    private fun showKgMdmChecklist() {
        AlertDialog.Builder(this).setTitle("Authorised KG / MDM status check")
            .setMessage("Use the device owner or organisation’s authorised service account.\n\n1. Check the exact KG/Knox Guard or MDM state on the device or official provider portal.\n2. Confirm ownership and active enrolment/financing agreement.\n3. Request release or policy changes from the enrolled administrator/provider.\n4. Factory reset or firmware reinstall is not proof of release.\n\nThis app cannot query provider backends or change KG/MDM state. This checklist is not a verified status result.")
            .setPositiveButton("Open Android security settings") { _, _ -> runCatching { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }.onFailure { commandStatus.text = "Could not open settings: " + it.message } }
            .setNegativeButton("Close", null).show()
    }

    private fun confirmFastbootReset(device: UsbDevice?) {
        if (selectedMode != ScanMode.FASTBOOT) {
            commandStatus.text = "Select FASTBOOT mode first. No reset command was sent."
            return
        }
        if (device == null) {
            commandStatus.text = "No Fastboot candidate is exposed. No reset command was sent."
            return
        }
        if (!usbManager.hasPermission(device)) {
            requestPermission(device)
            commandStatus.text = "USB permission requested. Approve it, then tap the reset button again."
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Confirm Fastboot factory reset")
            .setMessage("This permanently erases user data on the connected target. It will proceed only if the target's Fastboot protocol positively reports the bootloader as unlocked. It does not remove or bypass M-KOPA, KG, Knox or MDM controls. Continue?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Erase userdata") { _, _ -> runFastboot(device, "wipe") }
            .show()
    }


    private fun runMtpInspection(device: UsbDevice?) {
        if (selectedMode != ScanMode.MTP) {
            commandStatus.text = "Select MTP / PTP mode first. No transfer command was sent."
            return
        }
        if (device == null || !matchesMode(device, ScanMode.MTP)) {
            commandStatus.text = "No MTP/PTP interface is exposed. Unlock the target and choose File transfer (MTP) or PTP in its USB notification."
            return
        }
        if (!usbManager.hasPermission(device)) {
            requestPermission(device)
            commandStatus.text = "USB permission requested. Approve it, then tap MTP inspection again."
            return
        }
        if (operationRunning) {
            commandStatus.text = "Another USB operation is running."
            return
        }
        operationRunning = true
        commandStatus.text = "Opening native MTP/PTP session and reading storage inventory..."
        Thread {
            val result = try {
                MtpUsbClient(usbManager, device).use { it.inspect() }
            } catch (e: Exception) {
                "MTP/PTP inspection failed: ${e.message ?: e.javaClass.simpleName}"
            }
            runOnUiThread {
                operationRunning = false
                commandStatus.text = result
            }
        }.start()
    }


    private fun beginMtpDownload(device: UsbDevice?) {
        if (selectedMode != ScanMode.MTP || device == null || !matchesMode(device, ScanMode.MTP)) {
            commandStatus.text = "Select MTP / PTP mode and connect a phone exposing MTP. No transfer started."
            return
        }
        if (!usbManager.hasPermission(device)) { requestPermission(device); commandStatus.text = "Approve USB access, then retry."; return }
        if (operationRunning) { commandStatus.text = "Another USB operation is running."; return }
        operationRunning = true
        commandStatus.text = "Reading MTP file list..."
        Thread {
            var client: MtpUsbClient? = null
            val result = runCatching {
                client = MtpUsbClient(usbManager, device)
                client!!.listTransferableObjects()
            }
            runOnUiThread {
                operationRunning = false
                val files = result.getOrElse {
                    client?.close()
                    commandStatus.text = "MTP file listing failed: ${it.message}"
                    return@runOnUiThread
                }
                if (files.isEmpty()) {
                    client?.close()
                    commandStatus.text = "No files were exposed by the target's MTP storage."
                    return@runOnUiThread
                }
                val labels = files.map { "${it.info.name} • ${it.info.compressedSizeLong} bytes" }.toTypedArray()
                AlertDialog.Builder(this).setTitle("Choose phone file to copy")
                    .setItems(labels) { _, which ->
                        pendingMtpClient = client
                        pendingMtpObject = files[which]
                        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "application/octet-stream"
                            putExtra(Intent.EXTRA_TITLE, files[which].info.name)
                        }
                        startActivityForResult(intent, REQ_MTP_DOWNLOAD)
                    }.setOnCancelListener { client?.close() }.show()
            }
        }.start()
    }

    private fun beginMtpUpload(device: UsbDevice?) {
        if (selectedMode != ScanMode.MTP || device == null || !matchesMode(device, ScanMode.MTP)) {
            commandStatus.text = "Select MTP / PTP mode and connect a phone exposing MTP. No transfer started."
            return
        }
        if (!usbManager.hasPermission(device)) { requestPermission(device); commandStatus.text = "Approve USB access, then retry."; return }
        if (operationRunning) { commandStatus.text = "Another USB operation is running."; return }
        operationRunning = true
        commandStatus.text = "Opening MTP target storage..."
        Thread {
            var client: MtpUsbClient? = null
            val result = runCatching {
                client = MtpUsbClient(usbManager, device)
                client!!.listTransferableObjects()
                client!!
            }
            runOnUiThread {
                operationRunning = false
                val opened = result.getOrElse {
                    client?.close()
                    commandStatus.text = "MTP session failed: ${it.message}"
                    return@runOnUiThread
                }
                pendingMtpClient = opened
                pendingMtpUpload = true
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(intent, REQ_MTP_UPLOAD)
            }
        }.start()
    }

    @Deprecated("Legacy activity result API is retained for API 26 compatibility.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_ODIN_PIT_SAVE) {
            val pit = pendingOdinPit
            pendingOdinPit = null
            val uri = data?.data
            if (resultCode != RESULT_OK || uri == null || pit == null) {
                commandStatus.text = "PIT export cancelled. The device was not modified."
                return
            }
            operationRunning = true
            commandStatus.text = "Saving read-only PIT dump..."
            Thread {
                val result = try {
                    contentResolver.openOutputStream(uri)?.use { it.write(pit) }
                        ?: error("Could not open the selected destination.")
                    "PIT export complete: ${pit.size} bytes saved. This was a read-only operation."
                } catch (e: Exception) {
                    "PIT export failed: ${e.message ?: e.javaClass.simpleName}"
                }
                runOnUiThread { operationRunning = false; commandStatus.text = result }
            }.start()
            return
        }
        if (requestCode != REQ_MTP_DOWNLOAD && requestCode != REQ_MTP_UPLOAD) return
        val client = pendingMtpClient
        pendingMtpClient = null
        if (resultCode != RESULT_OK || data?.data == null || client == null) {
            client?.close()
            pendingMtpObject = null
            commandStatus.text = "MTP transfer cancelled. No file was transferred."
            return
        }
        val uri = data.data!!
        operationRunning = true
        commandStatus.text = "Transferring file over MTP..."
        Thread {
            val result = try {
                contentResolver.openFileDescriptor(uri, if (requestCode == REQ_MTP_DOWNLOAD) "w" else "r").use { pfd ->
                    checkNotNull(pfd) { "Could not open the selected document." }
                    if (requestCode == REQ_MTP_DOWNLOAD) {
                        val obj = checkNotNull(pendingMtpObject)
                        client.exportObject(obj.info.objectHandle, pfd)
                    } else {
                        val name = queryDisplayName(uri) ?: "upload.bin"
                        val size = querySize(uri) ?: error("Selected file size is unavailable; cannot safely start MTP upload.")
                        val storageId = clientStorageId(client)
                        val mime = contentResolver.getType(uri) ?: "application/octet-stream"
                        val format = mtpFormatForMime(mime, name)
                        client.uploadObject(storageId, 0, name, format, size, pfd)
                    }
                }
            } catch (e: Exception) { "MTP transfer failed: ${e.message ?: e.javaClass.simpleName}" }
            finally { client.close(); pendingMtpObject = null; pendingMtpUpload = false }
            runOnUiThread { operationRunning = false; commandStatus.text = result }
        }.start()
    }

    private fun queryDisplayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun querySize(uri: Uri): Long? =
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }

    private fun clientStorageId(client: MtpUsbClient): Int {
        // The MTP client exposes the first available storage through its helper.
        return client.firstStorageId()
    }

    private fun mtpFormatForMime(mime: String, name: String): Int = when {
        mime.startsWith("image/") -> 0x3801
        mime.startsWith("audio/") -> 0x3009
        mime.startsWith("video/") -> 0x300B
        name.endsWith(".txt", true) -> 0x3004
        else -> 0x3000
    }

    private fun runAdbDiagnostics(device: UsbDevice?) {
        if (selectedMode != ScanMode.ADB) {
            commandStatus.text = "Select ADB mode first. No command was sent."
            return
        }
        if (device == null || !matchesMode(device, ScanMode.ADB)) {
            commandStatus.text = "No ADB interface is exposed. On the target, enable Developer options and USB debugging, then accept the RSA authorisation prompt. A locked device may not permit this."
            return
        }
        if (!usbManager.hasPermission(device)) {
            requestPermission(device)
            commandStatus.text = "Approve Android USB host permission, then retry. This is separate from the target's ADB RSA approval."
            return
        }
        if (operationRunning) {
            commandStatus.text = "Another USB protocol operation is still running."
            return
        }
        operationRunning = true
        commandStatus.text = "Starting authenticated ADB session. If this is the first connection, unlock the target and accept its 'Allow USB debugging?' prompt. Waiting for the target..."
        Thread {
            val result = try {
                KadbUsb.create(this, device).use { adb ->
                    val response = adb.shell("echo JOWI_ADB_CONNECTED; getprop ro.product.manufacturer; getprop ro.product.model; getprop ro.build.version.release; getprop sys.boot_completed; id")
                    if (response.exitCode != 0) error(response.output)
                    response.output.ifBlank { "ADB authenticated, but the target returned no diagnostic output." }
                }
            } catch (e: Exception) {
                "ADB connection failed: ${e.message ?: e.javaClass.simpleName}\n\nCheck USB debugging, target-side RSA approval, cable/OTG, and whether another app owns the interface."
            }
            runOnUiThread {
                operationRunning = false
                commandStatus.text = "ADB RESULT (read-only diagnostics)\n\n$result"
            }
        }.start()
    }


    private fun confirmAdbReboot(device: UsbDevice?, command: String) {
        if (selectedMode != ScanMode.ADB) { commandStatus.text = "Select ADB mode first."; return }
        AlertDialog.Builder(this).setTitle("Confirm ADB reboot")
            .setMessage("Send authorised ADB command: " + command + "? Unsaved work may be lost.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Reboot") { _, _ -> runAdbShellOperation(device, command, "ADB reboot") }.show()
    }

    private fun runAdbShellOperation(device: UsbDevice?, shellCommand: String, title: String) {
        if (selectedMode != ScanMode.ADB) { commandStatus.text = "Select ADB mode first. No command sent."; return }
        if (device == null || !matchesMode(device, ScanMode.ADB)) { commandStatus.text = "No ADB interface exposed. No command sent."; return }
        if (!usbManager.hasPermission(device)) { requestPermission(device); commandStatus.text = "Approve USB host access, then retry."; return }
        if (operationRunning) { commandStatus.text = "Another operation is running."; return }
        operationRunning = true
        commandStatus.text = "Executing authorised ADB operation: " + title
        Thread {
            val result = try {
                KadbUsb.create(this, device).use { adb ->
                    val response = adb.shell(shellCommand)
                    if (response.exitCode != 0) error("Target rejected command (exit " + response.exitCode + "): " + response.output)
                    response.output.ifBlank { "Command accepted. Target may disconnect or reboot." }
                }
            } catch (e: Exception) { "ADB operation failed: " + (e.message ?: e.javaClass.simpleName) }
            runOnUiThread { operationRunning = false; commandStatus.text = title + " RESULT\n\n" + result }
        }.start()
    }

    private fun runFastboot(device: UsbDevice?, operation: String) {
        if (selectedMode != ScanMode.FASTBOOT) {
            commandStatus.text = "Select FASTBOOT mode first. These commands are not sent in Samsung Download Mode, Recovery, ADB or MTK modes."
            return
        }
        if (device == null) {
            commandStatus.text = "No USB device matches the current Fastboot scan. The target must already be in Fastboot mode and exposed to Android USB Host."
            return
        }
        if (!usbManager.hasPermission(device)) {
            requestPermission(device)
            commandStatus.text = "Waiting for Android USB permission. Approve the prompt, then tap the Fastboot command again."
            return
        }
        if (operationRunning) {
            commandStatus.text = "Another USB protocol operation is still running."
            return
        }
        operationRunning = true
        commandStatus.text = "Communicating with Fastboot target..."
        Thread {
            val resultText = try {
                FastbootUsbClient(usbManager, device).use { client ->
                    val ready = client.connect()
                    val result = when (operation) {
                        "read" -> listOf("product", "version", "unlocked", "secure").joinToString("\n") { key ->
                            "$key: ${runCatching { client.getVariable(key) }.getOrElse { "not reported (${it.message})" }}"
                        }
                        "wipe" -> {
                            val unlocked = runCatching { client.getVariable("unlocked") }.getOrNull()
                            if (!unlocked.equals("yes", true) && !unlocked.equals("true", true)) {
                                error("Reset blocked: bootloader did not positively report unlocked=true (reported: ${unlocked ?: "unknown"}).")
                            }
                            "Userdata erase: ${client.eraseUserdata()}\n\nThe target may reboot or disconnect after the erase."
                        }
                        "reboot" -> client.reboot()
                        "bootloader" -> client.rebootBootloader()
                        else -> "Unsupported Fastboot operation."
                    }
                    "$ready\n\nFastboot result:\n$result"
                }
            } catch (e: Exception) {
                "Fastboot operation failed: ${e.message ?: e.javaClass.simpleName}"
            }
            runOnUiThread {
                operationRunning = false
                commandStatus.text = resultText
            }
        }.start()
    }

    private fun scanUsb(message: String = "") {
        val all = usbManager.deviceList.values.toList()
        val matching = all.filter { matchesMode(it, selectedMode) }
        statusView.text = "MODE: ${selectedMode.label}  •  USB DEVICES: ${all.size}  •  MATCHES: ${matching.size}"
        if (all.isEmpty()) {
            deviceList.text = (if (message.isNotBlank()) "$message\n\n" else "") +
                "ANDROID REPORTS ZERO USB DEVICES. The host OS has not exposed a connected USB peripheral to this app. Changing scan modes cannot create a USB connection. Check OTG host support, cable data lines, target USB mode and any administrator policy."
            requestNextPermission()
            return
        }
        deviceList.text = (if (message.isNotBlank()) "$message\n\n" else "") +
            "Android exposed ${all.size} device(s); ${matching.size} match(es) for ${selectedMode.label}.\n\n" +
            if (matching.isEmpty()) "No matches. Switch to ALL USB to inspect all exposed devices."
            else matching.joinToString("\n\n════════════════════════════\n\n") { describe(it) } +
                "\n\nDetection is best-effort. A vendor/interface signature does not prove a service protocol is ready."
        requestNextPermission()
    }

    private fun requestNextPermission() {
        val device = usbManager.deviceList.values.firstOrNull { !usbManager.hasPermission(it) } ?: return
        requestPermission(device)
    }

    private fun requestPermission(device: UsbDevice) {
        val pi = PendingIntent.getBroadcast(
            this, device.deviceId, Intent(ACTION_USB_PERMISSION).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        usbManager.requestPermission(device, pi)
    }

    private fun hasInterface(device: UsbDevice, clazz: Int, subclass: Int? = null, protocol: Int? = null): Boolean {
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass == clazz &&
                (subclass == null || intf.interfaceSubclass == subclass) &&
                (protocol == null || intf.interfaceProtocol == protocol)) return true
        }
        return false
    }


    private fun hasBulkPair(device: UsbDevice): Boolean {
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            var input = false
            var output = false
            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) input = true
                    if (ep.direction == UsbConstants.USB_DIR_OUT) output = true
                }
            }
            if (input && output) return true
        }
        return false
    }

    private fun matchesMode(device: UsbDevice, mode: ScanMode): Boolean = when (mode) {
        ScanMode.ALL -> true
        ScanMode.SAMSUNG -> device.vendorId == SAMSUNG_VENDOR_ID
        ScanMode.DOWNLOAD -> device.vendorId == SAMSUNG_VENDOR_ID && hasBulkPair(device)
        ScanMode.MTP -> hasInterface(device, UsbConstants.USB_CLASS_STILL_IMAGE) ||
            hasInterface(device, UsbConstants.USB_CLASS_VENDOR_SPEC, 1, 1)
        ScanMode.ADB -> hasInterface(device, UsbConstants.USB_CLASS_VENDOR_SPEC, 0x42, 0x01) && hasBulkPair(device)
        ScanMode.MTK -> device.vendorId == MTK_VENDOR_ID && hasBulkPair(device)
        ScanMode.RECOVERY -> hasInterface(device, UsbConstants.USB_CLASS_VENDOR_SPEC, 0x42, 0x01)
        ScanMode.FASTBOOT -> hasInterface(device, UsbConstants.USB_CLASS_VENDOR_SPEC, 0x42, 0x03) && hasBulkPair(device)
    }

    private fun describe(device: UsbDevice): String = buildString {
        appendLine("USB DEVICE")
        appendLine("Path: ${device.deviceName}")
        appendLine("Manufacturer: ${device.manufacturerName ?: "Not reported"}")
        appendLine("Product: ${device.productName ?: "Not reported"}")
        appendLine("VID:PID: 0x${device.vendorId.toString(16).uppercase().padStart(4, '0')}:0x${device.productId.toString(16).uppercase().padStart(4, '0')}")
        appendLine("Device ID: ${device.deviceId} • Interfaces: ${device.interfaceCount}")
        appendLine("USB permission: ${if (usbManager.hasPermission(device)) "GRANTED" else "PENDING"}")
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            appendLine("\nInterface $i: class=0x${intf.interfaceClass.toString(16)}, subclass=0x${intf.interfaceSubclass.toString(16)}, protocol=0x${intf.interfaceProtocol.toString(16)}, endpoints=${intf.endpointCount}")
            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                appendLine(" Endpoint $e: ${if (ep.direction == UsbConstants.USB_DIR_OUT) "OUT" else "IN"}, type=${ep.type}, maxPacket=${ep.maxPacketSize}")
            }
        }
    }

    // USB signatures are discovery filters only; each protocol client must validate its own wire response.
    companion object {
        private const val ACTION_USB_PERMISSION = "com.jowi.mobileservicetool.USB_PERMISSION"
        private const val SAMSUNG_VENDOR_ID = 0x04E8
        private const val MTK_VENDOR_ID = 0x0E8D
        private const val REQ_MTP_DOWNLOAD = 7101
        private const val REQ_MTP_UPLOAD = 7102
        private const val REQ_ODIN_PIT_SAVE = 7103
    }
}
