package dev.ujhhgtg.wekit.features.items.scripting_java

/** One interpreter generation owns one scope; late registrations are cleaned immediately. */
class JavaPluginResources {
    private val cleanup = LinkedHashMap<Any, () -> Unit>()
    @Volatile var isClosed = false
        private set

    fun track(key: Any, action: () -> Unit): Boolean = synchronized(this) {
        if (isClosed) {
            action()
            false
        } else {
            cleanup[key] = action
            true
        }
    }

    fun release(key: Any) {
        val action = synchronized(this) { cleanup.remove(key) }
        action?.invoke()
    }

    fun forget(key: Any) { synchronized(this) { cleanup.remove(key) } }

    fun close(): List<Throwable> {
        val actions = synchronized(this) {
            if (isClosed) return emptyList()
            isClosed = true
            cleanup.values.toList().asReversed().also { cleanup.clear() }
        }
        return actions.mapNotNull { runCatching(it).exceptionOrNull() }
    }
}
