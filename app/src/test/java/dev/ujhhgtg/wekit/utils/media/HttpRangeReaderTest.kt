package dev.ujhhgtg.wekit.utils.media

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class HttpRangeReaderTest {
    private fun withServer(handler: (HttpExchange) -> Unit, action: (String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val workers = Executors.newCachedThreadPool()
        server.executor = workers
        server.createContext("/video") { exchange -> exchange.use { handler(it) } }
        server.start()
        try { action("http://127.0.0.1:${server.address.port}/video") }
        finally { server.stop(0); workers.shutdownNow() }
    }

    private fun HttpExchange.bytes(status: Int, data: ByteArray) {
        sendResponseHeaders(status, data.size.toLong())
        responseBody.write(data)
    }

    @Test fun readsForwardBackwardAndEofWithOneBoundedBlockAndEntityValidator() {
        val source = ByteArray(3000) { (it % 251).toByte() }
        val ranges = CopyOnWriteArrayList<String>()
        val validators = CopyOnWriteArrayList<String>()
        withServer({ request ->
            val range = request.requestHeaders.getFirst("Range")
            ranges += range
            validators += request.requestHeaders.getFirst("If-Match").orEmpty()
            val bounds = range.removePrefix("bytes=").split('-').map(String::toInt)
            val last = minOf(bounds[1], source.lastIndex)
            request.responseHeaders.add("Content-Range", "bytes ${bounds[0]}-$last/${source.size}")
            request.responseHeaders.add("ETag", "\"one\"")
            request.bytes(206, source.copyOfRange(bounds[0], last + 1))
        }) { address ->
            HttpRangeReader(address, 1024).use { reader ->
                val buffer = ByteArray(1024)
                assertEquals(100, reader.readAt(0, buffer, 7, 100))
                assertArrayEquals(source.copyOfRange(0, 100), buffer.copyOfRange(7, 107))
                assertEquals(100, reader.readAt(200, buffer, 0, 100))
                assertEquals(1, ranges.size)
                assertEquals(3000, reader.length)
                assertEquals(1000, reader.readAt(2000, buffer, 0, 1024))
                assertArrayEquals(source.copyOfRange(2000, 3000), buffer.copyOfRange(0, 1000))
                assertEquals(-1, reader.readAt(3000, buffer, 0, 1))
                assertEquals(2, ranges.size)
                assertEquals(8, reader.readAt(10, buffer, 0, 8))
                assertArrayEquals(source.copyOfRange(10, 18), buffer.copyOfRange(0, 8))
                assertEquals(listOf("bytes=0-1023", "bytes=2000-3023", "bytes=10-1033"), ranges)
                assertEquals(listOf("", "\"one\"", "\"one\""), validators)
            }
        }
    }

    @Test fun acceptsSmallWholeResponseButRejectsLargeServerIgnoringRange() {
        withServer({ it.bytes(200, byteArrayOf(1, 2, 3)) }) { address ->
            HttpRangeReader(address, 1024).use { reader ->
                val buffer = ByteArray(8)
                assertEquals(3, reader.readAt(0, buffer, 0, 8))
                assertEquals(3, reader.length)
                assertEquals(-1, reader.readAt(3, buffer, 0, 1))
            }
        }
        withServer({ it.bytes(200, ByteArray(4096)) }) { address ->
            HttpRangeReader(address, 1024).use { reader ->
                assertThrows(IOException::class.java) { reader.readAt(0, ByteArray(1), 0, 1) }
            }
        }
    }

    @Test fun rejectsWrongTruncatedAndOversizedRangesAndEncodedBodies() {
        for ((range, encoding) in listOf("bytes 2-3/100" to null, "bytes 0-2000/3000" to null,
            "bytes 0-999/1000" to null, "bytes 0-1/100" to "gzip", "bytes 0-1/1" to null)) {
            withServer({ request ->
                request.responseHeaders.add("Content-Range", range)
                if (encoding != null) request.responseHeaders.add("Content-Encoding", encoding)
                request.bytes(206, byteArrayOf(1, 2))
            }) { address ->
                HttpRangeReader(address, 1024).use { reader ->
                    assertThrows(IOException::class.java) { reader.readAt(0, ByteArray(1), 0, 1) }
                }
            }
        }
    }

    @Test fun refusesDifferentVersionsOfSameRemoteVideoDuringSeek() {
        val requests = AtomicInteger()
        withServer({ request ->
            val first = if (requests.getAndIncrement() == 0) 0 else 2048
            request.responseHeaders.add("Content-Range", "bytes $first-${first + 1023}/4096")
            request.responseHeaders.add("ETag", if (first == 0) "\"first\"" else "\"changed\"")
            request.bytes(206, ByteArray(1024))
        }) { address ->
            HttpRangeReader(address, 1024).use { reader ->
                val byte = ByteArray(1)
                assertEquals(1, reader.readAt(0, byte, 0, 1))
                assertThrows(IOException::class.java) { reader.readAt(2048, byte, 0, 1) }
            }
        }
    }

    @Test fun handles416WithoutInventingAnEndForAnInvalidRange() {
        withServer({ request ->
            request.responseHeaders.add("Content-Range", "bytes */30")
            request.bytes(416, byteArrayOf(1))
        }) { address ->
            HttpRangeReader(address, 1024).use { reader ->
                assertEquals(-1, reader.readAt(30, ByteArray(1), 0, 1))
                assertEquals(30, reader.length)
            }
            HttpRangeReader(address, 1024).use { reader ->
                assertThrows(IOException::class.java) { reader.readAt(0, ByteArray(1), 0, 1) }
            }
        }
    }

    @Test fun closeCancelsAnInFlightBodyAndRejectsLaterReads() {
        val entered = CountDownLatch(1)
        val finish = CountDownLatch(1)
        withServer({ request ->
            request.responseHeaders.add("Content-Range", "bytes 0-1023/4096")
            request.sendResponseHeaders(206, 1024)
            request.responseBody.write(1)
            request.responseBody.flush()
            entered.countDown()
            finish.await(4, TimeUnit.SECONDS)
        }) { address ->
            val worker = Executors.newSingleThreadExecutor()
            val reader = HttpRangeReader(address, 1024, 500)
            try {
                val read = worker.submit<Int> { reader.readAt(0, ByteArray(1), 0, 1) }
                assertTrue(entered.await(3, TimeUnit.SECONDS))
                reader.close()
                assertThrows(java.util.concurrent.ExecutionException::class.java) { read.get(3, TimeUnit.SECONDS) }
                assertThrows(IOException::class.java) { reader.readAt(0, ByteArray(1), 0, 1) }
            } finally { reader.close(); finish.countDown(); worker.shutdownNow() }
        }
    }

    @Test fun cameraThreadCancellationDoesNotWaitForAnInFlightSocketRead() {
        val entered = CountDownLatch(1)
        val finish = CountDownLatch(1)
        withServer({ request ->
            request.responseHeaders.add("Content-Range", "bytes 0-1023/4096")
            request.sendResponseHeaders(206, 1024)
            request.responseBody.write(1)
            request.responseBody.flush()
            entered.countDown()
            finish.await(5, TimeUnit.SECONDS)
        }) { address ->
            val workers = Executors.newFixedThreadPool(2)
            val reader = HttpRangeReader(address, 1024, 2000)
            try {
                val read = workers.submit<Int> { reader.readAt(0, ByteArray(1), 0, 1) }
                assertTrue(entered.await(3, TimeUnit.SECONDS))
                workers.submit { reader.cancel() }.get(1, TimeUnit.SECONDS)
                assertThrows(java.util.concurrent.ExecutionException::class.java) { read.get(4, TimeUnit.SECONDS) }
            } finally { finish.countDown(); reader.close(); workers.shutdownNow() }
        }
    }
}
