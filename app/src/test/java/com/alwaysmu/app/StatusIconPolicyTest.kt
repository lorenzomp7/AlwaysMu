package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Test

class StatusIconPolicyTest {

    @Test
    fun `icona sempre presente, attivo o fermo`() {
        assertEquals(StatusIcon.ACTIVE, StatusIconPolicy.icon(enabled = true))
        assertEquals(StatusIcon.STOPPED, StatusIconPolicy.icon(enabled = false))
    }
}
