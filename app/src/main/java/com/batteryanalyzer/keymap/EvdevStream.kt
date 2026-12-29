package com.batteryanalyzer.keymap

import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.reflect.Method

/**
 * 共享的 Shizuku `getevent -t` 启动器（自学习监听与真笔监听共用）。
 *
 * ★ 真机实测根因（HONOR CGA-W00 / MagicOS）：
 *   1. 本机 `getevent` 的参数表是 `[device]`（单个设备），传入 2 个及以上
 *      `/dev/input/event*` 会直接打印 `Usage: getevent ...` 并立即退出；
 *      不带设备参数才会打开**所有**输入设备，并在每行前输出 `/dev/input/eventX:` 前缀。
 *   2. Shizuku 的 `newProcess()` 返回的是远程 Process 包装。在它上面调用
 *      `isAlive()` / `exitValue()` 会把服务端的 `IllegalThreadStateException:
 *      process hasn't exited` 直接透出（基类 `Process.isAlive()` 只捕获
 *      `IllegalThreadStateException`，远程包装抛出的异常类型不匹配），
 *      导致两个监听链路在启动宽限后统一报 `PROCESSHASNTEXITED`。
 *
 * 因此本入口的硬不变量：
 * - 只调用 [command] = `getevent -t`（无设备参数）；
 * - **绝不调用** `Process.isAlive()` / `exitValue()` / `waitFor()`：
 *   进程是否存活的唯一事实源是 `stdout.readLine()` 是否读到 EOF；
 * - 并发消费 stderr，避免报错填满管道把进程堵死；失败时把原始 stderr 透传到 UI。
 */
object EvdevStream {

    private const val TAG = "EvdevStream"
    private const val STARTUP_GRACE_MS = 400L
    private const val MAX_STDERR_CHARS = 4096

    /** 本机 getevent 只接受单个 [device]，故不带设备参数监控全部节点 */
    internal fun command(): Array<String> = arrayOf("getevent", "-t")

    class Started(
        val process: Process,
        val stdout: BufferedReader,
        val stderr: StringBuilder,
        val deviceCount: Int,
    ) {
        fun latestStderr(): String = stderr.toString().trim().take(320)

        /** 仅当 stdout 读到 EOF（进程确已退出）后调用，给出可诊断的失败原因 */
        fun exitReason(): String = formatExitReason(latestStderr())
    }

    internal fun formatExitReason(stderr: CharSequence?): String {
        val err = stderr?.toString()?.trim().orEmpty().take(320)
        return err.ifBlank { "底层 getevent 流已结束（可能被 EVIOCGRAB 抢占或权限不足）" }
    }

    /** 枚举 /dev/input/event* 节点，仅用于 UI 展示监控数量，不参与启动判定 */
    fun listDevices(method: Method): List<String> {
        val p = try {
            method.invoke(null, arrayOf("ls", "/dev/input"), null, null) as? Process
        } catch (_: Throwable) {
            return emptyList()
        } ?: return emptyList()
        val out = try { p.inputStream.bufferedReader().readText() } catch (_: Throwable) { "" }
        try { p.destroy() } catch (_: Throwable) {}
        return out.lineSequence()
            .map { "/dev/input/${it.trim()}" }
            .filter { Regex("^/dev/input/event\\d+$").matches(it) }
            .toList()
    }

    /** 统一等待启动宽限，供单测验证「不依赖进程状态查询」 */
    internal fun waitStartupGrace(): Boolean = try {
        Thread.sleep(STARTUP_GRACE_MS)
        true
    } catch (_: InterruptedException) {
        false
    }

    /** 启动底层 getevent；失败时抛 [IllegalStateException]，消息含原始 stderr。 */
    fun start(method: Method): Started {
        val p = try {
            method.invoke(null, command(), null, null) as? Process
        } catch (t: Throwable) {
            throw IllegalStateException("Shizuku newProcess 启动 getevent 失败: ${t.message}", t)
        } ?: throw IllegalStateException("Shizuku newProcess 返回空进程（Binder 可能已断开或未授权）")

        val stderr = StringBuilder()
        Thread {
            try {
                p.errorStream?.bufferedReader()?.useLines { lines ->
                    lines.forEach { line ->
                        if (stderr.length < MAX_STDERR_CHARS) stderr.append(line).append('\n')
                    }
                }
            } catch (_: Throwable) {}
        }.apply { isDaemon = true; name = "evdev-stderr"; start() }

        if (!waitStartupGrace()) {
            try { p.destroy() } catch (_: Throwable) {}
            throw IllegalStateException("启动被取消")
        }
        // ★ 关键：不调用 p.isAlive / p.exitValue / p.waitFor。
        // Shizuku RemoteProcess 的状态查询会抛 "process hasn't exited"，
        // 即使 getevent 已在正常运行。存活与否仅由调用方 readLine() 的 EOF 判断。
        val count = listDevices(method).size
        Log.i(TAG, "getevent 已启动（无设备参数，监控全部 $count 个节点）")
        return Started(p, BufferedReader(InputStreamReader(p.inputStream)), stderr, count)
    }

    /** 供调用方在需要主动结束时安全销毁进程，屏蔽 Shizuku 包装异常 */
    fun destroyQuietly(process: Process?) {
        try { process?.destroy() } catch (_: Throwable) {}
    }
}
