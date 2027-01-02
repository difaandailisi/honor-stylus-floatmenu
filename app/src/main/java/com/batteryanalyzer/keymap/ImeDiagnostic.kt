package com.batteryanalyzer.keymap

import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import com.batteryanalyzer.util.ImeTrackerSnapshot
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.util.concurrent.Executors

/**
 * 745 软键盘诊断（只观测，不改弹窗动作）。
 *
 * 通过进程内 `ServiceManager.getService("input_method")` + `IBinder.dumpAsync`
 * 按需读一次 CRITICAL 快照（不常驻轮询、不需要 adb 或 Shizuku），
 * 解析 `mImeTrackerService#History` 的 TYPE_SHOW 结果与 mCurClient / mInputShown，
 * 让「有时弹不出」变成可直接判定的系统事实。
 */
object ImeDiagnostic {
    private const val TAG = "ImeDiagnostic"
    private const val SETTLE_DELAY_MS = 350L
    // CGA-W00 上完整 CRITICAL 快照约 126KB / 2021 行，History 段位于约 880 行；
    // 250ms 经常在读到这里前就退出，导致日志恒为 recentShow=[] 的假阴性。
    private const val READ_TIMEOUT_MS = 2_500L
    private const val MAX_BYTES = 1024 * 1024

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ime-diag").apply { isDaemon = true }
    }

    /** 在 745 触发软键盘后调用：后台延迟结算并采集，不阻塞按键热路径 */
    fun scheduleAfterToggle() {
        executor.execute {
            try {
                Thread.sleep(SETTLE_DELAY_MS)
                val dump = dumpCritical()
                if (dump == null || dump.length < MIN_REAL_DUMP_BYTES) {
                    Log.d(TAG, "745 IME 诊断：进程内 CRITICAL 快照不可用(bytes=${dump?.length ?: -1})")
                    return@execute
                }
                val summary = ImeTrackerSnapshot.parse(dump)
                val recent = summary.traces.takeLast(8).joinToString(" | ") {
                    "#${it.id} ${it.status} ${it.packageName} (${it.durationMs}ms) ${it.reason}"
                }
                val line = "curClient=${summary.curClient} inputShown=${summary.inputShown} recentShow=[$recent]"
                Log.i(TAG, "745 IME 诊断: $line")
                KeyMappingLogger.logImeDiagnosis(line)
            } catch (e: Exception) {
                Log.w(TAG, "745 IME 诊断失败", e)
            }
        }
    }

    /**
     * 按需同步读取系统 `mInputShown`（严格有界超时，不常驻轮询）。
     * 只在无障碍窗口树未暴露 `TYPE_INPUT_METHOD` 窗口时作为交叉校验调用，
     * 避免 YOYO 浮窗大屏等宿主下把「已显示」误判为「未显示」而反复发 SHOW。
     */
    fun dumpInputShownSync(timeoutMs: Long = SYNC_READ_TIMEOUT_MS): Boolean? {
        val dump = dumpCritical(timeoutMs)
        if (dump != null && dump.length >= MIN_REAL_DUMP_BYTES) {
            return try {
                val shown = ImeTrackerSnapshot.parseInputShown(dump)
                Log.d(TAG, "同步读取 mInputShown=$shown (bytes=${dump.length}, 预算=${timeoutMs}ms)")
                shown
            } catch (_: Throwable) {
                null
            }
        }
        // 进程内 dumpAsync 缺少 DUMP 权限，实测只返回 133 字节拒绝文本；
        // 经 Shizuku 瞬时命令读系统 mInputShown，避免「未知」被猜成「隐藏」。
        val shown = dumpInputShownViaShizuku()
        Log.d(TAG, "Shizuku 读取 mInputShown=$shown (进程内bytes=${dump?.length ?: -1})")
        return shown
    }

    private fun dumpInputShownViaShizuku(): Boolean? = try {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        )
        method.isAccessible = true
        val result = ShizukuProcessRunner.run(
            method,
            arrayOf("/system/bin/sh", "-c", "dumpsys input_method --dump-priority CRITICAL | grep -m1 mInputShown"),
        )
        if (!result.completed) null else ImeTrackerSnapshot.parseInputShown(result.stdout)
    } catch (_: Throwable) {
        null
    }

    private fun dumpCritical(timeoutMs: Long = READ_TIMEOUT_MS): String? = try {
        val sm = Class.forName("android.os.ServiceManager")
        val binder = sm.getMethod("getService", String::class.java)
            .invoke(null, "input_method") as? IBinder ?: return null
        val pipe = ParcelFileDescriptor.createPipe()
        val readFd = pipe[0]
        val writeFd = pipe[1]
        val start = System.currentTimeMillis()
        try {
            binder.dumpAsync(writeFd.fileDescriptor, arrayOf("--dump-priority", "CRITICAL"))
            writeFd.close()
            val buf = ByteArray(8192)
            val out = ByteArrayOutputStream()
            FileInputStream(readFd.fileDescriptor).use { input ->
                while (System.currentTimeMillis() - start < timeoutMs && out.size() < MAX_BYTES) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
            val elapsed = System.currentTimeMillis() - start
            Log.d(TAG, "CRITICAL 快照读取完成: bytes=${out.size()}, elapsed=${elapsed}ms, budget=${timeoutMs}ms")
            out.toString("UTF-8")
        } finally {
            runCatching { readFd.close() }
            runCatching { writeFd.close() }
        }
    } catch (e: Throwable) {
        Log.w(TAG, "进程内读取 input_method CRITICAL 快照失败", e)
        null
    }

    private const val SYNC_READ_TIMEOUT_MS = 1_800L
    private const val MIN_REAL_DUMP_BYTES = 1_000
}
