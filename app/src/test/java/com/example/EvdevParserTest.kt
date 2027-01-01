/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example

import com.example.engine.EvdevParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EvdevParserTest {

    @Test
    fun parsesStandardMultiDeviceLabeledLine() {
        val event = EvdevParser.parseKeyLine(
            "[  1234.567890] /dev/input/event2: EV_KEY       KEY_VOLUMEUP         DOWN",
            source = "ROOT",
        )
        assertNotNull(event)
        assertEquals("/dev/input/event2", event!!.devicePath)
        assertEquals("KEY_VOLUMEUP", event.evdevName)
        assertEquals(115, event.evdevCode)
        assertEquals(1234.567890, event.kernelTimestampSec!!, 0.00001)
        assertTrue(event.isDown)
    }

    @Test
    fun parsesSingleDeviceOutputWithoutPathPrefix() {
        val event = EvdevParser.parseKeyLine(
            "[  1234.567890] EV_KEY       02e0                 DOWN",
            source = "ROOT",
            defaultDevicePath = "/dev/input/event6",
        )
        assertNotNull(event)
        assertEquals("/dev/input/event6", event!!.devicePath)
        assertEquals(0x02e0, event.evdevCode)
        assertEquals("KEY_0x02E0", event.evdevName)
        assertTrue(event.isDown)
    }

    @Test
    fun parsesVendorHexKeyWith0xPrefix() {
        val event = EvdevParser.parseKeyLine(
            "[  88.12] /dev/input/event5: EV_KEY 0x01fd 00000001",
            source = "ROOT",
        )
        assertNotNull(event)
        assertEquals(0x01fd, event!!.evdevCode)
        assertTrue(event.isDown)
    }

    @Test
    fun parsesRawNumericHexLine() {
        val event = EvdevParser.parseKeyLine(
            "[  10.5] /dev/input/event4: 0001 0250 00000001",
            source = "ROOT",
        )
        assertNotNull(event)
        assertEquals("/dev/input/event4", event!!.devicePath)
        assertEquals(0x0250, event.evdevCode)
        assertTrue(event.isDown)
    }

    @Test
    fun ignoresAutoRepeatAndSynLines() {
        assertNull(EvdevParser.parseKeyLine("/dev/input/event2: EV_KEY KEY_VOLUMEUP REPEAT", "ROOT"))
        assertNull(EvdevParser.parseKeyLine("/dev/input/event2: EV_SYN SYN_REPORT 00000000", "ROOT"))
        assertNull(EvdevParser.parseKeyLine("[  1.2] /dev/input/event2: 0001 0073 00000002", "ROOT"))
    }
}
