package com.wakebox.app.bridge

import android.os.Build
import com.wakebox.app.data.ContractJson
import com.wakebox.app.model.AckPayload
import com.wakebox.app.model.Alarm
import com.wakebox.app.model.AlarmEventPayload
import com.wakebox.app.model.ExposedAlarmSensor
import com.wakebox.app.model.ExposedTimerSensor
import com.wakebox.app.model.HealthSnapshot
import com.wakebox.app.model.RemoteAlarmCommand
import com.wakebox.app.model.StateSnapshotPayload
import com.wakebox.app.model.WakeBoxSettings
import com.wakebox.app.model.WakeTimer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallback
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.UUID

class MqttHaBridge : HaBridge {

    override suspend fun publishDiscovery(
        settings: WakeBoxSettings,
        appVersion: String,
        exposedAlarms: List<ExposedAlarmSensor>,
        removedExposedSlugs: List<String>,
        exposedTimers: List<ExposedTimerSensor>,
        removedTimerSlugs: List<String>
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (settings.brokerHost.isBlank()) {
                return@withContext Result.failure(IllegalStateException("MQTT broker host not configured"))
            }
            runCatching {
                val deviceId = settings.normalizedDeviceId()
                val discoveryPrefix = settings.normalizedDiscoveryPrefix()
                val entityPrefix = settings.normalizedEntityPrefix()
                val deviceModel = Build.MODEL ?: "WakeBox Android"
                val basePayload = ContractJson.encodeDiscovery(
                    deviceId = deviceId,
                    appVersion = appVersion,
                    deviceName = settings.deviceName,
                    entityPrefix = entityPrefix,
                    deviceModel = deviceModel
                )
                val baseTopic = ContractJson.discoveryTopic(discoveryPrefix, deviceId)
                withClient(settings) { client ->
                    publishMessage(client, baseTopic, basePayload, retained = true)
                    exposedAlarms.take(Alarm.MAX_EXPOSED_HA_SENSORS).forEach { exposed ->
                        val sensorTopic = ContractJson.exposedAlarmDiscoveryTopic(discoveryPrefix, deviceId, exposed.slug)
                        val sensorPayload = ContractJson.encodeExposedAlarmDiscovery(
                            deviceId = deviceId,
                            appVersion = appVersion,
                            exposed = exposed,
                            deviceName = settings.deviceName,
                            entityPrefix = entityPrefix,
                            deviceModel = deviceModel
                        )
                        publishMessage(client, sensorTopic, sensorPayload, retained = true)
                    }
                    removedExposedSlugs.forEach { oldSlug ->
                        val removeTopic = ContractJson.exposedAlarmDiscoveryTopic(discoveryPrefix, deviceId, oldSlug)
                        publishMessage(client, removeTopic, "", retained = true)
                    }
                    exposedTimers.take(WakeTimer.MAX_EXPOSED_HA_SENSORS).forEach { exposed ->
                        val sensorTopic = ContractJson.exposedTimerDiscoveryTopic(discoveryPrefix, deviceId, exposed.slug)
                        val sensorPayload = ContractJson.encodeExposedTimerDiscovery(
                            deviceId = deviceId,
                            appVersion = appVersion,
                            exposed = exposed,
                            deviceName = settings.deviceName,
                            entityPrefix = entityPrefix,
                            deviceModel = deviceModel
                        )
                        publishMessage(client, sensorTopic, sensorPayload, retained = true)
                    }
                    removedTimerSlugs.forEach { oldSlug ->
                        val removeTopic = ContractJson.exposedTimerDiscoveryTopic(discoveryPrefix, deviceId, oldSlug)
                        publishMessage(client, removeTopic, "", retained = true)
                    }
                }
            }
        }

    override suspend fun clearDiscovery(
        settings: WakeBoxSettings,
        alarmSlugs: List<String>,
        timerSlugs: List<String>
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (settings.brokerHost.isBlank()) {
                return@withContext Result.success(Unit)
            }
            runCatching {
                val deviceId = settings.normalizedDeviceId()
                val discoveryPrefix = settings.normalizedDiscoveryPrefix()
                withClient(settings) { client ->
                    publishMessage(client, ContractJson.discoveryTopic(discoveryPrefix, deviceId), "", retained = true)
                    alarmSlugs.distinct().forEach { slug ->
                        publishMessage(client, ContractJson.exposedAlarmDiscoveryTopic(discoveryPrefix, deviceId, slug), "", retained = true)
                    }
                    timerSlugs.distinct().forEach { slug ->
                        publishMessage(client, ContractJson.exposedTimerDiscoveryTopic(discoveryPrefix, deviceId, slug), "", retained = true)
                    }
                }
            }
        }

    override suspend fun publishState(settings: WakeBoxSettings, state: StateSnapshotPayload): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (settings.brokerHost.isBlank()) {
                return@withContext Result.failure(IllegalStateException("MQTT broker host not configured"))
            }
            runCatching {
                val deviceId = settings.normalizedDeviceId()
                val payload = ContractJson.encodeState(state)
                withClient(settings) { client ->
                    publishMessage(client, ContractJson.stateTopic(deviceId), payload, retained = true)
                }
            }
        }

    override suspend fun publishHealth(settings: WakeBoxSettings, health: HealthSnapshot): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (settings.brokerHost.isBlank()) {
                return@withContext Result.failure(IllegalStateException("MQTT broker host not configured"))
            }
            runCatching {
                val deviceId = settings.normalizedDeviceId()
                val payload = ContractJson.encodeHealth(health)
                withClient(settings) { client ->
                    publishMessage(client, ContractJson.healthTopic(deviceId), payload, retained = true)
                }
            }
        }

    override suspend fun runRingHandshake(
        settings: WakeBoxSettings,
        ringEvent: AlarmEventPayload,
        statePayload: StateSnapshotPayload,
        ackTimeoutMs: Long
    ): HandshakeResult = withContext(Dispatchers.IO) {
        if (settings.brokerHost.isBlank()) {
            return@withContext HandshakeResult.BrokerUnreachable("Broker host not configured")
        }
        val deviceId = settings.normalizedDeviceId()
        val ackDeferred = CompletableDeferred<AckPayload>()
        val client = try {
            connectClient(settings)
        } catch (t: Throwable) {
            return@withContext HandshakeResult.BrokerUnreachable(t.message ?: "connect failed")
        }

        try {
            client.setCallback(object : MqttCallback {
                override fun connectionLost(cause: Throwable?) {
                    if (!ackDeferred.isCompleted) {
                        ackDeferred.cancel()
                    }
                }

                override fun messageArrived(topic: String?, message: MqttMessage?) {
                    val raw = message?.payload?.toString(Charsets.UTF_8) ?: return
                    val decoded = ContractJson.decodeAck(raw) ?: return
                    if (decoded.eventId == ringEvent.eventId && !ackDeferred.isCompleted) {
                        ackDeferred.complete(decoded)
                    }
                }

                override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
            })

            // Subscribe before publishing ring so fast HA responses cannot be missed.
            client.subscribe(ContractJson.ackTopic(deviceId), 1)
            publishMessage(
                client,
                ContractJson.stateTopic(deviceId),
                ContractJson.encodeState(statePayload),
                retained = true
            )
            publishMessage(
                client,
                ContractJson.eventTopic(deviceId),
                ContractJson.encodeEvent(ringEvent),
                retained = false
            )

            val ack = withTimeoutOrNull(ackTimeoutMs) { ackDeferred.await() }
                ?: return@withContext HandshakeResult.TimedOut

            if (ack.handled) {
                HandshakeResult.Acked(ack.reason)
            } else {
                HandshakeResult.Nacked(ack.reason.ifBlank { "nack" })
            }
        } catch (t: Throwable) {
            HandshakeResult.BrokerUnreachable(t.message ?: "handshake failed")
        } finally {
            closeQuietly(client)
        }
    }

    override suspend fun publishEventWithRetry(
        settings: WakeBoxSettings,
        event: AlarmEventPayload,
        statePayload: StateSnapshotPayload,
        retryWindowMs: Long
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (settings.brokerHost.isBlank()) {
            return@withContext Result.failure(IllegalStateException("MQTT broker host not configured"))
        }
        val deviceId = settings.normalizedDeviceId()
        val stateJson = ContractJson.encodeState(statePayload)
        val eventJson = ContractJson.encodeEvent(event)

        val deadline = System.currentTimeMillis() + retryWindowMs
        var backoffMs = 500L

        while (true) {
            val attempt = runCatching {
                withClient(settings) { client ->
                    publishMessage(client, ContractJson.stateTopic(deviceId), stateJson, retained = true)
                    publishMessage(client, ContractJson.eventTopic(deviceId), eventJson, retained = false)
                }
            }
            if (attempt.isSuccess) {
                return@withContext Result.success(Unit)
            }
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) {
                return@withContext Result.failure(
                    attempt.exceptionOrNull() ?: IllegalStateException("MQTT publish failed")
                )
            }
            delay(minOf(backoffMs, remaining))
            backoffMs = (backoffMs * 2L).coerceAtMost(2_500L)
        }

        @Suppress("UNREACHABLE_CODE")
        Result.failure(IllegalStateException("MQTT publish failed"))
    }

    override suspend fun testConnection(settings: WakeBoxSettings): Result<String> =
        withContext(Dispatchers.IO) {
            if (settings.brokerHost.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Enter an MQTT broker host first"))
            }
            runCatching {
                withClient(settings) { client ->
                    if (!client.isConnected) {
                        error("Not connected")
                    }
                }
                "Connected cleanly to ${settings.brokerUri}"
            }
        }

    override suspend fun consumeCommands(
        settings: WakeBoxSettings,
        apply: suspend (payload: String, commands: List<RemoteAlarmCommand>) -> Unit,
        cleared: suspend () -> Unit
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (settings.brokerHost.isBlank()) {
                return@withContext Result.success(Unit)
            }
            val topic = ContractJson.cmdTopic(settings.normalizedDeviceId())
            val incoming = Channel<String>(Channel.UNLIMITED)
            try {
                val client = connectClient(settings)
                try {
                    client.setCallback(object : MqttCallback {
                        override fun connectionLost(cause: Throwable?) {
                            incoming.close()
                        }

                        override fun messageArrived(msgTopic: String?, message: MqttMessage?) {
                            val raw = message?.payload?.toString(Charsets.UTF_8)
                            // Our own clear comes back as a blank message.
                            if (!raw.isNullOrBlank()) incoming.trySend(raw)
                        }

                        override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
                    })
                    client.subscribe(topic, 1)
                    consumeRetained(
                        incoming = incoming,
                        windowMs = COMMAND_WINDOW_MS,
                        handle = { apply(it, ContractJson.decodeCommands(it)) },
                        clear = {
                            publishMessage(client, topic, "", retained = true)
                            cleared()
                        }
                    )
                    Result.success(Unit)
                } finally {
                    closeQuietly(client)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    private fun connectClient(settings: WakeBoxSettings): MqttClient {
        val clientId = "wakebox_${settings.normalizedDeviceId()}_${UUID.randomUUID().toString().take(8)}"
        val client = MqttClient(settings.brokerUri, clientId, MemoryPersistence())
        val options = MqttConnectOptions().apply {
            isCleanSession = true
            connectionTimeout = CONNECT_TIMEOUT_SECONDS
            keepAliveInterval = 15
            if (settings.username.isNotBlank()) {
                userName = settings.username
                password = settings.password.toCharArray()
            }
        }
        // Paho waits forever by default. connectionTimeout only covers opening the socket, not a
        // broker that accepts it and never replies.
        client.timeToWait = CONNECT_TIMEOUT_SECONDS * 1_000L
        try {
            client.connect(options)
        } catch (t: Throwable) {
            runCatching { client.disconnectForcibly(0, 250) }
            runCatching { client.close(true) }
            throw t
        }
        client.timeToWait = OPERATION_TIMEOUT_MS
        return client
    }

    private inline fun withClient(settings: WakeBoxSettings, block: (MqttClient) -> Unit) {
        val client = connectClient(settings)
        try {
            block(client)
        } finally {
            closeQuietly(client)
        }
    }

    private fun publishMessage(client: MqttClient, topic: String, payload: String, retained: Boolean) {
        val message = MqttMessage(payload.toByteArray(Charsets.UTF_8)).apply {
            qos = 1
            isRetained = retained
        }
        client.publish(topic, message)
    }

    private fun closeQuietly(client: MqttClient) {
        runCatching {
            if (client.isConnected) client.disconnect(500)
        }.onFailure {
            runCatching { client.disconnectForcibly(250, 250) }
        }
        runCatching { client.close() }
    }

    companion object {
        private const val CONNECT_TIMEOUT_SECONDS = 3
        private const val OPERATION_TIMEOUT_MS = 2_000L
        private const val COMMAND_WINDOW_MS = 450L
    }
}
