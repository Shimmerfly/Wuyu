package dev.ujhhgtg.wekit.utils

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TargetProcessesTest {
    @Test fun onlyExactHostNameIsTheMainProcess() {
        assertEquals(TargetProcess.MAIN, TargetProcesses.classify("com.tencent.mm", "com.tencent.mm"))
        for (name in listOf("unknown", "", "com.other.app", "com.other.app:appbrand0", "com.tencent.mm.clone")) {
            assertEquals(TargetProcess.OTHERS, TargetProcesses.classify(name, "com.tencent.mm"), name)
        }
    }

    @Test fun numberedWorkersAndIsolatedProcessesKeepTheirScope() {
        assertEquals(TargetProcess.APPBRAND, TargetProcesses.classify("com.tencent.mm:appbrand4", "com.tencent.mm"))
        assertEquals(TargetProcess.TOOLS, TargetProcesses.classify("com.tencent.mm:toolsmp", "com.tencent.mm"))
        assertEquals(TargetProcess.ISOLATED, TargetProcesses.classify("com.tencent.mm:isolated_process3", "com.tencent.mm"))
        assertEquals(TargetProcess.PUSH, TargetProcesses.classify("com.tencent.mm:push", "com.tencent.mm"))
        assertEquals(TargetProcess.OTHERS, TargetProcesses.classify("com.tencent.mm:", "com.tencent.mm"))
    }
}
