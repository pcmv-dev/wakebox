package com.wakebox.app.bridge

import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeoutOrNull

private const val MAX_ROUNDS = 5

/**
 * Handles every message of a retained topic, then clears it. A message published just before the
 * clear is wiped from the broker but still arrives here, so keep listening until nothing is left.
 * If [handle] throws, nothing is cleared and the message is delivered again on the next poll.
 */
internal suspend fun consumeRetained(
    incoming: ReceiveChannel<String>,
    windowMs: Long,
    handle: suspend (String) -> Unit,
    clear: suspend () -> Unit
) {
    repeat(MAX_ROUNDS) {
        val batch = mutableListOf<String>()
        withTimeoutOrNull(windowMs) { for (message in incoming) batch += message }
        if (batch.isEmpty()) return
        batch.forEach { handle(it) }
        clear()
    }
}
