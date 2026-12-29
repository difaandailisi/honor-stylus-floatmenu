package com.batteryanalyzer.keymap

import java.lang.reflect.Method

/**
 * Shizuku `newProcess` 的统一执行器（纯 JVM，可单测）。
 *
 * ★ 硬不变量：绝不调用远程 Process 的 `isAlive()` / `exitValue()` / `waitFor()`。
 * Shizuku 服务端在这三个方法上会透出 `IllegalThreadStateException: process hasn't exited`，
 * 即便命令已经正常结束。唯一可靠的结束事实源是 stdout/stderr 读到 EOF。
 *
 * 适用于所有瞬时 Shell 命令（pidof / kill / input / settings / ls / cat）。
 * 常驻流（getevent -t）仍由 EvdevStream 管理。
 */
object ShizukuProcessRunner {

    data class Result(
        val stdout: String,
        val stderr: String,
        val completed: Boolean,
    ) {
        val combined: String get() = if (stderr.isBlank()) stdout else "$stdout\n$stderr"
    }

    fun run(method: Method, command: Array<String>): Result {
        val process = try {
            method.invoke(null, command, null, null) as? Process
        } catch (t: Throwable) {
            return Result("", "newProcess 调用失败: ${t.message}", false)
        } ?: return Result("", "newProcess 返回空进程", false)

        return try {
            val out = try {
                process.inputStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            } catch (_: Throwable) { "" }
            val err = try {
                process.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            } catch (_: Throwable) { "" }
            Result(out, err, true)
        } catch (t: Throwable) {
            Result("", t.message.orEmpty(), false)
        } finally {
            EvdevStream.destroyQuietly(process)
        }
    }
}
