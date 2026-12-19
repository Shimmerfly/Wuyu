package dev.ujhhgtg.wekit.utils.crash

import java.util.Collections
import java.util.IdentityHashMap

/** Evidence labels, never a claim that a stack frame proves causality. */
object CrashClassification {
    fun describe(error: Throwable): String {
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = error
        var module = false
        var host = false
        var oom = false
        var nativeLink = false
        var inconsistentList = false
        while (current != null && seen.size < 24 && seen.add(current)) {
            oom = oom || current is OutOfMemoryError
            nativeLink = nativeLink || current is LinkageError
            inconsistentList = inconsistentList ||
                (current is IndexOutOfBoundsException && current.message.orEmpty().contains("Inconsistency detected"))
            current.stackTrace.forEach {
                module = module || it.className.startsWith("dev.ujhhgtg.wekit.")
                host = host || it.className.startsWith("com.tencent.mm.")
            }
            current = current.cause
        }
        val category = when {
            oom -> "内存耗尽"
            nativeLink -> "类或原生库链接异常"
            inconsistentList -> "列表数据与视图状态不一致"
            else -> "Java 未捕获异常"
        }
        val evidence = when {
            module && host -> "堆栈同时包含模块和微信"
            module -> "堆栈包含模块"
            host -> "可见堆栈包含微信，未见模块帧"
            else -> "可见堆栈没有明确归属"
        }
        return "$category；$evidence。此分类用于定位线索，根因需结合完整堆栈。"
    }
}
