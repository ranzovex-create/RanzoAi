package com.example.live

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread

/** A tiny web server for the project being built. It listens on this phone only (127.0.0.1). Plain Java, no Android. */
object LocalServer {
    private var socket: ServerSocket? = null
    @Volatile private var root: File? = null
    private val problems = ArrayList<String>()

    /** Script errors the page reported since the last [serve]. */
    fun errors(): List<String> = synchronized(problems) { problems.toList() }

    @Volatile var onError: ((String) -> Unit)? = null

    fun folder(): String = root?.name.orEmpty()

    @Synchronized fun serve(folder: File, preferred: Int = 8765): String {
        root = folder
        synchronized(problems) { problems.clear() }
        val open = socket?.takeIf { !it.isClosed } ?: run {
            val loop = InetAddress.getByName("127.0.0.1")
            val s = try { ServerSocket(preferred, 16, loop) } catch (e: Exception) { ServerSocket(0, 16, loop) }
            socket = s
            thread(isDaemon = true) { while (!s.isClosed) { val c = try { s.accept() } catch (e: Exception) { break }; thread(isDaemon = true) { handle(c) } } }
            s
        }
        return "http://127.0.0.1:${open.localPort}/"
    }

    private const val REPORT = "<script>window.addEventListener('error',function(e){new Image().src='/__err?m='+encodeURIComponent(e.message+' line '+e.lineno)})</script>"

    private fun mime(name: String) = when (name.substringAfterLast('.').lowercase()) {
        "html" -> "text/html"; "css" -> "text/css"; "js" -> "text/javascript"; "json" -> "application/json"; "svg" -> "image/svg+xml"; else -> "text/plain"
    }

    private fun handle(client: Socket) {
        client.use { c ->
            try {
                c.soTimeout = 5000
                val request = c.getInputStream().bufferedReader().readLine() ?: return
                val target = request.split(' ').getOrNull(1) ?: return
                if (target.startsWith("/__err?m=")) {
                    val problem = URLDecoder.decode(target.substringAfter('='), "UTF-8").take(200)
                    synchronized(problems) { if (problems.size < 10) problems.add(problem) }
                    onError?.invoke(problem)
                    return reply(c, "204 No Content", "text/plain", ByteArray(0))
                }
                val base = root?.canonicalFile ?: return
                val wanted = URLDecoder.decode(target.substringBefore('?'), "UTF-8").trimStart('/').ifEmpty { "index.html" }
                val file = File(base, wanted).canonicalFile
                if (!file.path.startsWith(base.path + File.separator) || !file.isFile) return reply(c, "404 Not Found", "text/plain", "not found".toByteArray())
                var body = file.readBytes()
                if (file.extension.equals("html", true)) body = (REPORT + String(body, Charsets.UTF_8)).toByteArray()
                reply(c, "200 OK", mime(file.name), body)
            } catch (e: Exception) { /* a browser that went away */ }
        }
    }

    private fun reply(c: Socket, status: String, type: String, body: ByteArray) {
        val out = c.getOutputStream()
        out.write("HTTP/1.1 $status\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(body)
        out.flush()
    }
}
