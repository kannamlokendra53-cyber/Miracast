package com.miracast.app.dlna

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Sends AVTransport commands (play, pause, stop) to a DLNA TV. */
object DlnaController {
    private const val SERVICE = "urn:schemas-upnp-org:service:AVTransport:1"

    suspend fun cast(device: TvDevice, mediaUrl: String, mimeType: String) {
        val metadata = didl(mediaUrl, mimeType)
        soap(
            device, "SetAVTransportURI",
            "<InstanceID>0</InstanceID>" +
                "<CurrentURI>${escape(mediaUrl)}</CurrentURI>" +
                "<CurrentURIMetaData>${escape(metadata)}</CurrentURIMetaData>"
        )
        resume(device)
    }

    suspend fun resume(device: TvDevice) =
        soap(device, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")

    suspend fun pause(device: TvDevice) =
        soap(device, "Pause", "<InstanceID>0</InstanceID>")

    suspend fun stop(device: TvDevice) =
        soap(device, "Stop", "<InstanceID>0</InstanceID>")

    private suspend fun soap(device: TvDevice, action: String, arguments: String) =
        withContext(Dispatchers.IO) {
            val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
                "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
                "<s:Body><u:$action xmlns:u=\"$SERVICE\">$arguments</u:$action></s:Body>" +
                "</s:Envelope>"
            val connection = (URL(device.controlUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 4000
                readTimeout = 8000
                setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
                setRequestProperty("SOAPACTION", "\"$SERVICE#$action\"")
            }
            try {
                connection.outputStream.use { it.write(body.toByteArray()) }
                val code = connection.responseCode
                if (code !in 200..299) throw IOException("TV replied with error $code")
            } finally {
                connection.disconnect()
            }
        }

    private fun didl(url: String, mime: String): String {
        val itemClass = when {
            mime.startsWith("image/") -> "object.item.imageItem"
            mime.startsWith("audio/") -> "object.item.audioItem"
            else -> "object.item.videoItem"
        }
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
            "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
            "<item id=\"0\" parentID=\"-1\" restricted=\"1\">" +
            "<dc:title>Miracast</dc:title>" +
            "<upnp:class>$itemClass</upnp:class>" +
            "<res protocolInfo=\"http-get:*:$mime:*\">${escape(url)}</res>" +
            "</item></DIDL-Lite>"
    }

    private fun escape(text: String) = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
