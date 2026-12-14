package com.myhome.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.myhome.app.data.Action
import com.myhome.app.data.Sensor
import com.myhome.app.data.SummaryMapper
import com.myhome.app.data.iconRes

/** Un dato è "vecchio" se l'ultima lettura riuscita risale a più di 2 minuti fa. */
private const val STALE_SECONDS = 120.0

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    state: UiState,
    onRefresh: () -> Unit,
    onAction: (String) -> Unit,
    onMessageShown: () -> Unit,
    onLogout: () -> Unit,
    onShowGateLog: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    var pendingConfirm by remember { mutableStateOf<Action?>(null) }
    var askLogout by remember { mutableStateOf(false) }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            onMessageShown()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Casa") },
                actions = {
                    IconButton(onClick = { askLogout = true }) {
                        Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = "Disconnetti")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.loading && state.dashboard == null,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val dash = state.dashboard
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                state.error?.let { err ->
                    item { ErrorBanner(err) }
                }
                if (dash != null) {
                    val actionGroups = dash.actions.groupBy { it.group }
                    actionGroups.forEach { (group, actions) ->
                        item(key = "a-$group") {
                            GroupCard(group) {
                                actions.forEach { a ->
                                    ActionButton(
                                        action = a,
                                        running = state.runningAction == a.id,
                                        enabled = state.runningAction == null,
                                        onClick = { if (a.confirm) pendingConfirm = a else onAction(a.id) },
                                    )
                                    if (a.id == SummaryMapper.GATE_ACTION) {
                                        TextButton(onClick = onShowGateLog) { Text("Cronologia aperture") }
                                    }
                                }
                            }
                        }
                    }
                    dash.sensors.groupBy { it.group }.forEach { (group, sensors) ->
                        item(key = "s-$group") {
                            GroupCard(group) {
                                sensors.forEachIndexed { i, s ->
                                    if (i > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                                    SensorRow(s, dash.server_time)
                                }
                            }
                        }
                    }
                } else if (state.error == null) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                }
            }
        }
    }

    pendingConfirm?.let { a ->
        AlertDialog(
            onDismissRequest = { pendingConfirm = null },
            title = { Text(a.name) },
            text = { Text(confirmText(a)) },
            confirmButton = {
                Button(onClick = { pendingConfirm = null; onAction(a.id) }) { Text("Conferma") }
            },
            dismissButton = { TextButton(onClick = { pendingConfirm = null }) { Text("Annulla") } },
        )
    }

    if (askLogout) {
        AlertDialog(
            onDismissRequest = { askLogout = false },
            title = { Text("Disconnetti") },
            text = { Text("Il token verrà cancellato da questo telefono.") },
            confirmButton = { Button(onClick = { askLogout = false; onLogout() }) { Text("Disconnetti") } },
            dismissButton = { TextButton(onClick = { askLogout = false }) { Text("Annulla") } },
        )
    }
}

@Composable
private fun GroupCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun SensorRow(s: Sensor, serverTime: Double) {
    val stale = s.updated_at != null && serverTime - s.updated_at > STALE_SECONDS
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painterResource(iconRes(s.icon)),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.name, style = MaterialTheme.typography.bodyLarge)
            when {
                s.error != null -> Text(
                    if (s.value != null) "Ultimo valore, ${ago(serverTime - (s.updated_at ?: serverTime))} — ${s.error}"
                    else s.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                )
                stale -> Text(
                    "Aggiornato ${ago(serverTime - s.updated_at!!)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            s.display,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (s.error != null || stale) MaterialTheme.colorScheme.onSurfaceVariant
            else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ActionButton(action: Action, running: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(56.dp).padding(vertical = 2.dp),
    ) {
        if (running) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            Icon(painterResource(iconRes(action.icon)), contentDescription = null)
        }
        Spacer(Modifier.width(12.dp))
        Text(action.name, style = MaterialTheme.typography.titleMedium)
    }
    action.note?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = if (action.warning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, start = 4.dp),
        )
    }
}

@Composable
internal fun ErrorBanner(message: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Warning, contentDescription = null,
                 tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(12.dp))
            Text(message, color = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

private fun ago(seconds: Double): String {
    val s = seconds.toLong().coerceAtLeast(0)
    return when {
        s < 60 -> "${s}s fa"
        s < 3600 -> "${s / 60} min fa"
        s < 86400 -> "${s / 3600} h fa"
        else -> "${s / 86400} giorni fa"
    }
}

/** Testo della conferma: avvisa se il comando sarà solo simulato. */
internal fun confirmText(a: Action): String =
    if (a.warning && a.note != null) "${a.note}\n\nConfermi il comando?" else "Confermi il comando?"
