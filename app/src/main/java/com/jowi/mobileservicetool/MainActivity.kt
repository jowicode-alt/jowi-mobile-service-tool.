package com.jowi.mobileservicetool

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var usbManager: UsbManager
    private lateinit var deviceList: TextView
    private lateinit var statusView: TextView
    private var receiverRegistered = false
    private var selectedMode = ScanMode.ALL

    private enum class ScanMode(val label: String) {
        ALL("ALL USB"), SAMSUNG("SAMSUNG"), MTP("MTP / PTP"), ADB("ADB"), MTK("MTK PRELOADER"), DOWNLOAD("DOWNLOAD MODE")
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> scanUsb("USB attach event received.")
                UsbManager.ACTION_USB_DEVICE_DETACHED -> scanUsb("USB detach event received.")
                ACTION_USB_PERMISSION -> {
                    val device = usbDeviceFrom(intent)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    scanUsb(if (granted && device != null) "USB access granted: ${device.deviceName}" else "USB access not granted. Detection results remain available.")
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
            setPadding(20, 24, 20, 20)
            setBackgroundColor(0xFFF4F6F8.toInt())
        }
        val title = TextView(this).apply {
            text = "JOWI MOBILE SERVICE TOOL"
            textSize = 21f
            setTextColor(0xFF102A43.toInt())
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "Advanced USB detection • Samsung / Android / MTK"
            textSize = 13f
            setPadding(0, 8, 0, 14)
            gravity = Gravity.CENTER
        }
        statusView = TextView(this).apply {
            text = "USB DEEP SCAN • ALPHA"
            textSize = 13f
            setPadding(12, 12, 12, 12)
            setBackgroundColor(0xFFE1ECF4.toInt())
            setTextColor(0xFF102A43.toInt())
        }
        val modes = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        ScanMode.values().forEach { mode ->
            val button = TextView(this).apply {
                text = "SCAN ${mode.label}"
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(12, 13, 12, 13)
                setTextColor(0xFFFFFFFF.toInt())
                setBackgroundColor(0xFF1565C0.toInt())
                setOnClickListener {
                    selectedMode = mode
                    scanUsb("Deep scan mode: ${mode.label}")
                }
            }
            modes.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 7 })
        }
        deviceList = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFF243B53.toInt())
            setPadding(6, 16, 6, 20)
        }
        root.addView(title, match())
        root.addView(subtitle, match())
        root.addView(statusView, match())
        root.addView(modes, match())
        val scroll = ScrollView(this)
        scroll.addView(deviceList)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        scanUsb("Ready. Connect a phone or USB device, then choose a scan mode.")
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

    private fun usbDeviceFrom(intent: Intent): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
    }

    private fun scanUsb(message: String = "") {
        val all = usbManager.deviceList.values.toList()
        val matching = all.filter { matchesMode(it, selectedMode) }
        statusView.text = "MODE: ${selectedMode.label}   •   ANDROID USB DEVICES: ${all.size}   •   MATCHES: ${matching.size}"

        if (all.isEmpty()) {
            deviceList.text = (if (message.isNotBlank()) "$message\n\n" else "") +
                "ANDROID REPORTS ZERO USB DEVICES.\n\n" +
                "This means Android's USB Host service has not exposed the connected phone to this app. MTP, ADB and MTK scans cannot manufacture a USB connection or force another phone into USB-device mode.\n\n" +
                "TRY: use a known data cable and OTG adapter; unlock the connected phone; check whether it is booted normally, in Download Mode, or showing a USB mode prompt; reconnect after selecting File Transfer where available.\n\n" +
                "ADB requires USB debugging enabled and authorised on the connected phone. MTP requires the phone to expose an MTP interface. MTK Preloader/BROM appears only when the device and connection expose that USB interface. Samsung Download Mode is not ADB."
            return
        }

        val header = "Android exposed ${all.size} USB device(s). Showing ${matching.size} match(es) for ${selectedMode.label}.\n\n"
        deviceList.text = (if (message.isNotBlank()) "$message\n\n" else "") + header +
            if (matching.isEmpty()) "No devices match this scan mode. Switch to ALL USB to inspect every exposed device." else
            matching.joinToString("\n\n════════════════════════════\n\n") { describe(it) } +
            "\n\nIMPORTANT: This app can inspect only USB devices exposed by Android. It cannot bypass KG/MDM, unlock Download Mode, enable USB debugging remotely, or force a phone's USB controller to enumerate."
        requestNextPermission()
    }

    private fun requestNextPermission() {
        val device = usbManager.deviceList.values.firstOrNull { !usbManager.hasPermission(it) } ?: return
        val permissionIntent = PendingIntent.getBroadcast(
            this, device.deviceId,
            Intent(ACTION_USB_PERMISSION).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        usbManager.requestPermission(device, permissionIntent)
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

    private fun matchesMode(device: UsbDevice, mode: ScanMode): Boolean = when (mode) {
        ScanMode.ALL -> true
        ScanMode.SAMSUNG, ScanMode.DOWNLOAD -> device.vendorId == SAMSUNG_VENDOR_ID
        ScanMode.MTP -> hasInterface(device, UsbConstants.USB_CLASS_STILL_IMAGE) ||
            hasInterface(device, UsbConstants.USB_CLASS_VENDOR_SPEC, 1, 1)
        ScanMode.ADB -> hasInterface(device, UsbConstants.USB_CLASS_VENDOR_SPEC, 0x42, 0x01)
        ScanMode.MTK -> device.vendorId == MTK_VENDOR_ID ||
            hasInterface(device, UsbConstants.USB_CLASS_VENDOR_SPEC, 0xFF, 0x00)
    }

    private fun describe(device: UsbDevice): String = buildString {
        val isSamsung = device.vendorId == SAMSUNG_VENDOR_ID
        val isMtk = device.vendorId == MTK_VENDOR_ID
        val adb = hasInterface(device, UsbConstants.USB_CLASS_VENDOR_SPEC, 0x42, 0x01)
        val mtp = hasInterface(device, UsbConstants.USB_CLASS_STILL_IMAGE)
        appendLine("USB DEVICE")
        appendLine("Device path: ${device.deviceName}")
        appendLine("Manufacturer: ${device.manufacturerName ?: "Not reported"}")
        appendLine("Product: ${device.productName ?: "Not reported"}")
        appendLine("VID:PID: 0x${device.vendorId.toString(16).uppercase().padStart(4, '0')}:0x${device.productId.toString(16).uppercase().padStart(4, '0')}")
        appendLine("Device ID: ${device.deviceId} • Interfaces: ${device.interfaceCount}")
        appendLine("USB permission: ${if (usbManager.hasPermission(device)) "GRANTED" else "PENDING / NOT GRANTED"}")
        appendLine("Vendor hint: ${when { isSamsung -> "Samsung (VID 04E8)"; isMtk -> "MediaTek (VID 0E8D)"; else -> "Other / unidentified" }}")
        appendLine("Interface hints: ${listOfNotNull(if (mtp) "MTP/PTP-like still-image interface" else null, if (adb) "ADB interface signature" else null, if (isMtk) "MediaTek vendor ID" else null, if (isSamsung) "Samsung USB vendor ID" else null).ifEmpty { listOf("No known MTP/ADB/MTK/Samsung signature") }.joinToString(", ")}")
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            appendLine("\nInterface $i: class=0x${intf.interfaceClass.toString(16).padStart(2, '0')}, subclass=0x${intf.interfaceSubclass.toString(16).padStart(2, '0')}, protocol=0x${intf.interfaceProtocol.toString(16).padStart(2, '0')}, endpoints=${intf.endpointCount}")
            for (e in 0 until intf.endpointCount) {
                val endpoint = intf.getEndpoint(e)
                appendLine("  Endpoint $e: direction=${if (endpoint.direction == UsbConstants.USB_DIR_OUT) "OUT" else "IN"}, type=${endpoint.type}, maxPacket=${endpoint.maxPacketSize}")
            }
        }
        append("Identification is best-effort from USB descriptors. A VID/interface match does not prove that a service protocol is ready.")
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.jowi.mobileservicetool.USB_PERMISSION"
        private const val SAMSUNG_VENDOR_ID = 0x04E8
        private const val MTK_VENDOR_ID = 0x0E8D
    }
}
