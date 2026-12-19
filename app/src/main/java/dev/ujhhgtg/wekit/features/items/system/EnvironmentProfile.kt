package dev.ujhhgtg.wekit.features.items.system

/** One process-local view, shared by every hooked Java reader. Unknown keys pass through. */
object EnvironmentProfile {
    val settings = mapOf(
        "adb_enabled" to "0", "adb_wifi_enabled" to "0",
        "development_settings_enabled" to "0", "mock_location" to "0",
        "wait_for_debugger" to "0", "debug_app" to ""
    )
    val properties = mapOf(
        "ro.debuggable" to "0", "ro.secure" to "1", "service.adb.root" to "0",
        "init.svc.adbd" to "stopped", "ro.adb.secure" to "1",
        "ro.build.type" to "user", "ro.build.tags" to "release-keys",
        "ro.boot.verifiedbootstate" to "green", "ro.boot.flash.locked" to "1",
        "ro.boot.vbmeta.device_state" to "locked"
    )
    val buildFields = mapOf("TYPE" to "user", "TAGS" to "release-keys")
    val hiddenPackages = setOf(
        "com.topjohnwu.magisk", "me.weishu.kernelsu", "me.bmax.apatch",
        "eu.chainfire.supersu", "com.noshufou.android.su"
    )
    val rootPaths = setOf(
        "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su",
        "/system/sd/xbin/su", "/system/bin/failsafe/su", "/vendor/bin/su",
        "/data/adb/magisk", "/data/adb/ksu", "/data/adb/ap", "/sbin/.magisk"
    )

    // Lexical only: canonicalPath/exists would recurse into the hook or perform hot-path I/O.
    fun hidesFile(path: String): Boolean {
        if (!path.startsWith('/')) return false
        if (!path.contains("/../") && !path.contains("/./") && !path.contains("//") &&
            !path.endsWith("/..") && !path.endsWith("/.")) {
            return rootPaths.any { path == it || path.startsWith("$it/") }
        }
        val parts = ArrayList<String>()
        path.split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(part)
            }
        }
        val normalized = "/" + parts.joinToString("/")
        return rootPaths.any { normalized == it || normalized.startsWith("$it/") }
    }

    fun convert(value: String, type: Class<*>): Any? = when (type) {
        String::class.java -> value
        Int::class.javaPrimitiveType -> value.toIntOrNull()
        Long::class.javaPrimitiveType -> value.toLongOrNull()
        Float::class.javaPrimitiveType -> value.toFloatOrNull()
        Boolean::class.javaPrimitiveType -> when (value) {
            "1", "true", "y", "yes", "on" -> true
            "0", "false", "n", "no", "off" -> false
            else -> null
        }
        else -> null
    }
}
