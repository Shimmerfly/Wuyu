package dev.ujhhgtg.wekit.features.items.chat

import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Compatible register/pixel/count protocol, with bounded local storage and no location lookup.
 * Pixel requests are observations of image loading, not proof of human reading. */
class LocalReceiptServer(private val directory: File, val token: String) : Closeable {
    private val records = LinkedHashMap<String, JSONObject>()
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val pool = ThreadPoolExecutor(2, 4, 20, TimeUnit.SECONDS, ArrayBlockingQueue(32),
        { task -> Thread(task, "wuyu-receipt-http").apply { isDaemon = true } })
    private val listener = ServerSocket()
    @Volatile private var running = false
    @Volatile var publicBase = ""
    val localBase get() = "http://127.0.0.1:${listener.localPort}/$token"
    val port get() = listener.localPort

    init { require(token.matches(Regex("[a-f0-9]{48}"))) }

    fun start() {
        check(!running)
        directory.mkdirs()
        val saved = File(directory, "records.json")
        if (saved.exists()) {
            check(saved.length() <= 8 * 1024 * 1024) { "本机回执记录过大" }
            val rows = JSONArray(saved.readText())
            check(rows.length() <= 1000)
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                check(row.getString("id").matches(Regex("[a-f0-9]{64}")))
                check(row.getJSONArray("visitors").length() <= 100)
                records[row.getString("id")] = row
            }
        }
        listener.bind(java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 32)
        running = true
        Thread({
            while (running) {
                val socket = try { listener.accept() } catch (_: java.io.IOException) { break }
                sockets += socket
                try {
                    pool.execute {
                        try { socket.use(::serve) } finally { sockets -= socket }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    sockets -= socket; socket.close()
                }
            }
        }, "wuyu-receipt-listen").apply { isDaemon = true }.start()
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = 5000
        try {
            val input = socket.getInputStream().buffered()
            val request = line(input).split(' ')
            require(request.size == 3 && request[2].startsWith("HTTP/1."))
            val headers = mutableMapOf<String, String>()
            var total = 0
            while (true) {
                val value = line(input)
                total += value.length
                require(total <= 16 * 1024)
                if (value.isEmpty()) break
                val colon = value.indexOf(':'); require(colon > 0)
                val name = value.substring(0, colon).lowercase()
                require(name !in headers)
                headers[name] = value.substring(colon + 1).trim()
            }
            require("transfer-encoding" !in headers)
            val length = headers["content-length"]?.toInt() ?: 0
            require(length in 0..20 * 1024)
            val uri = URI(request[1].replace("&amp;", "&"))
            if (uri.rawPath?.startsWith("/$token/") != true) {
                respond(socket, 404, "application/json", "{}".toByteArray()); return
            }
            val path = uri.rawPath.removePrefix("/$token")
            if (headers["expect"].equals("100-continue", true)) {
                socket.getOutputStream().write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
                socket.getOutputStream().flush()
            }
            val body = ByteArray(length)
            var offset = 0
            while (offset < length) {
                val n = input.read(body, offset, length - offset)
                require(n > 0); offset += n
            }
            val query = uri.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.associate {
                val parts = it.split('=', limit = 2)
                URLDecoder.decode(parts[0], "UTF-8") to URLDecoder.decode(parts.getOrElse(1) { "" }, "UTF-8")
            }
            when {
                request[0] == "GET" && path == "/health" -> json(socket,
                    JSONObject().put("status", "ok").put("service", "wuyu-local-read-tracker"))
                request[0] == "POST" && path == "/register" -> {
                    val obj = JSONObject(String(body, Charsets.UTF_8))
                    val owner = obj.getString("wxId")
                    val content = obj.getString("content")
                    val created = obj.getLong("createTime")
                    require(owner.isNotBlank() && owner.toByteArray().size <= 128 && content.toByteArray().size <= 16 * 1024 && created > 0)
                    val id = digest("$owner\u0000$content\u0000$created")
                    synchronized(records) {
                        if (id !in records) {
                            check(records.size < 1000) { "本机回执记录已满" }
                            records[id] = JSONObject().put("id", id).put("owner", owner).put("created", created).put("visitors", JSONArray())
                            try { persist() } catch (error: Exception) { records.remove(id); throw error }
                        }
                    }
                    val base = publicBase.ifEmpty { localBase }
                    val pixel = "$base/pixel?wxId=${java.net.URLEncoder.encode(owner, "UTF-8")}&id=$id"
                    json(socket, JSONObject().put("success", true).put("id", id).put("wxId", owner).put("pixel_url", pixel).put("pixelUrl", pixel))
                }
                request[0] == "GET" && (path == "/pixel" || path == "/pixel.gif" || path == "/count") -> {
                    val id = query["id"].orEmpty(); val owner = query["wxId"].orEmpty()
                    require(id.matches(Regex("[a-f0-9]{64}")) && owner.length in 1..128)
                    val count = synchronized(records) {
                        val row = records[id]?.takeIf { it.getString("owner") == owner }
                        val visitors = row?.getJSONArray("visitors")
                        if (path != "/count" && visitors != null && visitors.length() < 100) {
                            val ip = headers["cf-connecting-ip"] ?: headers["x-forwarded-for"]?.substringBefore(',') ?: socket.inetAddress.hostAddress.orEmpty()
                            val visitor = digest("$token\u0000${ip.trim()}")
                            if ((0 until visitors.length()).none { visitors.getString(it) == visitor }) {
                                visitors.put(visitor)
                                try { persist() } catch (error: Exception) { visitors.remove(visitors.length() - 1); throw error }
                            }
                        }
                        visitors?.length() ?: 0
                    }
                    if (path == "/count") json(socket, JSONObject().put("success", true).put("count", count).put("msg_id", id))
                    else respond(socket, 200, "image/gif", PIXEL)
                }
                else -> respond(socket, 404, "application/json", "{}".toByteArray())
            }
        } catch (_: IllegalArgumentException) {
            runCatching { respond(socket, 400, "application/json", "{}".toByteArray()) }
        } catch (_: org.json.JSONException) {
            runCatching { respond(socket, 400, "application/json", "{}".toByteArray()) }
        } catch (_: Exception) {
            runCatching { respond(socket, 503, "application/json", "{}".toByteArray()) }
        }
    }

    private fun line(input: InputStream): String {
        val out = java.io.ByteArrayOutputStream()
        while (out.size() < 8192) {
            val next = input.read(); require(next >= 0)
            if (next == 10) return out.toString("US-ASCII").removeSuffix("\r")
            out.write(next)
        }
        throw IllegalArgumentException("HTTP line too long")
    }

    private fun persist() {
        val tmp = File(directory, "records.tmp")
        val data = JSONArray(records.values.toList()).toString().toByteArray()
        java.io.FileOutputStream(tmp).use { it.write(data); it.fd.sync() }
        java.nio.file.Files.move(tmp.toPath(), File(directory, "records.json").toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }

    private fun json(socket: Socket, obj: JSONObject) = respond(socket, 200, "application/json", obj.toString().toByteArray())
    private fun respond(socket: Socket, code: Int, type: String, data: ByteArray) {
        val out = socket.getOutputStream()
        out.write("HTTP/1.1 $code Result\r\nContent-Type: $type\r\nContent-Length: ${data.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(data); out.flush()
    }

    override fun close() {
        running = false
        listener.close()
        sockets.toList().forEach { runCatching { it.close() } }
        pool.shutdownNow()
    }

    companion object {
        fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        private val PIXEL = byteArrayOf(71,73,70,56,57,97,1,0,1,0,-128,0,0,0,0,0,-1,-1,-1,33,-7,4,1,0,0,0,0,44,0,0,0,0,1,0,1,0,0,2,1,68,0,59)
    }
}
