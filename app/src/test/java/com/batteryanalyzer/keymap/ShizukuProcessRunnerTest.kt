package com.batteryanalyzer.keymap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream

/**
 * 复现 Shizuku RemoteProcess 真机行为：任何进程状态查询都抛
 * `IllegalThreadStateException: process hasn't exited`，但 stdout 可正常读到 EOF。
 * 执行器必须完全不依赖这些状态 API。
 */
class ShizukuProcessRunnerTest {

    private class FakeRemoteProcess(
        private val out: String,
        private val err: String,
        private val onStateApi: () -> Unit,
    ) : Process() {
        override fun getOutputStream(): OutputStream = object : OutputStream() {
            override fun write(b: Int) {}
        }
        override fun getInputStream(): InputStream = out.byteInputStream()
        override fun getErrorStream(): InputStream = err.byteInputStream()
        override fun waitFor(): Int {
            onStateApi()
            throw IllegalThreadStateException("process hasn't exited")
        }
        override fun exitValue(): Int {
            onStateApi()
            throw IllegalThreadStateException("process hasn't exited")
        }
        override fun isAlive(): Boolean {
            onStateApi()
            throw IllegalThreadStateException("process hasn't exited")
        }
        override fun destroy() {}
    }

    private object FakeShizuku {
        var stateApiCalled = 0
        var lastCommand: Array<String>? = null
        var nextProcess: Process? = null

        @JvmStatic
        fun newProcess(cmd: Array<String>, env: Array<String>?, dir: String?): Process {
            lastCommand = cmd
            return nextProcess ?: error("no process prepared")
        }
    }

    private fun method() = FakeShizuku::class.java.getDeclaredMethod(
        "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
    )

    @Test
    fun readsStdoutWithoutTouchingProcessStateApi() {
        FakeShizuku.stateApiCalled = 0
        FakeShizuku.nextProcess = FakeRemoteProcess("pid=123\n", "", { FakeShizuku.stateApiCalled++ })
        val cmd = arrayOf("pidof", "honor_keymapd")
        val result = ShizukuProcessRunner.run(method(), cmd)
        assertTrue(result.completed)
        assertEquals("pid=123\n", result.stdout)
        assertEquals("", result.stderr)
        assertEquals(0, FakeShizuku.stateApiCalled)
        assertEquals(cmd.toList(), FakeShizuku.lastCommand?.toList())
    }

    @Test
    fun returnsUnsuccessfulWhenProcessCreationFails() {
        FakeShizuku.nextProcess = null
        val result = ShizukuProcessRunner.run(method(), arrayOf("input", "keyevent", "4"))
        assertFalse(result.completed)
        assertTrue(result.stderr.contains("newProcess"))
    }
}
