package com.claude.remote.core.hub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceSessionsTest {
    private fun session(device: String, name: String, online: Boolean = true) = HubSession(
        name = "$device/$name", project = "github.com/leo/webmux",
        device = device, deviceName = "Mac $device", online = online
    )

    private val all = listOf(
        session("mini", "webmux"), session("air", "webmux"),
        session("mini", "nas"), session("old", "webmux", online = false)
    )

    @Test fun `the same repo on two Macs is not mixed`() {
        val shown = all.onOneDevice(picked = null, currentSession = "mini/webmux")
        assertEquals("mini", shown.selected)
        assertEquals(listOf("mini/webmux", "mini/nas"), shown.sessions.map { it.name })
        assertEquals(listOf("air" to "Mac air", "mini" to "Mac mini"), shown.devices)
    }

    @Test fun `a picked Mac wins over the current session's`() {
        val shown = all.onOneDevice(picked = "air", currentSession = "mini/webmux")
        assertEquals(listOf("air/webmux"), shown.sessions.map { it.name })
    }

    @Test fun `a Mac that went offline falls back`() {
        assertEquals("mini", all.onOneDevice("old", "mini/webmux").selected)
        assertEquals("air", all.onOneDevice(null, "old/webmux").selected)
        assertNull(emptyList<HubSession>().onOneDevice("old", "old/webmux").selected)
    }
}
