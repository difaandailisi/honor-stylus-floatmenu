package com.batteryanalyzer.keymap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纯 JVM 回归测试：锁定底层 getevent 启动的两个真机根因。
 *
 * 1. 本机 getevent 只接受单个 [device]，必须不带设备参数启动；
 * 2. Shizuku RemoteProcess 的状态查询会抛 "process hasn't exited"，
 *    因此失败原因必须来自 stdout EOF + stderr，而不是进程状态 API。
 */
class EvdevStreamTest {

    @Test
    fun command_usesNoDeviceArguments() {
        val cmd = EvdevStream.command()
        assertEquals(2, cmd.size)
        assertEquals("getevent", cmd[0])
        assertEquals("-t", cmd[1])
    }

    @Test
    fun exitReason_prefersRawStderr() {
        assertEquals("Permission denied", EvdevStream.formatExitReason("Permission denied\n"))
    }

    @Test
    fun exitReason_fallsBackWhenStderrEmpty() {
        val reason = EvdevStream.formatExitReason("  \n ")
        assertTrue(reason.contains("EVIOCGRAB"))
    }
}
