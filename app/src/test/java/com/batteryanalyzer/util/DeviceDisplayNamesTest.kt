package com.batteryanalyzer.util

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceDisplayNamesTest {

    @Test
    fun `strips honor and huawei brand prefixes`() {
        assertEquals("Pencil", DeviceDisplayNames.shortName("HONOR Magic-Pencil"))
        assertEquals("Pencil 2", DeviceDisplayNames.shortName("HONOR_Magic-Pencil 2"))
        assertEquals("Pencil", DeviceDisplayNames.shortName("HUAWEI M-Pencil"))
        assertEquals("Pencil", DeviceDisplayNames.shortName("HUAWEI-M-Pencil"))
    }

    @Test
    fun `hides magic product brand and keeps generation`() {
        assertEquals("Pencil 2", DeviceDisplayNames.shortName("HONOR Magic-Pencil 2"))
        assertEquals("Pencil 3", DeviceDisplayNames.shortName("HONOR Magic-Pencil 3"))
        assertEquals("Pencil 2", DeviceDisplayNames.shortName("HUAWEI M-Pencil (2nd gen)"))
        assertEquals("Pencil 3", DeviceDisplayNames.shortName("Magic-Pencil 3rd gen"))
        assertEquals("Pencil Pro", DeviceDisplayNames.shortName("Magic-Pencil Pro"))
    }

    @Test
    fun `keeps brand when it is the entire name`() {
        assertEquals("HONOR", DeviceDisplayNames.shortName("HONOR"))
    }

    @Test
    fun `keeps unbranded names untouched`() {
        assertEquals("我的手写笔", DeviceDisplayNames.shortName("我的手写笔"))
        assertEquals("FreeBuds Pro", DeviceDisplayNames.shortName("FreeBuds Pro"))
        assertEquals("未连接", DeviceDisplayNames.shortName(null))
        assertEquals("未连接", DeviceDisplayNames.shortName("  "))
    }

    @Test
    fun `compact keeps product name intact after stripping brand`() {
        assertEquals("Pencil", DeviceDisplayNames.compact("HONOR Magic-Pencil"))
        assertEquals("Pencil 2", DeviceDisplayNames.compact("HONOR_Magic-Pencil 2"))
        assertEquals("FreeBuds Pro", DeviceDisplayNames.compact("FreeBuds Pro"))
    }

    @Test
    fun `compact truncates only overly long names`() {
        assertEquals("VeryLongStylus...", DeviceDisplayNames.compact("HONOR VeryLongStylusModelName"))
    }
}
