package com.batteryanalyzer.util

/**
 * `dumpsys input_method --dump-priority CRITICAL` 中 IME 跟踪历史的纯 JVM 解析器。
 *
 * 用途：745 触发软键盘后，只看系统记录的事实——
 * SHOW 是否发出、是 SUCCESS 还是 CANCEL/FAIL/TIMEOUT、失败 reason，
 * 以及 `mCurClient` / `mInputShown` 当前状态，避免凭猜测改弹窗动作。
 */
data class ImeShowTrace(
    val id: Int,
    val status: String,
    val packageName: String,
    val durationMs: Long,
    val reason: String,
    val origin: String,
    val displayId: Int,
    val requestWindowName: String
) {
    val isSuccess: Boolean get() = status == "STATUS_SUCCESS"
}

data class ImeSnapshotSummary(
    val traces: List<ImeShowTrace>,
    val curClient: String,
    val inputShown: Boolean
) {
    val lastShowId: Int get() = traces.lastOrNull()?.id ?: -1

    fun tracesAfter(afterId: Int): List<ImeShowTrace> =
        if (afterId <= 0) traces else traces.filter { it.id > afterId }
}

object ImeTrackerSnapshot {
    private val headerRegex = Regex(
        """^\s*#(\d+)\s+(TYPE_SHOW)\s+-\s+(STATUS_\w+)\s+-\s+([\w.$]+):[0-9a-f]+\s+\((\d+)ms\):"""
    )
    private val originRegex = Regex("""timestamp=\d+\)\s+(ORIGIN_\w+)""")
    private val reasonRegex = Regex("""^\s*reason=(.+)$""")
    private val displayRegex = Regex("""displayId=(-?\d+)""")
    private val windowRegex = Regex("""^\s*requestWindowName=(.+)$""")
    private val curClientRegex = Regex("""^\s*mCurClient=(.+)$""")
    private val inputShownRegex = Regex("""^\s*mInputShown=(true|false)""")

    /**
     * 只读提取系统 `mInputShown` 当前状态；未读到此字段时返回 null（不猜测为 false）。
     * 用于无障碍窗口树未暴露 `TYPE_INPUT_METHOD` 时交叉校验软键盘是否真的已显示。
     */
    fun parseInputShown(dump: String): Boolean? {
        var result: Boolean? = null
        dump.lineSequence().forEach { line ->
            inputShownRegex.find(line)?.let { result = it.groupValues[1] == "true" }
        }
        return result
    }

    fun parse(dump: String, afterId: Int = -1): ImeSnapshotSummary {
        val traces = mutableListOf<ImeShowTrace>()
        var curClient = ""
        var inputShown = false
        var id = -1
        var status = ""
        var pkg = ""
        var durationMs = 0L
        var reason = ""
        var origin = ""
        var displayId = 0
        var windowName = ""

        fun flush() {
            if (id >= 0) {
                traces.add(
                    ImeShowTrace(id, status, pkg, durationMs, reason, origin, displayId, windowName)
                )
            }
            id = -1
            status = ""
            pkg = ""
            durationMs = 0L
            reason = ""
            origin = ""
            displayId = 0
            windowName = ""
        }

        dump.lineSequence().forEach { line ->
            val m = headerRegex.find(line)
            if (m != null) {
                flush()
                id = m.groupValues[1].toIntOrNull() ?: -1
                status = m.groupValues[3]
                pkg = m.groupValues[4]
                durationMs = m.groupValues[5].toLongOrNull() ?: 0L
                return@forEach
            }
            if (id >= 0) {
                originRegex.find(line)?.let { origin = it.groupValues[1] }
                reasonRegex.find(line)?.let { reason = it.groupValues[1].trim() }
                displayRegex.find(line)?.let { displayId = it.groupValues[1].toIntOrNull() ?: 0 }
                windowRegex.find(line)?.let { windowName = it.groupValues[1].trim() }
            }
            // 全局状态行位于 History 末尾，此时最后一条 trace 尚未 flush
            curClientRegex.find(line)?.let { curClient = it.groupValues[1].trim() }
            inputShownRegex.find(line)?.let { inputShown = it.groupValues[1] == "true" }
        }
        flush()

        val ordered = traces.sortedBy { it.id }
        return ImeSnapshotSummary(
            traces = ordered.filter { it.id > afterId },
            curClient = curClient,
            inputShown = inputShown
        )
    }
}
