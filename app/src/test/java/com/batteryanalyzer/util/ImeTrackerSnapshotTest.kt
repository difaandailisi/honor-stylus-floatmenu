package com.batteryanalyzer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 745 IME 诊断解析器回归测试：样本取自 CGA-W00 真机 CRITICAL 快照 */
class ImeTrackerSnapshotTest {

    private val sample = """
      mImeTrackerService#History:
      #1583 TYPE_SHOW - STATUS_CANCEL - com.batteryanalyzer:88c0cb8 (100ms):
        startTime=2026-12-31 10:18:31.434 (timestamp=88391554) ORIGIN_CLIENT
        reason=SHOW_SOFT_INPUT_BY_INSETS_API PHASE_SERVER_ABORT_SHOW_IME_POST_LAYOUT
        userId=0 displayId=0
        requestWindowName=Window{bb3ef98 u0 com.batteryanalyzer/com.batteryanalyzer.MainActivity}
      #1584 TYPE_SHOW - STATUS_SUCCESS - com.batteryanalyzer:5213228a (439ms):
        startTime=2026-12-31 10:18:31.452 (timestamp=88391572) ORIGIN_SERVER
        reason=ATTACH_NEW_INPUT PHASE_CLIENT_ANIMATION_FINISHED_SHOW
        userId=0 displayId=0
        requestWindowName=Window{bb3ef98 u0 com.batteryanalyzer/com.batteryanalyzer.MainActivity}
      #1586 TYPE_SHOW - STATUS_TIMEOUT - com.batteryanalyzer:518714a3 (10001ms):
        startTime=2026-12-31 10:18:41.617 (timestamp=88401737) ORIGIN_SERVER
        reason=ATTACH_NEW_INPUT PHASE_SERVER_NOTIFY_IME_VISIBILITY_CHANGED_FROM_CLIENT lastProgressTime=2026-12-31 10:18:41.658
        userId=0 displayId=0
        requestWindowName=not set
    mCurClient=ClientState{5ef306 mUid=10284 mPid=18302 mSelfReportedDisplayId=0}
      mInputShown=false
    """.trimIndent()

    @Test
    fun `parses status reason origin and client state`() {
        val s = ImeTrackerSnapshot.parse(sample)
        assertEquals(3, s.traces.size)
        assertEquals(1584, s.traces[1].id)
        assertTrue(s.traces[1].isSuccess)
        assertEquals("ORIGIN_SERVER", s.traces[1].origin)
        assertEquals("ATTACH_NEW_INPUT PHASE_CLIENT_ANIMATION_FINISHED_SHOW", s.traces[1].reason)
        assertEquals(0, s.traces[1].displayId)
        assertFalse(s.traces[2].isSuccess)
        assertEquals("STATUS_TIMEOUT", s.traces[2].status)
        assertTrue(s.curClient.contains("mUid=10284"))
        assertFalse(s.inputShown)
    }

    @Test
    fun `afterId filters to only new traces after the 745 press`() {
        val s = ImeTrackerSnapshot.parse(sample, afterId = 1584)
        assertEquals(1, s.traces.size)
        assertEquals(1586, s.traces.single().id)
        assertEquals(1586, s.lastShowId)
    }

    @Test
    fun `empty dump yields empty summary`() {
        val s = ImeTrackerSnapshot.parse("")
        assertTrue(s.traces.isEmpty())
        assertEquals(-1, s.lastShowId)
        assertEquals("", s.curClient)
        assertFalse(s.inputShown)
    }

    @Test
    fun `parseInputShown extracts system authoritative state and stays null when missing`() {
        assertEquals(false, ImeTrackerSnapshot.parseInputShown(sample))
        assertEquals(true, ImeTrackerSnapshot.parseInputShown(sample.replace("mInputShown=false", "mInputShown=true")))
        assertEquals(null, ImeTrackerSnapshot.parseInputShown("mImeTrackerService#History:\n"))
        assertEquals(true, ImeTrackerSnapshot.parseInputShown("mInputShown=false\nmInputShown=true\n"))
    }
}
