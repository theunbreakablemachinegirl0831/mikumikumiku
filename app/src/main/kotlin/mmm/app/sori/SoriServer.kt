package mmm.app.sori

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread

/**
 * The tiny web server 소리도감+ runs from: GET and HEAD for the bundle's top-level files, on the
 * phone's own loopback address only.
 *
 * The page needs a real http origin rather than file://. Its storage (IndexedDB, localStorage) is
 * kept per origin, and Spotify sends the listener back after signing in to exactly
 * `http://127.0.0.1:48736/`, the address registered with Spotify. So the port is fixed: a different
 * one would be a different origin, with none of the saved data, and a sign-in that cannot return.
 * Only if something else holds the port does it take a free one, and [usesPreferredPort] says so.
 *
 * Requests for another host name are refused (a page elsewhere cannot rebind its name to this
 * address and read the files), as are paths with folders in them: the bundle is flat.
 */
class SoriServer private constructor(private val bundle: SoriBundle) {
    private val socket = ServerSocket().apply {
        reuseAddress = true
        try {
            bind(InetSocketAddress(LOOPBACK, PREFERRED_PORT))
        } catch (e: Exception) {
            bind(InetSocketAddress(LOOPBACK, 0))
        }
    }

    val port: Int get() = socket.localPort
    val origin: String get() = "http://127.0.0.1:$port"
    val usesPreferredPort: Boolean get() = port == PREFERRED_PORT

    private fun acceptLoop() {
        thread(name = "sori-server", isDaemon = true) {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: Exception) {
                    continue
                }
                thread(name = "sori-request", isDaemon = true) { client.use(::serve) }
            }
        }
    }

    private fun serve(client: Socket) {
        client.soTimeout = 15_000
        val input = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.ISO_8859_1))
        val requestLine = input.readLine() ?: return
        var host: String? = null
        while (true) {
            val line = input.readLine() ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0 && line.substring(0, colon).trim().equals("host", ignoreCase = true)) {
                host = line.substring(colon + 1).trim()
            }
        }
        val out = client.getOutputStream()
        val parts = requestLine.split(' ')
        if (parts.size < 2) return respond(out, 400, "Bad Request", head = false)
        val method = parts[0]
        if (method != "GET" && method != "HEAD") return respond(out, 405, "Method Not Allowed", head = false)
        val head = method == "HEAD"
        if (host != "127.0.0.1:$port") return respond(out, 400, "Bad Request", head)

        var path = parts[1]
        path.indexOfAny(charArrayOf('?', '#')).takeIf { it >= 0 }?.let { path = path.substring(0, it) }
        path = try {
            URLDecoder.decode(path, "UTF-8")
        } catch (e: Exception) {
            return respond(out, 400, "Bad Request", head)
        }
        if (path == "/" || path.isEmpty()) path = "/index.html"
        val name = path.removePrefix("/")
        if (!SoriBundle.isSafeName(name)) return respond(out, 404, "Not Found", head)

        val stream: InputStream = bundle.open(name) ?: return respond(out, 404, "Not Found", head)
        stream.use {
            val bytes = it.readBytes()
            writeHeaders(out, 200, "OK", mimeOf(name), bytes.size.toLong())
            if (!head) out.write(bytes)
            out.flush()
        }
    }

    private fun respond(out: OutputStream, code: Int, text: String, head: Boolean) {
        val body = text.toByteArray()
        writeHeaders(out, code, text, "text/plain; charset=utf-8", body.size.toLong())
        if (!head) out.write(body)
        out.flush()
    }

    private fun writeHeaders(out: OutputStream, code: Int, text: String, type: String, length: Long) {
        val headers = buildString {
            append("HTTP/1.1 $code $text\r\n")
            append("Content-Type: $type\r\n")
            append("Content-Length: $length\r\n")
            // Always asked again, so a newly imported version shows on the next load.
            append("Cache-Control: no-cache\r\n")
            append("Referrer-Policy: strict-origin-when-cross-origin\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray(Charsets.ISO_8859_1))
    }

    companion object {
        /** The port in the Spotify sign-in's registered return address. Do not change it. */
        const val PREFERRED_PORT = 48736

        private val LOOPBACK: InetAddress = InetAddress.getByName("127.0.0.1")

        @Volatile private var running: SoriServer? = null

        /** The one server, started on first use and kept for the life of the process. */
        @Synchronized
        fun start(bundle: SoriBundle): SoriServer =
            running ?: SoriServer(bundle).also {
                it.acceptLoop()
                running = it
            }

        fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "html" -> "text/html; charset=utf-8"
            "js" -> "text/javascript; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "jpg", "jpeg" -> "image/jpeg"
            "svg" -> "image/svg+xml"
            "webp" -> "image/webp"
            "woff2" -> "font/woff2"
            "webmanifest" -> "application/manifest+json"
            "json" -> "application/json; charset=utf-8"
            else -> "application/octet-stream"
        }
    }
}
