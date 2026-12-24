package com.wakebox.app.bridge

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class ConsumeRetainedTest {

    private val incoming = Channel<String>(Channel.UNLIMITED)
    private val log = mutableListOf<String>()

    @Test
    fun `every message in the window is handled before clearing`() = runTest {
        incoming.trySend("a")
        incoming.trySend("b")
        consumeRetained(incoming, 450L, handle = { log += it }, clear = { log += "clear" })
        assertEquals(listOf("a", "b", "clear"), log)
    }

    @Test
    fun `message arriving as the topic is cleared is still handled`() = runTest {
        incoming.trySend("a")
        var first = true
        consumeRetained(incoming, 450L, handle = { log += it }, clear = {
            log += "clear"
            if (first) incoming.trySend("b")
            first = false
        })
        assertEquals(listOf("a", "clear", "b", "clear"), log)
    }

    @Test
    fun `nothing is cleared when handling fails or nothing is pending`() = runTest {
        consumeRetained(incoming, 450L, handle = { log += it }, clear = { log += "clear" })
        incoming.trySend("a")
        runCatching {
            consumeRetained(incoming, 450L, handle = { throw IOException("disk full") }, clear = { log += "clear" })
        }
        assertEquals(emptyList<String>(), log)
    }
}
