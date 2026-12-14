package com.myhome.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

// ---------- Modello usato da app, widget e Android Auto ----------

@Serializable
data class Sensor(
    val id: String,
    val name: String,
    val group: String,
    val icon: String = "sensor",
    val unit: String,
    val value: JsonPrimitive? = null,
    /** Epoch s della lettura sul dispositivo. */
    val updated_at: Double? = null,
    /** Problema da mostrare (dispositivo che non risponde, valore fuori norma, ...). */
    val error: String? = null,
) {
    /** Valore pronto da mostrare, es. "231,5 V" oppure "—". */
    val display: String
        get() {
            val v = value ?: return "—"
            val text = v.booleanOrNull?.let { if (it) "On" else "Off" }
                ?: v.doubleOrNull?.let { formatNumber(it) }
                ?: v.content
            return if (unit.isBlank()) text else "$text $unit"
        }
}

internal fun formatNumber(d: Double): String =
    if (d == Math.floor(d) && Math.abs(d) < 1e12) d.toLong().toString()
    else "%.2f".format(java.util.Locale.ITALY, d).trimEnd('0').trimEnd(',')

@Serializable
data class Action(
    val id: String,
    val name: String,
    val group: String,
    val icon: String,
    val confirm: Boolean,
    /** Riga informativa sotto il pulsante (es. simulazione, ultima apertura). */
    val note: String? = null,
    /** La nota segnala qualcosa di anomalo (simulazione, sezione in errore). */
    val warning: Boolean = false,
)

@Serializable
data class Dashboard(
    val server_time: Double,
    val sensors: List<Sensor>,
    val actions: List<Action> = emptyList(),
)

@Serializable
data class ActionResult(val ok: Boolean, val message: String)

// ---------- Risposte di my_home_server (vedi my_home_server/API.md) ----------

@Serializable
data class Me(val user: String, val via: String? = null)

@Serializable
data class VoltageNow(
    val ts: Long? = null,
    val voltage: Double? = null,
    val freq: Double? = null,
    val current: Double? = null,
    val apower: Double? = null,
    val error: String? = null,
)

@Serializable
data class FtvLast(
    val ts: Long? = null,
    val pac: Double? = null,
    val status: Int? = null,
    val err: Int? = null,
    val status_txt: String? = null,
)

@Serializable
data class FtvNow(
    val today_wh: Double? = null,
    val last: FtvLast? = null,
    val error: String? = null,
)

@Serializable
data class GateLast(
    val id: Long? = null,
    val ts: Long? = null,
    val user: String? = null,
    val via: String? = null,
    val client: String? = null,
    val result: String? = null,
    val simulated: Int? = null,
    /** Dettaglio dell'errore, o avviso anche con result "ok". */
    val detail: String? = null,
)

@Serializable
data class GateNow(
    val simulated: Boolean? = null,
    val last: GateLast? = null,
    val error: String? = null,
)

@Serializable
data class GateOpen(
    val ok: Boolean = false,
    val id: Long? = null,
    val ts: Long? = null,
    val simulated: Boolean = false,
    val pulse_s: Double? = null,
    /** Avviso del server anche se l'apertura è riuscita (es. relè spento esplicitamente). */
    val warning: String? = null,
)

@Serializable
data class Summary(
    val ts: Long,
    val voltage: VoltageNow? = null,
    val ftv: FtvNow? = null,
    val gate: GateNow? = null,
)

@Serializable
private data class ErrorBody(val error: String? = null, val detail: String? = null)

class ApiException(message: String, val code: Int? = null, cause: Throwable? = null) : IOException(message, cause) {
    /** Token mancante, errato o revocato: non va ritentato, serve un nuovo token. */
    val isAuth: Boolean get() = code == 401
}

class HomeApi(
    baseUrl: String,
    private val token: String,
    private val client: OkHttpClient = defaultClient,
) {
    private val base: HttpUrl = normalizeBaseUrl(baseUrl)
        ?: throw IllegalArgumentException("Indirizzo non valido: $baseUrl")

    /** Verifica del token: ritorna l'utente a cui appartiene. */
    suspend fun me(): Me = call(get("api/me"))

    suspend fun summary(): Summary = call(get("api/summary"))

    /** Registro dei comandi del cancello, dal più recente (API.md: limit 1–500). */
    suspend fun gateLog(limit: Int = 200): List<GateLast> =
        call(get("api/gate/log", "limit" to limit.coerceIn(1, 500).toString()))

    /** Dati per la schermata principale, i widget e l'auto. */
    suspend fun dashboard(): Dashboard = SummaryMapper.toDashboard(summary())

    /** Esegue un comando mostrato dall'app (oggi solo il cancello). */
    suspend fun runAction(id: String): ActionResult = when (id) {
        SummaryMapper.GATE_ACTION -> openGate().let {
            val text = if (it.simulated) "Cancello: comando SIMULATO (relè non collegato)" else "Cancello aperto"
            ActionResult(it.ok, it.warning?.let { w -> "$text. Attenzione: $w" } ?: text)
        }
        else -> throw ApiException("Comando sconosciuto: $id")
    }

    /**
     * POST /api/gate/open. Per API.md non va MAI ripetuta in automatico: client senza retry
     * e, se la risposta non arriva, non si sa se il cancello si è aperto.
     */
    suspend fun openGate(): GateOpen {
        // Si registra se la richiesta ha iniziato a partire: solo così si distingue
        // "mai inviata" (il cancello di sicuro non si è mosso) da "inviata, risposta persa"
        val sent = AtomicBoolean(false)
        val http = gateClient.newBuilder()
            .eventListener(object : EventListener() {
                override fun requestHeadersStart(call: Call) = sent.set(true)
            })
            .build()
        return try {
            call(post("api/gate/open", "{}"), http)
        } catch (e: ApiException) {
            if (e.code != null) throw e
            android.util.Log.w("HomeApi", "POST api/gate/open senza risposta valida (inviata: ${sent.get()})", e.cause ?: e)
            if (!sent.get()) {
                // Tipico fuori casa con l'indirizzo della rete locale: la connessione non si apre
                val hint = if (base.host == LAN_HOST) " Fuori casa usa $DEFAULT_URL." else ""
                throw ApiException("Server non raggiungibile: comando NON inviato.$hint", cause = e.cause)
            }
            throw ApiException("Nessuna risposta dal server: il cancello potrebbe essersi aperto. Controlla l'ultima apertura prima di riprovare.")
        }
    }

    private fun get(path: String, vararg query: Pair<String, String>) = authed(path, *query).get().build()
    private fun post(path: String, body: String) =
        authed(path).post(body.toRequestBody("application/json".toMediaType())).build()

    /**
     * Client del cancello: nessun retry automatico e sempre una connessione NUOVA. Riusare una
     * connessione rimasta aperta è rischioso: se il server l'ha già chiusa (my_home_server usa
     * HTTP/1.0) la richiesta fallisce, e senza retry il comando andrebbe perso.
     */
    private val gateClient: OkHttpClient = client.newBuilder()
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .retryOnConnectionFailure(false)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    // Il token va solo verso l'URL base configurato: i percorsi sono sempre relativi a quello
    private fun authed(path: String, vararg query: Pair<String, String>) = Request.Builder()
        .url(base.newBuilder().addEncodedPathSegments(path)
            .apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build())
        .header("Authorization", "Bearer $token")
        .header("Accept", "application/json")

    private suspend inline fun <reified T> call(request: Request, http: OkHttpClient = client): T = withContext(Dispatchers.IO) {
        val response = try {
            http.newCall(request).execute()
        } catch (e: IOException) {
            throw ApiException("Server non raggiungibile (${e.javaClass.simpleName})", cause = e)
        }
        response.use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw errorFor(r.code, body, r.header("Content-Type"))
            try {
                json.decodeFromString<T>(body)
            } catch (e: Exception) {
                throw ApiException("Risposta del server non valida", cause = e)
            }
        }
    }

    companion object {
        const val DEFAULT_URL = "https://home.abramo.cloud"
        /** Orange Pi nella rete di casa: unico indirizzo ammesso in HTTP (network_security_config). */
        const val LAN_HOST = "192.168.178.87"

        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()

        internal fun errorFor(code: Int, body: String, contentType: String?): ApiException {
            val isJson = contentType?.contains("json") == true
            val detail = if (isJson) {
                runCatching { json.decodeFromString<ErrorBody>(body).let { it.error ?: it.detail } }.getOrNull()
            } else null
            val msg = when {
                code == 401 -> "Token non valido o revocato"
                // Errori di Cloudflare (pagina HTML): tunnel o server di casa giù
                !isJson && code in setOf(502, 503, 504, 520, 521, 522, 523, 524, 530) ->
                    "Server di casa non raggiungibile ($code)"
                detail != null -> detail
                else -> "Errore del server ($code)"
            }
            return ApiException(msg, code)
        }

        /** Accetta "home.example.com" o "https://home.example.com/"; aggiunge https:// se manca. */
        fun normalizeBaseUrl(input: String): HttpUrl? {
            val trimmed = input.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
            return "$withScheme/".toHttpUrlOrNull()
        }
    }
}
