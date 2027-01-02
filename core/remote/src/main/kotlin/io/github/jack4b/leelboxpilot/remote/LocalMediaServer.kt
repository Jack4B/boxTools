package io.github.jack4b.leelboxpilot.remote

import io.github.jack4b.leelboxpilot.adb.LanGuard
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Udostępniany lokalnie pojedynczy plik (zdjęcie lub film) z telefonu do TV. */
interface MediaSource {
    val id: String
    val fileName: String
    val mimeType: String
    val isVideo: Boolean get() = mimeType.startsWith("video/", ignoreCase = true)

    /** Otwiera strumień od bajtu [offset]. Zwraca dokładny całkowity rozmiar pliku (lub -1, jeśli nieznany). */
    fun open(offset: Long = 0L): OpenedMedia
}

class OpenedMedia(val stream: InputStream, val totalSize: Long) : Closeable {
    override fun close() = stream.close()
}

/**
 * Lekki lokalny serwer HTTP/1.1 wyłącznie dla sieci LAN.
 * Udostępnia tylko jawnie zarejestrowane pliki pod losowym tokenem sesji, obsługuje `HEAD`, CORS
 * oraz przewijanie filmów (`206 Partial Content` z `Range: bytes=...`).
 * Połączenia spoza sieci lokalnej są zamykane natychmiast przez [LanGuard.isLocal].
 */
class LocalMediaServer(
    bindAddress: InetAddress? = null,
    port: Int = 0,
) : Closeable {
    private val server = if (bindAddress != null) ServerSocket(port, 16, bindAddress) else ServerSocket(port, 16)
    private val closed = AtomicBoolean(false)
    private val sources = ConcurrentHashMap<String, MediaSource>()
    private val workers: ExecutorService = Executors.newFixedThreadPool(MAX_WORKERS) { runnable ->
        Thread(runnable, "kanapilot-media-http").apply { isDaemon = true }
    }

    val token: String = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    val port: Int get() = server.localPort
    val isClosed: Boolean get() = closed.get()

    init {
        thread(name = "kanapilot-media-accept", isDaemon = true) {
            while (!closed.get() && !server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                if (!LanGuard.isLocal(socket.inetAddress)) {
                    runCatching { socket.close() }.let {}
                    continue
                }
                try {
                    workers.execute { handle(socket) }
                } catch (_: RuntimeException) {
                    runCatching { socket.close() }.let {}
                }
            }
        }
    }

    fun register(source: MediaSource) {
        sources[source.id] = source
    }

    fun unregister(id: String) {
        sources.remove(id)
    }

    fun replaceAll(items: Collection<MediaSource>) {
        val next = items.associateBy { it.id }
        sources.keys.retainAll(next.keys)
        sources.putAll(next)
    }

    fun mediaUrl(host: String, source: MediaSource): String {
        val encodedName = URLEncoder.encode(safeUrlSegment(source.fileName), "UTF-8").replace("+", "%20")
        return "http://$host:$port/m/$token/${source.id}/$encodedName"
    }

    fun viewerUrl(host: String, source: MediaSource): String = "http://$host:$port/v/$token/${source.id}"

    private fun handle(socket: Socket) {
        socket.use { client ->
            try {
                client.soTimeout = SOCKET_TIMEOUT_MS
                val input = BufferedInputStream(client.getInputStream())
                val output = BufferedOutputStream(client.getOutputStream())
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) {
                    sendStatus(output, 400, "Bad Request")
                    return
                }
                val method = parts[0].uppercase()
                val path = parts[1].substringBefore('?')
                var rangeHeader: String? = null
                var headerCount = 0
                while (headerCount < MAX_HEADERS) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    headerCount++
                    val colon = line.indexOf(':')
                    if (colon > 0 && line.substring(0, colon).equals("Range", ignoreCase = true)) {
                        rangeHeader = line.substring(colon + 1).trim()
                    }
                }

                if (method == "OPTIONS") {
                    writeHeaders(output, 204, "No Content", emptyList())
                    output.flush()
                    return
                }
                if (method != "GET" && method != "HEAD") {
                    sendStatus(output, 405, "Method Not Allowed")
                    return
                }

                val segments = path.split('/').filter { it.isNotEmpty() }
                if (segments.size < 3 || !constantTimeEquals(segments[1], token)) {
                    sendStatus(output, 404, "Not Found")
                    return
                }
                val route = segments[0]
                val source = sources[segments[2]]
                if (source == null) {
                    sendStatus(output, 404, "Not Found")
                    return
                }

                when (route) {
                    "m" -> serveMedia(output, source, method == "HEAD", rangeHeader)
                    "v" -> serveViewer(output, source, method == "HEAD")
                    else -> sendStatus(output, 404, "Not Found")
                }
            } catch (_: IOException) {
                // Odtwarzacz na TV często zrywa połączenie przy przewijaniu lub przełączaniu pliku.
            } catch (_: RuntimeException) {
                // Obcy dostawca plików może rzucić czymkolwiek, np. po cofnięciu dostępu. To nie powód, by zamknąć aplikację.
            }
        }
    }

    private fun serveMedia(output: OutputStream, source: MediaSource, headOnly: Boolean, rangeHeader: String?) {
        val initialRange = if (rangeHeader != null) parseSingleRange(rangeHeader) else null
        if (rangeHeader != null && initialRange == null) {
            sendStatus(output, 416, "Range Not Satisfiable")
            return
        }
        val probeOffset = when {
            initialRange == null -> 0L
            initialRange.start != null && initialRange.start >= 0 -> initialRange.start
            else -> 0L
        }
        val opened = try {
            source.open(probeOffset)
        } catch (_: Exception) {
            sendStatus(output, 404, "Not Found")
            return
        }
        var active = opened
        try {
            val total = active.totalSize
            if (initialRange != null && total > 0) {
                val resolved = resolveRange(initialRange, total)
                if (resolved == null) {
                    writeHeaders(output, 416, "Range Not Satisfiable", listOf("Content-Range" to "bytes */$total", "Content-Length" to "0"))
                    output.flush()
                    return
                }
                val (start, end) = resolved
                if (start != probeOffset) {
                    active.close()
                    active = source.open(start)
                }
                val length = end - start + 1
                writeHeaders(
                    output,
                    206,
                    "Partial Content",
                    listOf(
                        "Content-Type" to source.mimeType,
                        "Content-Length" to length.toString(),
                        "Content-Range" to "bytes $start-$end/$total",
                    ),
                )
                output.flush()
                if (!headOnly) copyLimited(active.stream, output, length)
            } else {
                // Bez rozmiaru nie ma odpowiedzi 206, a 200 oznacza plik od początku.
                if (probeOffset > 0) {
                    active.close()
                    active = source.open(0)
                }
                val headers = buildList {
                    add("Content-Type" to source.mimeType)
                    if (total >= 0) add("Content-Length" to total.toString())
                }
                writeHeaders(output, 200, "OK", headers)
                output.flush()
                if (!headOnly) copyAll(active.stream, output)
            }
            output.flush()
        } finally {
            runCatching { active.close() }.let {}
        }
    }

    private fun serveViewer(output: OutputStream, source: MediaSource, headOnly: Boolean) {
        val encodedName = URLEncoder.encode(safeUrlSegment(source.fileName), "UTF-8").replace("+", "%20")
        val srcPath = "/m/$token/${source.id}/$encodedName"
        val title = escapeHtml(source.fileName)
        val body = if (source.isVideo) {
            """<video src="$srcPath" controls autoplay playsinline></video>"""
        } else {
            """<img src="$srcPath" alt="$title">"""
        }
        val html = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>$title</title><style>html,body{margin:0;height:100%;background:#000;display:flex;align-items:center;justify-content:center;overflow:hidden}img,video{max-width:100vw;max-height:100vh;width:auto;height:auto;object-fit:contain}</style></head><body>$body</body></html>""".encodeToByteArray()
        writeHeaders(
            output,
            200,
            "OK",
            listOf(
                "Content-Type" to "text/html; charset=utf-8",
                "Content-Length" to html.size.toString(),
            ),
        )
        if (!headOnly) output.write(html)
        output.flush()
    }

    private fun sendStatus(output: OutputStream, code: Int, reason: String) {
        writeHeaders(output, code, reason, listOf("Content-Length" to "0"))
        output.flush()
    }

    private fun writeHeaders(output: OutputStream, code: Int, reason: String, extra: List<Pair<String, String>>) {
        val sb = StringBuilder(256)
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
        sb.append("Access-Control-Allow-Headers: Range, Content-Type, Accept\r\n")
        sb.append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
        sb.append("Accept-Ranges: bytes\r\n")
        sb.append("Cache-Control: no-store\r\n")
        sb.append("Connection: close\r\n")
        for ((k, v) in extra) sb.append(k).append(": ").append(v).append("\r\n")
        sb.append("\r\n")
        output.write(sb.toString().encodeToByteArray())
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        sources.clear()
        runCatching { server.close() }.let {}
        workers.shutdownNow()
    }

    companion object {
        private const val MAX_WORKERS = 8
        private const val MAX_HEADERS = 64
        private const val MAX_LINE_BYTES = 4096
        private const val SOCKET_TIMEOUT_MS = 15_000
        private const val COPY_BUFFER = 64 * 1024

        internal data class ByteRangeSpec(val start: Long?, val end: Long?)

        internal fun parseSingleRange(header: String): ByteRangeSpec? {
            if (!header.startsWith("bytes=", ignoreCase = true)) return null
            val spec = header.substring(6).trim()
            if (spec.isEmpty() || ',' in spec) return null
            val dash = spec.indexOf('-')
            if (dash < 0) return null
            val left = spec.substring(0, dash).trim()
            val right = spec.substring(dash + 1).trim()
            if (left.isEmpty() && right.isEmpty()) return null
            val start = if (left.isEmpty()) null else left.toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val end = if (right.isEmpty()) null else right.toLongOrNull()?.takeIf { it >= 0 } ?: return null
            if (start != null && end != null && start > end) return null
            return ByteRangeSpec(start, end)
        }

        internal fun resolveRange(spec: ByteRangeSpec, total: Long): Pair<Long, Long>? {
            if (total <= 0) return null
            return if (spec.start == null) {
                val suffix = spec.end ?: return null
                if (suffix <= 0) return null
                val start = (total - suffix).coerceAtLeast(0L)
                start to (total - 1)
            } else {
                if (spec.start >= total) return null
                val end = (spec.end ?: (total - 1)).coerceAtMost(total - 1)
                if (spec.start > end) return null
                spec.start to end
            }
        }

        private fun readLine(input: InputStream): String? {
            val bytes = ByteArray(MAX_LINE_BYTES)
            var count = 0
            while (count < MAX_LINE_BYTES) {
                val b = input.read()
                if (b < 0) return if (count == 0) null else String(bytes, 0, count, Charsets.ISO_8859_1)
                if (b == '\n'.code) {
                    val len = if (count > 0 && bytes[count - 1] == '\r'.code.toByte()) count - 1 else count
                    return String(bytes, 0, len, Charsets.ISO_8859_1)
                }
                bytes[count++] = b.toByte()
            }
            throw EOFException("Za długi nagłówek HTTP")
        }

        private fun copyAll(input: InputStream, output: OutputStream) {
            val buf = ByteArray(COPY_BUFFER)
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                if (read > 0) output.write(buf, 0, read)
            }
        }

        private fun copyLimited(input: InputStream, output: OutputStream, limit: Long) {
            val buf = ByteArray(COPY_BUFFER)
            var left = limit
            while (left > 0) {
                val want = minOf(buf.size.toLong(), left).toInt()
                val read = input.read(buf, 0, want)
                if (read < 0) break
                if (read > 0) {
                    output.write(buf, 0, read)
                    left -= read
                }
            }
        }

        private fun constantTimeEquals(a: String, b: String): Boolean =
            MessageDigest.isEqual(a.encodeToByteArray(), b.encodeToByteArray())

        private fun safeUrlSegment(name: String): String =
            name.filter { it >= ' ' && it != '/' && it != '\\' }.take(80).ifEmpty { "media" }

        private fun escapeHtml(text: String): String = buildString(text.length) {
            for (ch in text) when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }
}
