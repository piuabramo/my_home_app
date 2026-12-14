package com.myhome.app.data

import android.content.Context
import com.myhome.app.widget.Widgets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

@Serializable
data class CachedDashboard(val dashboard: Dashboard, val fetchedAtMillis: Long)

/**
 * Punto unico di accesso ai dati, condiviso da app, widget e Android Auto:
 * stesse impostazioni, stessa cache (salvata su disco per i widget).
 */
class HomeRepository private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val store = SettingsStore(appContext)
    private val cachePrefs = appContext.getSharedPreferences("cache", Context.MODE_PRIVATE)
    private val refreshMutex = Mutex()

    private val _settings = MutableStateFlow(store.load())
    val settings: StateFlow<Settings?> = _settings.asStateFlow()

    private val _cache = MutableStateFlow(loadCache())
    /** Ultimi dati ricevuti dal server (anche di un avvio precedente). */
    val cache: StateFlow<CachedDashboard?> = _cache.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    /** Errore dell'ultimo aggiornamento, null se è andato a buon fine. */
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _authInvalid = MutableStateFlow(false)
    /**
     * Il server ha rifiutato il token (401): finché non se ne inserisce uno nuovo
     * nessuno deve riprovare (né l'app, né i widget, né l'auto).
     */
    val authInvalid: StateFlow<Boolean> = _authInvalid.asStateFlow()

    @Volatile
    private var api: HomeApi? = _settings.value?.let(::buildApi)

    @Volatile
    private var lastWidgetUpdate = 0L

    private fun buildApi(s: Settings): HomeApi? = runCatching { HomeApi(s.serverUrl, s.token) }.getOrNull()

    /** Controlla indirizzo e token con GET /api/me prima di salvarli. Ritorna il nome utente. */
    suspend fun verify(settings: Settings): String =
        HomeApi(settings.serverUrl, settings.token).me().user

    fun saveSettings(settings: Settings) {
        store.save(settings)
        _authInvalid.value = false
        api = buildApi(settings)
        clearCache()
        _settings.value = settings
    }

    suspend fun logout() {
        store.clear()
        api = null
        _authInvalid.value = false
        clearCache()
        _settings.value = null
        Widgets.updateAll(appContext)
    }

    /**
     * Scarica la dashboard. Se un altro componente l'ha appena scaricata
     * (meno di [maxAgeMillis] fa) riusa quel risultato.
     */
    suspend fun refresh(maxAgeMillis: Long = 1_000): Dashboard {
        val current = api ?: throw ApiException("App non configurata: apri l'app sul telefono")
        if (_authInvalid.value) throw ApiException("Token non valido o revocato", 401)
        return refreshMutex.withLock {
            _cache.value?.takeIf { System.currentTimeMillis() - it.fetchedAtMillis < maxAgeMillis }
                ?.let { return@withLock it.dashboard }
            val dash = try {
                current.dashboard()
            } catch (e: ApiException) {
                _lastError.value = e.message
                if (e.isAuth) {
                    _authInvalid.value = true
                    Widgets.updateAll(appContext)
                }
                throw e
            }
            _lastError.value = null
            val cached = CachedDashboard(dash, System.currentTimeMillis())
            _cache.value = cached
            cachePrefs.edit().putString(KEY_CACHE, HomeApi.json.encodeToString(CachedDashboard.serializer(), cached)).apply()
            maybeUpdateWidgets()
            dash
        }
    }

    suspend fun gateLog(): List<GateLast> {
        val current = api ?: throw ApiException("App non configurata")
        return try {
            current.gateLog()
        } catch (e: ApiException) {
            if (e.isAuth) _authInvalid.value = true
            throw e
        }
    }

    suspend fun runAction(id: String): ActionResult {
        val current = api ?: throw ApiException("App non configurata: apri l'app sul telefono")
        return try {
            current.runAction(id)
        } catch (e: ApiException) {
            if (e.isAuth) _authInvalid.value = true
            throw e
        }
    }

    /** L'app aggiorna ogni 5 s: i widget non serve ridisegnarli così spesso. */
    private suspend fun maybeUpdateWidgets() {
        val now = System.currentTimeMillis()
        if (now - lastWidgetUpdate < WIDGET_MIN_INTERVAL_MS) return
        lastWidgetUpdate = now
        Widgets.updateAll(appContext)
    }

    private fun loadCache(): CachedDashboard? = cachePrefs.getString(KEY_CACHE, null)?.let {
        runCatching { HomeApi.json.decodeFromString(CachedDashboard.serializer(), it) }.getOrNull()
    }

    private fun clearCache() {
        cachePrefs.edit().clear().apply()
        _cache.value = null
        _lastError.value = null
        lastWidgetUpdate = 0
    }

    companion object {
        /**
         * Attesa tra un aggiornamento e il successivo: [base] se l'ultimo è riuscito,
         * poi raddoppia a ogni errore consecutivo fino a 60 s (server o tunnel giù).
         */
        fun backoffMillis(base: Long, failures: Int): Long =
            if (failures <= 0) base else minOf(60_000L, base shl minOf(failures, 10))

        private const val KEY_CACHE = "dashboard"
        private const val WIDGET_MIN_INTERVAL_MS = 60_000L

        @Volatile
        private var instance: HomeRepository? = null

        fun get(context: Context): HomeRepository =
            instance ?: synchronized(this) { instance ?: HomeRepository(context).also { instance = it } }
    }
}
