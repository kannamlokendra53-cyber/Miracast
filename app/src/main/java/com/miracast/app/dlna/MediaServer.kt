package com.miracast.app.dlna

import android.content.Context
import android.net.Uri
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Tiny HTTP server that lets the TV pull the chosen photo, video or song from the phone.
 * Supports Range requests, which TVs need for seeking.
 */
class MediaServer(private val context: Context) {
    private data class Media(
        val uri: Uri,
        val mime: String,
        val length: Long
    )

    private var server: ServerSocket? = null
    @Volatile
    private var media: Media? = null

    /** Starts serving [uri] and returns the URL the TV should open. */
    fun start(uri: Uri, mimeType: String): String {
        stop()

        val length = runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }.getOrDefault(-1L)

        val ip = localIp()
        val socket = try {
            ServerSocket(0)
        } catch (e: IOException) {
            throw e
        }
        synchronized(this) {
            media = Media(uri, mimeType, length)
            server = socket
        }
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
        return "http://$ip:${socket.localPort}/media"
    }

    fun stop() {
        synchronized(this) {
            media = null
            runCatching { server?.close() }
            server = null
        }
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
                val parts = requestLine.trim().split(Regex("\\s+"))
                val method = parts.firstOrNull()?.uppercase(Locale.US) ?: ""
                val path = parts.getOrNull(1)
                val out = BufferedOutputStream(s.getOutputStream())

                if (method != "GET" && method != "HEAD") {
                    writeResponse(out, "405 Method Not Allowed", "text/plain", 0L, null)
                    out.flush()
                    return
                }
                if (path != "/media") {
                    writeResponse(out, "404 Not Found", "text/plain", 0L, null)
                    out.flush()
                    return
                }

                val snapshot = media
                if (snapshot == null) {
                    writeResponse(out, "404 Not Found", "text/plain", 0L, null)
                    out.flush()
                    return
                }

                val total = snapshot.length
                val parsedRange =
                    if (method == "GET" && range != null && total > 0) parseRange(range, total)
                    else null
                if (method == "GET" && range != null && total > 0 &&
                    parsedRange?.ignored == false &&
                    parsedRange.valid != true
                ) {
                    writeResponse(
                        out,
                        "416 Range Not Satisfiable",
                        "text/plain",
                        0L,
                        "bytes */$total"
                    )
                    out.flush()
                    return
                }

                val effectiveRange = if (parsedRange?.ignored == true) null else parsedRange
                val start = effectiveRange?.start ?: 0L
                val end = effectiveRange?.end ?: if (total >= 0) total - 1 else -1L
                val partial = effectiveRange?.valid == true
                val status = if (partial) "206 Partial Content" else "200 OK"

                val input = if (method == "GET") {
                    context.contentResolver.openInputStream(snapshot.uri)
                        ?: run {
                            writeResponse(out, "404 Not Found", "text/plain", 0L, null)
                            out.flush()
                            return
                        }
                } else {
                    null
                }

                val header = StringBuilder()
                header.append("HTTP/1.1 $status\r\n")
                header.append("Content-Type: ${snapshot.mime}\r\n")
                header.append("Accept-Ranges: bytes\r\n")
                header.append("transferMode.dlna.org: Streaming\r\n")
                header.append("Connection: close\r\n")
                if (total >= 0) {
                    header.append("Content-Length: ${maxOf(0L, end - start + 1)}\r\n")
                    if (partial) header.append("Content-Range: bytes $start-$end/$total\r\n")
                }
                header.append("\r\n")

                if (method == "HEAD") {
                    out.write(header.toString().toByteArray())
                    out.flush()
                    return
                }

                input?.use {
                    out.write(header.toString().toByteArray())
                    skipFully(input, start)
                    val buffer = ByteArray(64 * 1024)
                    var remaining = if (total >= 0) maxOf(0L, end - start + 1) else Long.MAX_VALUE
                    while (remaining > 0) {
                        val n = input.read(
                            buffer,
                            0,
                            minOf(buffer.size.toLong(), remaining).toInt()
                        )
                        if (n < 0) break
                        if (n == 0) continue
                        out.write(buffer, 0, n)
                        remaining -= n
                    }
                }
                out.flush()
            }
        } catch (_: IOException) {
            // The TV closed the connection (normal while seeking); nothing to do.
        } catch (_: SecurityException) {
            // The app no longer has permission to read the selected URI.
        } catch (_: RuntimeException) {
            // Invalid content resolver data or a closed stream is not fatal to the server.
        }
    }

    private data class ParsedRange(
        val valid: Boolean,
        val start: Long = 0L,
        val end: Long = -1L,
        val ignored: Boolean = false
    )

    private fun parseRange(range: String, total: Long): ParsedRange {
        if (!range.startsWith("bytes=", ignoreCase = true)) return ParsedRange(false, ignored = true)
        val spec = range.substringAfter("=").trim()
        if (spec.isEmpty() || spec.contains(',')) return ParsedRange(false, ignored = true)

        val separator = spec.indexOf('-')
        if (separator < 0) return ParsedRange(false, ignored = true)
        val fromText = spec.substring(0, separator).trim()
        val toText = spec.substring(separator + 1).trim()

        val start: Long
        val end: Long
        if (fromText.isNotEmpty()) {
            start = fromText.toLongOrNull() ?: return ParsedRange(false, ignored = true)
            if (start < 0) return ParsedRange(false, ignored = true)
            end = if (toText.isEmpty()) {
                total - 1
            } else {
                val requestedEnd =
                    toText.toLongOrNull() ?: return ParsedRange(false, ignored = true)
                if (requestedEnd < start) return ParsedRange(false, ignored = true)
                minOf(requestedEnd, total - 1)
            }
        } else {
            val suffix = toText.toLongOrNull() ?: return ParsedRange(false, ignored = true)
            if (suffix <= 0) return ParsedRange(false)
            start = maxOf(0L, total - suffix)
            end = total - 1
        }

        if (start >= total || end < start) return ParsedRange(false)
        return ParsedRange(true, start, end)
    }

    private fun skipFully(input: java.io.InputStream, count: Long) {
        var remaining = count
        val buffer = ByteArray(8192)
        while (remaining > 0) {
            val n = input.skip(remaining)
            if (n > 0) {
                remaining -= n
                continue
            }
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) break
            if (read == 0) continue
            remaining -= read
        }
    }

    private fun writeResponse(
        out: BufferedOutputStream,
        status: String,
        contentType: String,
        contentLength: Long,
        contentRange: String?
    ) {
        val header = StringBuilder("HTTP/1.1 $status\r\n")
        header.append("Content-Type: $contentType\r\n")
        header.append("Accept-Ranges: bytes\r\n")
        header.append("Connection: close\r\n")
        header.append("Content-Length: $contentLength\r\n")
        if (contentRange != null) header.append("Content-Range: $contentRange\r\n")
        header.append("\r\n")
        out.write(header.toString().toByteArray())
    }

    private fun localIp(): String {
        val interfaces = NetworkInterface.getNetworkInterfaces().toList()
        val preferredNames = interfaces.sortedWith { left, right ->
            when {
                left.name.startsWith("wlan", ignoreCase = true) &&
                    !right.name.startsWith("wlan", ignoreCase = true) -> -1
                right.name.startsWith("wlan", ignoreCase = true) &&
                    !left.name.startsWith("wlan", ignoreCase = true) -> 1
                else -> left.name.compareTo(right.name)
            }
        }
        for (iface in preferredNames) {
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
