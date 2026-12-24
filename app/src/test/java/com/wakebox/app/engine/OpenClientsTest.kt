package com.wakebox.app.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class OpenClientsTest {

    @Test
    fun `closing frees a thread writing to a peer that stopped reading`() {
        val loopback = InetAddress.getLoopbackAddress()
        ServerSocket(0, 1, loopback).use { server ->
            Socket(loopback, server.localPort).use { _ ->
                val accepted = server.accept()
                val clients = OpenClients().apply { add(accepted) }
                val writer = thread(isDaemon = true) {
                    runCatching {
                        val chunk = ByteArray(64 * 1024)
                        while (true) accepted.getOutputStream().write(chunk)
                    }
                }
                writer.join(500)
                assertTrue("writer should be blocked", writer.isAlive)

                clients.closeAll()

                writer.join(5_000)
                assertFalse(writer.isAlive)
                assertTrue(accepted.isClosed)
            }
        }
    }
}
