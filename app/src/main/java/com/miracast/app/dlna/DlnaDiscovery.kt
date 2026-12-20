package com.miracast.app.dlna

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import javax.xml.parsers.DocumentBuilderFactory

data class TvDevice(val name: String, val controlUrl: String)

/** Finds DLNA / UPnP media renderers (most smart TVs) on the local Wi-Fi using SSDP. */
object DlnaDiscovery {
    private const val SSDP_ADDRESS = "239.255.255.250"
    private const val SSDP_PORT = 1900
    private const val SEARCH_TARGET = "urn:schemas-upnp-org:service:AVTransport:1"

    suspend fun discover(context: Context, timeoutMs: Int = 3000): List<TvDevice> =
        withContext(Dispatchers.IO) {
            val wifi = context.applicationContext
                .getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wifi.createMulticastLock("miracast-ssdp").apply {
                setReferenceCounted(false)
                acquire()
            }
            val locations = linkedSetOf<String>()
            try {
                DatagramSocket().use { socket ->
                    socket.soTimeout = 500
                    val request = (
                        "M-SEARCH * HTTP/1.1\r\n" +
                            "HOST: $SSDP_ADDRESS:$SSDP_PORT\r\n" +
                            "MAN: \"ssdp:discover\"\r\n" +
                            "MX: 2\r\n" +
                            "ST: $SEARCH_TARGET\r\n\r\n"
                        ).toByteArray()
                    val target = InetAddress.getByName(SSDP_ADDRESS)
                    repeat(2) {
                        socket.send(DatagramPacket(request, request.size, target, SSDP_PORT))
                    }
                    val deadline = System.currentTimeMillis() + timeoutMs
                    val buffer = ByteArray(2048)
                    while (System.currentTimeMillis() < deadline) {
                        try {
                            val packet = DatagramPacket(buffer, buffer.size)
                            socket.receive(packet)
                            val text = String(packet.data, 0, packet.length)
                            text.lineSequence()
                                .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                                ?.substringAfter(":")
                                ?.trim()
                                ?.let { locations.add(it) }
                        } catch (_: SocketTimeoutException) {
                            // keep listening until the deadline
                        }
                    }
                }
            } finally {
                if (lock.isHeld) lock.release()
            }
            locations.mapNotNull { runCatching { describe(it) }.getOrNull() }
                .distinctBy { it.controlUrl }
        }

    private fun describe(location: String): TvDevice? {
        val connection = (URL(location).openConnection() as HttpURLConnection).apply {
            connectTimeout = 2000
            readTimeout = 2000
        }
        val doc = connection.inputStream.use {
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it)
        }
        val name = doc.getElementsByTagName("friendlyName").item(0)?.textContent ?: "TV"
        val services = doc.getElementsByTagName("service")
        for (i in 0 until services.length) {
            val service = services.item(i) as Element
            val type = service.getElementsByTagName("serviceType").item(0)?.textContent ?: continue
            if (type.contains("AVTransport")) {
                val control = service.getElementsByTagName("controlURL").item(0)?.textContent
                    ?: continue
                return TvDevice(name, URL(URL(location), control).toString())
            }
        }
        return null
    }
}
