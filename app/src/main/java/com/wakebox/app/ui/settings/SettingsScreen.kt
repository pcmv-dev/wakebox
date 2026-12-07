package com.wakebox.app.ui.settings

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wakebox.app.BuildConfig
import com.wakebox.app.R
import com.wakebox.app.contract.MainUiState
import com.wakebox.app.contract.WakeBoxActions
import com.wakebox.app.model.HardwareButtonAction
import com.wakebox.app.model.WakeBoxSettings
import com.wakebox.app.ui.components.BackTitleBar
import com.wakebox.app.ui.components.OptionCard
import com.wakebox.app.ui.components.PageTitle
import com.wakebox.app.ui.components.PrimaryButton
import com.wakebox.app.ui.components.SectionLabel
import com.wakebox.app.ui.components.Stepper
import com.wakebox.app.ui.components.SwitchRow
import com.wakebox.app.ui.components.TonalButton
import com.wakebox.app.ui.components.WbCard
import com.wakebox.app.ui.components.WbTextField
import com.wakebox.app.ui.theme.Wb
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private enum class SettingsPage { CONNECTION, DEVICE, CLOCK, SOUND, SNOOZE, BUTTONS }

@Composable
fun SettingsScreen(state: MainUiState, actions: WakeBoxActions) {
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    BackHandler(enabled = page != null) { page = null }

    when (page) {
        null -> SettingsHome(state, actions) { page = it }
        SettingsPage.CONNECTION -> ConnectionPage(state, actions) { page = null }
        SettingsPage.DEVICE -> DevicePage(state, actions) { page = null }
        SettingsPage.CLOCK -> ClockPage(state, actions) { page = null }
        SettingsPage.SOUND -> SoundPage(state, actions) { page = null }
        SettingsPage.SNOOZE -> SnoozePage(state, actions) { page = null }
        SettingsPage.BUTTONS -> ButtonsPage(state, actions) { page = null }
    }
}

@Composable
private fun PageColumn(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) { content() }
}

// ---------- Home ----------

@Composable
private fun SettingsHome(state: MainUiState, actions: WakeBoxActions, open: (SettingsPage) -> Unit) {
    val s = state.settings
    val connection = if (s.brokerHost.isBlank()) "Offline mode" else "${s.brokerHost}:${s.brokerPort}"
    val tiles = listOf(
        Tile(SettingsPage.CONNECTION, Icons.AutoMirrored.Filled.Send, "Connection", connection),
        Tile(SettingsPage.DEVICE, Icons.Default.Phone, "Device", "${s.deviceName} · ${if (s.publishHaDiscovery) "MQTT Discovery" else "HA Integration"}"),
        Tile(SettingsPage.CLOCK, Icons.Default.DateRange, "Clock", "${if (s.use24HourFormat) "24-hour" else "12-hour"} · seconds ${if (s.showSeconds) "on" else "off"}"),
        Tile(SettingsPage.SOUND, Icons.Default.Notifications, "Sound", "Volume ${s.alarmVolumePct}%"),
        Tile(SettingsPage.SNOOZE, Icons.Default.Refresh, "Snooze", "${s.defaultSnoozeMinutes} min · escalate after ${s.defaultEscalationMinutes}"),
        Tile(SettingsPage.BUTTONS, Icons.Default.Edit, "Buttons", "Volume: ${s.volumeButtonAction.label}")
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PageTitle("Settings")
        Spacer(Modifier.height(4.dp))
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { tile ->
                    WbCard(modifier = Modifier.weight(1f), onClick = { open(tile.page) }) {
                        Icon(tile.icon, contentDescription = null, tint = Wb.Accent)
                        Text(tile.title, color = Wb.Text, fontSize = 16.sp, modifier = Modifier.padding(top = 8.dp))
                        Text(tile.summary, color = Wb.TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        BackupSection(actions)
        AboutSection()
    }
}

@Composable
private fun BackupSection(actions: WakeBoxActions) {
    val context = LocalContext.current
    var backupStatus by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(actions.exportBackupJson().toByteArray(Charsets.UTF_8))
            } ?: error("Unable to open destination file")
        }.onSuccess {
            backupStatus = "Backup exported"
        }.onFailure {
            backupStatus = "Export failed: ${it.message ?: "unknown"}"
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader(Charsets.UTF_8).readText()
            } ?: error("Unable to read backup file")
        }.onSuccess { raw ->
            actions.importBackupJson(raw) { msg -> backupStatus = msg }
        }.onFailure {
            backupStatus = "Import failed: ${it.message ?: "unknown"}"
        }
    }

    SectionLabel("Backup & Restore", modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
    WbCard {
        Text(
            "Save your MQTT settings, alarms, and timers to a JSON file, or restore them on a new phone.",
            color = Wb.TextSecondary,
            fontSize = 12.sp
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 10.dp)
        ) {
            TonalButton("Export JSON", onClick = { exportLauncher.launch("wakebox-backup.json") })
            TonalButton("Import JSON", onClick = { importLauncher.launch(arrayOf("application/json", "text/*")) })
        }
        backupStatus?.let { status ->
            Text(
                text = status,
                color = if (status.startsWith("Export failed") || status.startsWith("Import failed")) Wb.Bad else Wb.Ok,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

@Composable
private fun AboutSection() {
    val uriHandler = LocalUriHandler.current
    val openUrl: (String) -> Unit = { url -> runCatching { uriHandler.openUri(url) } }

    SectionLabel("About", modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
    WbCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("WakeBox", color = Wb.Text, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                Text(
                    "Home Assistant MQTT alarm & timer",
                    color = Wb.TextSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Text(
                "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                color = Wb.Accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }

        HorizontalDivider(
            color = Wb.OutlineSoft,
            modifier = Modifier.padding(vertical = 12.dp)
        )

        AboutLinkRow(
            painter = painterResource(R.drawable.ic_github),
            title = "GitHub",
            subtitle = "pcmv-dev/wakebox",
            onClick = { openUrl("https://github.com/pcmv-dev/wakebox") }
        )
        AboutLinkRow(
            painter = rememberVectorPainter(Icons.Default.Build),
            title = "Home Assistant Blueprint",
            subtitle = "Import the WakeBox alarm & timer handler",
            onClick = { openUrl("https://github.com/pcmv-dev/wakebox/blob/main/ha-blueprint/wakebox_alarm_handler.yaml") }
        )
        AboutLinkRow(
            painter = rememberVectorPainter(Icons.Default.Info),
            title = "Releases & Changelog",
            subtitle = "Latest builds & Obtainium updates",
            onClick = { openUrl("https://github.com/pcmv-dev/wakebox/releases") }
        )
        AboutLinkRow(
            painter = rememberVectorPainter(Icons.Default.Warning),
            title = "Report an Issue",
            subtitle = "Bug reports & feature requests",
            onClick = { openUrl("https://github.com/pcmv-dev/wakebox/issues") }
        )
    }
}

@Composable
private fun AboutLinkRow(
    painter: Painter,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = painter,
            contentDescription = null,
            tint = Wb.Text,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Wb.Text, fontSize = 14.sp)
            Text(subtitle, color = Wb.TextSecondary, fontSize = 12.sp)
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = Wb.TextSecondary
        )
    }
}

private data class Tile(val page: SettingsPage, val icon: ImageVector, val title: String, val summary: String)

// ---------- Connection ----------

@Composable
private fun ConnectionPage(state: MainUiState, actions: WakeBoxActions, onBack: () -> Unit) {
    val cur = state.settings
    var host by remember(cur) { mutableStateOf(cur.brokerHost) }
    var port by remember(cur) { mutableStateOf(cur.brokerPort.toString()) }
    var useTls by remember(cur) { mutableStateOf(cur.useTls) }
    var user by remember(cur) { mutableStateOf(cur.username) }
    var pass by remember(cur) { mutableStateOf(cur.password) }
    var allowOffWifi by remember(cur) { mutableStateOf(cur.allowMqttOffWifi) }
    var showPass by remember { mutableStateOf(false) }

    val defaultPort = if (useTls) 8883 else 1883
    val draft = cur.copy(
        brokerHost = host.trim(),
        brokerPort = (port.toIntOrNull() ?: defaultPort).coerceIn(1, 65535),
        useTls = useTls,
        username = user.trim(),
        password = pass,
        allowMqttOffWifi = allowOffWifi
    )
    val dirty = draft != cur

    PageColumn {
        BackTitleBar("Connection", onBack)
        WbTextField(
            label = "Broker host",
            value = host,
            onValueChange = { host = it },
            placeholder = "192.168.1.50",
            supportingText = "Leave blank to run offline"
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            WbTextField(
                label = "Port",
                value = port,
                onValueChange = { port = it.filter(Char::isDigit) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
            WbTextField(
                label = "Username",
                value = user,
                onValueChange = { user = it },
                modifier = Modifier.weight(2f)
            )
        }
        WbTextField(
            label = "Password",
            value = pass,
            onValueChange = { pass = it },
            visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { showPass = !showPass }) {
                    Text(if (showPass) "Hide" else "Show", color = Wb.Accent)
                }
            }
        )
        SwitchRow(
            title = "Use TLS",
            checked = useTls,
            onChange = { checked ->
                useTls = checked
                if (checked && port == "1883") port = "8883"
                if (!checked && port == "8883") port = "1883"
            }
        )
        SwitchRow(
            title = "Allow MQTT off Wi-Fi",
            subtitle = "For VPN or cellular. Exclude WakeBox from split tunneling to reach a LAN broker.",
            checked = allowOffWifi,
            onChange = { allowOffWifi = it }
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton("Save", onClick = { actions.updateSettings(draft) }, enabled = dirty)
            TonalButton("Test connection", onClick = actions::testMqttConnection, enabled = !dirty)
        }
        if (dirty) {
            Text("Save your changes before testing.", color = Wb.TextSecondary, fontSize = 12.sp)
        }
        state.testConnectionStatus?.let { result ->
            val good = result.contains("success", ignoreCase = true) ||
                result.contains("connected", ignoreCase = true) && !result.contains("not", ignoreCase = true)
            WbCard(container = if (good) Wb.OkContainer else Wb.Surface) {
                Text(result, color = if (good) Wb.Ok else Wb.Warn, fontSize = 14.sp)
            }
        }
    }
}

// ---------- Device (HA identity) ----------

@Composable
private fun DevicePage(state: MainUiState, actions: WakeBoxActions, onBack: () -> Unit) {
    val cur = state.settings
    var name by remember(cur) { mutableStateOf(cur.deviceName) }
    var discovery by remember(cur) { mutableStateOf(cur.discoveryPrefix) }
    var entity by remember(cur) { mutableStateOf(cur.entityIdPrefix) }
    var publishDiscovery by remember(cur) { mutableStateOf(cur.publishHaDiscovery) }
    var ack by remember(cur) { mutableStateOf(cur.ackTimeoutMs.toString()) }
    var advancedOpen by rememberSaveable { mutableStateOf(false) }

    val draft = cur.copy(
        deviceName = name.trim().ifBlank { "WakeBox" },
        discoveryPrefix = discovery.trim().ifBlank { "homeassistant" },
        entityIdPrefix = entity.trim().ifBlank { "wakebox" },
        publishHaDiscovery = publishDiscovery,
        ackTimeoutMs = (ack.toLongOrNull() ?: 8_000L).coerceIn(1_000L, 30_000L)
    )

    PageColumn {
        BackTitleBar("Device", onBack)
        WbTextField(
            label = "HA device name",
            value = name,
            onValueChange = { name = it },
            supportingText = "How this phone appears in Home Assistant"
        )
        WbCard {
            Text("Device ID", color = Wb.TextSecondary, fontSize = 12.sp)
            Text(Build.MODEL ?: "Phone", color = Wb.Text, fontSize = 16.sp)
            Text(
                "Set from your phone model: ${cur.normalizedDeviceId()}. It can't be changed.",
                color = Wb.TextSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        SectionLabel("Home Assistant Mode")
        OptionCard(
            title = "WakeBox HA Integration (Recommended)",
            subtitle = "Uses the WakeBox custom integration for 2-way switch/time entities. Switching here clears any old MQTT Discovery device.",
            selected = !publishDiscovery,
            onClick = { publishDiscovery = false }
        )
        OptionCard(
            title = "MQTT Discovery Only",
            subtitle = "No custom integration needed. Auto-creates read-only sensors via Home Assistant's built-in MQTT integration.",
            selected = publishDiscovery,
            onClick = { publishDiscovery = true }
        )
        WbCard(onClick = { advancedOpen = !advancedOpen }) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Advanced", color = Wb.Text, fontSize = 16.sp)
                Text(if (advancedOpen) "Hide" else "Show", color = Wb.Accent, fontSize = 14.sp)
            }
            Text(
                "Discovery prefix, entity prefix, ACK timeout",
                color = Wb.TextSecondary,
                fontSize = 12.sp
            )
        }
        if (advancedOpen) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WbTextField("Discovery prefix", discovery, { discovery = it }, Modifier.weight(1f))
                WbTextField("Entity prefix", entity, { entity = it }, Modifier.weight(1f))
            }
            Text(
                "Changing the entity prefix renames your Home Assistant entities.",
                color = Wb.Warn,
                fontSize = 12.sp
            )
            WbTextField(
                label = "ACK timeout (ms)",
                value = ack,
                onValueChange = { ack = it.filter(Char::isDigit) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = "How long to wait for Home Assistant before the phone rings"
            )
        }
        PrimaryButton("Save", onClick = { actions.updateSettings(draft) }, enabled = draft != cur)
    }
}

// ---------- Clock ----------

@Composable
private fun ClockPage(state: MainUiState, actions: WakeBoxActions, onBack: () -> Unit) {
    val cur = state.settings
    val sample = LocalTime.of(7, 44, 12)
    val pattern = when {
        cur.use24HourFormat && cur.showSeconds -> "HH:mm:ss"
        cur.use24HourFormat -> "HH:mm"
        cur.showSeconds -> "h:mm:ss a"
        else -> "h:mm a"
    }
    PageColumn {
        BackTitleBar("Clock", onBack)
        WbCard {
            Text("Preview", color = Wb.TextSecondary, fontSize = 12.sp)
            Text(
                sample.format(DateTimeFormatter.ofPattern(pattern, Locale.US)),
                color = Wb.Text,
                fontSize = 40.sp
            )
        }
        WbCard {
            SwitchRow(
                title = "24-hour clock",
                subtitle = "Off uses 12-hour with AM and PM",
                checked = cur.use24HourFormat,
                onChange = { actions.updateSettings(cur.copy(use24HourFormat = it)) }
            )
            SwitchRow(
                title = "Show seconds",
                checked = cur.showSeconds,
                onChange = { actions.updateSettings(cur.copy(showSeconds = it)) }
            )
        }
    }
}

// ---------- Sound ----------

@Composable
private fun SoundPage(state: MainUiState, actions: WakeBoxActions, onBack: () -> Unit) {
    val cur = state.settings
    var volume by remember(cur.alarmVolumePct) { mutableFloatStateOf(cur.alarmVolumePct.toFloat()) }
    DisposableEffect(Unit) { onDispose { actions.stopPreview() } }

    PageColumn {
        BackTitleBar("Sound", onBack)
        WbCard {
            Text("Alarm volume: ${volume.roundToInt()}%", color = Wb.Text, fontSize = 15.sp)
            Slider(
                value = volume,
                onValueChange = { volume = it },
                valueRange = 10f..100f,
                onValueChangeFinished = {
                    val v = volume.roundToInt().coerceIn(10, 100)
                    actions.updateSettings(
                        cur.copy(
                            alarmVolumePct = v,
                            fallbackMinVolumePct = v,
                            escalationVolumePct = maxOf(cur.escalationVolumePct, v)
                        )
                    )
                },
                colors = SliderDefaults.colors(
                    thumbColor = Wb.Accent,
                    activeTrackColor = Wb.Accent,
                    inactiveTrackColor = Wb.Outline
                )
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TonalButton("Preview", onClick = { actions.previewRingtone(null, volume.roundToInt()) })
                TextButton(onClick = actions::stopPreview) { Text("Stop", color = Wb.Accent) }
            }
        }
    }
}

// ---------- Snooze ----------

@Composable
private fun SnoozePage(state: MainUiState, actions: WakeBoxActions, onBack: () -> Unit) {
    val cur = state.settings
    PageColumn {
        BackTitleBar("Snooze", onBack)
        WbCard {
            Stepper("Snooze length", cur.defaultSnoozeMinutes, 1..60, "min") {
                actions.updateSettings(cur.copy(defaultSnoozeMinutes = it))
            }
            Stepper("Escalate after", cur.defaultEscalationMinutes, 1..30, "min") {
                actions.updateSettings(cur.copy(defaultEscalationMinutes = it))
            }
        }
        Text(
            "These are the defaults for new alarms. Change an existing alarm's timing in its editor.",
            color = Wb.TextSecondary,
            fontSize = 12.sp
        )
    }
}

// ---------- Buttons ----------

@Composable
private fun ButtonsPage(state: MainUiState, actions: WakeBoxActions, onBack: () -> Unit) {
    val cur = state.settings
    PageColumn {
        BackTitleBar("Buttons", onBack)
        SectionLabel("Volume buttons while ringing")
        HardwareButtonAction.entries.forEach { action ->
            OptionCard(
                title = action.label,
                subtitle = null,
                selected = cur.volumeButtonAction == action,
                onClick = { actions.updateSettings(cur.copy(volumeButtonAction = action)) }
            )
        }
        SectionLabel("Power button while ringing")
        HardwareButtonAction.entries.forEach { action ->
            OptionCard(
                title = action.label,
                subtitle = null,
                selected = cur.powerButtonAction == action,
                onClick = { actions.updateSettings(cur.copy(powerButtonAction = action)) }
            )
        }
    }
}
