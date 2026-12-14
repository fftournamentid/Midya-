package com.example.service

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Snapshot of the device's wireless radio readiness for local transfers.
 */
data class RadioReadiness(
    val isWifiEnabled: Boolean = false,
    val isBluetoothEnabled: Boolean = false,
    val isLocationRequired: Boolean = Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2,
    val isLocationEnabled: Boolean = true,
    val localIpAddress: String? = null
) {
    /**
     * Nearby Connections needs Bluetooth + Wi-Fi (+ Location on Android 12 and below)
     * to avoid 8007: STATUS_RADIO_ERROR.
     */
    val isNearbyReady: Boolean
        get() = isWifiEnabled && isBluetoothEnabled && (!isLocationRequired || isLocationEnabled)

    /**
     * Zapya-style Fast Wi-Fi / Hotspot mode only needs either Wi-Fi or an active Hotspot IP.
     */
    val isFastWifiReady: Boolean
        get() = localIpAddress != null
}

/**
 * Checks Wi-Fi, Bluetooth, Location, and Hotspot/LAN IPv4 addresses and builds
 * 1-tap system intents so users can enable radios without leaving the transfer flow.
 */
object ShareRadioHelper {

    fun checkReadiness(context: Context): RadioReadiness {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiEnabled = runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)

        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val btEnabled = runCatching { btManager?.adapter?.isEnabled == true }.getOrDefault(false)

        val locationRequired = Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2
        val locationEnabled = if (locationRequired) {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    lm?.isLocationEnabled == true
                } else {
                    @Suppress("DEPRECATION")
                    lm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true ||
                        lm?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) == true
                }
            }.getOrDefault(false)
        } else {
            true
        }

        val ip = findLocalLanOrHotspotIp()

        return RadioReadiness(
            isWifiEnabled = wifiEnabled,
            isBluetoothEnabled = btEnabled,
            isLocationRequired = locationRequired,
            isLocationEnabled = locationEnabled,
            localIpAddress = ip
        )
    }

    /**
     * Returns the device's local Wi-Fi or Hotspot IPv4 address (e.g. 192.168.x.x or 10.x.x.x).
     * Prefers Wi-Fi (wlan*) and Hotspot (ap*, swlan*, softap*, rndis*) interfaces.
     */
    fun findLocalLanOrHotspotIp(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            var fallbackPrivate: String? = null

            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.lowercase()
                val isPreferred = name.startsWith("wlan") ||
                    name.startsWith("ap") ||
                    name.startsWith("swlan") ||
                    name.startsWith("softap") ||
                    name.startsWith("p2p")

                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val hostAddress = addr.hostAddress ?: continue
                        if (isPreferred) return hostAddress
                        if (fallbackPrivate == null) fallbackPrivate = hostAddress
                    }
                }
            }
            fallbackPrivate
        }.getOrNull()
    }

    /**
     * Returns all active IPv4 subnet broadcast addresses for fast LAN/Hotspot discovery.
     */
    fun findBroadcastAddresses(): List<String> {
        val result = linkedSetOf<String>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                for (ifaceAddr in iface.interfaceAddresses) {
                    val broadcast = ifaceAddr.broadcast
                    if (broadcast is Inet4Address) {
                        broadcast.hostAddress?.let { result.add(it) }
                    }
                }
            }
        }
        result.add("255.255.255.255")
        return result.toList()
    }

    fun buildWifiSettingsIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }
    }

    fun buildBluetoothEnableIntent(): Intent {
        return Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
    }

    fun buildLocationSettingsIntent(): Intent {
        return Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
    }

    fun buildHotspotSettingsIntent(): Intent {
        return Intent(Settings.ACTION_WIRELESS_SETTINGS)
    }
}
