package com.wakebox.app.ui.health

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.wakebox.app.contract.MainUiState
import com.wakebox.app.contract.WakeBoxActions
import com.wakebox.app.model.NetworkType
import com.wakebox.app.ui.HealthCheck
import com.wakebox.app.ui.components.PageTitle
import com.wakebox.app.ui.components.TonalButton
import com.wakebox.app.ui.components.WbCard
import com.wakebox.app.ui.healthIssues
import com.wakebox.app.ui.theme.Wb

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HealthScreen(state: MainUiState, actions: WakeBoxActions) {
    val context = LocalContext.current
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { actions.refreshHealth() }

    val p = state.permissions
    val issues = healthIssues(p).associateBy { it.check }
    val problems = issues.size
    fun badText(check: HealthCheck) = issues[check]?.let { "${it.problem} ${it.fix}" }.orEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PageTitle("Health")

        if (problems == 0) {
            WbCard(container = Wb.OkContainer) {
                Text("All good", color = Wb.Ok, fontSize = 20.sp)
                Text("Your next alarm will fire on time.", color = Wb.Ok, fontSize = 13.sp)
            }
        } else {
            WbCard(container = Wb.BadContainer) {
                Text(
                    if (problems == 1) "1 problem" else "$problems problems",
                    color = Wb.Bad,
                    fontSize = 20.sp
                )
                Text("Your alarm may be late or silent on this phone.", color = Wb.Bad, fontSize = 13.sp)
            }
        }

        HealthRow(
            title = "Exact alarms",
            ok = p.exactAlarm,
            okText = "Allowed",
            badText = badText(HealthCheck.EXACT_ALARMS)
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
                )
            }
        }
        HealthRow(
            title = "Full-screen alarm",
            ok = p.fullScreenIntent,
            okText = "Allowed",
            badText = badText(HealthCheck.FULL_SCREEN)
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}"))
                )
            }
        }
        HealthRow(
            title = "Notifications",
            ok = p.notifications,
            okText = "Allowed",
            badText = badText(HealthCheck.NOTIFICATIONS)
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    }
                )
            }
        }
        HealthRow(
            title = "Battery optimization",
            ok = p.batteryOptExempt,
            okText = "Unrestricted",
            badText = badText(HealthCheck.BATTERY)
        ) {
            context.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            )
        }

        val networkLabel = when (state.networkType) {
            NetworkType.WIFI -> "Wi-Fi"
            NetworkType.CELLULAR -> "Cellular"
            NetworkType.VPN -> "VPN"
            NetworkType.NONE -> "Offline"
        }
        WbCard {
            Text("Network and sync", color = Wb.Text, fontSize = 16.sp)
            Text(
                text = if (state.networkType == NetworkType.NONE) {
                    "Offline. Your phone will ring on its own."
                } else {
                    networkLabel
                },
                color = if (state.networkType == NetworkType.NONE) Wb.Warn else Wb.TextSecondary,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
            Text(
                text = "Last sync: ${state.lastSyncStatus.ifBlank { "none yet" }}",
                color = Wb.TextSecondary,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
            Text(
                text = "Last heartbeat: ${state.lastHeartbeatText ?: "none yet"}",
                color = Wb.TextSecondary,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 10.dp)
            ) {
                TonalButton("Sync now", onClick = actions::syncNow)
                TonalButton("Send heartbeat", onClick = actions::sendHeartbeatNow)
                TonalButton("Publish discovery", onClick = actions::publishDiscovery)
                TonalButton("Test ring", onClick = actions::testRing)
            }
        }

        Text(
            "On phones with aggressive battery savers (Samsung Device Care, Xiaomi Autostart, OnePlus Battery), mark WakeBox as Unrestricted.",
            color = Wb.Warn,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun HealthRow(
    title: String,
    ok: Boolean,
    okText: String,
    badText: String,
    onFix: () -> Unit
) {
    WbCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(title, color = Wb.Text, fontSize = 16.sp)
                Text(
                    text = if (ok) okText else badText,
                    color = if (ok) Wb.Ok else Wb.Bad,
                    fontSize = 13.sp
                )
            }
            if (!ok) TonalButton("Fix", onClick = onFix)
        }
    }
}
