package com.batteryanalyzer.util

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyMappingGateTest {

    @Test
    fun masterDisabled_returnsEmptyRegardlessOfRules() {
        assertEquals(emptyList<String>(), KeyMappingGate.allowed(false, listOf("745", "755")))
    }

    @Test
    fun masterEnabled_returnsRulesUnchanged() {
        val rules = listOf("745", "755")
        assertEquals(rules, KeyMappingGate.allowed(true, rules))
    }

    @Test
    fun masterDisabled_withEmptyRules_stillEmpty() {
        assertEquals(emptyList<Int>(), KeyMappingGate.allowed(false, emptyList<Int>()))
    }

    @Test
    fun reEnableMaster_restoresSameRulesWithoutMutation() {
        val rules = listOf(745, 760)
        assertEquals(emptyList<Int>(), KeyMappingGate.allowed(false, rules))
        assertEquals(rules, KeyMappingGate.allowed(true, rules))
        assertEquals(2, rules.size)
    }
}
