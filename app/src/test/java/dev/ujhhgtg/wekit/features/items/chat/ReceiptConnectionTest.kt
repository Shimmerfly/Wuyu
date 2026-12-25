package dev.ujhhgtg.wekit.features.items.chat

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ReceiptConnectionTest {
    private val probe = receiptCountRequest("https://example.com/team%20test", "user+a&b", "123")

    private fun response(body: String, status: Int = 200) = Response.Builder()
        .request(probe).protocol(Protocol.HTTP_1_1).code(status).message("test")
        .body(body.toResponseBody()).build()

    @Test
    fun `pasted API paths preserve proxy prefixes and ports without accepting credentials`() {
        assertEquals("https://example.com:8443/team%20test",
            receiptServerInput("  https://EXAMPLE.com:8443/team%20test/count/  "))
        assertEquals("https://example.com", receiptServerInput("https://example.com/health"))
        assertEquals("https://example.com/tenant", receiptServerInput("https://example.com/tenant/count/count/"))
        assertEquals("https://example.com/tenant/health", receiptServerInput("https://example.com/tenant/health/register"))
        assertNull(receiptServerInput("https://user:pass@example.com/health"))
        assertNull(receiptServerInput("https://example.com/register?token=private"))
        assertEquals("/team%20test/count", probe.url.encodedPath)
        assertEquals("user+a&b", probe.url.queryParameter("wxId"))
        assertEquals(2, probe.url.querySize)
    }

    @Test
    fun `probe and poll reject HTTP errors captive portals and contradictory replies`() {
        assertEquals(0, response("""{"count":0}""").use { it.receiptCount() })
        assertEquals(42, response("""{"success":true,"count":"42"}""").use { it.receiptCount() })
        val error = assertThrows(ReceiptHttpError::class.java) {
            response("""{"count":0}""", 403).use { it.receiptCount() }
        }
        assertEquals(403, error.code)
        for (body in listOf("<html>login</html>", "{}", """{"count":-1}""", """{"count":0.1}""",
            """{"count":5,"success":false}""", """{"count":[]}""", """{"count":0}""" + " ".repeat(8192))) {
            assertThrows(ReceiptProtocolError::class.java) { response(body).use { it.receiptCount() } }
        }
    }

    @Test
    fun `legacy API suffix is corrected once and a nested proxy directory survives reload`() {
        val legacy = """{"version":2,"thirdPartyUrl":"https://example.com/health/register","pollIntervalSecs":7}"""
        val expected = ReadReceiptsConfiguration("https://example.com/health", 7)
        val migrated = requireNotNull(ReadReceiptsConfigurationCodec.decode(legacy))
        assertEquals(expected, migrated)
        assertEquals(expected, ReadReceiptsConfigurationCodec.decode(ReadReceiptsConfigurationCodec.encode(migrated)))
    }

    @Test
    fun `connection probe works on the actual local server without creating a record`(@TempDir dir: File) = runBlocking {
        LocalReceiptServer(dir, "b".repeat(48)).use { server ->
            server.start()
            val base = requireNotNull(receiptServerInput(server.localBase + "/count/count/"))
            val request = receiptCountRequest(base, "wekit-health-check", "0".repeat(64))
            assertEquals(0, OkHttpClient().queryReceiptCount(request))
            assertEquals(false, File(dir, "records.json").exists())
        }
    }

    @Test
    fun `cancelling after headers closes a stalled count response`() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { listener ->
            val request = receiptCountRequest("http://127.0.0.1:${listener.localPort}", "probe", "0".repeat(64))
            val query = async(Dispatchers.IO) { OkHttpClient().newBuilder().retryOnConnectionFailure(false).build().queryReceiptCount(request) }
            withContext(Dispatchers.IO) {
                listener.soTimeout = 4000
                listener.accept().use { socket ->
                    socket.soTimeout = 3000
                    val reader = socket.getInputStream().bufferedReader()
                    while (!reader.readLine().isNullOrEmpty()) { }
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Length: 12\r\nConnection: close\r\n\r\n{".toByteArray())
                        flush()
                    }
                    withTimeout(2000) { query.cancelAndJoin() }
                    assertEquals(-1, reader.read())
                }
            }
        }
    }
}
