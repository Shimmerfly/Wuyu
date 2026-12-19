package dev.ujhhgtg.wekit.features.items.chat

import org.json.JSONObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class LocalReceiptServerTest {
    @TempDir lateinit var directory: File
    private val token = "a".repeat(48)
    private fun request(url: String, body: String? = null, ip: String? = null): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 3000; c.readTimeout = 3000
        if (ip != null) c.setRequestProperty("CF-Connecting-IP", ip)
        if (body != null) {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        return try {
            c.responseCode to (if (c.responseCode < 400) c.inputStream else c.errorStream).bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
    private fun register(server: LocalReceiptServer): JSONObject {
        val response = request(server.localBase + "/register",
            JSONObject().put("wxId", "alice").put("content", "你好").put("createTime", 1700000000000L).toString())
        assertEquals(200, response.first)
        return JSONObject(response.second)
    }
    private fun count(server: LocalReceiptServer, id: String, owner: String = "alice") =
        JSONObject(request(server.localBase + "/count?wxId=$owner&id=$id").second).getInt("count")

    @Test fun registrationDoesNotCountAsReadingAndImagesDeduplicateByVisitor() {
        LocalReceiptServer(directory, token).use { s ->
            s.start()
            val row = register(s); val id = row.getString("id")
            assertEquals(id, register(s).getString("id"))
            assertEquals(0, count(s, id))
            val pixel = row.getString("pixel_url")
            assertEquals(200, request(pixel, ip = "192.0.2.1").first)
            request(pixel, ip = "192.0.2.1")
            assertEquals(1, count(s, id))
            request(pixel, ip = "192.0.2.2")
            assertEquals(2, count(s, id))
            assertEquals(0, count(s, id, "bob"))
        }
    }
    @Test fun wrongCapabilityMalformedAndOversizedRequestsAreRejected() {
        LocalReceiptServer(directory, token).use { s ->
            s.start()
            assertEquals(404, request("http://127.0.0.1:${s.port}/health").first)
            assertEquals(200, request(s.localBase + "/health").first)
            assertEquals(400, request(s.localBase + "/register", "{").first)
            assertEquals(400, request(s.localBase + "/register", " ".repeat(21 * 1024)).first)
        }
    }
    @Test fun recordsSurviveRestartWithoutSavingContentOrRawIp() {
        lateinit var id: String
        LocalReceiptServer(directory, token).use { s ->
            s.start(); val row = register(s); id = row.getString("id")
            request(row.getString("pixel_url"), ip = "192.0.2.41")
        }
        val stored = File(directory, "records.json").readText()
        assertFalse(stored.contains("你好")); assertFalse(stored.contains("192.0.2.41"))
        LocalReceiptServer(directory, token).use { s -> s.start(); assertEquals(1, count(s, id)) }
    }
    @Test fun concurrentImageRequestsDoNotDuplicateOrLoseStoredCount() {
        LocalReceiptServer(directory, token).use { s ->
            s.start(); val row = register(s)
            val pool = Executors.newFixedThreadPool(4)
            try {
                val futures = (1..12).map { pool.submit<Int> { request(row.getString("pixel_url"), ip = "192.0.2.5").first } }
                futures.forEach { assertEquals(200, it.get()) }
                assertEquals(1, count(s, row.getString("id")))
            } finally { pool.shutdownNow() }
        }
    }
    @Test fun unknownPixelDoesNotRegisterMessageAndHealthDoesNotCreateEvidence() {
        LocalReceiptServer(directory, token).use { s ->
            s.start()
            val id = "0".repeat(64)
            request(s.localBase + "/pixel?wxId=alice&id=$id", ip = "192.0.2.1")
            assertEquals(0, count(s, id))
            assertFalse(File(directory, "records.json").exists())
        }
    }
}
