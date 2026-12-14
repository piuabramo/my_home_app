package com.myhome.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.myhome.app.data.HomeApi
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.myhome.app.ui.DashboardScreen
import com.myhome.app.ui.GateLogScreen
import com.myhome.app.ui.GateLogViewModel
import com.myhome.app.ui.HomeTheme
import com.myhome.app.ui.HomeViewModel
import com.myhome.app.ui.SetupScreen

class MainActivity : ComponentActivity() {
    private val vm: HomeViewModel by viewModels()
    private val gateLogVm: GateLogViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HomeTheme {
                val state by vm.state.collectAsStateWithLifecycle()
                val settings = state.settings
                if (settings == null || state.authInvalid) {
                    // Primo avvio, oppure token rifiutato dal server (401): si chiede un nuovo token
                    SetupScreen(
                        initialUrl = settings?.serverUrl ?: HomeApi.DEFAULT_URL,
                        notice = if (state.authInvalid) "Il server ha rifiutato il token (revocato o errato): inseriscine uno nuovo." else null,
                        busy = state.setupBusy,
                        error = state.setupError,
                        onSave = vm::saveSettings,
                    )
                } else {
                    val lifecycleOwner = LocalLifecycleOwner.current
                    LaunchedEffect(settings) {
                        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                            vm.pollWhileVisible()
                        }
                    }
                    var showGateLog by rememberSaveable { mutableStateOf(false) }
                    if (showGateLog) {
                        BackHandler { showGateLog = false }
                        val logState by gateLogVm.state.collectAsStateWithLifecycle()
                        LaunchedEffect(Unit) { gateLogVm.load() }
                        GateLogScreen(
                            state = logState,
                            onRefresh = gateLogVm::load,
                            onBack = { showGateLog = false },
                        )
                    } else {
                        DashboardScreen(
                            state = state,
                            onRefresh = vm::refresh,
                            onAction = vm::runAction,
                            onMessageShown = vm::messageShown,
                            onLogout = vm::logout,
                            onShowGateLog = { showGateLog = true },
                        )
                    }
                }
            }
        }
    }
}
