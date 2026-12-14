package com.myhome.app.data

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import java.time.ZoneId

/** Risposta reale di GET /api/summary (da my_home_server/API.md). */
private const val SUMMARY = """
{"ts": 1797174609,
 "voltage": {"ts": 1797174605, "voltage": 235.0, "freq": 50.0, "current": 0.0, "apower": 0.0},
 "ftv": {"today_wh": 3945.906,
         "last": {"ts": 1797174606, "pac": 0.0, "status": 2, "err": 0, "status_txt": "Avvio"}}}
"""

private fun json(body: String, code: Int = 200) =
    MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

class HomeApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: HomeApi

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        api = HomeApi(server.url("/").toString(), "mhs_tok")
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun gateLogIsReadWithUserAndResult() = runBlocking {
        server.enqueue(json("""[
          {"id": 14, "ts": 1797175500, "user": "abramo", "via": "token", "client": "telefono-abramo",
           "ip": "93.1.1.1", "result": "cooldown", "simulated": 0, "detail": null},
          {"id": 13, "ts": 1797175434, "user": "maria", "via": "session", "client": "browser",
           "ip": "192.168.178.20", "result": "ok", "simulated": 0, "detail": "relè spento dal server"}
        ]"""))
        val log = api.gateLog()
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/api/gate/log?limit=200", req.path)
        assertEquals("Bearer mhs_tok", req.getHeader("Authorization"))
        assertEquals(2, log.size)
        assertEquals("abramo", log[0].user)
        assertEquals("cooldown", log[0].result)
        assertEquals("relè spento dal server", log[1].detail)
    }

    @Test
    fun summaryBecomesDashboard() = runBlocking {
        server.enqueue(json(SUMMARY))
        val d = api.dashboard()
        val req = server.takeRequest()
        assertEquals("/api/summary", req.path)
        assertEquals("Bearer mhs_tok", req.getHeader("Authorization"))

        val s = d.sensors.associateBy { it.id }
        assertEquals("235 V", s.getValue("voltage").display)
        assertNull(s.getValue("voltage").error)
        assertEquals(1797174605.0, s.getValue("voltage").updated_at)
        assertEquals("50 Hz", s.getValue("freq").display)
        assertEquals("0 kW", s.getValue("pv_power").display)
        assertEquals("Avvio", s.getValue("pv_status").display)
        assertEquals("3,9 kWh", s.getValue("pv_today").display)
        assertTrue(d.actions.isEmpty())
    }

    @Test
    fun meValidatesToken() = runBlocking {
        server.enqueue(json("""{"user": "abramo", "via": "token"}"""))
        assertEquals("abramo", api.me().user)
        assertEquals("/api/me", server.takeRequest().path)
    }

    @Test
    fun unauthorizedIsAuthError() = runBlocking {
        server.enqueue(json("""{"error": "autenticazione richiesta"}""", 401)
            .setHeader("WWW-Authenticate", "Bearer realm=\"my_home_server\""))
        val e = runCatching { api.summary() }.exceptionOrNull() as ApiException
        assertTrue(e.isAuth)
        assertEquals("Token non valido o revocato", e.message)
    }

    @Test
    fun cloudflareHtmlErrorIsServerUnreachable() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(530).setHeader("Content-Type", "text/html")
            .setBody("<!DOCTYPE html><html>Cloudflare Tunnel error</html>"))
        val e = runCatching { api.summary() }.exceptionOrNull() as ApiException
        assertFalse(e.isAuth)
        assertEquals("Server di casa non raggiungibile (530)", e.message)
    }

    @Test
    fun serverJsonErrorShowsItsMessage() = runBlocking {
        server.enqueue(json("""{"error": "from >= to"}""", 400))
        val e = runCatching { api.summary() }.exceptionOrNull() as ApiException
        assertEquals("from >= to", e.message)
    }

    @Test
    fun normalizesBaseUrl() {
        assertEquals("https://home.abramo.cloud/", HomeApi.normalizeBaseUrl(" home.abramo.cloud/ ").toString())
        assertEquals("http://192.168.178.87:9000/", HomeApi.normalizeBaseUrl("http://192.168.178.87:9000").toString())
        assertNull(HomeApi.normalizeBaseUrl(""))
    }

    @Test
    fun formatsNumbers() {
        assertEquals("1520", formatNumber(1520.0))
        assertEquals("3,25", formatNumber(3.25))
        assertEquals("0,1", formatNumber(0.1))
    }

    @Test
    fun gateOpenSimulated() = runBlocking {
        server.enqueue(json("""{"ok": true, "id": 12, "ts": 1797175434, "simulated": true, "pulse_s": 0.5}"""))
        val r = api.runAction("gate")
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/gate/open", req.path)
        assertEquals("{}", req.body.readUtf8())
        assertTrue(r.ok)
        assertTrue(r.message.contains("SIMULATO"))
    }

    @Test
    fun gateErrorsComeFromServer() = runBlocking {
        server.enqueue(json("""{"error": "attendi 2 s tra due aperture", "retry_after": 2}""", 429).setHeader("Retry-After", "2"))
        server.enqueue(json("""{"error": "impulso già in corso"}""", 409))
        server.enqueue(json("""{"error": "relè non raggiungibile: timeout", "id": 13}""", 502))
        server.enqueue(MockResponse().setResponseCode(502).setHeader("Content-Type", "text/html").setBody("<html>Bad gateway</html>"))
        fun msg() = runBlocking { (runCatching { api.runAction("gate") }.exceptionOrNull() as ApiException).message }
        assertEquals("attendi 2 s tra due aperture", msg())
        assertEquals("impulso già in corso", msg())
        assertEquals("relè non raggiungibile: timeout", msg())
        assertEquals("Server di casa non raggiungibile (502)", msg())
    }

    @Test
    fun gateIsNeverRetried() = runBlocking {
        // La connessione cade dopo che il server ha ricevuto la richiesta: OkHttp non deve ripeterla
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(json("""{"ok": true, "simulated": false}"""))
        val e = runCatching { api.runAction("gate") }.exceptionOrNull() as ApiException
        assertTrue(e.message!!.contains("potrebbe essersi aperto"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun gateWorksAfterServerClosedPreviousConnection() = runBlocking {
        // Come my_home_server (HTTP/1.0): chiude la connessione dopo ogni risposta
        server.enqueue(json(SUMMARY).setSocketPolicy(SocketPolicy.DISCONNECT_AT_END))
        server.enqueue(json("""{"ok": true, "simulated": true}"""))
        api.summary()
        assertTrue(api.runAction("gate").ok)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun gateNotSentWhenServerUnreachable() = runBlocking {
        server.shutdown()
        val e = runCatching { api.runAction("gate") }.exceptionOrNull() as ApiException
        assertEquals("Server non raggiungibile: comando NON inviato.", e.message)
    }

    @Test
    fun gateRealOpenShowsServerWarning() = runBlocking {
        server.enqueue(json("""{"ok": true, "id": 20, "ts": 1, "simulated": false, "pulse_s": 0.5,
            "warning": "il relè non si era riaperto da solo: spento esplicitamente"}"""))
        val r = api.runAction("gate")
        assertTrue(r.ok)
        assertEquals("Cancello aperto. Attenzione: il relè non si era riaperto da solo: spento esplicitamente", r.message)
    }

    @Test
    fun gateConnectTimeoutIsNotSent() = runBlocking {
        // Indirizzo che non risponde (come la rete di casa vista dai dati mobili): la richiesta
        // non parte, quindi l'app deve dire "NON inviato" e non "potrebbe essersi aperto"
        val slow = OkHttpClient.Builder().connectTimeout(300, TimeUnit.MILLISECONDS).build()
        val unreachable = HomeApi("http://10.255.255.1:9000", "mhs_test", slow)
        val e = runCatching { unreachable.runAction("gate") }.exceptionOrNull() as ApiException
        assertEquals("Server non raggiungibile: comando NON inviato.", e.message)
    }

    @Test
    fun backoffGrowsUpToOneMinute() {
        assertEquals(5_000, HomeRepository.backoffMillis(5_000, 0))
        assertEquals(10_000, HomeRepository.backoffMillis(5_000, 1))
        assertEquals(40_000, HomeRepository.backoffMillis(5_000, 3))
        assertEquals(60_000, HomeRepository.backoffMillis(5_000, 50))
    }
}

class SummaryMapperTest {
    private fun summary(body: String) = HomeApi.json.decodeFromString(Summary.serializer(), body)
    private fun sensors(body: String) = SummaryMapper.toDashboard(summary(body)).sensors.associateBy { it.id }

    @Test
    fun roundsFullPrecisionFloats() {
        val s = sensors("""{"ts": 100, "voltage": {"ts": 99, "voltage": 231.47000000000003, "freq": 49.98765, "apower": 1520.6},
                            "ftv": {"today_wh": 12345.6, "last": {"ts": 99, "pac": 1561.0, "status": 7, "err": 0, "status_txt": "In produzione"}}}""")
        assertEquals("231,5 V", s.getValue("voltage").display)
        assertEquals("49,99 Hz", s.getValue("freq").display)
        assertEquals("1521 W", s.getValue("apower").display)
        assertEquals("1,56 kW", s.getValue("pv_power").display)
        assertEquals("12,3 kWh", s.getValue("pv_today").display)
    }

    @Test
    fun voltageOutOfRangeIsFlagged() {
        val s = sensors("""{"ts": 100, "voltage": {"ts": 99, "voltage": 253.4}}""")
        assertEquals("Fuori norma (207–253 V)", s.getValue("voltage").error)
        assertNull(s.getValue("freq").error)
    }

    @Test
    fun staleShellyIsFlagged() {
        val s = sensors("""{"ts": 100, "voltage": {"ts": 80, "voltage": 230.0}}""")
        assertEquals("Lo Shelly non risponde", s.getValue("voltage").error)
        assertEquals("230 V", s.getValue("voltage").display) // ultimo valore comunque visibile
    }

    @Test
    fun inverterOffAtNightIsNormal() {
        val s = sensors("""{"ts": 100000, "ftv": {"today_wh": 15000.0,
                            "last": {"ts": 50000, "pac": null, "status": -1, "err": 0, "status_txt": "Spento (notte)"}}}""")
        assertNull(s.getValue("pv_power").error)
        assertEquals("0 kW", s.getValue("pv_power").display)
        assertEquals("Spento (notte)", s.getValue("pv_status").display)
        assertNull(s.getValue("pv_status").error)
    }

    @Test
    fun inverterErrorAndStaleness() {
        val err = sensors("""{"ts": 100, "ftv": {"last": {"ts": 99, "pac": 10.0, "status": 10, "err": 306, "status_txt": "Errore"}}}""")
        assertEquals("Errore inverter, codice 306", err.getValue("pv_status").error)
        val stale = sensors("""{"ts": 1000, "ftv": {"last": {"ts": 100, "pac": 900.0, "status": 7, "err": 0, "status_txt": "In produzione"}}}""")
        assertEquals("L'inverter non risponde", stale.getValue("pv_power").error)
    }

    @Test
    fun gateActionShowsSimulationAndLastOpening() {
        val d = SummaryMapper.toDashboard(summary("""{"ts": 1797175500, "gate": {"simulated": true,
            "last": {"id": 12, "ts": 1797175434, "user": "abramo", "via": "token", "client": "telefono-abramo", "result": "ok", "simulated": 1}}}"""),
            ZoneId.of("Europe/Rome"))
        val a = d.actions.single()
        assertEquals("gate", a.id)
        assertTrue(a.confirm)
        assertTrue(a.warning)
        assertEquals("SIMULAZIONE: relè non collegato · Ultima apertura alle 16:23 (telefono-abramo)", a.note)
    }

    @Test
    fun gateRealModeAndMissingSection() {
        val real = SummaryMapper.toDashboard(summary("""{"ts": 100, "gate": {"simulated": false, "last": null}}"""))
        assertFalse(real.actions.single().warning)
        assertNull(real.actions.single().note)
        assertTrue(SummaryMapper.toDashboard(summary("""{"ts": 100}""")).actions.isEmpty())
    }

    @Test
    fun sectionErrorsAndMissingData() {
        val s = sensors("""{"ts": 100, "voltage": {"error": "database tensione non ancora creato"}, "ftv": null}""")
        assertEquals("database tensione non ancora creato", s.getValue("voltage").error)
        assertEquals("—", s.getValue("voltage").display)
        assertEquals("Nessun dato dall'inverter", s.getValue("pv_power").error)
    }
}
