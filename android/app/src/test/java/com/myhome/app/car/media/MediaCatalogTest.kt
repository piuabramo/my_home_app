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

    private fun state(error: String? = null) =
        CatalogState(true, false, CachedDashboard(dash, 0), error)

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
    fun connectionErrorShownAboveGate() {
        val items = root(state(error = "Server di casa non raggiungibile (502)"))
        assertEquals("Server di casa non raggiungibile (502)", items.first().title)
        assertEquals("a:gate", items[1].id)
    }

    @Test
    fun noActionsOnServer() {
        val empty = CachedDashboard(dash.copy(actions = emptyList()), 0)
        assertEquals("Nessun comando disponibile", root(CatalogState(true, false, empty, null)).single().title)
    }

    @Test
    fun setupAndRevokedToken() {
        assertEquals("Apri Casa sul telefono", root(CatalogState(false, false, null, null)).single().title)
        assertEquals("Token rifiutato", root(CatalogState(true, true, CachedDashboard(dash, 0), null)).single().title)
    }

    @Test
    fun gateNeedsArmThenConfirmWithinWindow() {
        var now = 0L
        val c = GateConfirm { now }
        assertFalse(c.confirm("gate"))  // Conferma senza aver toccato il comando: niente
        c.arm("gate")                   // tocco sul comando: solo armato
        assertEquals("gate", c.pending)
        assertFalse(c.confirm("altro")) // conferma di un altro comando: niente, e disarma
        assertNull(c.pending)
        c.arm("gate")
        now = 29_000
        assertTrue(c.confirm("gate"))   // Conferma entro 30 s: invia
        assertFalse(c.confirm("gate"))  // una seconda Conferma non reinvia
        c.arm("gate")
        now = 60_000
        assertFalse(c.confirm("gate"))  // scaduto
    }
}
