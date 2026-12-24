package com.wakebox.app.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class AlarmSchedulerTest {

    private fun arm(canExact: Boolean, revoked: Boolean = false): List<String> {
        val calls = mutableListOf<String>()
        armExactOrInexact(
            canExact = canExact,
            exact = {
                if (revoked) throw SecurityException("revoked")
                calls += "exact"
            },
            inexact = { calls += "inexact" }
        )
        return calls
    }

    @Test
    fun `uses exact alarm when allowed and inexact otherwise`() {
        assertEquals(listOf("exact"), arm(canExact = true))
        assertEquals(listOf("inexact"), arm(canExact = false))
        assertEquals(listOf("inexact"), arm(canExact = true, revoked = true))
    }
}
