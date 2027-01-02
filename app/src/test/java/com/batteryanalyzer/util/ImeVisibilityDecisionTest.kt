package com.batteryanalyzer.util

import org.junit.Assert.assertEquals
import org.junit.Test

class ImeVisibilityDecisionTest {
    @Test
    fun systemMSInputShownIsAuthoritative() {
        assertEquals(ImeVisibility.SHOWN, ImeVisibilityDecision.resolve(
            imeWindow = false, heightVisible = false, systemShown = true
        ))
        assertEquals(ImeVisibility.HIDDEN, ImeVisibilityDecision.resolve(
            imeWindow = true, heightVisible = true, systemShown = false
        ))
    }

    @Test
    fun imeWindowShownWinsWhenSystemUnknown() {
        assertEquals(ImeVisibility.SHOWN, ImeVisibilityDecision.resolve(
            imeWindow = true, heightVisible = null, systemShown = null
        ))
    }

    @Test
    fun heightProbeResolvesWhenWindowTreeHidesIme() {
        // YOYO 全屏：窗口树不暴露 TYPE_INPUT_METHOD，但 IMM 高度 > 0
        assertEquals(ImeVisibility.SHOWN, ImeVisibilityDecision.resolve(
            imeWindow = false, heightVisible = true, systemShown = null
        ))
        assertEquals(ImeVisibility.HIDDEN, ImeVisibilityDecision.resolve(
            imeWindow = false, heightVisible = false, systemShown = null
        ))
    }

    @Test
    fun windowTreeFalseIsFallbackOnly() {
        assertEquals(ImeVisibility.HIDDEN, ImeVisibilityDecision.resolve(
            imeWindow = false, heightVisible = null, systemShown = null
        ))
    }

    @Test
    fun allUnknownNeverGuessesHidden() {
        assertEquals(ImeVisibility.UNKNOWN, ImeVisibilityDecision.resolve(
            imeWindow = null, heightVisible = null, systemShown = null
        ))
        assertEquals(null, ImeVisibilityDecision.asNullable(ImeVisibility.UNKNOWN))
    }

    @Test
    fun asNullableMapsKnownStates() {
        assertEquals(true, ImeVisibilityDecision.asNullable(ImeVisibility.SHOWN))
        assertEquals(false, ImeVisibilityDecision.asNullable(ImeVisibility.HIDDEN))
    }
}
