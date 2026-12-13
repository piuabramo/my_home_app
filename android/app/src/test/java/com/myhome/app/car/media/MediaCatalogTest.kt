package com.myhome.app.car.media

import com.myhome.app.data.CachedDashboard
import com.myhome.app.data.HomeApi
import com.myhome.app.data.Summary
import com.myhome.app.data.SummaryMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCatalogTest {
    private val dash = SummaryMapper.toDashboard(
        HomeApi.json.decodeFromString(
            Summary.serializer(),
            """{"ts": 100, "voltage": {"ts": 99, "voltage": 231.5, "freq": 50.0},
               "ftv": {"today_wh": 3900, "last": {"ts": 98, "pac": 1500, "status": 7, "err": 0, "status_txt": "In produzione"}},
               "gate": {"simulated": true, "last": null}}""",
        ),
    )

    private fun state(armed: String? = null, error: String? = null) =
        CatalogState(true, false, CachedDashboard(dash, 0), error, armed)

    private fun root(st: CatalogState) = MediaCatalog.children(MediaCatalog.ROOT, st)

    @Test
    fun onlyGateButtonNoSensorValues() {
        val gate = root(state()).single()
        assertEquals("a:gate", gate.id)
        assertEquals("Apri cancello", gate.title)
        assertTrue(gate.subtitle!!.contains("SIMULAZIONE"))
        assertFalse(gate.folder)
        assertEquals(com.myhome.app.R.drawable.photo_gate, gate.art)
        assertTrue(MediaCatalog.children("g:Rete elettrica", state()).isEmpty())
    }

    @Test
    fun armedGateAsksForSecondTap() {
        assertEquals("Tocca di nuovo per confermare", root(state(armed = "gate")).single().title)
    }

    @Test
    fun connectionErrorShownAboveGate() {
        val items = root(state(error = "Server di casa non raggiungibile (502)"))
        assertEquals("Server di casa non raggiungibile (502)", items.first().title)
        assertEquals("a:gate", items[1].id)
    }

    @Test
    fun noActionsOnServer() {
        val empty = CachedDashboard(dash.copy(actions = emptyList()), 0)
        assertEquals("Nessun comando disponibile", root(CatalogState(true, false, empty, null, null)).single().title)
    }

    @Test
    fun setupAndRevokedToken() {
        assertEquals("Apri Casa sul telefono", root(CatalogState(false, false, null, null, null)).single().title)
        assertEquals("Token rifiutato", root(CatalogState(true, true, CachedDashboard(dash, 0), null, null)).single().title)
    }

    @Test
    fun gateNeedsTwoTapsWithinWindow() {
        var now = 0L
        val c = GateConfirm { now }
        assertFalse(c.tap("gate"))      // primo tocco: solo armato
        assertEquals("gate", c.pending)
        now = 9_000
        assertTrue(c.tap("gate"))       // secondo tocco entro 10 s: invia
        assertNull(c.pending)           // e si disarma
        assertFalse(c.tap("gate"))      // un terzo tocco ricomincia da capo
        now = 20_000
        assertNull(c.pending)           // scaduto
        assertFalse(c.tap("gate"))      // tocco dopo la scadenza: di nuovo solo armato
    }
}
