package dev.ujhhgtg.wekit.features.items.beautify.theme2

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class Theme2AssetLeasesTest {
    @TempDir lateinit var root: File
    @Test fun `replacement disposal and committed changes preserve another dialog snapshot and preview`() {
        val original = File(root, "asset-00000000-0000-0000-0000-000000000001.png").apply { writeText("original") }
        var committed = setOf(original.name)
        val assets = Theme2AssetLeases(root) { committed }
        val first = assets.open(); val second = assets.open()
        val firstPreview = assets.create(first) { it.writeText("first") }.first
        assets.retain(first, setOf(firstPreview.name))
        val secondPreview = assets.create(second) { it.writeText("second") }.first
        assets.retain(second, setOf(original.name, secondPreview.name))
        val replacement = assets.create(first) { it.writeText("replacement") }.first
        assets.retain(first, setOf(replacement.name))
        assertFalse(firstPreview.exists()); assertTrue(secondPreview.exists())
        committed = setOf(replacement.name); assets.cleanup()
        assertTrue(original.exists()); assertTrue(secondPreview.exists())
        assets.close(first); assertTrue(replacement.exists())
        assets.close(second); assertFalse(original.exists()); assertFalse(secondPreview.exists())
        assertEquals(setOf(replacement.name), root.list()!!.toSet())
    }
    @Test fun `cancelled unobserved IO result and writer failure leave no private image`() {
        val assets = Theme2AssetLeases(root) { emptySet() }
        val lease = assets.open()
        val writerStarted = CountDownLatch(1); val allowWriter = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val writer = executor.submit<File> { assets.create(lease) { target ->
                target.writeText("written before coroutine publication")
                writerStarted.countDown(); check(allowWriter.await(5, TimeUnit.SECONDS))
            }.first }
            assertTrue(writerStarted.await(5, TimeUnit.SECONDS))
            // Disposal must return while provider IO is explicitly stalled.
            val disposer = executor.submit { assets.close(lease) }
            disposer.get(1, TimeUnit.SECONDS)
            assertFalse(writer.isDone)
            assets.initialize(); assets.cleanup()
            allowWriter.countDown()
            val closed = assertThrows(ExecutionException::class.java) { writer.get(5, TimeUnit.SECONDS) }
            assertInstanceOf(IllegalStateException::class.java, closed.cause)
            assertTrue(root.list().orEmpty().isEmpty())
            assertThrows(IllegalStateException::class.java) { assets.create(lease) { it.writeText("closed") } }
            val active = assets.open()
            assertThrows(IllegalArgumentException::class.java) { assets.create(active) { it.writeText("partial"); throw IllegalArgumentException("bad input") } }
            assets.close(active); assertTrue(root.list().orEmpty().isEmpty())
        } finally { allowWriter.countDown(); executor.shutdownNow() }
    }
    @Test fun `partial tab references survive cancel apply replacement disposal and reopen`() {
        val original = File(root, "asset-00000000-0000-0000-0000-000000000001.png").apply { writeText("committed") }
        var committed = setOf(original.name)
        val assets = Theme2AssetLeases(root) { committed }
        val first = assets.open(); val concurrent = assets.open()
        val otherPreview = assets.create(concurrent) { it.writeText("concurrent") }.first
        assets.retain(concurrent, listOf(original.name, otherPreview.name, "", "").toSet())
        val cancelled = assets.create(first) { it.writeText("cancelled") }.first
        assets.retain(first, listOf(cancelled.name, "", "", "").toSet())
        assets.retain(first, listOf(original.name, "", "", "").toSet())
        assertFalse(cancelled.exists()); assertTrue(original.exists()); assertTrue(otherPreview.exists())
        assets.close(first)
        val reopened = assets.open()
        val partial = assets.create(reopened) { it.writeText("applied partial") }.first
        assets.retain(reopened, listOf("", partial.name, "", "").toSet())
        committed = setOf(partial.name); assets.cleanup()
        val populated = List(4) { index -> assets.create(reopened) { it.writeText("replacement $index") }.first }
        assets.retain(reopened, populated.map { it.name }.toSet())
        assertTrue(partial.exists()); assertTrue(original.exists()); assertTrue(otherPreview.exists())
        assets.close(reopened)
        populated.forEach { assertFalse(it.exists()) }; assertTrue(partial.exists())
        assets.close(concurrent)
        assertFalse(original.exists()); assertFalse(otherPreview.exists())
        val final = assets.open()
        assertThrows(IllegalArgumentException::class.java) { assets.retain(final, setOf("../not-an-asset")) }
        assets.retain(final, listOf(partial.name, "", "", "").toSet()); assets.close(final)
        assertEquals(setOf(partial.name), root.list()!!.toSet())
    }
    @Test fun `closed stalled writers stay globally bounded and finalize after completion or failure`() {
        val assets = Theme2AssetLeases(root) { emptySet() }
        val started = CountDownLatch(4); val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val owners = List(4) { assets.open() }
            val writers = owners.mapIndexed { index, lease -> executor.submit<File> {
                assets.create(lease) { target ->
                    target.writeText("partial $index"); started.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    if (index == 0) throw IllegalArgumentException("provider failed")
                    target.appendText(" completed")
                }.first
            } }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            owners.forEach(assets::close)
            val replacement = assets.open()
            assertThrows(IllegalStateException::class.java) { assets.create(replacement) { it.writeText("overflow") } }
            assets.cleanup(); assertEquals(4, root.list()!!.size)
            release.countDown()
            writers.forEachIndexed { index, writer ->
                val failure = assertThrows(ExecutionException::class.java) { writer.get(5, TimeUnit.SECONDS) }
                assertInstanceOf(if (index == 0) IllegalArgumentException::class.java else IllegalStateException::class.java, failure.cause)
            }
            assertTrue(root.list().orEmpty().isEmpty())
            val accepted = assets.create(replacement) { it.writeText("slot released") }.first
            assets.close(replacement); assertFalse(accepted.exists())
        } finally { release.countDown(); executor.shutdownNow() }
    }
    @Test fun `first initialization recovers interrupted assets and staging but later reads preserve live owners`() {
        val keep = File(root, "asset-00000000-0000-0000-0000-000000000001.png").apply { writeText("committed") }
        File(root, "asset-00000000-0000-0000-0000-000000000002.png").writeText("interrupted")
        File(root, ".archive-stale").apply { mkdir(); resolve("part").writeText("partial") }
        File(root, ".pick-stale").writeText("partial")
        File(root, "unrelated").writeText("preserve")
        val assets = Theme2AssetLeases(root) { setOf(keep.name) }
        assets.initialize()
        assertEquals(setOf(keep.name, "unrelated"), root.list()!!.toSet())
        val owner = assets.open(); val image = assets.create(owner) { it.writeText("in flight") }.first
        assets.initialize(); assets.cleanup(); assertTrue(image.exists())
        assets.close(owner); assertFalse(image.exists()); assertTrue(keep.exists())
    }
    @Test fun `lease and in flight file caps bound repeated concurrent previews`() {
        val assets = Theme2AssetLeases(root) { emptySet() }
        val owners = List(4) { assets.open() }
        assertThrows(IllegalStateException::class.java) { assets.open() }
        repeat(8) { assets.create(owners.first()) { it.writeText("bounded") } }
        assertThrows(IllegalStateException::class.java) { assets.create(owners.first()) { it.writeText("overflow") } }
        assets.retain(owners.first(), emptySet()); assertTrue(root.list().orEmpty().isEmpty())
        owners.forEach(assets::close)
    }
}
