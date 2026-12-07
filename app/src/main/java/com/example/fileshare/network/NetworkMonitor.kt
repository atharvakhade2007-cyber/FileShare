package com.example.fileshare.network

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Detects the phone's IPv4 address, preferring USB tethering interfaces
 * (rndis0, usb0, ncm0) over regular Wi-Fi / LAN interfaces.
 */
class NetworkMonitor(private val context: Context) {

    data class ConnectionStatus(
        val isConnected: Boolean = false,
        val isUsbTethering: Boolean = false,
        val ipAddress: String? = null,
        val interfaceName: String? = null
    )

    private companion object {
        const val TAG = "NetworkMonitor"
        val USB_INTERFACE_HINTS = listOf("rndis", "usb", "ncm")
    }

    /** Reads the current connection state. Safe to call repeatedly. */
    fun currentStatus(): ConnectionStatus {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

        @Suppress("DEPRECATION")
        val networkInfo = connectivityManager?.activeNetworkInfo
        var connected = networkInfo?.isConnected == true

        var tetherInterface: String? = null
        var tetherIp: String? = null
        var anyIp: String? = null
        var anyInterface: String? = null

        try {
            for (iface in NetworkInterface.getNetworkInterfaces()) {
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                val ipv4 = iface.inetAddresses.toList()
                    .filterIsInstance<Inet4Address>()
                    .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                    ?.hostAddress
                    ?: continue

                if (anyIp == null) {
                    anyIp = ipv4
                    anyInterface = name
                }
                if (tetherIp == null && USB_INTERFACE_HINTS.any { name.contains(it) }) {
                    tetherIp = ipv4
                    tetherInterface = name
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not enumerate network interfaces", e)
        }

        if (anyIp != null) connected = true

        val isTether = tetherIp != null
        return ConnectionStatus(
            isConnected = connected,
            isUsbTethering = isTether,
            ipAddress = tetherIp ?: anyIp,
            interfaceName = tetherInterface ?: anyInterface
        )
    }

    /** Opens the tethering / wireless settings screen, with fallbacks. */
    fun openTetheringSettings() {
        val candidates = listOf(
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
            Intent("android.settings.TETHER_SETTINGS")
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return
            } catch (_: Exception) {
                // try the next candidate
            }
        }
        // Last resort: dialer-style settings deep link
        try {
            context.startActivity(
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            Log.e(TAG, "Could not open settings", e)
        }
    }
}
