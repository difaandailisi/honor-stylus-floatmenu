package com.batteryanalyzer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyCodeInputParserTest {

    @Test
    fun parsesDecimalAndNegative() {
        assertEquals(745, KeyCodeInputParser.parseNumeric("745"))
        assertEquals(-1, KeyCodeInputParser.parseNumeric("-1"))
        assertEquals(76, KeyCodeInputParser.parseNumeric("  76  "))
    }

    @Test
    fun parsesHex() {
        assertEquals(0x2E6, KeyCodeInputParser.parseNumeric("0x2E6"))
        assertEquals(255, KeyCodeInputParser.parseNumeric("0Xff"))
    }

    @Test
    fun parsesEmbeddedNumber() {
        assertEquals(123, KeyCodeInputParser.parseNumeric("KEYCODE_123"))
    }

    @Test
    fun overflowDecimalReturnsNull() {
        assertNull(KeyCodeInputParser.parseNumeric("99999999999999999999"))
    }

    @Test
    fun overflowHexReturnsNull() {
        assertNull(KeyCodeInputParser.parseNumeric("0xFFFFFFFFFFFFFFFF"))
    }

    @Test
    fun emptyOrNoDigitsReturnsNull() {
        assertNull(KeyCodeInputParser.parseNumeric(""))
        assertNull(KeyCodeInputParser.parseNumeric("KEYCODE_VOICE_INPUT"))
    }
}
