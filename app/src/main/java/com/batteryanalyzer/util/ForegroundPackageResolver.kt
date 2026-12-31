package com.batteryanalyzer.util

import android.util.Log
import com.batteryanalyzer.keymap.KeyMappingService
import com.batteryanalyzer.keymap.ShizukuProcessRunner
import rikka.shizuku.Shizuku
import java.lang.reflect.Method

/**
 * 当前前台应用包名解析（供真笔手势屏蔽判定与设置页「添加当前应用」使用）。
 *
 * 双通道单一入口：
 * 1. 无障碍服务在线时直接读其 rootInActiveWindow.packageName，零额外进程开销；
 * 2. 未开启无障碍时降级走 Shizuku 瞬时命令读 topResumedActivity。
 *
 * 仅在手势命中或用户点击添加时低频调用，不进入 getevent 逐行热路径。
 */
object ForegroundPackageResolver {

    private const val TAG = "ForegroundPackageResolver"

    fun resolve(): String? {
        KeyMappingService.currentForegroundPackage()?.let { pkg ->
            return StylusAppExclusion.normalize(pkg).takeIf { it.isNotBlank() }
        }
        val method = shizukuNewProcess() ?: return null
        val result = ShizukuProcessRunner.run(
            method,
            arrayOf("/system/bin/sh", "-c", "dumpsys activity activities | grep -m1 topResumedActivity"),
        )
        if (!result.completed) return null
        return result.stdout.lineSequence()
            .mapNotNull(StylusAppExclusion::parseTopResumedPackage)
            .firstOrNull()
    }

    /** Shizuku 13.x 反射 newProcess（与 EvdevStream / KeyMappingManager 保持一致） */
    private fun shizukuNewProcess(): Method? = try {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        )
        method.isAccessible = true
        method
    } catch (t: Throwable) {
        Log.w(TAG, "Shizuku newProcess 反射失败: ${t.message}")
        null
    }
}
