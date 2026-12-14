package com.myhome.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.myhome.app.data.ApiException
import com.myhome.app.data.GateLast
import com.myhome.app.data.HomeRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GateLogState(
    val entries: List<GateLast>? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

/** Cronologia del cancello: solo lettura (GET /api/gate/log), aggiornata all'apertura e a richiesta. */
class GateLogViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = HomeRepository.get(app)
    private val _state = MutableStateFlow(GateLogState())
    val state: StateFlow<GateLogState> = _state.asStateFlow()

    fun load() {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            try {
                val entries = repo.gateLog()
                _state.value = GateLogState(entries = entries)
            } catch (e: ApiException) {
                _state.update { it.copy(loading = false, error = e.message ?: "Errore") }
            }
        }
    }
}
