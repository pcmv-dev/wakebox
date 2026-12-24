package com.wakebox.app.engine

import java.net.Socket

/**
 * Connections currently being served. Closing one is the only way to free a thread blocked writing
 * to a peer that stopped reading.
 */
internal class OpenClients {
    private val sockets = mutableSetOf<Socket>()

    @Synchronized
    fun add(socket: Socket) {
        sockets += socket
    }

    @Synchronized
    fun remove(socket: Socket) {
        sockets -= socket
    }

    @Synchronized
    fun closeAll() {
        sockets.forEach { runCatching { it.close() } }
        sockets.clear()
    }
}
