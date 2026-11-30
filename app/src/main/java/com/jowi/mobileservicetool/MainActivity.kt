package com.jowi.mobileservicetool

import android.app.Activity
import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var usbManager: UsbManager
    private lateinit var deviceList: TextView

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
            text = "ALPHA 0.1.0 — USB connection foundation"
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
            setOnClickListener { scanUsb() }
        }
        root.addView(title, match())
        root.addView(subtitle, match())
        root.addView(status, match())
        root.addView(refresh, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 18 })
        val scroll = ScrollView(this)
        scroll.addView(deviceList)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        scanUsb()
    }

    private fun match() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun scanUsb() {
        val devices = usbManager.deviceList.values
        if (devices.isEmpty()) {
            deviceList.text = "No USB device detected.\n\nConnect a phone or supported USB adapter using an OTG cable, then tap SCAN USB DEVICES.\n\nThis alpha currently detects USB hardware only; it does not yet perform firmware, partition, KG/MDM, IMEI or serial-number operations."
            return
        }
        deviceList.text = devices.joinToString("\n\n") { describe(it) }
    }

    private fun describe(device: UsbDevice): String = buildString {
        appendLine("Device: ${device.deviceName}")
        appendLine("Manufacturer: ${device.manufacturerName ?: "Unknown"}")
        appendLine("Product: ${device.productName ?: "Unknown"}")
        appendLine("Vendor ID: 0x${device.vendorId.toString(16)}")
        appendLine("Product ID: 0x${device.productId.toString(16)}")
        appendLine("Device ID: ${device.deviceId}")
        append("Interfaces: ${device.interfaceCount}")
    }
}
