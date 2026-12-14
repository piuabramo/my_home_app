package com.myhome.app.data

import com.myhome.app.data.GateLogFormat.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class GateLogFormatTest {
    private val rome = ZoneId.of("Europe/Rome")

    @Test
    fun outcomes() {
        assertEquals("Aperto", GateLogFormat.outcome(GateLast(result = "ok", simulated = 0)))
        assertEquals("Aperto (simulato)", GateLogFormat.outcome(GateLast(result = "ok", simulated = 1)))
        assertEquals("Rifiutato: impulso già in corso", GateLogFormat.outcome(GateLast(result = "busy")))
        assertEquals("Errore", GateLogFormat.outcome(GateLast(result = "error")))
    }

    @Test
    fun kinds() {
        assertEquals(Kind.OK, GateLogFormat.kind(GateLast(result = "ok")))
        assertEquals(Kind.WARNING, GateLogFormat.kind(GateLast(result = "ok", detail = "relè spento")))
        assertEquals(Kind.REFUSED, GateLogFormat.kind(GateLast(result = "cooldown")))
        assertEquals(Kind.ERROR, GateLogFormat.kind(GateLast(result = "error")))
    }

    @Test
    fun sourceAndUser() {
        assertEquals("browser", GateLogFormat.source(GateLast(via = "session", client = "browser")))
        assertEquals("telefono-abramo", GateLogFormat.source(GateLast(via = "token", client = "telefono-abramo")))
        assertNull(GateLogFormat.source(GateLast(via = "token")))
        assertEquals("utente sconosciuto", GateLogFormat.user(GateLast()))
    }

    @Test
    fun dateAndTimeUseLocalZone() {
        // 2026-12-14 22:30:00 UTC = 23:30:00 a Roma
        val ts = 1797287400L
        assertEquals("23:30:00", GateLogFormat.time(ts, rome))
        assertEquals(LocalDate.of(2026, 12, 14), GateLogFormat.date(ts, rome))
    }

    @Test
    fun dayHeaders() {
        val today = LocalDate.of(2026, 12, 14)
        assertEquals("Oggi", GateLogFormat.dayHeader(today, today))
        assertEquals("Ieri", GateLogFormat.dayHeader(today.minusDays(1), today))
        assertEquals("Venerdì 11 dicembre 2026", GateLogFormat.dayHeader(LocalDate.of(2026, 12, 11), today))
    }
}
