package com.miracast.app.dlna

import android.content.Context
import android.net.Uri
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Tiny HTTP server that lets the TV pull the chosen photo, video or song from the phone.
 * Supports Range requests, which TVs need for seeking.
 */
class MediaServer(private val context: Context) {
    private var server: ServerSocket? = null
    private var currentUri: Uri? = null
    private var mime = "application/octet-stream"
    private var length = -1L

    /** Starts serving [uri] and returns the URL the TV should open. */
    fun start(uri: Uri, mimeType: String): String {
        stop()
        currentUri = uri
        mime = mimeType
        length = runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }.getOrDefault(-1L)

        val socket = ServerSocket(0)
        server = socket
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                try {
                    val client = socket.accept()
                    thread(isDaemon = true) { handle(client) }
                } catch (_: IOException) {
                    break
                }
            }
        }
        return "http://${localIp()}:${socket.localPort}/media"
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    private fun handle(socket: Socket) {
        try {
            socket.use { s ->
                s.soTimeout = 15000
                val reader = s.getInputStream().bufferedReader()
                val requestLine = reader.readLine() ?: return
                var range: String? = null
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Range:", ignoreCase = true)) {
                        range = line.substringAfter(":").trim()
                    }
                }
                val method = requestLine.substringBefore(" ")
                val uri = currentUri ?: return
                val total = length

                var start = 0L
                var end = if (total > 0) total - 1 else -1L
                val partial = range != null && total > 0
                if (partial) {
                    val spec = range!!.removePrefix("bytes=")
                    val from = spec.substringBefore("-")
                    val to = spec.substringAfter("-")
                    if (from.isNotEmpty()) {
                        start = from.toLongOrNull() ?: 0L
                        if (to.isNotEmpty()) end = minOf(to.toLongOrNull() ?: end, total - 1)
                    } else if (to.isNotEmpty()) {
                        start = maxOf(0L, total - (to.toLongOrNull() ?: 0L))
                    }
                }

                val header = StringBuilder()
                header.append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
                header.append("Content-Type: $mime\r\n")
                header.append("Accept-Ranges: bytes\r\n")
                header.append("transferMode.dlna.org: Streaming\r\n")
                header.append("Connection: close\r\n")
                if (total > 0) {
                    header.append("Content-Length: ${end - start + 1}\r\n")
                    if (partial) header.append("Content-Range: bytes $start-$end/$total\r\n")
                }
                header.append("\r\n")

                val out = BufferedOutputStream(s.getOutputStream())
                out.write(header.toString().toByteArray())
                if (method != "HEAD") {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        var skipped = 0L
                        while (skipped < start) {
                            val n = input.skip(start - skipped)
                            if (n <= 0) break
                            skipped += n
                        }
                        val buffer = ByteArray(64 * 1024)
                        var remaining = if (total > 0) end - start + 1 else Long.MAX_VALUE
                        while (remaining > 0) {
                            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            remaining -= n
                        }
                    }
                }
                out.flush()
            }
        } catch (_: IOException) {
            // The TV closed the connection (normal while seeking); nothing to do.
        }
    }

    private fun localIp(): String {
        for (iface in NetworkInterface.getNetworkInterfaces().toList()) {
            if (!iface.isUp || iface.isLoopback) continue
            for (address in iface.inetAddresses.toList()) {
                if (address is Inet4Address && address.isSiteLocalAddress) {
                    return address.hostAddress ?: continue
                }
            }
        }
        throw IOException("No Wi-Fi address found. Connect to Wi-Fi and try again.")
    }
}
