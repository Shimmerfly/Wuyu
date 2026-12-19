package dev.ujhhgtg.wekit.features.items.scripting_java

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class JavaPluginResourcesTest {
    @Test fun `scopes clean in reverse order and cannot clean another plugin`() {
        val first = JavaPluginResources()
        val second = JavaPluginResources()
        val calls = mutableListOf<String>()
        first.track("hook") { calls += "first hook" }
        first.track("task") { calls += "first task"; error("cleanup failure") }
        second.track("hook") { calls += "second hook" }
        assertEquals(1, first.close().size)
        assertEquals(listOf("first task", "first hook"), calls)
        assertFalse(second.isClosed)
        assertEquals(emptyList<Throwable>(), first.close())
        second.close()
        assertEquals("second hook", calls.last())
    }

    @Test fun `finished resources are forgotten and late registrations cleaned immediately`() {
        val scope = JavaPluginResources()
        val calls = mutableListOf<String>()
        scope.track("done") { calls += "done" }
        scope.forget("done")
        scope.track("manual") { calls += "manual" }
        scope.release("manual")
        scope.release("manual")
        scope.close()
        assertFalse(scope.track("late") { calls += "late" })
        assertEquals(listOf("manual", "late"), calls)
    }
}
