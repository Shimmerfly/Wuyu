package dev.ujhhgtg.wekit.utils.crash

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CrashClassificationTest {
    @Test fun nestedCauseIncludesBothOriginsWithoutAttributingCausality() {
        val cause = OutOfMemoryError("heap").apply {
            stackTrace = arrayOf(StackTraceElement("com.tencent.mm.Chat", "bind", "Chat.java", 1))
        }
        val wrapped = RuntimeException(cause).apply {
            stackTrace = arrayOf(StackTraceElement("dev.ujhhgtg.wekit.Feature", "onBind", "Feature.kt", 1))
        }
        val text = CrashClassification.describe(wrapped)
        assertTrue(text.contains("内存耗尽"))
        assertTrue(text.contains("同时包含模块和微信"))
        assertTrue(text.contains("根因需结合完整堆栈"))
    }
    @Test fun cyclicCausesTerminateAndRetainEvidence() {
        val first = RuntimeException()
        val second = UnsatisfiedLinkError("lib").apply { initCause(first) }
        first.initCause(second)
        assertTrue(CrashClassification.describe(first).contains("链接异常"))
    }
    @Test fun listInconsistencyIsDistinctFromOrdinaryIndexError() {
        assertTrue(CrashClassification.describe(IndexOutOfBoundsException("Inconsistency detected"))
            .contains("列表数据与视图状态不一致"))
        assertTrue(CrashClassification.describe(IndexOutOfBoundsException("bad index"))
            .contains("Java 未捕获异常"))
    }
}
