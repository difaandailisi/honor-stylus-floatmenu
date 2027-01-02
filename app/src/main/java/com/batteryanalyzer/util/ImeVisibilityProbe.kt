package com.batteryanalyzer.util

import android.content.Context
import android.util.Log
import android.view.inputmethod.InputMethodManager
import java.lang.reflect.Method

/**
 * 快速 IME 可见性探测：反射调用 `InputMethodManager.getInputMethodWindowVisibleHeight()`。
 *
 * 该隐藏 API 直接查询 IMM 的 IME 窗口高度（一次 Binder 调用，毫秒级），
 * 不依赖 280KB 的 `dumpsys input_method --dump-priority CRITICAL` 大快照，
 * 也不依赖无障碍窗口树暴露 `TYPE_INPUT_METHOD`。
 *
 * 返回 `null` 表示「探测不可用」，绝不解释为「软键盘未显示」。
 */
object ImeVisibilityProbe {
    private const val TAG = "ImeVisibilityProbe"
    private var cachedMethod: Method? = null
    private var methodChecked = false
    private var warnedOnce = false

    @Synchronized
    fun visibleHeightProbe(context: Context): Boolean? {
        val method = resolveMethod() ?: return null
        return try {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                ?: return null
            val height = method.invoke(imm) as? Int ?: return null
            height > 0
        } catch (e: Throwable) {
            if (!warnedOnce) {
                warnedOnce = true
                Log.w(TAG, "getInputMethodWindowVisibleHeight 调用失败: ${e.javaClass.simpleName}")
            }
            null
        }
    }

    @Synchronized
    private fun resolveMethod(): Method? {
        if (methodChecked) return cachedMethod
        methodChecked = true
        cachedMethod = try {
            InputMethodManager::class.java.getDeclaredMethod("getInputMethodWindowVisibleHeight")
                .apply { isAccessible = true }
        } catch (e: Throwable) {
            if (!warnedOnce) {
                warnedOnce = true
                Log.w(TAG, "getInputMethodWindowVisibleHeight 不存在: ${e.javaClass.simpleName}")
            }
            null
        }
        return cachedMethod
    }
}
