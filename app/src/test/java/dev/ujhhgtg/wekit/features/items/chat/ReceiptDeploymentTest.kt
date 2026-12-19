package dev.ujhhgtg.wekit.features.items.chat

import kotlinx.coroutines.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.ServerSocket

class ReceiptDeploymentTest {
    @TempDir lateinit var directory: File
    @Test fun splitOutputAndUnhyphenatedDomainsAreAccepted() {
        val output = ReceiptTunnelOutput()
        output.append("address https://example.trycloud")
        assertNull(output.address)
        output.append("flare.com |\n")
        assertEquals("https://example.trycloudflare.com", output.address)
    }
    @Test fun apiAndSpoofedDomainsAreIgnoredAcrossChunks() {
        val output = ReceiptTunnelOutput()
        output.append("https://api.trycloudflare.com\nhttps://fake.trycloudflare.com")
        output.append(".evil.test\nhttps://good-name.trycloudflare.com\n")
        assertEquals("https://good-name.trycloudflare.com", output.address)
    }
    @Test fun finalPartialLineAndBoundedRedactedDiagnostics() {
        val output = ReceiptTunnelOutput()
        repeat(100) { output.append("line $it\n") }
        output.append("ERR token=secret https://example.test/" + "a".repeat(48) + "/health")
        output.finish()
        val diagnostic = output.diagnostic()
        assertFalse(diagnostic.contains("secret"))
        assertFalse(diagnostic.contains("a".repeat(48)))
        assertFalse(diagnostic.contains("line 0\n"))
        assertTrue(diagnostic.contains("ERR"))
    }
    @Test fun actualLocalServerPassesBothProbesAndWrongTokenFails() = runBlocking {
        LocalReceiptServer(directory, "b".repeat(48)).use { server ->
            server.start()
            assertNull(ReceiptHealthProbe.local(server.localBase))
            assertNull(ReceiptHealthProbe.remote(server.localBase))
            assertNotNull(ReceiptHealthProbe.local("http://127.0.0.1:${server.port}/wrong"))
            assertEquals("HTTP 404", ReceiptHealthProbe.remote("http://127.0.0.1:${server.port}/wrong"))
        }
    }
    @Test fun genericSuccessfulPageIsNotHealthy() = runBlocking {
        ServerSocket(0).use { listener ->
            val worker = Thread {
                listener.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    while (!reader.readLine().isNullOrEmpty()) { }
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}".toByteArray())
                }
            }.apply { isDaemon = true; start() }
            assertTrue(ReceiptHealthProbe.remote("http://127.0.0.1:${listener.localPort}/token")!!.contains("身份不符"))
            worker.join(2000)
        }
    }
    @Test fun stalledRemoteRequestCanBeCancelledPromptly() = runBlocking {
        ServerSocket(0).use { listener ->
            val probe = async(Dispatchers.IO) { ReceiptHealthProbe.remote("http://127.0.0.1:${listener.localPort}/token") }
            val socket = withContext(Dispatchers.IO) { listener.soTimeout = 3000; listener.accept() }
            socket.use { withTimeout(2000) { probe.cancelAndJoin() } }
            assertTrue(probe.isCancelled)
        }
    }
}
