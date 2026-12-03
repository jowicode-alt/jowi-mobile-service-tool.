package com.jowi.mobileservicetool

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
    private var receiverRegistered = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> scanUsb("USB device attached.")
                UsbManager.ACTION_USB_DEVICE_DETACHED -> scanUsb("USB device disconnected.")
                ACTION_USB_PERMISSION -> {
                    val device = usbDeviceFrom(intent)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (device != null && granted) {
                        scanUsb("USB access granted for ${device.deviceName}.")
                    } else {
                        scanUsb("USB access was not granted. Detection still works; interface access needs permission.")
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
            setBackgroundColor(0xFFF4F6F8.toInt())
        }
        val title = TextView(this).apply {
            text = "JOWI MOBILE SERVICE TOOL"
            textSize = 22f
            setTextColor(0xFF102A43.toInt())
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "Samsung-first Android diagnostics • USB OTG"
            textSize = 14f
            setPadding(0, 10, 0, 20)
            gravity = Gravity.CENTER
        }
        val status = TextView(this).apply {
            text = "ALPHA 0.2.0 — USB attach events + permission check"
            textSize = 14f
            setPadding(14, 14, 14, 14)
            setBackgroundColor(0xFFE1ECF4.toInt())
        }
        deviceList = TextView(this).apply {
            textSize = 15f
            setTextColor(0xFF243B53.toInt())
            setPadding(8, 18, 8, 18)
        }
        val refresh = TextView(this).apply {
            text = "SCAN USB DEVICES"
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(16, 18, 16, 18)
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFF1565C0.toInt())
            setOnClickListener { scanUsb("Manual USB scan.") }
        }
        root.addView(title, match())
        root.addView(subtitle, match())
        root.addView(status, match())
        root.addView(refresh, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 18 })
        val scroll = ScrollView(this)
        scroll.addView(deviceList)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        scanUsb("Starting USB scan.")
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
        val devices = usbManager.deviceList.values.toList()
        if (devices.isEmpty()) {
            deviceList.text = (if (message.isNotBlank()) "$message\n\n" else "") +
                "No USB device currently exposed to Android.\n\nConnect using a data-capable OTG cable, then scan again. If a phone is in Download Mode but absent here, Android's USB host stack is not exposing it to this app; this is different from a permission denial."
            return
        }

        deviceList.text = (if (message.isNotBlank()) "$message\n\n" else "") +
            devices.joinToString("\n\n────────────────────\n\n") { describe(it) }

        // Samsung USB vendor ID is 04E8. Ask Android for access so future
        // Samsung interface communication can be developed with user consent.
        val samsung = devices.firstOrNull { it.vendorId == SAMSUNG_VENDOR_ID && !usbManager.hasPermission(it) }
        if (samsung != null) {
            val permissionIntent = PendingIntent.getBroadcast(
                this, samsung.deviceId,
                Intent(ACTION_USB_PERMISSION).setPackage(packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            usbManager.requestPermission(samsung, permissionIntent)
        }
    }

    private fun describe(device: UsbDevice): String = buildString {
        appendLine("USB DEVICE")
        appendLine("Device path: ${device.deviceName}")
        appendLine("Manufacturer: ${device.manufacturerName ?: "Not reported by USB"}")
        appendLine("Product: ${device.productName ?: "Not reported by USB"}")
        appendLine("Vendor ID: 0x${device.vendorId.toString(16).uppercase().padStart(4, '0')}")
        appendLine("Product ID: 0x${device.productId.toString(16).uppercase().padStart(4, '0')}")
        appendLine("Device ID: ${device.deviceId}")
        appendLine("Interfaces: ${device.interfaceCount}")
        appendLine("Android USB permission: ${if (usbManager.hasPermission(device)) "GRANTED" else "NOT GRANTED"}")
        if (device.vendorId == SAMSUNG_VENDOR_ID) appendLine("Vendor match: SAMSUNG (VID 04E8)")
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            appendLine("\nInterface $i: class=0x${intf.interfaceClass.toString(16)}, subclass=0x${intf.interfaceSubclass.toString(16)}, protocol=0x${intf.interfaceProtocol.toString(16)}, endpoints=${intf.endpointCount}")
            for (e in 0 until intf.endpointCount) {
                val endpoint = intf.getEndpoint(e)
                appendLine("  Endpoint $e: direction=${if (endpoint.direction == 0) "OUT" else "IN"}, type=${endpoint.type}, maxPacket=${endpoint.maxPacketSize}")
            }
        }
        append("\nNote: detection and permission only; no phone data is read or changed.")
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.jowi.mobileservicetool.USB_PERMISSION"
        private const val SAMSUNG_VENDOR_ID = 0x04E8
    }
}
