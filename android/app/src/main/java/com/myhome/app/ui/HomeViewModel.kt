package com.myhome.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.myhome.app.BuildConfig
import com.myhome.app.data.ApiException
import com.myhome.app.data.Dashboard
import com.myhome.app.data.HomeApi
import com.myhome.app.data.HomeRepository
import com.myhome.app.data.Settings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Intervallo di aggiornamento con l'app in primo piano (API.md: summary ogni 5–10 s). */
private const val REFRESH_MS = 5_000L

data class UiState(
    val settings: Settings? = null,
    /** Il server ha rifiutato il token: va mostrata la schermata del token. */
    val authInvalid: Boolean = false,
    val dashboard: Dashboard? = null,
    val loading: Boolean = false,
    val error: String? = null,
    /** Id dell'azione in corso, per mostrare lo spinner sul pulsante. */
    val runningAction: String? = null,
    /** Messaggio temporaneo (snackbar), consumato dalla UI. */
    val message: String? = null,
    val setupBusy: Boolean = false,
    val setupError: String? = null,
)

private data class LocalState(
    val loading: Boolean = false,
    val error: String? = null,
    val runningAction: String? = null,
    val message: String? = null,
    val setupBusy: Boolean = false,
    val setupError: String? = null,
)

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = HomeRepository.get(app)
    private val local = MutableStateFlow(LocalState())

    val state: StateFlow<UiState> = combine(repo.settings, repo.authInvalid, repo.cache, local) { settings, auth, cache, l ->
        UiState(settings, auth, cache?.dashboard, l.loading, l.error, l.runningAction, l.message, l.setupBusy, l.setupError)
    }.stateIn(viewModelScope, SharingStarted.Eagerly,
              UiState(repo.settings.value, repo.authInvalid.value, repo.cache.value?.dashboard))

    /** Verifica indirizzo e token con GET /api/me e, se validi, li salva. */
    fun saveSettings(url: String, token: String) {
        val parsed = HomeApi.normalizeBaseUrl(url)
        val error = when {
            parsed == null -> "Indirizzo non valido"
            !parsed.isHttps && !BuildConfig.DEBUG && parsed.host != HomeApi.LAN_HOST ->
                "Per sicurezza è richiesto HTTPS (HTTP solo verso ${HomeApi.LAN_HOST})"
            token.isBlank() -> "Inserisci il token"
            else -> null
        }
        if (error != null) {
            local.update { it.copy(setupError = error) }
            return
        }
        val settings = Settings(parsed!!.toString().trimEnd('/'), token.trim())
        local.update { it.copy(setupBusy = true, setupError = null) }
        viewModelScope.launch {
            try {
                val user = repo.verify(settings)
                repo.saveSettings(settings)
                local.value = LocalState(message = "Collegato come $user")
            } catch (e: ApiException) {
                local.update { it.copy(setupBusy = false, setupError = e.message) }
            }
        }
    }

    fun logout() {
        viewModelScope.launch { repo.logout() }
        local.value = LocalState()
    }

    /** Aggiornamento manuale (trascina in basso). */
    fun refresh() {
        viewModelScope.launch { refreshOnce(force = true) }
    }

    /**
     * Aggiorna finché la schermata è visibile (chiamata da repeatOnLifecycle).
     * Sugli errori aspetta sempre di più; con un 401 si ferma.
     */
    suspend fun pollWhileVisible() {
        var failures = 0
        while (!repo.authInvalid.value) {
            failures = if (refreshOnce(force = false)) 0 else failures + 1
            delay(HomeRepository.backoffMillis(REFRESH_MS, failures))
        }
    }

    private suspend fun refreshOnce(force: Boolean): Boolean {
        if (repo.authInvalid.value) return false
        local.update { it.copy(loading = true) }
        val error = try {
            repo.refresh(maxAgeMillis = if (force) 0 else 1_000)
            null
        } catch (e: ApiException) {
            e.message ?: "Errore"
        }
        local.update { it.copy(loading = false, error = error) }
        return error == null
    }

    fun runAction(id: String) {
        if (local.value.runningAction != null) return
        local.update { it.copy(runningAction = id) }
        viewModelScope.launch {
            val msg = try {
                repo.runAction(id).message
            } catch (e: ApiException) {
                e.message ?: "Errore"
            }
            local.update { it.copy(runningAction = null, message = msg) }
            refreshOnce(force = true)
        }
    }

    fun messageShown() = local.update { it.copy(message = null) }
}
