package com.tplink.camviewer.data.discovery

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class DiscoveredCamera(
    val ipAddress: String,
    val hasRtsp: Boolean,
    val hasOnvif: Boolean,
    val title: String = "TP-Link / IP Camera ($ipAddress)"
)

class CameraScanner(private val context: Context) {

    suspend fun scanLocalSubnet(onDeviceFound: (DiscoveredCamera) -> Unit): List<DiscoveredCamera> = withContext(Dispatchers.IO) {
        val discovered = mutableListOf<DiscoveredCamera>()
        val baseSubnet = getLocalSubnetPrefix() ?: "192.168.1"

        val executor = Executors.newFixedThreadPool(40)
        try {
            for (i in 1..254) {
                val ip = "$baseSubnet.$i"
                executor.execute {
                    val rtspOpen = isPortOpen(ip, 554, 300)
                    val onvifOpen = isPortOpen(ip, 2020, 300)
                    if (rtspOpen || onvifOpen) {
                        val cam = DiscoveredCamera(
                            ipAddress = ip,
                            hasRtsp = rtspOpen,
                            hasOnvif = onvifOpen,
                            title = if (rtspOpen && onvifOpen) "TP-Link Tapo Camera ($ip)" else "IP Camera ($ip)"
                        )
                        synchronized(discovered) {
                            discovered.add(cam)
                        }
                        onDeviceFound(cam)
                    }
                }
            }
            executor.shutdown()
            executor.awaitTermination(6, TimeUnit.SECONDS)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        discovered
    }

    private fun isPortOpen(ip: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), timeoutMs)
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun getLocalSubnetPrefix(): String? {
        return try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val ipInt = wifiManager?.connectionInfo?.ipAddress ?: 0
            if (ipInt != 0) {
                val b1 = ipInt and 0xff
                val b2 = (ipInt shr 8) and 0xff
                val b3 = (ipInt shr 16) and 0xff
                "$b1.$b2.$b3"
            } else {
                "192.168.1"
            }
        } catch (e: Exception) {
            "192.168.1"
        }
    }
}
