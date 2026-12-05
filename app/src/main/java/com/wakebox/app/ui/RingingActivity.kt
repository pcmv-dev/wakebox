package com.wakebox.app.ui

import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.wakebox.app.contract.WakeBoxViewModel
import com.wakebox.app.service.AlarmForegroundService
import com.wakebox.app.ui.ringing.RingingScreen
import com.wakebox.app.ui.theme.WakeBoxTheme

class RingingActivity : ComponentActivity() {

    private val viewModel: WakeBoxViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureLockscreenWindow()

        setContent {
            WakeBoxTheme {
                val state by viewModel.ringingUiState.collectAsState()
                var hadActiveSession by remember { mutableStateOf(false) }

                LaunchedEffect(state.session) {
                    if (state.session != null) {
                        hadActiveSession = true
                    } else if (hadActiveSession) {
                        finish()
                    }
                }

                RingingScreen(
                    state = state,
                    onSnooze = viewModel::snoozeActiveAlarm,
                    onDismiss = viewModel::dismissActiveAlarm
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AlarmForegroundService.setFullscreenUiVisible(this, true)
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing && viewModel.ringingUiState.value.isRinging) {
            AlarmForegroundService.setFullscreenUiVisible(this, false)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                viewModel.handleHardwareButton(isPowerButton = false)
                true
            }

            KeyEvent.KEYCODE_POWER -> {
                viewModel.handleHardwareButton(isPowerButton = true)
                true
            }

            else -> super.onKeyDown(keyCode, event)
        }
    }

    private fun configureLockscreenWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
