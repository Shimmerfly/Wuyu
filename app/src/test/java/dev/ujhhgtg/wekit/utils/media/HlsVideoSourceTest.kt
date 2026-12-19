package dev.ujhhgtg.wekit.utils.media

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class HlsVideoSourceTest {
    private fun server(handler: (HttpExchange) -> Unit, action: (String) -> Unit) {
        val host = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val pool = Executors.newCachedThreadPool()
        host.executor = pool
        host.createContext("/") { request -> request.use { handler(it) } }
        host.start()
        try { action("http://127.0.0.1:${host.address.port}") }
        finally { host.stop(0); pool.shutdownNow() }
    }
    private fun HttpExchange.reply(bytes: ByteArray, status: Int = 200, chunked: Boolean = false) {
        sendResponseHeaders(status, if (chunked) 0 else bytes.size.toLong()); responseBody.write(bytes)
    }
    private fun HttpExchange.text(value: String) = reply(value.toByteArray())
    private fun media(body: String, sequence: Int = 0, end: Boolean = true) =
        "#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:$sequence\n$body\n" + if (end) "#EXT-X-ENDLIST\n" else ""

    @Test fun followsMasterAndRedirectBasesLoopsVodAndSkipsLargeRegularFiles() {
        val higher = AtomicInteger()
        server({ request ->
            when (request.requestURI.path) {
                "/start" -> { request.responseHeaders.add("Location", "/base/master"); request.sendResponseHeaders(302, -1) }
                "/base/master" -> request.text("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nlow/list\n#EXT-X-STREAM-INF:BANDWIDTH=8000000\nhigh/list")
                "/base/low/list" -> request.text(media("#EXTINF:1,\none.ts\n#EXTINF:1,\ntwo.ts"))
                "/base/high/list" -> { higher.incrementAndGet(); request.reply(byteArrayOf(0), 500) }
                "/base/low/one.ts" -> request.reply(byteArrayOf(1, 2, 3), chunked = true)
                "/base/low/two.ts" -> request.reply(byteArrayOf(4, 5))
                "/file" -> { request.sendResponseHeaders(200, 1_000_000); runCatching { request.responseBody.write(ByteArray(1_000_000)) } }
                else -> request.reply(byteArrayOf(0), 404)
            }
        }) { address ->
            HlsVideoSource("$address/start").use {
                assertTrue(it.open())
                assertArrayEquals(byteArrayOf(1, 2, 3), it.next().bytes)
                assertArrayEquals(byteArrayOf(4, 5), it.next().bytes)
                assertArrayEquals(byteArrayOf(1, 2, 3), it.next().bytes)
            }
            assertEquals(0, higher.get())
            HlsVideoSource("$address/file").use { assertFalse(it.open()) }
        }
    }

    @Test fun combinesFmp4InitAndExactByteRanges() {
        server({ request ->
            if (request.requestURI.path == "/list") request.text(media("#EXT-X-MAP:URI=all,BYTERANGE=2@0\n#EXTINF:1,\n#EXT-X-BYTERANGE:3@2\nall\n#EXTINF:1,\n#EXT-X-BYTERANGE:2\nall"))
            else {
                val bounds = request.requestHeaders.getFirst("Range").removePrefix("bytes=").split('-').map(String::toInt)
                request.responseHeaders.add("Content-Range", "bytes ${bounds[0]}-${bounds[1]}/7")
                request.reply(ByteArray(7) { it.toByte() }.copyOfRange(bounds[0], bounds[1] + 1), 206)
            }
        }) { address ->
            HlsVideoSource("$address/list").use {
                assertTrue(it.open())
                assertArrayEquals(byteArrayOf(0, 1, 2, 3, 4), it.next().bytes)
                assertArrayEquals(byteArrayOf(0, 1, 5, 6), it.next().bytes)
            }
        }
    }

    @Test fun decryptsAes128SequenceIvAndExplicitIvIncludingInit() {
        val key = ByteArray(16) { (it + 1).toByte() }
        val payload = "fixture-media-payload".toByteArray()
        fun encrypted(last: Int): ByteArray {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16).apply { this[15] = last.toByte() }))
            return cipher.doFinal(payload)
        }
        server({ request ->
            when (request.requestURI.path) {
                "/list" -> request.text(media("#EXT-X-KEY:METHOD=AES-128,URI=key\n#EXTINF:1,\na\n#EXT-X-KEY:METHOD=AES-128,URI=key,IV=0xF0\n#EXT-X-MAP:URI=init\n#EXTINF:1,\nb", 23))
                "/key" -> request.reply(key)
                "/a" -> request.reply(encrypted(23))
                else -> request.reply(encrypted(240))
            }
        }) { address ->
            HlsVideoSource("$address/list").use {
                assertTrue(it.open())
                assertArrayEquals(payload, it.next().bytes)
                assertArrayEquals(payload + payload, it.next().bytes)
            }
        }
    }

    @Test fun refreshesLiveWithoutReplayingOldSegments() {
        val requests = AtomicInteger()
        server({ request ->
            if (request.requestURI.path == "/list") {
                val current = requests.getAndIncrement()
                request.text(if (current == 0) media("#EXTINF:1,\na", 12, false)
                    else media("#EXTINF:1,\na\n#EXTINF:1,\nb", 12, true))
            } else request.reply(request.requestURI.path.toByteArray())
        }) { address ->
            HlsVideoSource("$address/list").use {
                assertTrue(it.open()); assertEquals(12, it.next().sequence)
                assertEquals(13, it.next().sequence); assertEquals(2, requests.get())
                assertEquals(12, it.next().sequence)
            }
        }
    }

    @Test fun rejectsRedirectCyclesBadRangesOversizedResourcesAndHonorsCancel() {
        server({ request ->
            when (request.requestURI.path) {
                "/loop" -> { request.responseHeaders.add("Location", "/loop"); request.sendResponseHeaders(302, -1) }
                "/bad" -> request.text(media("#EXTINF:1,\n#EXT-X-BYTERANGE:2@0\nwrong"))
                "/wrong" -> { request.responseHeaders.add("Content-Range", "bytes 1-2/3"); request.reply(byteArrayOf(1, 2), 206) }
                "/large" -> request.text(media("#EXTINF:1,\nhuge"))
                "/huge" -> request.sendResponseHeaders(200, 20L * 1024 * 1024)
                else -> request.text(media("#EXTINF:1,\na"))
            }
        }) { address ->
            HlsVideoSource("$address/loop", 200).use { assertThrows(Exception::class.java) { it.open() } }
            for (name in listOf("bad", "large")) HlsVideoSource("$address/$name", 200).use {
                assertTrue(it.open()); assertThrows(Exception::class.java) { it.next() }
            }
            HlsVideoSource("$address/list").use {
                assertTrue(it.open()); it.cancel(); assertThrows(Exception::class.java) { it.next() }
            }
        }
    }

    @Test fun cancelsAStalledSegmentWithoutBlockingTheCaller() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        server({ request ->
            if (request.requestURI.path == "/list") request.text(media("#EXTINF:1,\nslow"))
            else {
                request.sendResponseHeaders(200, 100)
                request.responseBody.write(byteArrayOf(1)); request.responseBody.flush()
                entered.countDown(); release.await(3, TimeUnit.SECONDS)
            }
        }) { address ->
            val worker = Executors.newSingleThreadExecutor()
            try {
                HlsVideoSource("$address/list", 250).use { source ->
                    assertTrue(source.open())
                    val future = worker.submit<Boolean> { try { source.next(); false } catch (_: Exception) { true } }
                    assertTrue(entered.await(2, TimeUnit.SECONDS))
                    val start = System.nanoTime()
                    source.cancel()
                    assertTrue(System.nanoTime() - start < 100_000_000)
                    assertTrue(future.get(2, TimeUnit.SECONDS))
                }
            } finally { release.countDown(); worker.shutdownNow() }
        }
    }

    @Test fun detectsLiveWindowLossAndInvalidKeyLengthInsteadOfSilentlySkipping() {
        val refresh = AtomicInteger()
        server({ request ->
            when (request.requestURI.path) {
                "/live" -> request.text(media("#EXTINF:1,\na", if (refresh.getAndIncrement() == 0) 0 else 5, false))
                "/encrypted" -> request.text(media("#EXT-X-KEY:METHOD=AES-128,URI=key\n#EXTINF:1,\na"))
                "/key" -> request.reply(ByteArray(15))
                else -> request.reply(ByteArray(16))
            }
        }) { address ->
            HlsVideoSource("$address/live").use {
                assertTrue(it.open()); it.next()
                assertThrows(IllegalStateException::class.java) { it.next() }
            }
            HlsVideoSource("$address/encrypted").use {
                assertTrue(it.open()); assertThrows(IllegalArgumentException::class.java) { it.next() }
            }
        }
    }
}
