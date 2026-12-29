package com.batteryanalyzer.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceKeyMappingTest {

    private fun mapping(
        source: Int,
        target: Int = -1,
        action: String = DeviceKeyMapping.ACTION_KEY
    ) = DeviceKeyMapping(
        deviceId = 1,
        sourceKeyCode = source,
        targetKeyCode = target,
        actionType = action
    )

    @Test
    fun `key action requires both source and target`() {
        assertTrue(DeviceKeyMapping.isRuleReady(mapping(source = 30, target = 4)))
        assertFalse(DeviceKeyMapping.isRuleReady(mapping(source = 30)))
        assertFalse(DeviceKeyMapping.isRuleReady(mapping(source = -1, target = 4)))
    }

    @Test
    fun `soft keyboard action requires only source`() {
        assertTrue(DeviceKeyMapping.isRuleReady(
            mapping(source = 30, action = DeviceKeyMapping.ACTION_SHOW_SOFT_KEYBOARD)
        ))
        assertFalse(DeviceKeyMapping.isRuleReady(
            mapping(source = -1, action = DeviceKeyMapping.ACTION_SHOW_SOFT_KEYBOARD)
        ))
    }
}
